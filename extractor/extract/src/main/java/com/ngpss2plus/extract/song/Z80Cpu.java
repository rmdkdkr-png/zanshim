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
 * Z80 as used by the sound board. The implementation is the Java port of the fuse core
 * (class {@code Z80}, original copyright lines kept). Integer state only.
 */
public interface Z80Cpu {
    /** Power-on state as fuse z80_reset(): all registers 0, IFF1 = IFF2 = 0, IM 0, cycles 0. */
    void reset();

    /** T-states executed since reset. Valid inside {@link Z80Bus} callbacks. */
    long cycles();

    /** Maskable interrupt line (level). Sampled before every instruction, as fuse z80_do_opcode. */
    void setIrq(boolean asserted);

    /**
     * Non-maskable interrupt edge. Latched; serviced before the next instruction
     * (fuse z80_nmi: leaves HALT, IFF1 = 0, push PC, PC = 0x0066).
     */
    void nmi();

    /**
     * Runs whole instructions (or interrupt acceptances) while {@code cycles() < target}.
     * The last instruction may end past {@code target}. Returns {@link #cycles()}.
     */
    long runUntil(long target);

    /** Program counter, for tests. */
    int pc();
}
