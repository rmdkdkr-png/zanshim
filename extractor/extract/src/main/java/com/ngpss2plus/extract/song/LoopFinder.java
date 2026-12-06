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

import java.util.Arrays;

/**
 * Finds the repeat of a song from its chip writes ({@link SongMeasure} feeds them one by one
 * through a {@link Collector}). The seam rule on the sound itself is in {@link SongMeasure}.
 *
 * <p>Only note starts are compared, separately for each kind of sound: FM key-on (channel and
 * the block/F-number at that moment), ADPCM-A key-on (start address) and ADPCM-B start
 * (start address). For each kind the token lag that makes the second half of the stream
 * match itself best is taken; its period is the median cycle distance of the matching pairs.
 * A kind counts when at least 99.9% of the second half matches, the pair distances spread by
 * less than 1500 frames, and it has at least 60 tokens. The song period is the longest period
 * among the kinds that count (shorter ones are sub-periods), and the token start is the latest
 * point from which a kind with that period repeats (first token after which at least 98% of
 * one period matches the next).
 *
 * <p>All arithmetic is integer.
 */
public final class LoopFinder {
    private LoopFinder() {}

    public static final int FM = 0, ADPCM_A = 1, ADPCM_B = 2;
    static final String[] KIND_NAME = {"F", "A", "B"};

    /** Shortest and longest period searched, in Z80 cycles (8 s and 340 s). */
    static final long MIN_SPAN = 8L * Clocks.Z80_HZ, MAX_SPAN = 340L * Clocks.Z80_HZ;
    static final int MIN_TOKENS = 60;
    static final long MAX_SPREAD_FRAMES = 1500;

    /** Result for one kind of sound. */
    public static final class Kind {
        public final int kind;
        public final int tokens;
        /** Token lag of the best period, 0 if none. */
        public final int lag;
        /** Matching pairs in the second half, per mille. */
        public final int matchPermille;
        /** Median pair distance, frames (0 if none). */
        public final long periodFrames;
        /** Largest minus smallest pair distance, frames. */
        public final long spreadFrames;
        /** Cycle of the first token from which one period repeats (98%), or -1. */
        public final long startCycle;
        public final boolean good;

        Kind(int kind, int tokens, int lag, int matchPermille, long periodFrames, long spreadFrames,
                long startCycle, boolean good) {
            this.kind = kind;
            this.tokens = tokens;
            this.lag = lag;
            this.matchPermille = matchPermille;
            this.periodFrames = periodFrames;
            this.spreadFrames = spreadFrames;
            this.startCycle = startCycle;
            this.good = good;
        }

        @Override
        public String toString() {
            if (lag == 0) return KIND_NAME[kind] + " N" + tokens + " -";
            return KIND_NAME[kind] + " N" + tokens + " L" + periodFrames + " m" + matchPermille
                + " sp" + spreadFrames + " S" + startCycle + (good ? " ok" : "");
        }
    }

    /** Song result. */
    public static final class Result {
        public final Kind[] kinds;
        /** Song period in frames, 0 when no kind repeats. */
        public final long lengthFrames;
        /** Cycle from which every kind with the song period repeats, -1 if unknown. */
        public final long startCycle;
        /** Kinds that gave the period, e.g. "FA". */
        public final String basis;

        Result(Kind[] kinds, long lengthFrames, long startCycle, String basis) {
            this.kinds = kinds;
            this.lengthFrames = lengthFrames;
            this.startCycle = startCycle;
            this.basis = basis;
        }

        public boolean found() { return lengthFrames > 0; }
    }

    /** Note-start tokens of one kind: cycles and values. */
    static final class Tokens {
        long[] t = new long[1024];
        long[] k = new long[1024];
        int n;

        void add(long cycle, long key) {
            if (n == t.length) {
                t = Arrays.copyOf(t, n * 2);
                k = Arrays.copyOf(k, n * 2);
            }
            t[n] = cycle;
            k[n] = key;
            n++;
        }
    }

