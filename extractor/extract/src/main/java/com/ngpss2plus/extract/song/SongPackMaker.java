/*
 * NGP SS2 Plus extractor - song maker.
 * Copyright (C) 2026 NGP SS2 Plus contributors
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package com.ngpss2plus.extract.song;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Makes the song files of {@link SongTable} from the user's sound ROMs. For each song its frame
 * numbers come from its table row ({@link #plan}; they were measured from these ROMs with
 * {@link SongMeasure}, which runs here only for a recipe without them); then the sound board is
 * reset, gets the command bytes 07 and the song number, runs to the song's first sound and from
 * there feeds {@code length + TAIL_FRAMES} frames to the Ogg Vorbis encoder, whose stream ends at
 * {@code length}. The blocks at the loop seam are coded finely ({@link VorbisEncoder#protect}).
 *
 * <p>ROM sets are loaded one at a time. Songs are spread over threads; the bytes of every file
 * depend only on the ROMs and the rules, and results are collected in table order, so the
 * thread count changes nothing in the output.
 */
public final class SongPackMaker {
    private SongPackMaker() {}

    /** Sound ROMs of a set; null when a file is missing or its size or CRC differs. */
    public interface Roms {
        byte[] m1(SongRecipe.Rom r) throws IOException;

        /** V-ROM files of the set joined in {@link SongRecipe.Rom#vFiles()} order. */
        byte[] vrom(SongRecipe.Rom r) throws IOException;
    }

    /**
     * Where files go. A file whose making failed or was cancelled is discarded. With more than
     * one thread, {@code create} and {@code discard} are called from several worker threads
     * at the same time (for different files).
     */
    public interface Out {
        OutputStream create(String file) throws IOException;

        void discard(String file);
    }

    /**
     * Called once for every song of {@link SongTable#SONGS}: after its file is made, or when it
     * is skipped because its ROM set is missing ({@link Result#missing} tells which), so on a
     * run that is not cancelled {@code done} ends at {@code total}. With more than one thread
     * it is called from several worker threads at the same time; {@code done} still counts up
     * by one per call.
     */
    public interface Progress {
        void song(int done, int total, String file);
    }

    public static final class Result {
        /** Files made, in {@link SongTable#SONGS} order. */
        public final List<String> made;
        /** Files not made because their ROM set is missing or does not match. */
        public final List<String> missing;
        /** map.tsv rows ({@link SongTable#ROWS} order) whose file was made: 6 tab-separated fields. */
        public final List<String> mapLines;
        /** SHA-256 (lower-case hex) of each made file, by file name. */
        public final Map<String, String> sha256;
        /** Size in bytes of each made file, by file name. */
        public final Map<String, Long> size;
        /** Frame numbers of each made file ({@link SongPackMaker#plan}: from the table, or measured), by file name. */
        public final Map<String, SongMeasure.Plan> plan;
        /** Loudness gain ({@link #loudnessGain}) of each made file, by file name. */
        public final Map<String, Integer> gain;

        Result(List<String> made, List<String> missing, List<String> mapLines, Map<String, String> sha256,
                Map<String, Long> size, Map<String, SongMeasure.Plan> plan, Map<String, Integer> gain) {
            this.made = Collections.unmodifiableList(made);
            this.missing = Collections.unmodifiableList(missing);
            this.mapLines = Collections.unmodifiableList(mapLines);
            this.sha256 = Collections.unmodifiableMap(sha256);
            this.size = Collections.unmodifiableMap(size);
            this.plan = Collections.unmodifiableMap(plan);
            this.gain = Collections.unmodifiableMap(gain);
        }
    }

    /** Frames per render/encode step. */
    static final int STEP = 4096;

