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
 * YM2610 (OPNB) as seen by the sound board: FM 4 channels, SSG 3, ADPCM-A 6, ADPCM-B 1,
 * timers A and B, one IRQ line. Implemented by class {@code Ym2610}; integer arithmetic only.
 *
 * <p>Time: the chip lives on output frames (8 MHz / 144). {@link #render} is the only call
 * that advances chip time (oscillators, envelopes, ADPCM, SSG and both timers).
 * The board always renders up to frame {@code floor(cycle / 72)} before a read or write
 * that happens at Z80 cycle {@code cycle}, so a write affects that frame and later ones.
 *
 * <p>Ports are the Z80 ports 4..7 minus 4: 0 = address A, 1 = data A, 2 = address B, 3 = data B.
 */
public interface SoundChip {
    /** Chip reset (all registers 0, timers stopped, outputs silent). */
    void reset();

    /**
     * Register write. {@code z80Cycle} is the exact cycle of the access; the chip may use it
     * for sub-frame effects such as the busy flag. Frames before {@code floor(z80Cycle / 72)}
     * are already rendered when this is called.
     */
    void write(int port, int val, long z80Cycle);

    /** Register/status read at {@code z80Cycle} (0 = status A, 1 = SSG data, 2 = status B, 3 = 0). */
    int read(int port, long z80Cycle);

    /**
     * Advances the chip by {@code frames} output frames and writes them to {@code lr}
     * as interleaved signed 16-bit L,R starting at {@code off}. A silent chip must give exact 0.
     * {@code lr} may be null: then time advances and nothing is written.
     */
    void render(short[] lr, int off, int frames);

    /**
     * Whole frames from now until the next timer overflow (1 = at the end of the next frame),
     * or {@link Integer#MAX_VALUE} when neither timer is counting.
     */
    int framesToTimerEvent();

    /** Current IRQ line (timer flags with their enable bits). */
    boolean irq();
}
