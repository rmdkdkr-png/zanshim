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

import java.math.BigInteger;

/**
 * Finds the frame numbers of one song file from the sound ROMs: the first sound after the
 * song command (file frame 0); for a looping song the loop length and the loop start; for a
 * song that ends, its last sound within 120 s. Everything is measured on runs of the sound
 * board from reset; arithmetic is integer, so the numbers depend only on the ROMs.
 *
 * <p>The frame numbers in {@link SongTable} were measured with this class from those ROMs, so
 * the files are made without measuring: making a file shares only {@link #start} (the song
 * command bytes) with the measuring runs, and {@link #measure} runs only for a recipe without
 * frame numbers ({@link SongPackMaker#plan}).
 *
 * <p>Loop (kind LOOP), in this order:
 * <ol>
 * <li>Note tokens of a 720 s run on the silent board ({@link SoundBoard#createSilent}) give
 * the loop length and the token start ({@link LoopFinder}). When no kind of token repeats, the
 * loudness envelope gives the length (see {@link #envelopePeriod}).</li>
 * <li>Seam: the first 0.25 s window, in 1/100 s steps over min(L, 30 s) from the token start,
 * that differs from the window one loop later by at most -30 dB of its energy (if none, the
 * step with the smallest difference); then the frame within 5 ms whose jump back from the
 * loop end is at most half the 99th percentile sample step and whose 2.5 ms around match best.</li>
 * <li>Multiple: from that seam the whole period kL (k = 1..4, kL at most 340 s, inside the
 * 720 s) is compared with the next one on every 16th frame; when the best k repeats 6 dB
 * better than k = 1, the loop is kL and its seam is found again.</li>
 * </ol>
 * Loop start = seam - first sound; file length = loop start + loop length.
 */
public final class SongMeasure {
    private SongMeasure() {}

    /** Frames of the token pass and the longest any measuring run goes: 720 s. */
    public static final long HORIZON = 40_000_000L;
    /** Frames of the run that finds the end of a song that ends: 120 s. */
    public static final long END_HORIZON = 6_666_667L;
    /** Board frame of the song command. */
    static final long CMD_FRAME = Clocks.CMD1_CYCLE / Clocks.Z80_CYCLES_PER_FRAME;

    /** Seam search: at most 3000 steps of 1/100 s (30 s), accepted at 10/10000 (-30 dB). */
    static final int SEAM_STEPS = 3000;
    static final long SEAM_ACCEPT = 10;
    /** Window of the seam test: 0.25 s. */
    static final int SEAM_WINDOW = 13_889;
    /** Seam refinement: search radius (5 ms) and half width of the compared stretch (1.2 ms). */
    static final int REFINE_RADIUS = 278, REFINE_HALF = 64;
    /** Multiples tried, the longest multiple loop (as the loop finder's longest period), the frame stride. */
    static final int MULT_MAX = 4;
    static final long MULT_SPAN = LoopFinder.MAX_SPAN / Clocks.Z80_CYCLES_PER_FRAME;
    static final int MULT_STRIDE = 16;
    /** A multiple is taken when its difference ratio is at most 251/1000 of the k = 1 one (6 dB). */
    static final long MULT_NUM = 251, MULT_DEN = 1000;

    /** Frame numbers of one song. */
    public static final class Plan {
        /** {@link #basis} of a plan whose numbers come from the recipe ({@link SongTable}), not measured. */
        public static final String TABLE = "table";

        public final SongRecipe recipe;
        /** Board frame that is file frame 0 (first non-zero frame after the song command). */
        public final long onset;
        /** File frame the player goes back to (0 when the file plays from its start or ends). */
        public final long loopStart;
        /** File frames. */
        public final long length;
        /**
         * Loop length in frames (0 for a song that ends) and the multiple of the token period it
         * is (0 when the numbers come from the table).
         */
        public final long loopLength;
        public final int multiple;
        /**
         * How the loop length was found: token kinds (e.g. "FA", lower case = relaxed rule), "e" =
         * envelope, "-" = none; {@link #TABLE} = not measured, the numbers of the recipe.
         */
        public final String basis;
        /**
         * Seam test of the chosen step: difference energy of the 0.25 s window one loop later
         * over the window's energy, in 1/10000 (at most 10 = -30 dB: accepted; more: no step
         * passed and the smallest one was taken); -1 for a song that does not loop and when the
         * numbers come from the table.
         */
        public final long seamRatio;

