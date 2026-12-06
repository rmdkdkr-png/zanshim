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

import java.util.zip.CRC32;

/**
 * Checks tables that classes build when they load (from StrictMath and integer arithmetic)
 * against a CRC-32 recorded on the PC. A device whose results differ by a single unit would
 * otherwise make files whose SHA-256 matches nothing; with the check it fails at once with
 * the table's name.
 *
 * <p>Table upkeep: run with the system property {@code ngpss2plus.song.tablecrc=print} to
 * print the CRCs instead of checking them, and copy them into the classes.
 */
final class TableCheck {
    private TableCheck() {}

    private static final boolean PRINT = "print".equals(System.getProperty("ngpss2plus.song.tablecrc"));

    /** CRC-32 of the tables in order: int and long values little-endian, bytes as they are. */
    static long crc(Object... tables) {
        CRC32 c = new CRC32();
        byte[] b = new byte[8];
        for (Object t : tables) {
            if (t instanceof int[]) {
                for (int v : (int[]) t) {
                    for (int k = 0; k < 4; k++) b[k] = (byte) (v >>> (8 * k));
                    c.update(b, 0, 4);
                }
            } else if (t instanceof long[]) {
                for (long v : (long[]) t) {
                    for (int k = 0; k < 8; k++) b[k] = (byte) (v >>> (8 * k));
                    c.update(b, 0, 8);
                }
            } else if (t instanceof byte[]) {
                c.update((byte[]) t);
            } else {
                throw new IllegalArgumentException("table type");
            }
        }
        return c.getValue();
    }

    /** Throws {@link IllegalStateException} when the tables' CRC is not {@code expected}. */
    static void verify(String name, long expected, Object... tables) {
        long v = crc(tables);
        if (PRINT) {
            System.err.println("table crc " + name + " 0x" + Long.toHexString(v).toUpperCase(java.util.Locale.ROOT) + "L");
            return;
        }
        if (v != expected) {
            throw new IllegalStateException("table check failed: " + name + " crc 0x" + Long.toHexString(v)
                + ", expected 0x" + Long.toHexString(expected));
        }
    }
}
