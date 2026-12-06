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

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.concurrent.CancellationException;

/**
 * Stereo 16-bit PCM to Ogg Vorbis (Vorbis I), written from the specification.
 *
 * <p>Block k covers stream frames [(k-1)*1024, (k+1)*1024); frames before 0 are silence, so
 * decoded sample 0 is input frame 0 (no delay). Packet k ends at granule k*1024; the last
 * page carries the length given to {@link #finish}. The signal path is integer only
 * (fixed-point MDCT, integer log levels, integer quantizer); tables are built once with
 * StrictMath. Output bytes depend only on the input, the constructor arguments and
 * {@link #VERSION}.
 *
 * <p>Per block: MDCT of both channels; a floor (the quantizer step curve) from band levels:
 * loud bands share one noise level 25 dB under the loudest band, quiet bands get a step
 * above their own spread level (only their peaks are kept), with an absolute minimum, a
 * limit of about 200 steps per coefficient, and a lower step in blocks with an attack;
 * posts of both channels made equal where they are close (so coupling works); residue =
 * round(coefficient / step); lossless square-polar coupling of the integer pair; residue 2
 * with classes picked by the largest value of each partition. A block whose packet is over
 * the size cap is coded again with higher steps. Blocks around frames given to
 * {@link #protect} (a loop seam) get the finest steps the quantizer range allows and no cap.
 */
public final class VorbisEncoder implements SongEncoder {
    /**
     * Encoder version; any change of output bytes must change it. It is part of the vendor
     * string ({@link VorbisSetup#VENDOR}), so raising it changes every file.
     */
    public static final int VERSION = 3;

    static final int N = VorbisMdct.N;
    static final int H = VorbisMdct.M;
    /** Packets kept back so audio given after the final length can be dropped. */
    static final int HOLD = 16;

    /** Analysis settings (levels in 1/256 of an octave of amplitude; 1 dB = 42.52). */
    static final class Tuning {
        /** Step of quiet bands relative to their spread level (negative: above the level). */
        int smr = -370;
        /** Step of loud bands below the loudest band of the block (25 dB). */
        int dynamic = 1064;
        /** Smallest step: about 1.4 int16 steps of white noise per coefficient. */
        int absMin = 2800;
        /** Largest coefficient over step near a post (200). */
        int peakRoom = 1960;
        int spreadUp = 425;
        int spreadDown = 850;
        /** Posts of the two channels closer than this (floor Y units) are made equal. */
        int unify = 6;
        /** Rounding offset of the quantizer in 1/256 (128 = round to nearest). */
        int rho = 116;
        /** Attack ratio (window weighted) above which steps are lowered, and the largest drop. */
        int attack = 425;
        int attackMax = 640;
        /**
         * Packet size (bits) above which the block is coded again with all steps capStep
         * higher, at most capTries times: 3600 bits per 1024 frames is 195 kbps at 55555 Hz.
         */
        int capBits = 3600;
        int capStep = 64;
        int capTries = 12;
    }

    /** Symbol counts for model fitting (tests only). */
    static final class Stats {
        final long[] floorVal = new long[VorbisSetup.FLOOR_RANGE];
        final long[] classPair = new long[VorbisSetup.CLASSES * VorbisSetup.CLASSES];
        final long[][] book = new long[6][];
        long blocks, floorBits, residueBits, clamped, attacks, capped;

        Stats(VorbisSetup s) {
            for (int i = 0; i < 6; i++) book[i] = new long[s.res[i].entries];
        }
    }

    private static final int NONE = Integer.MIN_VALUE / 4;
    private static final int[] LOG_FRAC = new int[256];
    /** Quantizer step of each floor table index, in MDCT units (Vorbis float * 2^30). */
    private static final long[] STEP = new long[256];
    /** Level (1/256 octave) of the step of each floor value Y (table index 2Y). */
    private static final int[] YLEVEL = new int[VorbisSetup.FLOOR_RANGE];
    private static final int NP = VorbisSetup.POSTS.length;
    private static final int[] REG_LO = new int[NP], REG_HI = new int[NP];
    /** log2 (1/256) of the mean squared window over each eighth of the block (1.0 = 0). */
    private static final int[] SEG_WIN = new int[8];
    /** CRC-32 of the built tables on the PC JVM (see {@link TableCheck}). */
    static final long TABLE_CRC = 0x93D45E38L;

