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

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

/**
 * Every YM2610 port write of one run: Z80 cycle, port (0..3 = Z80 port 4..7), value.
 * Kept for tests and tools (register log replay, loop checks); song making does not keep the
 * writes (the loop finder takes them one by one). About 10 bytes per write.
 */
public final class WriteLog implements SoundBoard.WriteSink {
    private long[] cyc = new long[1 << 14];
    private short[] pv = new short[1 << 14];
    private int n;

    @Override
    public void add(long cycle, int port, int val) {
        if (n == cyc.length) {
            int m = n * 2;
            cyc = Arrays.copyOf(cyc, m);
            pv = Arrays.copyOf(pv, m);
        }
        cyc[n] = cycle;
        pv[n] = (short) (((port & 3) << 8) | (val & 0xFF));
        n++;
    }

    public int size() { return n; }

    public long cycle(int i) { return cyc[i]; }

    public int port(int i) { return (pv[i] >> 8) & 3; }

    public int value(int i) { return pv[i] & 0xFF; }

    public void clear() { n = 0; }

    /*
     * Reference tool log format: records of little-endian float64 seconds,
     * uint8 port, uint8 value. Seconds are converted to whole cycles by rounding; the tool
     * computes seconds as cycles / 4e6, so the rounding gives the exact cycle back.
     * Test and tool use only; the product path never touches floating point time.
     */
    public static WriteLog readReferenceLog(InputStream in) throws IOException {
        WriteLog w = new WriteLog();
        byte[] r = new byte[10];
        while (true) {
            int got = 0;
            while (got < 10) {
                int k = in.read(r, got, 10 - got);
                if (k < 0) break;
                got += k;
            }
            if (got == 0) return w;
            if (got < 10) throw new EOFException("truncated record");
            long bits = 0;
            for (int i = 7; i >= 0; i--) bits = (bits << 8) | (r[i] & 0xFF);
            double t = Double.longBitsToDouble(bits);
            w.add(Math.round(t * Clocks.Z80_HZ), r[8] & 0xFF, r[9] & 0xFF);
        }
    }

    public void writeReferenceLog(OutputStream out) throws IOException {
        byte[] r = new byte[10];
        for (int i = 0; i < n; i++) {
            long bits = Double.doubleToLongBits(cyc[i] / (double) Clocks.Z80_HZ);
            for (int k = 0; k < 8; k++) r[k] = (byte) (bits >>> (8 * k));
            r[8] = (byte) port(i);
            r[9] = (byte) value(i);
            out.write(r);
        }
    }
}