    /**
     * Takes the chip writes of a run one by one (as the sound board's write sink) and keeps
     * only the note-start tokens from {@code fromCycle} on, and the first write of a chip
     * feature that {@link Ym2610} does not reproduce like the reference (see
     * {@link #unsupported(WriteLog)}).
     */
    public static final class Collector implements SoundBoard.WriteSink {
        final Tokens[] tk = {new Tokens(), new Tokens(), new Tokens()};
        private final long fromCycle;
        private final int[][] regs = new int[2][256];
        private final int[] addr = new int[2];
        private int writes;
        private String unsupported;

        public Collector(long fromCycle) {
            this.fromCycle = fromCycle;
        }

        @Override
        public void add(long c, int p, int v) {
            int i = writes++;
            if (p == 0 || p == 2) {
                addr[p >> 1] = v;
                return;
            }
            int b = p >> 1, a = addr[b];
            if (unsupported == null) {
                String what = feature(p, a, v);
                if (what != null) {
                    unsupported = what + " (write " + i + ", cycle " + c + ", port " + p + ", reg 0x"
                        + Integer.toHexString(a) + " = 0x" + Integer.toHexString(v) + ")";
                }
            }
            if (c >= fromCycle) {
                if (b == 0 && a == 0x28 && (v & 0xF0) != 0) {
                    int ch = v & 7, bb = (ch & 4) != 0 ? 1 : 0, cc = ch & 3;
                    tk[FM].add(c, ((long) ch << 20) | (regs[bb][0xA4 + cc] << 8) | regs[bb][0xA0 + cc]);
                } else if (b == 1 && a == 0 && (v & 0x80) == 0) {
                    for (int ch = 0; ch < 6; ch++) {
                        if ((v & (1 << ch)) != 0) tk[ADPCM_A].add(c, regs[1][0x10 + ch] | (regs[1][0x18 + ch] << 8));
                    }
                } else if (b == 0 && a == 0x10 && (v & 0x80) != 0) {
                    tk[ADPCM_B].add(c, regs[0][0x12] | (regs[0][0x13] << 8));
                }
            }
            regs[b][a] = v;
        }

        /** Tokens of one kind so far. */
        public int count(int kind) { return tk[kind].n; }

        /** First unsupported chip feature written, or null. */
        public String unsupported() { return unsupported; }
    }

    /** Splits the write log into the three token streams (tokens before {@code fromCycle} dropped). */
    static Tokens[] tokens(WriteLog log, long fromCycle) {
        Collector c = new Collector(fromCycle);
        for (int i = 0; i < log.size(); i++) c.add(log.cycle(i), log.port(i), log.value(i));
        return c.tk;
    }

    static Kind period(int kind, Tokens tk) {
        int n = tk.n;
        long[] t = tk.t, k = tk.k;
        if (n < MIN_TOKENS) return new Kind(kind, n, 0, 0, 0, 0, -1, false);
        int h = n / 2;
        int bestLag = 0, bestCount = -1;
        for (int lag = 8; lag < h; lag++) {
            long span = t[n - 1] - t[n - 1 - lag];
            if (span < MIN_SPAN) continue;
            if (span > MAX_SPAN) break;
            int cnt = 0;
            for (int i = h; i < n; i++) if (k[i] == k[i - lag]) cnt++;
            if (cnt > bestCount) {
                bestCount = cnt;
                bestLag = lag;
            }
        }
        // no lag in range, or none that matches even once: no period for this kind
        if (bestLag == 0 || bestCount <= 0) return new Kind(kind, n, 0, 0, 0, 0, -1, false);
        int lag = bestLag;
        long[] d = new long[n - h];
        int m = 0;
        for (int i = h; i < n; i++) if (k[i] == k[i - lag]) d[m++] = t[i] - t[i - lag];
        Arrays.sort(d, 0, m);
        long med = (m & 1) != 0 ? d[m / 2] : (d[m / 2 - 1] + d[m / 2]) / 2;
        long per = (med + Clocks.Z80_CYCLES_PER_FRAME / 2) / Clocks.Z80_CYCLES_PER_FRAME;
        long spread = (d[m - 1] - d[0] + Clocks.Z80_CYCLES_PER_FRAME / 2) / Clocks.Z80_CYCLES_PER_FRAME;
        int permille = (int) ((1000L * bestCount) / (n - h));
        // first token from which >= 98% of one period (lag tokens) matches the next period
        long start = -1;
        int run = 0;
        for (int i = 0; i < lag && i + lag < n; i++) if (k[i] == k[i + lag]) run++;
        // window [i, i + lag) compared with the next period; the last full window starts at n - 2 lag
        for (int i = 0; i + 2 * lag <= n; i++) {
            if (50L * run >= 49L * lag) {
                start = t[i];
                break;
            }
            if (i + 2 * lag == n) break;
            if (k[i] == k[i + lag]) run--;
            if (k[i + lag] == k[i + 2 * lag]) run++;
        }
        boolean good = 1000L * bestCount >= 999L * (n - h) && spread < MAX_SPREAD_FRAMES;
        return new Kind(kind, n, lag, permille, per, spread, start, good);
    }