    static {
        for (int j = 0; j < 256; j++) {
            LOG_FRAC[j] = (int) StrictMath.floor(256.0 * StrictMath.log(1.0 + j / 256.0) / StrictMath.log(2.0) + 0.5);
        }
        // floor1_inverse_dB_table: geometric from 1.0649863e-07 (index 0) to 1.0 (index 255)
        double t0 = 1.0649863e-07;
        double l2t0 = StrictMath.log(t0) / StrictMath.log(2.0);
        for (int i = 0; i < 256; i++) {
            double l2 = l2t0 * (1.0 - i / 255.0) + VorbisMdct.UNIT_LOG2;
            STEP[i] = (long) StrictMath.floor(StrictMath.pow(2.0, l2) + 0.5);
        }
        for (int y = 0; y < VorbisSetup.FLOOR_RANGE; y++) {
            double l2 = l2t0 * (1.0 - 2.0 * y / 255.0) + VorbisMdct.UNIT_LOG2;
            YLEVEL[y] = (int) StrictMath.floor(256.0 * l2 + 0.5);
        }
        for (int g = 0; g < 8; g++) {
            long e = 0;
            for (int i = g * 256; i < g * 256 + 256; i++) e += (long) VorbisMdct.window(i) * VorbisMdct.window(i);
            SEG_WIN[g] = log2q8(Math.max(1L, e >> 8)) - 30 * 256;
        }
        int[] p = VorbisSetup.POSTS;
        for (int j = 0; j < NP; j++) {
            int a = j == 0 ? 0 : (p[j - 1] + p[j] + 1) >> 1;
            int b = j == NP - 1 ? VorbisSetup.BINS : (p[j] + p[j + 1] + 1) >> 1;
            REG_LO[j] = Math.min(a, VorbisSetup.CODED_BINS);
            REG_HI[j] = Math.min(b, VorbisSetup.CODED_BINS);
        }
        TableCheck.verify("VorbisEncoder", TABLE_CRC, LOG_FRAC, STEP, YLEVEL, SEG_WIN, REG_LO, REG_HI);
    }

    private final OggPageWriter ogg;
    private final Cancel cancel;
    private final VorbisSetup setup;
    private final Tuning tune;
    Stats stats;

    private final VorbisMdct mdct = new VorbisMdct();
    private final VorbisBits bits = new VorbisBits(16384);
    private final int[] bufL = new int[4 * N], bufR = new int[4 * N];
    private long bufStart = -H;
    private int bufLen = H;
    private long fed;
    private long nextBlock;
    private final ArrayDeque<byte[]> held = new ArrayDeque<>();
    private long heldFirst;
    private boolean finished;

    private final int[] sL = new int[N], sR = new int[N];
    private final long[][] coef = new long[2][H];
    private final int[][] level = new int[2][NP], peak = new int[2][NP], want = new int[2][NP];
    private final int[][] finalY = new int[2][NP], val = new int[2][NP];
    private final boolean[] postUsed = new boolean[NP];
    private final int[][] floorIdx = new int[2][H];
    private final int[][] q = new int[2][H];
    private final int[] vec = new int[2 * VorbisSetup.CODED_BINS];
    private final int[] cls = new int[2 * VorbisSetup.CODED_BINS / VorbisSetup.PART];
    private final boolean[] used = new boolean[2];
    private int boost;
    private final int[] segLg = new int[8];
    /** Protected block numbers (see {@link #protect}), ascending, and how many. */
    private long[] prot = new long[8];
    private int nProt;
    private boolean protecting;
    /** Step drop that takes every post to its smallest step (absMin or the peak room limit). */
    private static final int PROTECT_BOOST = 1 << 20;

    /**
     * Writes the three header packets. {@code sampleRate} goes into the identification
     * header; {@code serial} is the Ogg stream serial number.
     */
    public VorbisEncoder(OutputStream out, int sampleRate, int serial, Cancel c) throws IOException {
        this(out, sampleRate, serial, c, VorbisSetup.DEFAULT, new Tuning());
    }

