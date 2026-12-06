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

/**
 * Fixed-point windowed forward MDCT of one 2048-sample Vorbis block.
 *
 * <p>X[k] = sum_n s[n] w[n] 2^6 cos(pi/M (n + 1/2 + M/2)(k + 1/2)), M = 1024, computed as a
 * fold to a DCT-IV and a 512-point complex FFT. All arithmetic is on long integers; the
 * window and twiddle tables are made once with StrictMath and rounded to Q15 / Q30.
 * In Vorbis float units a coefficient is X / 2^30 (the decoder's inverse transform has no
 * scale factor; the forward transform carries 2/M, and int16 full scale is 1.0).
 */
final class VorbisMdct {
    static final int N = 2048;
    static final int M = 1024;
    private static final int F = 512;
    /** Fraction bits kept from the int16 x Q15 window product. */
    static final int IN_SHIFT = 9;
    /** log2 of the unit of X in Vorbis float units (X / 2^UNIT_LOG2). */
    static final int UNIT_LOG2 = 30;

    private static final int[] WIN = new int[N];
    private static final long[] PRE_C = new long[F], PRE_S = new long[F];
    private static final long[] POST_C = new long[F], POST_S = new long[F];
    private static final long[] TW_C = new long[F / 2], TW_S = new long[F / 2];
    private static final int[] REV = new int[F];
    /** CRC-32 of the built tables on the PC JVM (see {@link TableCheck}). */
    static final long TABLE_CRC = 0xCC49BBE9L;

    static {
        for (int i = 0; i < N; i++) {
            double s = StrictMath.sin(StrictMath.PI * (i + 0.5) / N);
            double w = StrictMath.sin(0.5 * StrictMath.PI * s * s);
            WIN[i] = (int) StrictMath.floor(w * 32768.0 + 0.5);
        }
        double q30 = 1073741824.0;
        for (int n = 0; n < F; n++) {
            double a = StrictMath.PI * n / M;
            PRE_C[n] = (long) StrictMath.floor(StrictMath.cos(a) * q30 + 0.5);
            PRE_S[n] = (long) StrictMath.floor(StrictMath.sin(a) * q30 + 0.5);
            double b = StrictMath.PI * (n + 0.25) / M;
            POST_C[n] = (long) StrictMath.floor(StrictMath.cos(b) * q30 + 0.5);
            POST_S[n] = (long) StrictMath.floor(StrictMath.sin(b) * q30 + 0.5);
        }
        for (int k = 0; k < F / 2; k++) {
            double a = 2.0 * StrictMath.PI * k / F;
            TW_C[k] = (long) StrictMath.floor(StrictMath.cos(a) * q30 + 0.5);
            TW_S[k] = (long) StrictMath.floor(StrictMath.sin(a) * q30 + 0.5);
        }
        int bits = 9;
        for (int i = 0; i < F; i++) {
            int r = 0, v = i;
            for (int b = 0; b < bits; b++) {
                r = (r << 1) | (v & 1);
                v >>= 1;
            }
            REV[i] = r;
        }
        TableCheck.verify("VorbisMdct", TABLE_CRC, WIN, PRE_C, PRE_S, POST_C, POST_S, TW_C, TW_S, REV);
    }

    private final long[] u = new long[M];
    private final long[] re = new long[F], im = new long[F];

    private static long mul(long a, long t) {
        return (a * t + (1L << 29)) >> 30;
    }

    /** Window value i in Q15 (for tests). */
    static int window(int i) {
        return WIN[i];
    }

    /** {@code s}: 2048 samples of one channel (int16 range). {@code out}: 1024 coefficients. */
    void forward(int[] s, long[] out) {
        final int half = IN_SHIFT - 1;
        // fold (a, b, c, d) -> (-c_r - d, a - b_r), window applied on the fly
        for (int n = 0; n < M / 2; n++) {
            int i1 = 3 * M / 2 - 1 - n, i2 = 3 * M / 2 + n;
            long c = ((long) s[i1] * WIN[i1] + (1L << half)) >> IN_SHIFT;
            long d = ((long) s[i2] * WIN[i2] + (1L << half)) >> IN_SHIFT;
            u[n] = -c - d;
            int j1 = n, j2 = M - 1 - n;
            long a = ((long) s[j1] * WIN[j1] + (1L << half)) >> IN_SHIFT;
            long b = ((long) s[j2] * WIN[j2] + (1L << half)) >> IN_SHIFT;
            u[M / 2 + n] = a - b;
        }
        // pre-twiddle into bit-reversed order
        for (int n = 0; n < F; n++) {
            long zr = u[2 * n], zi = u[M - 1 - 2 * n];
            long c = PRE_C[n], sn = PRE_S[n];
            int r = REV[n];
            re[r] = mul(zr, c) + mul(zi, sn);
            im[r] = mul(zi, c) - mul(zr, sn);
        }
        // radix-2 decimation in time, forward sign exp(-2 pi i nk / F)
        for (int size = 2; size <= F; size <<= 1) {
            int halfSize = size >> 1, step = F / size;
            for (int start = 0; start < F; start += size) {
                for (int j = 0; j < halfSize; j++) {
                    int p = start + j, q = p + halfSize;
                    long wc = TW_C[j * step], ws = TW_S[j * step];
                    long xr = re[q], xi = im[q];
                    long tr = mul(xr, wc) + mul(xi, ws);
                    long ti = mul(xi, wc) - mul(xr, ws);
                    long pr = re[p], pi = im[p];
                    re[q] = pr - tr;
                    im[q] = pi - ti;
                    re[p] = pr + tr;
                    im[p] = pi + ti;
                }
            }
        }
        // post-twiddle and unpack
        for (int p = 0; p < F; p++) {
            long zr = re[p], zi = im[p];
            long c = POST_C[p], sn = POST_S[p];
            long cr = mul(zr, c) + mul(zi, sn);
            long ci = mul(zi, c) - mul(zr, sn);
            out[2 * p] = cr;
            out[M - 1 - 2 * p] = -ci;
        }
    }
}
