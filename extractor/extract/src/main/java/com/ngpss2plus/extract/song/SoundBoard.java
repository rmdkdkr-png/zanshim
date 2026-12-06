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
import java.util.concurrent.CancellationException;

/**
 * The Neo Geo sound board without the 68K: Z80 + YM2610, the M1 bank windows, 2 KB RAM,
 * the command latch with its NMI, and the timer IRQ. Everything is counted in whole Z80
 * cycles and whole output frames (72 cycles each).
 *
 * <p>Memory: 0x0000-0x7FFF M1 fixed, 0x8000 window 0 (16 KB), 0xC000 window 1 (8 KB),
 * 0xE000 window 2 (4 KB), 0xF000 window 3 (2 KB), 0xF800-0xFFFF RAM. ROM offsets wrap at the
 * M1 size. Ports (low byte): read 0x00 latch, 0x04-0x06 chip, 0x08-0x0B select window 3/2/1/0
 * from the upper address byte; write 0x00 clears the latch, 0x04-0x07 chip, 0x08 / 0x18 NMI
 * on / off, 0x0C reply to the 68K.
 *
 * <p>Run loop: the CPU runs to the next event (a command, a timer overflow or the end of the
 * requested frames); then the chip is rendered up to the frame holding the CPU's cycle count,
 * the IRQ line is updated from the chip, and due commands are put on the latch (with an NMI
 * when enabled). Every chip access first renders the chip up to {@code floor(cycle / 72)}.
 */
public final class SoundBoard implements Z80Bus {
    /** Frames run between two cancel checks. */
    public static final int CHUNK = 4096;
    private static final int BUF_FRAMES = CHUNK + 256;

    /** Receives every chip write: Z80 cycle, port 0..3 (Z80 port 4..7), value. */
    public interface WriteSink {
        void add(long cycle, int port, int val);
    }

    private final byte[] m1;
    private final int m1Mask;
    private final SoundChip chip;
    private final Z80 cpu;
    private final WriteSink log;

    private final byte[] ram = new byte[0x800];
    private int bank0, bank1, bank2, bank3;
    private int latch, reply;
    private boolean nmiOn, irq, nmiSent;
    /** Cycle at which the CPU loop stops; chip writes may lower it (timer started). */
    private long stopAt;

    private long[] cmdCycle = new long[4];
    private int[] cmdValue = new int[4];
    private int cmdCount, cmdNext;

    /** Frames the chip has rendered since reset; frames handed to the caller. */
    private long chipFrame, outFrame;
    /** Frames [outFrame, chipFrame), interleaved L,R. */
    private final short[] buf = new short[2 * BUF_FRAMES];

    /**
     * @param m1 Z80 program ROM (not copied, not changed)
     * @param chip the sound chip (normally {@link Ym2610} on the V-ROM)
     * @param logOrNull receives every chip write (cycle, port 0..3, value), or null
     */
    public SoundBoard(byte[] m1, SoundChip chip, WriteSink logOrNull) {
        if (m1 == null || m1.length == 0) throw new IllegalArgumentException("m1");
        if (chip == null) throw new NullPointerException("chip");
        this.m1 = m1;
        this.m1Mask = Integer.bitCount(m1.length) == 1 ? m1.length - 1 : -1;
        this.chip = chip;
        this.log = logOrNull;
        this.cpu = new Z80(this);
        reset();
    }

    /** Board with a {@link Ym2610} on {@code vrom} (ADPCM-A and ADPCM-B read the same image). */
    public static SoundBoard create(byte[] m1, byte[] vrom, WriteSink logOrNull) {
        return new SoundBoard(m1, new Ym2610(vrom), logOrNull);
    }

    /**
     * Board whose chip keeps only what the sound program can see (timers, ADPCM end flags,
     * register read-back) and outputs silence: the program runs and writes exactly as on
     * {@link #create}, faster. For finding the loop from the writes.
     */
    public static SoundBoard createSilent(byte[] m1, byte[] vrom, WriteSink log) {
        return new SoundBoard(m1, new Ym2610(vrom, true), log);
    }

    /** Power-on: windows at 0x8000/0xC000/0xE000/0xF000, RAM 0, latch 0, NMI off, no commands. */
    public void reset() {
        cpu.reset();
        cpu.setIrq(false);
        irq = false;
        chip.reset();
        Arrays.fill(ram, (byte) 0);
        bank0 = 0x8000;
        bank1 = 0xC000;
        bank2 = 0xE000;
        bank3 = 0xF000;
        latch = reply = 0;
        nmiOn = nmiSent = false;
        stopAt = 0;
        cmdCount = cmdNext = 0;
        chipFrame = outFrame = 0;
    }