        Plan(SongRecipe recipe, long onset, long loopStart, long length, long loopLength, int multiple, String basis,
                long seamRatio) {
            this.recipe = recipe;
            this.onset = onset;
            this.loopStart = loopStart;
            this.length = length;
            this.loopLength = loopLength;
            this.multiple = multiple;
            this.basis = basis;
            this.seamRatio = seamRatio;
        }

        /** Whether the player repeats the file (map loop column). */
        public boolean loops() { return recipe.kind != SongRecipe.Kind.ONCE; }

        /** Whether the numbers were measured here (not taken from the recipe). */
        public boolean measured() { return !TABLE.equals(basis); }
    }

    /**
     * The plan of a recipe that has its frame numbers ({@link SongRecipe#hasFrames}): those
     * numbers, nothing measured. Loop length = length - loop start for a LOOP song (0 for the
     * others), multiple 0, basis {@link Plan#TABLE}, seam ratio -1.
     */
    public static Plan fromRecipe(SongRecipe r) {
        if (!r.hasFrames()) throw new IllegalArgumentException("no frame numbers: " + r.file);
        long loopLength = r.kind == SongRecipe.Kind.LOOP ? r.length - r.loopStart : 0;
        return new Plan(r, r.onset, r.loopStart, r.length, loopLength, 0, Plan.TABLE, -1);
    }

    /**
     * Measures one song. Throws {@link IllegalStateException} when the song makes no sound after
     * its command (only possible with other ROMs than the ones of {@link SongRecipe.Rom});
     * a looping song whose loop is not found becomes a file that repeats from its start.
     */
    public static Plan measure(SongRecipe r, byte[] m1, byte[] vrom, Cancel c) {
        Cancel cancel = c == null ? Cancel.NEVER : c;
        if (r.kind != SongRecipe.Kind.LOOP) {
            long[] ol = endPass(r, m1, vrom, END_HORIZON, cancel);
            return new Plan(r, ol[0], 0, ol[1] + 1 - ol[0], 0, 1, "-", -1);
        }
        LoopFinder.Result lf = tokenPass(r, m1, vrom, cancel);
        long len = lf.lengthFrames, st0 = -1;
        String basis = lf.basis;
        boolean tokens = lf.found();
        if (tokens) {
            if (lf.startCycle >= 0) st0 = lf.startCycle / Clocks.Z80_CYCLES_PER_FRAME;
        } else {
            len = envelopePeriod(r, m1, vrom, cancel);
            basis = "e";
        }
        if (len <= 0) {
            long[] ol = endPass(r, m1, vrom, HORIZON, cancel);
            return new Plan(r, ol[0], 0, ol[1] + 1 - ol[0], 0, 1, "-", -1);
        }
        SeamPass p = new SeamPass(len, st0, tokens);
        p.run(r, m1, vrom, cancel);
        long seam = p.seam, ratio = p.seamRatio;
        int k = p.multiple;
        if (k > 1) {
            SeamPass q = new SeamPass(k * len, st0, false);
            q.run(r, m1, vrom, cancel);
            seam = q.seam;
            ratio = q.seamRatio;
        }
        long loopStart = seam - p.onset;
        return new Plan(r, p.onset, loopStart, loopStart + k * len, k * len, k, k > 1 ? basis + "x" + k : basis, ratio);
    }

    /** Loop from the note tokens of a 720 s run on the silent board. */
    static LoopFinder.Result tokenPass(SongRecipe r, byte[] m1, byte[] vrom, Cancel c) {
        LoopFinder.Collector col = new LoopFinder.Collector(Clocks.CMD1_CYCLE);
        SoundBoard silent = start(SoundBoard.createSilent(m1, vrom, col), r);
        for (long f = 0; f < HORIZON; f += SoundBoard.CHUNK) {
            silent.render(null, 0, (int) Math.min(SoundBoard.CHUNK, HORIZON - f), c);
        }
        return LoopFinder.find(col);
    }

