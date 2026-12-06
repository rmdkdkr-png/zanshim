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
 * Fixed time base of the Neo Geo sound board. Everything is counted in whole Z80 cycles
 * or whole output frames; there is no floating-point time anywhere in the song path.
 *
 * <p>One output frame (one stereo sample) = 144 YM2610 clocks = 72 Z80 cycles.
 * Frame k covers Z80 cycles [72k, 72k + 72).
 */
public final class Clocks {
    private Clocks() {}

    /** Z80 clock of the sound board, Hz. */
    public static final int Z80_HZ = 4_000_000;
    /** YM2610 master clock, Hz. */
    public static final int YM_HZ = 8_000_000;
    /** YM2610 clocks per output frame. */
    public static final int YM_CLOCKS_PER_FRAME = 144;
    /** Z80 cycles per output frame (exact). */
    public static final int Z80_CYCLES_PER_FRAME = 72;
    /**
     * Sample rate written into the Ogg Vorbis header. The exact chip rate is 8 MHz / 144 =
     * 55555.55... Hz; the header field is an integer, the reference tool writes 55555 too.
     */
    public static final int FILE_RATE = 55_555;

    /** Cycle of the first command byte (0x07) after reset: 1.00 s. */
    public static final long CMD0_CYCLE = 4_000_000L;
    /** Cycle of the second command byte (song number) after reset: 1.02 s. */
    public static final long CMD1_CYCLE = 4_080_000L;

    /** Output frame that contains Z80 cycle c. */
    public static long frameOfCycle(long c) { return c / Z80_CYCLES_PER_FRAME; }
}