    /**
     * Queues a command byte for the latch at Z80 cycle {@code cycle}. Commands must be given in
     * increasing cycle order and not before the cycles already run.
     */
    public void command(long cycle, int value) {
        if (cycle < cpu.cycles() || (cmdCount > 0 && cycle < cmdCycle[cmdCount - 1])) {
            throw new IllegalArgumentException("command out of order");
        }
        if (cmdCount == cmdCycle.length) {
            cmdCycle = Arrays.copyOf(cmdCycle, cmdCount * 2);
            cmdValue = Arrays.copyOf(cmdValue, cmdCount * 2);
        }
        cmdCycle[cmdCount] = cycle;
        cmdValue[cmdCount] = value & 0xFF;
        cmdCount++;
    }

    /**
     * Produces exactly {@code frames} output frames (interleaved L,R into {@code lr} from
     * {@code off}); {@code lr} may be null to run without output. Checks {@code c} every
     * {@link #CHUNK} frames and throws {@link CancellationException} when it is set.
     */
    public void render(short[] lr, int off, int frames, Cancel c) {
        int done = 0;
        while (done < frames) {
            int avail = (int) (chipFrame - outFrame);
            if (avail > 0) {
                int k = Math.min(avail, frames - done);
                if (lr != null) System.arraycopy(buf, 0, lr, off + 2 * done, 2 * k);
                int rest = avail - k;
                if (rest > 0) System.arraycopy(buf, 2 * k, buf, 0, 2 * rest);
                outFrame += k;
                done += k;
                continue;
            }
            if (c != null && c.cancelled()) throw new CancellationException();
            runTo(outFrame + Math.min(frames - done, CHUNK));
        }
    }

    /** Output frames handed out so far. */
    public long frame() { return outFrame; }

    /** Last byte the sound program wrote to port 0x0C. */
    public int reply() { return reply; }

    /** Z80 cycles run since reset. */
    public long cycles() { return cpu.cycles(); }

    // ------------------------------------------------------------------ run loop

    private void runTo(long target) {
        final long end = target * Clocks.Z80_CYCLES_PER_FRAME;
        while (chipFrame < target) {
            long ev = end;
            if (cmdNext < cmdCount && cmdCycle[cmdNext] < ev) ev = cmdCycle[cmdNext];
            runCpu(timerLimit(ev));
            sync();
            long now = cpu.cycles();
            while (cmdNext < cmdCount && cmdCycle[cmdNext] <= now) {
                latch = cmdValue[cmdNext++];
                if (nmiOn) {
                    cpu.nmi();
                    nmiSent = true;
                }
            }
        }
    }

    /** Earlier of {@code ev} and the cycle at which the next timer overflow is seen. */
    private long timerLimit(long ev) {
        int t = chip.framesToTimerEvent();
        if (t != Integer.MAX_VALUE) {
            long te = (chipFrame + t) * Clocks.Z80_CYCLES_PER_FRAME;
            if (te < ev) return te;
        }
        return ev;
    }

    /**
     * Runs whole instructions while the cycle count is below {@link #stopAt}. A chip write can
     * start a timer and so move {@link #stopAt} earlier while the CPU runs; that is why this
     * steps one instruction at a time instead of handing the whole span to runUntil. A HALT
     * that nothing can end (no IRQ, no NMI) is still skipped in one go, and so is a wait loop
     * (see {@link #idleCheck}).
     */
    private void runCpu(long ev) {
        stopAt = ev;
        idleSet = false;
        touched = false;
        while (cpu.cycles() < stopAt) {
            if (!irq && !nmiSent && cpu.halted()) {
                cpu.runUntil(stopAt);
            } else {
                cpu.step();
                nmiSent = false;
                idleCheck();
            }
        }
    }

    /** A RAM write, a port write or a port read that can change or see a change since the mark. */
    private boolean touched;
    private boolean idleSet;
    private final int[] idleRegs = new int[Z80.STATE_INTS];
    private long idleCycle;
    private int idleR;