    VorbisEncoder(OutputStream out, int sampleRate, int serial, Cancel c, VorbisSetup s, Tuning t) throws IOException {
        if (sampleRate <= 0) throw new IllegalArgumentException("sample rate");
        this.ogg = new OggPageWriter(out, serial);
        this.cancel = c == null ? Cancel.NEVER : c;
        this.setup = s;
        this.tune = t;
        ogg.packet(VorbisSetup.identification(sampleRate), 0, true);
        ogg.packet(VorbisSetup.comment(), 0, false);
        ogg.packet(s.setup(), 0, false);
        ogg.closePage();
    }

    @Override
    public void pcm(short[] lr, int off, int frames) throws IOException {
        if (finished) throw new IllegalStateException("finished");
        while (frames > 0) {
            compact();
            int n = Math.min(frames, bufL.length - bufLen);
            for (int i = 0; i < n; i++) {
                bufL[bufLen + i] = lr[off + 2 * i];
                bufR[bufLen + i] = lr[off + 2 * i + 1];
            }
            bufLen += n;
            fed += n;
            off += 2 * n;
            frames -= n;
            while (fed >= (nextBlock + 1) * H) encodeNext();
        }
    }

    @Override
    public void finish(long totalFrames) throws IOException {
        if (finished) throw new IllegalStateException("finished");
        if (totalFrames < 0) throw new IllegalArgumentException("length");
        finished = true;
        long last = (totalFrames + H - 1) / H;
        while (nextBlock <= last) {
            compact();
            encodeNext();
        }
        if (heldFirst > last + 1) throw new IllegalStateException("more than " + HOLD + " blocks after the end");
        long idx = heldFirst;
        for (byte[] p : held) {
            if (idx > last) break;
            ogg.packet(p, idx * H, false);
            idx++;
        }
        held.clear();
        ogg.finish(totalFrames);
    }

    @Override
    public long bytesWritten() {
        return ogg.bytesWritten();
    }

    /**
     * Codes the two blocks that make decoded frame {@code frame} with the finest steps (and no
     * size cap), and then moves single quantized values of the second block to the other
     * neighbouring step so that the decoded sample at {@code frame} comes as close to the input
     * as they allow (see {@link #matchSample}): for the frames on both sides of a loop seam,
     * where the player jumps from the last frame to the loop start. Must be called before
     * those blocks are coded (before frame + 1024 is given).
     */
    public void protect(long frame) {
        if (frame < 0) throw new IllegalArgumentException("frame");
        long k = frame / H;
        if (k < nextBlock) throw new IllegalStateException("block already coded");
        addProtected(k);
        addProtected(k + 1);
        for (int i = 0; i < nTarget; i++) if (target[i] == frame) return;
        if (nTarget == target.length) {
            target = java.util.Arrays.copyOf(target, 2 * nTarget);
            firstErr = java.util.Arrays.copyOf(firstErr, 4 * nTarget);
        }
        target[nTarget++] = frame;
    }

    /** Seam frames and, per frame and channel, the decoded error of the first block covering it (Q8). */
    private long[] target = new long[4];
    private long[] firstErr = new long[8];
    private int nTarget;

    /**
     * Decoded error (int16 units, Q8) that block {@code k} adds at block sample {@code n} of
     * channel c: the Vorbis decoder's output is w[n] * sum_i X[i] cos(pi/M (n + 1/2 + M/2)(i + 1/2))
     * in float units, so a coefficient error (q * step - X) / 2^30 adds that times 32768 w[n]
     * cos(...). Bins above the coded ones are 0 in the file.
     */
    private long blockError(int c, int n, long[] cosQ30) {
        long sum = 0;
        long[] x = coef[c];
        for (int i = 0; i < H; i++) {
            long dq = (i < VorbisSetup.CODED_BINS && used[c] ? q[c][i] * STEP[floorIdx[c][i]] : 0) - x[i];
            sum += (dq * cosQ30[i]) >> 30;
        }
        return (sum * VorbisMdct.window(n)) >> 22;
    }

    /** cos(pi j / (4M)) in Q30 for j = 0 .. 8M - 1 (the inverse transform's cosines). */
    private static final long[] SEAM_COS = new long[8 * H];
    static final long SEAM_COS_CRC = 0x106A5538L;