    static SoundBoard start(SoundBoard b, SongRecipe r) {
        int[] cmd = r.commands();
        b.command(Clocks.CMD0_CYCLE, cmd[0]);
        b.command(Clocks.CMD1_CYCLE, cmd[1]);
        return b;
    }

    /** First non-zero frame after the song command and last non-zero frame before {@code horizon}. */
    static long[] endPass(SongRecipe r, byte[] m1, byte[] vrom, long horizon, Cancel c) {
        SoundBoard b = start(SoundBoard.create(m1, vrom, null), r);
        short[] buf = new short[2 * SoundBoard.CHUNK];
        long onset = -1, last = -1;
        for (long f = 0; f < horizon; f += SoundBoard.CHUNK) {
            int n = (int) Math.min(SoundBoard.CHUNK, horizon - f);
            b.render(buf, 0, n, c);
            for (int i = 0; i < n; i++) {
                if (buf[2 * i] == 0 && buf[2 * i + 1] == 0) continue;
                long t = f + i;
                if (onset < 0 && t >= CMD_FRAME) onset = t;
                last = t;
            }
        }
        if (onset < 0) throw new IllegalStateException("no sound: " + r.file);
        return new long[] {onset, last};
    }

    // ------------------------------------------------------------------ seam and multiple

    /**
     * One full-synthesis run from reset: first sound, then the seam for loop length {@code L}
     * and, when asked, the multiple. The run stops as soon as both are known. Kept frames: the
     * 0.25 s windows the seam steps start from (about 30 s), the last 16384 frames, and for the
     * multiple every 16th frame from the earliest seam on.
     */
    static final class SeamPass {
        static final int RING = 1 << 14, RMASK = RING - 1;
        final long L, st0;
        final boolean wantMult;

        long onset = -1, seam = -1, seamRatio = -1;
        int multiple = 1;

        private final short[] ring = new short[2 * RING];
        private long st, w0a;
        private int steps;
        private short[] w0;
        private int[][] hist;
        private int nextStep;
        private long bestQ = Long.MAX_VALUE, bestSeam = -1;
        private boolean seamDone;
        // multiple
        private int kMax;
        private long gridFrom, gridTo;
        private short[] grid;
        private long[] dk, ek;
        private long sMin;
        private short[][] early;
        private long[] earlyFrom;
        private boolean multDone;
        private long framesRun;

        SeamPass(long L, long st0, boolean wantMult) {
            this.L = L;
            this.st0 = st0;
            this.wantMult = wantMult;
        }

        long step(int j) {
            return st + (j * 5000L) / 9;
        }

        void run(SongRecipe r, byte[] m1, byte[] vrom, Cancel c) {
            SoundBoard b = start(SoundBoard.create(m1, vrom, null), r);
            short[] buf = new short[2 * SoundBoard.CHUNK];
            for (long f = 0; f < HORIZON && !(seamDone && (!wantMult || multDone)); f += SoundBoard.CHUNK) {
                int n = (int) Math.min(SoundBoard.CHUNK, HORIZON - f);
                b.render(buf, 0, n, c);
                for (int i = 0; i < n; i++) frame(f + i, buf[2 * i], buf[2 * i + 1]);
                framesRun = f + n;
            }
            if (onset < 0) throw new IllegalStateException("no sound: " + r.file);
            if (!seamDone) finishSeam();
            if (wantMult && !multDone) decideMultiple();
        }

        private void frame(long t, short xl, short xr) {
            int ri = (int) (t & RMASK) * 2;
            short pl = ring[(int) ((t - 1) & RMASK) * 2], pr = ring[(int) ((t - 1) & RMASK) * 2 + 1];
            ring[ri] = xl;
            ring[ri + 1] = xr;
            if (onset < 0) {
                if (t < CMD_FRAME || (xl == 0 && xr == 0)) return;
                onset = t;
                setUp(t);
            } else if (!seamDone) {
                hist[0][Math.abs(xl - pl)]++;
                hist[1][Math.abs(xr - pr)]++;
            }
            if (w0 != null && t >= w0a && t < w0a + w0.length / 2) {
                int o = (int) (t - w0a) * 2;
                w0[o] = xl;
                w0[o + 1] = xr;
            }
            if (!seamDone) {
                while (!seamDone && nextStep < steps && step(nextStep) + L + SEAM_WINDOW <= t + 1) {
                    evaluate(nextStep++, t);
                }
                if (!seamDone && nextStep >= steps) finishSeam();
            }
            if (grid != null) multFrame(t, xl, xr);
        }