    /**
     * Makes every song whose ROM set is available. Stops with {@link CancellationException}
     * when {@code c} is set or the calling thread is interrupted; files being made then are
     * discarded, files already finished stay. A failed write ends it with that
     * {@link IOException}; a song without frame numbers that cannot be measured
     * ({@link SongMeasure#measure}) ends it with an {@link IllegalStateException}. Whatever ends
     * the call (result, cancellation or failure), no worker is still running and no callback
     * comes after it returns.
     */
    public static Result make(Roms roms, Out out, int threads, Progress p, Cancel c) throws IOException {
        final Cancel user = c == null ? Cancel.NEVER : c;
        // set on an interrupt or on the first failure so that the other songs stop early
        final AtomicBoolean stop = new AtomicBoolean();
        final Cancel cancel = () -> stop.get() || user.cancelled() || Thread.currentThread().isInterrupted();
        List<SongRecipe> songs = SongTable.SONGS;
        final int total = songs.size();
        final String[] hash = new String[total];
        final long[] bytes = new long[total];
        final boolean[] made = new boolean[total];
        final SongMeasure.Plan[] plans = new SongMeasure.Plan[total];
        final int[] gains = new int[total];
        final AtomicInteger done = new AtomicInteger();
        int nt = Math.max(1, threads);
        ExecutorService pool = nt > 1 ? Executors.newFixedThreadPool(nt, run -> {
            Thread t = new Thread(run, "song");
            t.setDaemon(true);
            return t;
        }) : null;
        try {
            for (SongRecipe.Rom rom : SongRecipe.Rom.values()) {
                List<Integer> idx = new ArrayList<>();
                for (int i = 0; i < total; i++) if (songs.get(i).rom == rom) idx.add(i);
                if (idx.isEmpty()) continue;
                if (cancel.cancelled()) throw new CancellationException();
                final byte[] m1 = roms.m1(rom);
                final byte[] vrom = m1 == null ? null : roms.vrom(rom);
                if (m1 == null || vrom == null) {
                    if (p != null) for (int i : idx) p.song(done.incrementAndGet(), total, songs.get(i).file);
                    continue;
                }
                List<Future<?>> fs = new ArrayList<>();
                for (final int i : idx) {
                    final SongRecipe r = songs.get(i);
                    Runnable job = () -> {
                        if (cancel.cancelled()) throw new CancellationException();
                        try {
                            SongMeasure.Plan pl = plan(r, m1, vrom, cancel);
                            long[] n = new long[4];
                            hash[i] = makeOne(pl, m1, vrom, out, cancel, n);
                            bytes[i] = n[0];
                            gains[i] = loudnessGain(n[1], n[2], (int) n[3]);
                            plans[i] = pl;
                            made[i] = true;
                        } catch (IOException e) {
                            throw new SongException(e);
                        }
                        if (p != null) p.song(done.incrementAndGet(), total, r.file);
                    };
                    if (pool == null) {
                        try {
                            job.run();
                        } catch (SongException e) {
                            throw e.io;
                        }
                    } else {
                        fs.add(pool.submit(job));
                    }
                }
                waitAll(fs, stop);
            }
        } finally {
            if (pool != null) {
                stop.set(true);
                pool.shutdownNow();
                awaitEnd(pool);
            }
        }
        List<String> mk = new ArrayList<>(), miss = new ArrayList<>();
        Map<String, String> sha = new TreeMap<>();
        Map<String, Long> sz = new TreeMap<>();
        Map<String, SongMeasure.Plan> pl = new TreeMap<>();
        Map<String, Integer> gn = new TreeMap<>();
        for (int i = 0; i < total; i++) {
            String f = songs.get(i).file;
            if (made[i]) {
                mk.add(f);
                sha.put(f, hash[i]);
                sz.put(f, bytes[i]);
                pl.put(f, plans[i]);
                gn.put(f, gains[i]);
            } else {
                miss.add(f);
            }
        }
        List<String> lines = new ArrayList<>();
        for (SongTable.MapRow row : SongTable.ROWS) {
            if (!sha.containsKey(row.file)) continue;
            SongMeasure.Plan fp = pl.get(row.file);
            int g = row.gainPct == SongTable.AUTO ? gn.get(row.file) : row.gainPct;
            lines.add(row.kind + "\t" + row.key + "\t" + row.file + "\t" + fp.recipe.mapLoop() + "\t" + g + "\t"
                + fp.loopStart);
        }
        return new Result(mk, miss, lines, sha, sz, pl, gn);
    }