    static {
        for (int j = 0; j < SEAM_COS.length; j++) {
            SEAM_COS[j] = (long) StrictMath.floor(StrictMath.cos(StrictMath.PI * j / (4.0 * H)) * 1073741824.0 + 0.5);
        }
        TableCheck.verify("VorbisEncoder seam", SEAM_COS_CRC, SEAM_COS);
    }

    /** cos(pi/M (n + 1/2 + M/2)(i + 1/2)) = cos(pi (2n + 1 + M)(2i + 1) / 4M) in Q30, i = 0 .. M - 1. */
    private static long[] cosines(int n) {
        long[] t = new long[H];
        long a = 2L * n + 1 + H;
        for (int i = 0; i < H; i++) t[i] = SEAM_COS[(int) ((a * (2L * i + 1)) % (8 * H))];
        return t;
    }

    /**
     * For a protected block: at each seam frame it covers, record the decoded error of the
     * first covering block, or in the second covering block bring the sum of both near 0 by
     * moving single values one step (toward the error's other side, each value at most once,
     * largest effect first, within the quantizer range). Floors stay as they are.
     */
    private void matchSeams(boolean floors) {
        long b0 = (nextBlock - 1) * H;
        // second covering block first, so that a block that is also the first one for another
        // seam frame records its final values
        for (int pass = 0; pass < 2; pass++) {
            for (int ti = 0; ti < nTarget; ti++) {
                long t = target[ti];
                if (t < b0 || t >= b0 + N) continue;
                boolean first = t / H == nextBlock;
                if (first != (pass == 1)) continue;
                int n = (int) (t - b0);
                long[] cs = cosines(n);
                for (int c = 0; c < 2; c++) {
                    long e = blockError(c, n, cs);
                    if (first) firstErr[2 * ti + c] = e;
                    else if (floors) matchSample(c, n, cs, -firstErr[2 * ti + c] - e);
                }
            }
        }
    }

    /** Moves quantized values of channel c so the decoded error at sample n changes by about {@code want} (Q8). */
    private void matchSample(int c, int n, long[] cs, long want) {
        int w = VorbisMdct.window(n);
        int nb = VorbisSetup.CODED_BINS;
        boolean[] moved = new boolean[nb];
        long r = want;
        for (int it = 0; it < nb && Math.abs(r) > 128; it++) {
            int best = -1;
            long bestD = 0;
            int bestDir = 0;
            for (int i = 0; i < nb; i++) {
                if (moved[i]) continue;
                long st = STEP[floorIdx[c][i]];
                long d = ((((st * cs[i]) >> 30)) * w) >> 22;
                if (d == 0) continue;
                // one step of value i changes the error by +-d; it must reduce |r|
                int dir = (r > 0) == (d > 0) ? 1 : -1;
                long ad = Math.abs(d);
                if (ad > 2 * Math.abs(r) - 1) continue;
                int qv = q[c][i] + dir;
                if (qv > 255 || qv < -255) continue;
                // stay at a neighbouring step of the true value
                if (Math.abs(qv * st - coef[c][i]) > st) continue;
                if (ad > bestD) {
                    bestD = ad;
                    best = i;
                    bestDir = dir;
                }
            }
            if (best < 0) break;
            q[c][best] += bestDir;
            moved[best] = true;
            long st = STEP[floorIdx[c][best]];
            r -= bestDir * (((((st * cs[best]) >> 30)) * w) >> 22);
        }
        boolean any = false;
        for (int i = 0; i < nb; i++) if (q[c][i] != 0) any = true;
        used[c] = any;
    }

    private void addProtected(long k) {
        int i = 0;
        while (i < nProt && prot[i] < k) i++;
        if (i < nProt && prot[i] == k) return;
        if (nProt == prot.length) prot = java.util.Arrays.copyOf(prot, 2 * nProt);
        System.arraycopy(prot, i, prot, i + 1, nProt - i);
        prot[i] = k;
        nProt++;
    }

    private boolean isProtected(long k) {
        for (int i = 0; i < nProt; i++) if (prot[i] == k) return true;
        return false;
    }