        private void setUp(long t) {
            st = Math.max(st0, onset);
            steps = (int) Math.min(SEAM_STEPS, L * 9 / 5000 + 1);
            // stop early where a window would run past the horizon (as the PCM end does)
            int n = 0;
            while (n < steps && step(n) + L + SEAM_WINDOW <= HORIZON) n++;
            steps = n;
            long last = steps > 0 ? step(steps - 1) : st;
            w0a = st - REFINE_RADIUS - REFINE_HALF;
            long w0b = last + SEAM_WINDOW;
            w0 = new short[(int) (2 * (w0b - w0a))];
            // frames from w0a up to t are in the ring
            for (long u = w0a; u < t; u++) {
                int o = (int) (u - w0a) * 2, ri = (int) (u & RMASK) * 2;
                w0[o] = ring[ri];
                w0[o + 1] = ring[ri + 1];
            }
            hist = new int[2][65536];
            if (wantMult) {
                sMin = Math.max(onset, st - REFINE_RADIUS);
                for (int k = 1; k <= MULT_MAX; k++) if (k * L <= MULT_SPAN && sMin + 2 * k * L <= HORIZON) kMax = k;
                if (kMax > 1) {
                    long sMax = last + REFINE_RADIUS;
                    gridFrom = (sMin + MULT_STRIDE - 1) / MULT_STRIDE * MULT_STRIDE;
                    gridTo = sMax + kMax * L;
                    grid = new short[(int) (2 * ((gridTo - gridFrom) / MULT_STRIDE + 1))];
                    dk = new long[kMax + 1];
                    ek = new long[kMax + 1];
                    // targets (frames one grid frame + kL) that come before the seam is known:
                    // from sMin + kL up to the latest decision
                    long decide = sMax + L + SEAM_WINDOW + 1;
                    early = new short[kMax + 1][];
                    earlyFrom = new long[kMax + 1];
                    for (int k = 1; k <= kMax; k++) {
                        long first = gridFrom + k * L;
                        while (first < sMin + k * L) first += MULT_STRIDE;
                        earlyFrom[k] = first;
                        long span = decide - first;
                        if (span > 0) early[k] = new short[(int) (2 * (span / MULT_STRIDE + 1))];
                    }
                    for (long u = gridFrom; u < t; u += MULT_STRIDE) {
                        int o = (int) ((u - gridFrom) / MULT_STRIDE) * 2, ri = (int) (u & RMASK) * 2;
                        grid[o] = ring[ri];
                        grid[o + 1] = ring[ri + 1];
                    }
                } else {
                    multDone = true;
                }
            }
        }

        /** Step j's window ends at frame t: the -30 dB test, and for an accepted or best step its frame refinement. */
        private void evaluate(int j, long t) {
            long s = step(j);
            long e = 0, d = 0;
            int oa = (int) (s - w0a) * 2;
            for (int i = 0; i < SEAM_WINDOW; i++) {
                long u = s + L + i;
                int ri = (int) (u & RMASK) * 2;
                for (int ch = 0; ch < 2; ch++) {
                    int x = w0[oa + 2 * i + ch], y = ring[ri + ch];
                    e += (long) x * x;
                    int z = x - y;
                    d += (long) z * z;
                }
            }
            long q;
            if (e == 0) q = d == 0 ? 0 : Long.MAX_VALUE / 2;
            else if (d > Long.MAX_VALUE / 10_000) q = Long.MAX_VALUE / 2;
            else q = d * 10_000 / e;
            if (q <= SEAM_ACCEPT) {
                seam = refined(s, t);
                seamRatio = q;
                seamDone = true;
                hist = null;
                w0 = null;
            } else if (q < bestQ) {
                bestQ = q;
                bestSeam = refined(s, t);
            }
        }