    /**
     * Frame numbers of one song: those of its {@link SongTable} row ({@link SongMeasure#fromRecipe}),
     * or, for a recipe without them, measured from the ROMs ({@link SongMeasure#measure}, several
     * times as long as making the file).
     */
    public static SongMeasure.Plan plan(SongRecipe r, byte[] m1, byte[] vrom, Cancel c) {
        return r.hasFrames() ? SongMeasure.fromRecipe(r) : SongMeasure.measure(r, m1, vrom, c);
    }

    /**
     * Loudness level the gains of the stage-only files bring the files to: mean square
     * 32768^2 * 10^(-25.5 / 10) (-25.5 dBFS RMS, the level of the samsho2 battle songs at gain
     * 100). One value for all files.
     */
    static final long TARGET_MEAN_SQUARE = 3_026_216L;
    /** Gain range and step (percent), and the peak limit: gain * peak <= 100 * 32768 / 0.8. */
    static final int GAIN_MIN = 25, GAIN_MAX = 250, GAIN_STEP = 5;
    static final long PEAK_LIMIT = 4_096_000L;

    /**
     * Gain (percent) that brings a file to {@link #TARGET_MEAN_SQUARE}: the largest multiple of
     * 5 up to 250 with gain^2 * mean square <= 100^2 * target and gain * peak <= 100 * 32768 / 0.8
     * (the core mixes songs at 80%), and at least 25. {@code sumSquares} and {@code samples} are
     * over both channels of the file's frames, {@code peak} is the largest sample magnitude.
     */
    public static int loudnessGain(long sumSquares, long samples, int peak) {
        java.math.BigInteger lim = java.math.BigInteger.valueOf(TARGET_MEAN_SQUARE).multiply(java.math.BigInteger.valueOf(samples))
            .multiply(java.math.BigInteger.valueOf(10_000));
        java.math.BigInteger e = java.math.BigInteger.valueOf(sumSquares);
        for (int g = GAIN_MAX; g >= GAIN_STEP; g -= GAIN_STEP) {
            if ((long) g * peak > PEAK_LIMIT) continue;
            if (e.multiply(java.math.BigInteger.valueOf((long) g * g)).compareTo(lim) > 0) continue;
            return Math.max(GAIN_MIN, g);
        }
        return GAIN_MIN;
    }