    /** Loop of the song whose command was sent at {@code fromCycle}. */
    public static Result find(WriteLog log, long fromCycle) {
        return find(tokens(log, fromCycle));
    }

    /** Loop from the tokens a {@link Collector} has taken. */
    public static Result find(Collector c) {
        return find(c.tk);
    }

    private static Result find(Tokens[] tk) {
        Kind[] ks = new Kind[3];
        long len = 0;
        for (int i = 0; i < 3; i++) {
            ks[i] = period(i, tk[i]);
            if (ks[i].good && ks[i].periodFrames > len) len = ks[i].periodFrames;
        }
        long start = -1;
        StringBuilder basis = new StringBuilder();
        if (len > 0) {
            for (Kind q : ks) {
                if (!q.good || 1000L * q.periodFrames <= 999L * len) continue;
                basis.append(KIND_NAME[q.kind]);
                if (q.startCycle > start) start = q.startCycle;
            }
        } else {
            // no kind counts: take the best-matching kind if at least 95% of it repeats with a
            // spread under RELAXED_SPREAD frames (marked with a lower-case basis letter)
            Kind best = null;
            for (Kind q : ks) {
                if (q.lag == 0 || q.matchPermille < RELAXED_PERMILLE || q.spreadFrames >= RELAXED_SPREAD) continue;
                if (best == null || q.matchPermille > best.matchPermille) best = q;
            }
            if (best != null) {
                len = best.periodFrames;
                start = best.startCycle;
                basis.append(KIND_NAME[best.kind].toLowerCase(java.util.Locale.ROOT));
            }
        }
        return new Result(ks, len, start, basis.toString());
    }

    static final int RELAXED_PERMILLE = 950;
    static final long RELAXED_SPREAD = 6000;

    /**
     * Chip features that {@link Ym2610} does not reproduce like the reference (its synthetic
     * tests fail): SSG-EG (operator register 0x90-0x9E bit 3), the channel-1 special
     * frequency / CSM mode (0x27 bits 6-7) and the SSG (level registers 0x08-0x0A not 0).
     * Returns a description of the first such write in the log, or null when there is none.
     * None of the songs of {@link SongTable} writes them (a check for tests).
     */
    public static String unsupported(WriteLog log) {
        Collector c = new Collector(Long.MAX_VALUE);
        for (int i = 0; i < log.size() && c.unsupported() == null; i++) c.add(log.cycle(i), log.port(i), log.value(i));
        return c.unsupported();
    }

    /** The unsupported feature a data write (port 1 or 3, register a) uses, or null. */
    static String feature(int p, int a, int v) {
        if (a >= 0x90 && a <= 0x9E && (a & 3) != 3 && (v & 8) != 0) return "SSG-EG";
        if (p == 1 && a == 0x27 && (v & 0xC0) != 0) return "channel 1 special/CSM mode";
        if (p == 1 && a >= 0x08 && a <= 0x0A && (v & 0x1F) != 0) return "SSG level";
        return null;
    }
}
