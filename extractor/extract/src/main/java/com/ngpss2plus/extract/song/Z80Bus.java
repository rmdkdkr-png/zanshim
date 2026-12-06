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
 * What the Z80 sees: memory and I/O. Implemented by the sound board, called by the CPU.
 *
 * <p>All values are unsigned: addresses 0..0xFFFF, data 0..0xFF.
 * During a call, {@link Z80Cpu#cycles()} already includes the T-states of this access
 * (same order as the fuse core: the T-states are added, then the callback runs).
 */
public interface Z80Bus {
    /** Memory read (opcode fetch, operand and data reads all come here). */
    int read(int addr);

    /** Memory write. */
    void write(int addr, int val);

    /**
     * Port read. {@code port} is the full 16-bit value on the address bus:
     * (B &lt;&lt; 8 | C) for IN r,(C), (A &lt;&lt; 8 | n) for IN A,(n).
     * The Neo Geo board uses the upper byte for bank numbers.
     */
    int in(int port);

    /** Port write, {@code port} as in {@link #in(int)}. */
    void out(int port, int val);
}