    /**
     * Waits until every job has ended, even when interrupted (the interrupt and the first
     * failure set {@code stop}, which makes the remaining jobs cancel at their next check).
     * Then throws the first real failure, or a cancellation when a job was cancelled or the
     * wait was interrupted (the interrupt status is kept).
     */
    private static void waitAll(List<Future<?>> fs, AtomicBoolean stop) throws IOException {
        Throwable failure = null;
        boolean cancelled = false, interrupted = false;
        for (Future<?> f : fs) {
            for (;;) {
                try {
                    f.get();
                } catch (InterruptedException e) {
                    interrupted = true;
                    stop.set(true);
                    continue;
                } catch (ExecutionException e) {
                    Throwable t = e.getCause();
                    if (t instanceof SongException) t = ((SongException) t).io;
                    if (t instanceof CancellationException) {
                        cancelled = true;
                    } else if (failure == null) {
                        failure = t;
                        stop.set(true);
                    }
                } catch (CancellationException e) {
                    cancelled = true;
                }
                break;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        if (failure instanceof IOException) throw (IOException) failure;
        if (failure instanceof RuntimeException) throw (RuntimeException) failure;
        if (failure instanceof Error) throw (Error) failure;
        if (failure != null) throw new IllegalStateException(failure);
        if (cancelled || interrupted) throw new CancellationException(interrupted ? "interrupted" : null);
    }

    /** Waits, without giving up on interrupts, until the pool's threads have ended. */
    private static void awaitEnd(ExecutorService pool) {
        boolean interrupted = false;
        for (;;) {
            try {
                if (pool.awaitTermination(1, TimeUnit.SECONDS)) break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static final class SongException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final IOException io;

        SongException(IOException io) {
            super(io);
            this.io = io;
        }
    }

    /**
     * Makes one file from its frame numbers. Returns its SHA-256 (hex); {@code info}
     * (length 4) gets the size in bytes, then the sum of squares, the number of samples and the
     * peak of the file's frames (for {@link #loudnessGain}). On any failure or cancellation the
     * file is discarded and the exception is passed on.
     */
    public static String makeOne(SongMeasure.Plan p, byte[] m1, byte[] vrom, Out out, Cancel c, long[] info)
            throws IOException {
        boolean ok = false;
        String file = p.recipe.file;
        OutputStream os = out.create(file);
        try {
            HashingStream hs = new HashingStream(os);
            long[] loud = new long[3];
            encode(p, m1, vrom, hs, c, loud);
            hs.flush();
            os.close();
            ok = true;
            if (info != null) {
                info[0] = hs.count;
                info[1] = loud[0];
                info[2] = loud[1];
                info[3] = loud[2];
            }
            return hs.hex();
        } finally {
            if (!ok) {
                try {
                    os.close();
                } catch (IOException ignored) {
                    // the file is discarded anyway
                }
                out.discard(file);
            }
        }
    }

    /**
     * Renders and encodes one song into {@code os} (not closed). {@code loud} (length 3, or
     * null) gets the sum of squares, the number of samples and the peak of the file's frames.
     */
    public static void encode(SongMeasure.Plan p, byte[] m1, byte[] vrom, OutputStream os, Cancel c, long[] loud)
            throws IOException {
        SongRecipe r = p.recipe;
        SoundBoard b = SongMeasure.start(SoundBoard.create(m1, vrom, null), r);
        long skip = p.onset;
        while (skip > 0) {
            int n = (int) Math.min(skip, 1 << 20);
            b.render(null, 0, n, c);
            skip -= n;
        }
        VorbisEncoder enc = new VorbisEncoder(os, Clocks.FILE_RATE, VorbisEncoder.serialFor(r.file), c);
        if (p.loops()) {
            // the player jumps from the last frame back to the loop start
            enc.protect(p.loopStart);
            enc.protect(p.length - 1);
        }
        short[] buf = new short[2 * STEP];
        long left = p.length + SongRecipe.TAIL_FRAMES, at = 0, sum = 0;
        int peak = 0;
        while (left > 0) {
            int n = (int) Math.min(left, STEP);
            b.render(buf, 0, n, c);
            int inFile = (int) Math.max(0, Math.min(n, p.length - at));
            for (int i = 0; i < 2 * inFile; i++) {
                int v = buf[i];
                sum += (long) v * v;
                int a = Math.abs(v);
                if (a > peak) peak = a;
            }
            enc.pcm(buf, 0, n);
            at += n;
            left -= n;
        }
        enc.finish(p.length);
        if (loud != null) {
            loud[0] = sum;
            loud[1] = 2 * p.length;
            loud[2] = peak;
        }
    }

    /** Pass-through stream that counts and hashes what is written. */
    private static final class HashingStream extends FilterOutputStream {
        private final MessageDigest md;
        long count;

        HashingStream(OutputStream o) {
            super(o);
            try {
                md = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            md.update((byte) b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            md.update(b, off, len);
            count += len;
        }

        String hex() {
            byte[] h = md.digest();
            char[] s = new char[64];
            final char[] x = "0123456789abcdef".toCharArray();
            for (int i = 0; i < 32; i++) {
                s[2 * i] = x[(h[i] >> 4) & 15];
                s[2 * i + 1] = x[h[i] & 15];
            }
            return new String(s);
        }

        @Override
        public void close() {
            // the caller closes the underlying stream
        }
    }
}