    /** Ogg serial number for a file: CRC-32 of its name in ASCII. */
    public static int serialFor(String fileName) {
        java.util.zip.CRC32 c = new java.util.zip.CRC32();
        c.update(fileName.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return (int) c.getValue();
    }

    private void compact() {
        long keep = (nextBlock - 1) * H;
        int drop = (int) (keep - bufStart);
        if (drop <= 0 || (drop < 2 * N && bufLen < bufL.length)) return;
        int rest = bufLen - drop;
        if (rest > 0) {
            System.arraycopy(bufL, drop, bufL, 0, rest);
            System.arraycopy(bufR, drop, bufR, 0, rest);
        } else {
            rest = 0;
        }
        bufLen = rest;
        bufStart = keep;
    }

    private void encodeNext() throws IOException {
        if (cancel.cancelled()) throw new CancellationException();
        int base = (int) ((nextBlock - 1) * H - bufStart);
        for (int i = 0; i < N; i++) {
            int x = base + i;
            boolean in = x >= 0 && x < bufLen;
            sL[i] = in ? bufL[x] : 0;
            sR[i] = in ? bufR[x] : 0;
        }
        byte[] p = encodeBlock();
        held.addLast(p);
        nextBlock++;
        while (held.size() > HOLD) {
            ogg.packet(held.removeFirst(), heldFirst * H, false);
            heldFirst++;
        }
    }

    static int log2q8(long v) {
        int e = 63 - Long.numberOfLeadingZeros(v);
        int f = e >= 8 ? (int) ((v >>> (e - 8)) & 255) : (int) ((v << (8 - e)) & 255);
        return e * 256 + LOG_FRAC[f];
    }

    private static int nearestY(int lv) {
        if (lv <= YLEVEL[0]) return 0;
        int last = VorbisSetup.FLOOR_RANGE - 1;
        if (lv >= YLEVEL[last]) return last;
        int a = 0, b = last;
        while (b - a > 1) {
            int m = (a + b) >>> 1;
            if (YLEVEL[m] <= lv) a = m;
            else b = m;
        }
        return lv - YLEVEL[a] <= YLEVEL[b] - lv ? a : b;
    }

    /** Band levels of one channel: RMS amplitude and peak per post region (1/256 octave). */
    private static void levels(long[] x, int[] lvl, int[] pk) {
        long maxAbs = 0;
        for (int k = 0; k < VorbisSetup.CODED_BINS; k++) maxAbs = Math.max(maxAbs, Math.abs(x[k]));
        int sh = Math.max(0, 64 - Long.numberOfLeadingZeros(maxAbs) - 26);
        for (int j = 0; j < NP; j++) {
            int a = REG_LO[j], b = REG_HI[j];
            long sum = 0, pmax = 0;
            for (int k = a; k < b; k++) {
                long v = Math.abs(x[k]);
                long w = v >> sh;
                sum += w * w;
                pmax = Math.max(pmax, v);
            }
            if (b <= a || sum == 0) {
                lvl[j] = NONE;
                pk[j] = NONE;
            } else {
                lvl[j] = ((log2q8(sum) - log2q8(b - a)) >> 1) + sh * 256;
                pk[j] = log2q8(pmax);
            }
        }
    }

    /** Wanted floor value Y per post (frequency order) of one channel; -1 = no data. */
    private void wanted(int[] lvl, int[] pk, int top, int raise, int[] y) {
        Tuning t = tune;
        for (int j = 0; j < NP; j++) {
            if (REG_HI[j] <= REG_LO[j]) {
                y[j] = -1;
                continue;
            }
            int m = NONE;
            for (int i = 0; i < NP; i++) {
                if (lvl[i] == NONE) continue;
                int d = j - i;
                int v = lvl[i] - (d >= 0 ? d * t.spreadUp : -d * t.spreadDown);
                if (v > m) m = v;
            }
            // loud bands: one noise level for the block (top - dynamic); quiet bands: a step
            // relative to their own (spread) level, so only their peaks are kept
            int s = m == NONE ? top - t.dynamic : Math.min(m - t.smr, top - t.dynamic);
            s = Math.max(s - boost + raise, t.absMin);
            // the post value spreads linearly to both neighbour posts: keep every bin there
            // inside the quantizer range
            int pm = pk[j];
            if (j > 0) pm = Math.max(pm, pk[j - 1]);
            if (j + 1 < NP) pm = Math.max(pm, pk[j + 1]);
            if (pm != NONE) s = Math.max(s, pm - t.peakRoom);
            y[j] = nearestY(s);
        }
    }

    private static int renderPoint(int x0, int y0, int x1, int y1, int x) {
        int dy = y1 - y0, adx = x1 - x0;
        int err = Math.abs(dy) * (x - x0);
        int off = err / adx;
        return dy < 0 ? y0 - off : y0 + off;
    }

    private static void renderLine(int x0, int y0, int x1, int y1, int[] v) {
        int dy = y1 - y0, adx = x1 - x0, ady = Math.abs(dy);
        int base = dy / adx;
        int sy = dy < 0 ? base - 1 : base + 1;
        ady -= Math.abs(base) * adx;
        int y = y0, err = 0;
        int end = Math.min(x1, v.length);
        if (x0 < end) v[x0] = y;
        for (int x = x0 + 1; x < end; x++) {
            err += ady;
            if (err >= adx) {
                err -= adx;
                y += sy;
            } else {
                y += base;
            }
            v[x] = y;
        }
    }

    /**
     * Codes the wanted posts (frequency order) of one channel into floor values: fills
     * {@code fy} (final Y, header order), {@code vv} (coded values) and the rendered curve.
     */
    private void floorCode(int[] w, int[] fy, int[] vv, int[] curve) {
        VorbisSetup s = setup;
        int range = VorbisSetup.FLOOR_RANGE;
        int y0 = w[0] < 0 ? 0 : w[0];
        int top = NP - 2;
        int y1 = w[top] < 0 ? y0 : w[top];
        fy[0] = y0;
        fy[1] = y1;
        postUsed[0] = true;
        postUsed[1] = true;
        for (int i = 2; i < NP; i++) {
            int lo = s.lo[i], hi = s.hi[i];
            int pred = renderPoint(s.xlist[lo], fy[lo], s.xlist[hi], fy[hi], s.xlist[i]);
            int want = w[s.postOf[i]];
            if (want < 0) want = pred;
            int head = Math.min(range - pred, pred);
            int diff = want - pred;
            int v;
            if (diff < 0) v = diff < -head ? head - diff - 1 : -1 - 2 * diff;
            else v = diff >= head ? diff + head : 2 * diff;
            vv[i] = v;
            fy[i] = want;
            postUsed[i] = v != 0;
            if (v != 0) {
                // a coded post also marks both neighbours as line points (spec 7.2.4 step 2)
                postUsed[lo] = true;
                postUsed[hi] = true;
            }
        }
        int lx = 0, ly = fy[0] * VorbisSetup.FLOOR_MULT;
        for (int k = 1; k < NP; k++) {
            int i = s.sorted[k];
            if (!postUsed[i]) continue;
            int hy = fy[i] * VorbisSetup.FLOOR_MULT, hx = s.xlist[i];
            renderLine(lx, ly, hx, hy, curve);
            lx = hx;
            ly = hy;
        }
        if (lx < H) renderLine(lx, ly, H, ly, curve);
    }

    private boolean quantize(long[] x, int[] curve, int[] out) {
        boolean any = false;
        // protected blocks round to nearest (the dead zone of rho < 128 saves bits, adds error)
        long rho = protecting ? 128 : tune.rho;
        for (int k = 0; k < VorbisSetup.CODED_BINS; k++) {
            long st = STEP[curve[k]];
            long a = Math.abs(x[k]);
            long v = (a * 256 + rho * st) / (st * 256);
            if (v > 255) {
                v = 255;
                if (stats != null) stats.clamped++;
            }
            int qi = (int) (x[k] < 0 ? -v : v);
            out[k] = qi;
            if (qi != 0) any = true;
        }
        return any;
    }

    /**
     * Step drop for a block with an attack: quantization noise spreads over the whole
     * window, so a quiet part before a loud part gets it too (pre-echo). The ratio is the
     * loudest eighth over each earlier eighth, weighted by the window there.
     */
    private int attackBoost() {
        int[] lg = segLg;
        int p = 0;
        for (int g = 0; g < 8; g++) {
            long e = 256;
            for (int i = g * 256; i < g * 256 + 256; i++) e += (long) sL[i] * sL[i] + (long) sR[i] * sR[i];
            lg[g] = log2q8(e);
            if (lg[g] > lg[p]) p = g;
        }
        int crit = 0;
        for (int i = 0; i < p; i++) crit = Math.max(crit, lg[p] - lg[i] + SEG_WIN[i]);
        int b = (crit >> 1) - tune.attack;
        return b <= 0 ? 0 : Math.min(b, tune.attackMax);
    }

    private byte[] encodeBlock() {
        boolean protect = nProt > 0 && isProtected(nextBlock);
        protecting = protect;
        boost = protect ? PROTECT_BOOST : attackBoost();
        if (stats != null && boost > 0) stats.attacks++;
        if (stats != null) stats.blocks++;
        mdct.forward(sL, coef[0]);
        mdct.forward(sR, coef[1]);
        levels(coef[0], level[0], peak[0]);
        levels(coef[1], level[1], peak[1]);
        int top = NONE;
        for (int c = 0; c < 2; c++) for (int j = 0; j < NP; j++) top = Math.max(top, level[c][j]);
        Stats st = stats;
        stats = null;
        int raise = 0;
        byte[] p;
        for (int tries = 0;; tries++) {
            p = code(top, raise);
            if (protect || 8L * p.length <= tune.capBits || tries >= tune.capTries) break;
            raise += tune.capStep;
        }
        stats = st;
        if (st != null) {
            if (raise > 0) st.capped++;
            p = code(top, raise);
        }
        return p;
    }

    /** Floors, quantization and the packet for one block at a given extra step. */
    private byte[] code(int top, int raise) {
        VorbisSetup s = setup;
        if (top == NONE) {
            used[0] = false;
            used[1] = false;
        } else {
            wanted(level[0], peak[0], top, raise, want[0]);
            wanted(level[1], peak[1], top, raise, want[1]);
            for (int j = 0; j < NP; j++) {
                int a = want[0][j], b = want[1][j];
                if (a >= 0 && b >= 0 && Math.abs(a - b) <= tune.unify) {
                    int m = Math.min(a, b);
                    want[0][j] = m;
                    want[1][j] = m;
                }
            }
            for (int c = 0; c < 2; c++) {
                floorCode(want[c], finalY[c], val[c], floorIdx[c]);
                used[c] = quantize(coef[c], floorIdx[c], q[c]);
            }
        }
        if (protecting && nTarget > 0) matchSeams(top != NONE);
        VorbisBits b = bits;
        b.reset();
        b.write(0, 1);
        for (int c = 0; c < 2; c++) {
            if (!used[c]) {
                b.write(0, 1);
                continue;
            }
            long b0 = b.bitCount();
            b.write(1, 1);
            b.write(finalY[c][0], VorbisSetup.FLOOR_YBITS);
            b.write(finalY[c][1], VorbisSetup.FLOOR_YBITS);
            for (int i = 2; i < NP; i++) {
                s.floorBook.put(b, val[c][i]);
                if (stats != null) stats.floorVal[val[c][i]]++;
            }
            if (stats != null) stats.floorBits += b.bitCount() - b0;
        }
        if (used[0] || used[1]) {
            long r0 = b.bitCount();
            residue(b);
            if (stats != null) stats.residueBits += b.bitCount() - r0;
        }
        return b.toBytes();
    }

    private void residue(VorbisBits b) {
        VorbisSetup s = setup;
        int nb = VorbisSetup.CODED_BINS;
        for (int k = 0; k < nb; k++) {
            int l = used[0] ? q[0][k] : 0, r = used[1] ? q[1][k] : 0;
            if (!used[1]) {
                vec[2 * k] = l;
                vec[2 * k + 1] = 0;
            } else if (!used[0]) {
                vec[2 * k] = r;
                vec[2 * k + 1] = 0;
            } else {
                coupleSquarePolar(l, r, vec, 2 * k);
            }
        }
        int parts = cls.length, pv = VorbisSetup.PART;
        for (int p = 0; p < parts; p++) {
            int mx = 0;
            for (int i = p * pv; i < (p + 1) * pv; i++) mx = Math.max(mx, Math.abs(vec[i]));
            int c = 0;
            while (VorbisSetup.CLASS_MAX[c] < mx) c++;
            if (c > 0 && c < VorbisSetup.CLASSES - 1 && cost(p, c + 1) < cost(p, c)) c++;
            cls[p] = c;
        }
        VorbisSetup.Book cb = s.classBook;
        int nc = VorbisSetup.CLASSES;
        for (int p = 0; p < parts; p += 2) {
            int e = cls[p] * nc + (p + 1 < parts ? cls[p + 1] : 0);
            cb.put(b, e);
            if (stats != null) stats.classPair[e]++;
            for (int t = p; t < Math.min(p + 2, parts); t++) partition(b, t, 0);
        }
        for (int p = 0; p < parts; p++) partition(b, p, 1);
    }

    /**
     * Square-polar coupling of one integer pair, the inverse of the decoder's step (Vorbis I
     * section 4.3.5). The decoder gives the magnitude M back unchanged as one channel:
     * M > 0, A > 0: left = M, right = M - A; M > 0, A <= 0: right = M, left = M + A;
     * M <= 0, A > 0: left = M, right = M + A; M <= 0, A <= 0: right = M, left = M - A.
     * M is taken as the value of larger size (left on a tie), which keeps |A| <= 2 |M|; then
     * A = left - right when M > 0 and right - left otherwise lands in the case that gives
     * the other value back. Writes M at {@code out[at]} and A at {@code out[at + 1]}.
     */
    static void coupleSquarePolar(int left, int right, int[] out, int at) {
        int m = Math.abs(left) >= Math.abs(right) ? left : right;
        out[at] = m;
        out[at + 1] = m > 0 ? left - right : right - left;
    }

    private static int coarse(int v) {
        return v >= 0 ? (v + 16) / VorbisSetup.COARSE_STEP : -((-v + 16) / VorbisSetup.COARSE_STEP);
    }

    private int cost(int p, int c) {
        VorbisSetup s = setup;
        int sum = 0, pv = VorbisSetup.PART;
        if (c == 1) {
            VorbisSetup.Book k = s.res[0];
            for (int i = p * pv; i < (p + 1) * pv; i += 4) sum += k.len[k.entry4(vec[i], vec[i + 1], vec[i + 2], vec[i + 3])];
            return sum;
        }
        for (int i = p * pv; i < (p + 1) * pv; i += 2) {
            int x = vec[i], y = vec[i + 1];
            if (c == VorbisSetup.CLASSES - 1) {
                int ax = coarse(x), ay = coarse(y);
                sum += s.res[5].bits(ax, ay) + s.res[4].bits(x - 33 * ax, y - 33 * ay);
            } else {
                sum += s.res[c - 1].bits(x, y);
            }
        }
        return sum;
    }

    private void partition(VorbisBits b, int p, int pass) {
        VorbisSetup.Book k = setup.classBooks[cls[p]][pass];
        if (k == null) return;
        boolean esc = cls[p] == VorbisSetup.CLASSES - 1;
        int bi = k == setup.res[5] ? 5 : cls[p] == VorbisSetup.CLASSES - 1 ? 4 : cls[p] - 1;
        int pv = VorbisSetup.PART;
        if (k.dim == 4) {
            for (int i = p * pv; i < (p + 1) * pv; i += 4) {
                int e = k.entry4(vec[i], vec[i + 1], vec[i + 2], vec[i + 3]);
                k.put(b, e);
                if (stats != null) stats.book[bi][e]++;
            }
            return;
        }
        for (int i = p * pv; i < (p + 1) * pv; i += 2) {
            int x = vec[i], y = vec[i + 1];
            if (esc) {
                int ax = coarse(x), ay = coarse(y);
                if (pass == 0) {
                    x = ax;
                    y = ay;
                } else {
                    x -= VorbisSetup.COARSE_STEP * ax;
                    y -= VorbisSetup.COARSE_STEP * ay;
                }
            }
            int e = k.entry(x, y);
            k.put(b, e);
            if (stats != null) stats.book[bi][e]++;
        }
    }
}