        private void finishSeam() {
            seam = bestSeam >= 0 ? bestSeam : st;
            seamRatio = bestSeam >= 0 ? bestQ : -1;
            seamDone = true;
            hist = null;
            w0 = null;
        }

        /**
         * Frame refinement of step s at frame t (t = s + L + window - 1): the 99th percentile
         * step over [onset, s + L) comes from the running counts minus the last frames, which
         * are still in the ring together with the stretch around s + L.
         */
        private long refined(long s, long t) {
            // remove the steps f -> f+1 for f in [s + L - 1, t - 1]
            for (long f = s + L - 1; f < t; f++) {
                int a = (int) (f & RMASK) * 2, b2 = (int) ((f + 1) & RMASK) * 2;
                hist[0][Math.abs(ring[b2] - ring[a])]--;
                hist[1][Math.abs(ring[b2 + 1] - ring[a + 1])]--;
            }
            long n = s + L - 1 - onset;
            int p99 = Integer.MAX_VALUE;
            for (int ch = 0; ch < 2; ch++) {
                long want = n - n / 100, acc = 0;
                int v = 0;
                int[] h = hist[ch];
                for (; v < h.length; v++) {
                    acc += h[v];
                    if (acc >= want) break;
                }
                if (v < p99) p99 = v;
            }
            for (long f = s + L - 1; f < t; f++) {
                int a = (int) (f & RMASK) * 2, b2 = (int) ((f + 1) & RMASK) * 2;
                hist[0][Math.abs(ring[b2] - ring[a])]++;
                hist[1][Math.abs(ring[b2 + 1] - ring[a + 1])]++;
            }
            int maxJump = p99 / 2;
            int r = REFINE_RADIUS, hh = REFINE_HALF;
            long best = s, bestD = Long.MAX_VALUE, bestJ = s;
            int minJump = Integer.MAX_VALUE;
            for (long c = s - r; c <= s + r; c++) {
                if (c < onset) continue;
                if (c + L + hh > HORIZON) break;
                int p = (int) (c - w0a) * 2, q = (int) ((c + L - 1) & RMASK) * 2;
                int jump = Math.max(Math.abs(w0[p] - ring[q]), Math.abs(w0[p + 1] - ring[q + 1]));
                if (jump < minJump) {
                    minJump = jump;
                    bestJ = c;
                }
                if (jump > maxJump) continue;
                long d = 0;
                int a = (int) (c - hh - w0a) * 2;
                for (int i = 0; i < 2 * hh; i++) {
                    long u = c + L - hh + i;
                    int ri = (int) (u & RMASK) * 2;
                    for (int ch = 0; ch < 2; ch++) {
                        int z = w0[a + 2 * i + ch] - ring[ri + ch];
                        d += (long) z * z;
                    }
                }
                if (d < bestD) {
                    bestD = d;
                    best = c;
                }
            }
            return bestD == Long.MAX_VALUE ? bestJ : best;
        }

        // ------------------------------------------------------------------ multiple

        private void multFrame(long t, short xl, short xr) {
            if (t >= gridFrom && t < gridTo && (t - gridFrom) % MULT_STRIDE == 0) {
                int o = (int) ((t - gridFrom) / MULT_STRIDE) * 2;
                grid[o] = xl;
                grid[o + 1] = xr;
            }
            if (!seamDone) {
                for (int k = 1; k <= kMax; k++) {
                    if (early[k] == null) continue;
                    long o = t - earlyFrom[k];
                    if (o < 0 || o % MULT_STRIDE != 0) continue;
                    int i = (int) (o / MULT_STRIDE) * 2;
                    if (i + 1 < early[k].length) {
                        early[k][i] = xl;
                        early[k][i + 1] = xr;
                    }
                }
                return;
            }
            if (early != null) {
                // the seam has just been decided: take the targets that came before
                for (int k = 1; k <= kMax; k++) {
                    if (early[k] == null) continue;
                    for (long u = earlyFrom[k]; u < t; u += MULT_STRIDE) {
                        int i = (int) ((u - earlyFrom[k]) / MULT_STRIDE) * 2;
                        if (i + 1 >= early[k].length) break;
                        if (u >= seam + k * L) target(k, u, early[k][i], early[k][i + 1]);
                    }
                }
                early = null;
            }
            for (int k = 1; k <= kMax; k++) target(k, t, xl, xr);
            if (t + 1 >= seam + 2 * kMax * L || t + 1 >= HORIZON) decideMultiple();
        }