    /**
     * Wait-loop skip. Until the next event (a command, a timer overflow or the end of the
     * requested frames) nothing outside the CPU changes: the latch, the timer flags, the IRQ
     * line and the SSG read-back stay as they are (the ADPCM end flags of status B do not, so
     * reading port 6 counts as a change). When the CPU comes back to the registers it had at
     * the mark (R aside) without a RAM write and without such a port access, the same
     * instructions follow again and again with the same length; whole rounds that end before
     * {@link #stopAt} are then taken at once (time and R move on, nothing else changes).
     * An accepted interrupt would have written the stack, so none can be due in the loop.
     */
    private void idleCheck() {
        if (touched) {
            touched = false;
            idleSet = false;
            return;
        }
        if (idleSet) {
            if (cpu.pc() != idleRegs[Z80.S_PC]) {
                // not back at the mark: after a while take a new mark (the loop may be elsewhere)
                if (++idleSteps < IDLE_REMARK) return;
            } else if (cpu.sameState(idleRegs) && !(irq && idleRegs[Z80.S_IFF1] != 0)) {
                long per = cpu.cycles() - idleCycle;
                long n = (stopAt - cpu.cycles()) / per;
                if (n > 0) cpu.skip(n * per, n * (long) (cpu.rCount() - idleR));
                idleCycle = cpu.cycles();
                idleR = cpu.rCount();
                idleSteps = 0;
                return;
            }
        }
        cpu.saveState(idleRegs);
        idleSet = true;
        idleCycle = cpu.cycles();
        idleR = cpu.rCount();
        idleSteps = 0;
    }

    /** Instructions after which a mark that was not come back to is taken again. */
    private static final int IDLE_REMARK = 64;
    private int idleSteps;

    /** Renders the chip up to the frame holding the CPU's cycle count, then updates the IRQ. */
    private void sync() {
        long f = cpu.cycles() / Clocks.Z80_CYCLES_PER_FRAME;
        if (f > chipFrame) {
            int at = (int) (chipFrame - outFrame);
            long n = f - chipFrame;
            if (at + n > BUF_FRAMES) throw new IllegalStateException("board buffer");
            chip.render(buf, 2 * at, (int) n);
            chipFrame = f;
        }
        boolean v = chip.irq();
        if (v != irq) {
            irq = v;
            cpu.setIrq(v);
        }
    }

    // ------------------------------------------------------------------ Z80Bus

    private int rom(int off) {
        return (m1Mask >= 0 ? m1[off & m1Mask] : m1[Integer.remainderUnsigned(off, m1.length)]) & 0xFF;
    }

    @Override
    public int read(int a) {
        if (a < 0x8000) return rom(a);
        if (a < 0xC000) return rom(bank0 + (a - 0x8000));
        if (a < 0xE000) return rom(bank1 + (a - 0xC000));
        if (a < 0xF000) return rom(bank2 + (a - 0xE000));
        if (a < 0xF800) return rom(bank3 + (a - 0xF000));
        return ram[a - 0xF800] & 0xFF;
    }

    @Override
    public void write(int a, int v) {
        touched = true;
        if (a >= 0xF800) ram[a - 0xF800] = (byte) v;
    }

    @Override
    public int in(int port) {
        int hi = (port >> 8) & 0xFF;
        // the latch, status A (timer flags change only at timer events) and the SSG read-back
        // cannot change before the next event; everything else counts for the wait-loop skip
        int p = port & 0xFF;
        if (p != 0x00 && p != 0x04 && p != 0x05) touched = true;
        switch (p) {
            case 0x00:
                return latch;
            case 0x04:
            case 0x05:
            case 0x06: {
                sync();
                return chip.read(p - 4, cpu.cycles()) & 0xFF;
            }
            case 0x08: bank3 = hi * 0x800; return 0;
            case 0x09: bank2 = hi * 0x1000; return 0;
            case 0x0A: bank1 = hi * 0x2000; return 0;
            case 0x0B: bank0 = hi * 0x4000; return 0;
            default: return 0;
        }
    }

    @Override
    public void out(int port, int v) {
        touched = true;
        switch (port & 0xFF) {
            case 0x00:
                latch = 0;
                break;
            case 0x04:
            case 0x05:
            case 0x06:
            case 0x07: {
                sync();
                long c = cpu.cycles();
                int p = (port & 0xFF) - 4;
                chip.write(p, v, c);
                if (log != null) log.add(c, p, v);
                boolean q = chip.irq();
                if (q != irq) {
                    irq = q;
                    cpu.setIrq(q);
                }
                stopAt = timerLimit(stopAt);
                break;
            }
            case 0x08: nmiOn = true; break;
            case 0x18: nmiOn = false; break;
            case 0x0C: reply = v & 0xFF; break;
            default: break;
        }
    }
}
