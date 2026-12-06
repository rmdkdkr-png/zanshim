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
 * Bit packer of the Vorbis I bitstream: values are stored least significant bit first and
 * bytes are filled from bit 0 upwards (Vorbis I specification, section 2.1.4).
 */
final class VorbisBits {
    private byte[] buf;
    private int len;
    private long acc;
    private int accBits;

    VorbisBits(int capacity) {
        buf = new byte[Math.max(64, capacity)];
    }

    void reset() {
        len = 0;
        acc = 0;
        accBits = 0;
    }

    /** Writes the low {@code bits} bits of {@code value}; {@code bits} is 0..32. */
    void write(long value, int bits) {
        if (bits <= 0) return;
        acc |= (value & ((1L << bits) - 1)) << accBits;
        accBits += bits;
        while (accBits >= 8) {
            if (len == buf.length) buf = Arrays.copyOf(buf, buf.length * 2);
            buf[len++] = (byte) acc;
            acc >>>= 8;
            accBits -= 8;
        }
    }

    /** Writes a byte string, 8 bits per byte. */
    void writeBytes(byte[] b) {
        for (byte x : b) write(x & 0xFF, 8);
    }

    long bitCount() {
        return 8L * len + accBits;
    }

    /** Pads the last byte with zero bits and returns the packet bytes. */
    byte[] toBytes() {
        int n = len + (accBits > 0 ? 1 : 0);
        byte[] out = Arrays.copyOf(buf, n);
        if (accBits > 0) out[len] = (byte) acc;
        return out;
    }

    /** Number of bits needed to hold {@code v} (ilog of the specification, section 9.2.1). */
    static int ilog(long v) {
        int n = 0;
        while (v > 0) {
            n++;
            v >>>= 1;
        }
        return n;
    }
}