        /** Frame u compared with u - kL when u - kL is a grid frame inside [seam, seam + kL). */
        private void target(int k, long u, short xl, short xr) {
            long g = u - k * L;
            if (g < seam || g >= seam + k * L || (g - gridFrom) % MULT_STRIDE != 0 || g < gridFrom) return;
            if (seam + 2 * k * L > HORIZON) return;
            int o = (int) ((g - gridFrom) / MULT_STRIDE) * 2;
            int a = grid[o], b = grid[o + 1];
            ek[k] += (long) a * a + (long) b * b;
            long zl = a - xl, zr = b - xr;
            dk[k] += zl * zl + zr * zr;
        }

        private void decideMultiple() {
            multDone = true;
            grid = null;
            if (dk == null || ek[1] == 0) return;
            int best = 1;
            for (int k = 2; k <= kMax; k++) {
                if (seam + 2 * k * L > HORIZON || ek[k] == 0) continue;
                // d_k / e_k < d_best / e_best
                if (BigInteger.valueOf(dk[k]).multiply(BigInteger.valueOf(ek[best]))
                        .compareTo(BigInteger.valueOf(dk[best]).multiply(BigInteger.valueOf(ek[k]))) < 0) best = k;
            }
            if (best == 1) return;
            BigInteger lhs = BigInteger.valueOf(MULT_DEN).multiply(BigInteger.valueOf(dk[best])).multiply(BigInteger.valueOf(ek[1]));
            BigInteger rhs = BigInteger.valueOf(MULT_NUM).multiply(BigInteger.valueOf(dk[1])).multiply(BigInteger.valueOf(ek[best]));
            if (lhs.compareTo(rhs) <= 0) multiple = best;
        }

        /** Frames rendered (tests). */
        long framesRun() {
            return framesRun;
        }
    }

    // ------------------------------------------------------------------ envelope period

    /** Envelope blocks (frames): coarse search, fine search. */
    static final int ENV_COARSE = 4096, ENV_FINE = 512;
    /** A shorter coarse lag is taken when its correlation is at least 995/1000 of the best. */
    static final long ENV_NEAR_NUM = 995, ENV_NEAR_DEN = 1000;
    /** Frame refinement: 30 s of the mono mix from the first sound, lags +- one fine block on every 8th frame, then +- 8. */
    static final int REFINE_SPAN = 30 * Clocks.FILE_RATE, REFINE_STRIDE = 8;

    /**
     * Loop length of a song whose note tokens do not repeat. Envelope = per block the integer
     * log level of the mono mix and of its first difference (two bands), from the first sound to
     * the end of a 720 s run. Coarse blocks: the normalised correlation of env[t] and env[t + lag]
     * over lags 8..340 s (60 s of overlap at least); the shortest lag within 995/1000 of the best
     * correlation is taken (a multiple of the period scores about as well as the period). Fine
     * blocks: the best lag within two coarse blocks of it. Frames: the best normalised waveform
     * correlation of 30 s of the mono mix around that lag (+- one fine block on every 8th frame,
     * then +- 8 frames on every frame). Returns 0 when nothing correlates.
     */
    static long envelopePeriod(SongRecipe r, byte[] m1, byte[] vrom, Cancel c) {
        SoundBoard b = start(SoundBoard.create(m1, vrom, null), r);
        short[] buf = new short[2 * SoundBoard.CHUNK];
        long onset = -1;
        int nc = 0, nf = 0;
        int[][] envC = null, envF = null;
        long e1c = 0, e2c = 0, e1f = 0, e2f = 0;
        int prev = 0;
        for (long f = 0; f < HORIZON; f += SoundBoard.CHUNK) {
            int n = (int) Math.min(SoundBoard.CHUNK, HORIZON - f);
            b.render(buf, 0, n, c);
            for (int i = 0; i < n; i++) {
                long t = f + i;
                int m = buf[2 * i] + buf[2 * i + 1];
                if (onset < 0) {
                    if (t < CMD_FRAME || (buf[2 * i] == 0 && buf[2 * i + 1] == 0)) continue;
                    onset = t;
                    envC = new int[2][(int) ((HORIZON - onset) / ENV_COARSE)];
                    envF = new int[2][(int) ((HORIZON - onset) / ENV_FINE)];
                }
                long u = t - onset;
                long d = m - prev;
                prev = m;
                e1c += (long) m * m;
                e2c += d * d;
                e1f += (long) m * m;
                e2f += d * d;
                if ((u + 1) % ENV_FINE == 0) {
                    if (nf < envF[0].length) {
                        envF[0][nf] = VorbisEncoder.log2q8(1 + e1f / ENV_FINE);
                        envF[1][nf] = VorbisEncoder.log2q8(1 + e2f / ENV_FINE);
                        nf++;
                    }
                    e1f = e2f = 0;
                }
                if ((u + 1) % ENV_COARSE == 0) {
                    if (nc < envC[0].length) {
                        envC[0][nc] = VorbisEncoder.log2q8(1 + e1c / ENV_COARSE);
                        envC[1][nc] = VorbisEncoder.log2q8(1 + e2c / ENV_COARSE);
                        nc++;
                    }
                    e1c = e2c = 0;
                }
            }
        }
        if (onset < 0) return 0;
        int lc = bestLag(envC, ENV_COARSE, -1, -1, true);
        if (lc <= 0) return 0;
        int ratio = ENV_COARSE / ENV_FINE;
        int lf = bestLag(envF, ENV_FINE, lc * ratio - 2 * ratio, lc * ratio + 2 * ratio, false);
        if (lf <= 0) return 0;
        long est = (long) lf * ENV_FINE;
        return refineLag(r, m1, vrom, c, onset, est);
    }

    /**
     * Best envelope lag in blocks within [8 s, 340 s] (and within [from, to] when given):
     * highest normalised correlation, the earliest on a tie; with {@code shortest}, the shortest
     * lag whose correlation is at least 995/1000 of the best. 0 when none is positive.
     */
    static int bestLag(int[][] env, int block, int from, int to, boolean shortest) {
        int n = env[0].length;
        int lo = (int) (8L * Clocks.FILE_RATE / block), hi = (int) (340L * Clocks.FILE_RATE / block);
        int maxLag = n - (int) (60L * Clocks.FILE_RATE / block);
        if (from >= 0) {
            lo = Math.max(lo, from);
            hi = Math.min(hi, to);
        }
        int cnt = Math.max(0, Math.min(hi + 1, maxLag) - lo);
        BigInteger[][] cs = new BigInteger[cnt][];
        int best = -1;
        for (int i = 0; i < cnt; i++) {
            cs[i] = corr(env, lo + i);
            if (cs[i][0].signum() > 0 && (best < 0 || greater(cs[i], cs[best]))) best = i;
        }
        if (best < 0) return 0;
        if (shortest) {
            // num / sqrt(den) >= 0.995 * bestNum / sqrt(bestDen), both positive
            BigInteger bn = cs[best][0], bd = cs[best][1];
            BigInteger k2 = BigInteger.valueOf(ENV_NEAR_NUM * ENV_NEAR_NUM), d2 = BigInteger.valueOf(ENV_NEAR_DEN * ENV_NEAR_DEN);
            for (int i = 0; i < best; i++) {
                if (cs[i][0].signum() <= 0) continue;
                BigInteger lhs = cs[i][0].multiply(cs[i][0]).multiply(bd).multiply(d2);
                BigInteger rhs = bn.multiply(bn).multiply(cs[i][1]).multiply(k2);
                if (lhs.compareTo(rhs) >= 0) return lo + i;
            }
        }
        return lo + best;
    }

    /** {num, den}: correlation = num / sqrt(den), over both bands with their own means. */
    static BigInteger[] corr(int[][] v, int lag) {
        int n = v[0].length - lag;
        BigInteger num = BigInteger.ZERO, va = BigInteger.ZERO, vb = BigInteger.ZERO;
        BigInteger bn = BigInteger.valueOf(n);
        for (int c = 0; c < 2; c++) {
            long sa = 0, sb = 0, saa = 0, sbb = 0, sab = 0;
            int[] x = v[c];
            for (int t = 0; t < n; t++) {
                long p = x[t], q = x[t + lag];
                sa += p;
                sb += q;
                saa += p * p;
                sbb += q * q;
                sab += p * q;
            }
            BigInteger a = BigInteger.valueOf(sa), b = BigInteger.valueOf(sb);
            num = num.add(bn.multiply(BigInteger.valueOf(sab)).subtract(a.multiply(b)));
            va = va.add(bn.multiply(BigInteger.valueOf(saa)).subtract(a.multiply(a)));
            vb = vb.add(bn.multiply(BigInteger.valueOf(sbb)).subtract(b.multiply(b)));
        }
        return new BigInteger[] {num, va.multiply(vb)};
    }

    /** a > b for correlations {num, den} (num / sqrt(den)); den > 0. */
    static boolean greater(BigInteger[] a, BigInteger[] b) {
        int sa = a[0].signum(), sb = b[0].signum();
        if (sa != sb) return sa > sb;
        BigInteger l = a[0].multiply(a[0]).multiply(b[1]), r = b[0].multiply(b[0]).multiply(a[1]);
        return sa >= 0 ? l.compareTo(r) > 0 : l.compareTo(r) < 0;
    }

    /** Frame lag near {@code est}: the waveform correlation of the mono mix, see {@link #envelopePeriod}. */
    static long refineLag(SongRecipe r, byte[] m1, byte[] vrom, Cancel c, long onset, long est) {
        long lo = est - ENV_FINE - REFINE_STRIDE, hi = est + ENV_FINE + REFINE_STRIDE;
        int w = REFINE_SPAN;
        if (onset + hi + w > HORIZON) return est;
        int[] a = new int[w];
        int[] bb = new int[(int) (hi - lo) + w];
        SoundBoard b = start(SoundBoard.create(m1, vrom, null), r);
        short[] buf = new short[2 * SoundBoard.CHUNK];
        long end = onset + hi + w;
        for (long f = 0; f < end; f += SoundBoard.CHUNK) {
            int n = (int) Math.min(SoundBoard.CHUNK, end - f);
            b.render(buf, 0, n, c);
            for (int i = 0; i < n; i++) {
                long t = f + i;
                int m = buf[2 * i] + buf[2 * i + 1];
                if (t >= onset && t < onset + w) a[(int) (t - onset)] = m;
                long o = t - (onset + lo);
                if (o >= 0 && o < bb.length) bb[(int) o] = m;
            }
        }
        long coarse = bestShift(a, bb, lo, est - ENV_FINE, est + ENV_FINE, REFINE_STRIDE);
        return bestShift(a, bb, lo, coarse - REFINE_STRIDE, coarse + REFINE_STRIDE, 1);
    }

    /** Lag in [from, to] with the best normalised correlation of a[i] and bb[i + lag - lo] on every g-th i. */
    private static long bestShift(int[] a, int[] bb, long lo, long from, long to, int g) {
        long ea = 0;
        for (int i = 0; i < a.length; i += g) ea += (long) a[i] * a[i];
        long best = from;
        BigInteger[] bc = null;
        for (long lag = from; lag <= to; lag++) {
            int off = (int) (lag - lo);
            long ab = 0, eb = 0;
            for (int i = 0; i < a.length; i += g) {
                long q = bb[off + i];
                ab += a[i] * q;
                eb += q * q;
            }
            BigInteger[] cc = {BigInteger.valueOf(ab), BigInteger.valueOf(ea).multiply(BigInteger.valueOf(eb))};
            if (cc[1].signum() == 0) continue;
            if (bc == null || greater(cc, bc)) {
                bc = cc;
                best = lag;
            }
        }
        return best;
    }
}
