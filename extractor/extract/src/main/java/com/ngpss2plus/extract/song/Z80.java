/*
 * Z80 CPU emulation: Java port of the fuse Z80 core (the copy kept in
 * mednafen as hw_cpu/z80-fuse).
 *
 * Original C code:
 *   z80.c, z80.h, opcodes_base.c, z80_cb.c, z80_ddfd.c, z80_ddfdcb.c, z80_ed.c:
 *     Copyright (c) 1999-2003 Philip Kendall
 *   z80_ops.c:
 *     Copyright (c) 1999-2005 Philip Kendall, Witold Filipczyk
 *   z80_macros.h:
 *     Copyright (c) 1999-2011 Philip Kendall
 *
 * Java port (modified version of the above):
 *   Copyright (C) 2026 NGP SS2 Plus contributors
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
 * You should have received a copy of the GNU General Public License along
 * with this program; if not, write to the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 *
 * Changes made in the port:
 *  - Global state became instance fields; memory and I/O go through Z80Bus.
 *  - The opcode switch is split into one method per prefix / opcode block
 *    (keeps every method small enough for the JIT and for ART).
 *  - Runs of contend_*() T-state additions with no bus access between them
 *    are added in one step (same total, no callback sees the difference).
 *  - z80_nmi() is latched by nmi() and taken at the start of the next step();
 *    ngpc_soundTS and the RZX/slt hooks are not ported.
 *  - runUntil() can skip a HALT loop in one go (same cycles and R as
 *    executing it); see setHaltSkip().
 * Instruction behaviour, flags and T-states are those of the C code, including
 * its own choices: an unused DD/FD prefix is a separate 8 T-state step
 * (z80_ddfd.c default case), IM 0 acts as IM 1, NMI acceptance adds 11 T-states
 * after its two stack writes, BIT n,(HL) takes bits 3/5 from the value.
 */
package com.ngpss2plus.extract.song;

/**
 * The fuse Z80 core in Java. Integer state only; no allocation after construction.
 */
public final class Z80 implements Z80Cpu {

    // ---- flags (z80_macros.h) ----
    static final int FC = 0x01, FN = 0x02, FP = 0x04, FV = FP, F3 = 0x08, FH = 0x10, F5 = 0x20,
            FZ = 0x40, FS = 0x80;

    // ---- flag tables (z80_fns.h, z80.c z80_init) ----
    private static final int[] SZ53 = new int[0x100];
    private static final int[] PARITY = new int[0x100];
    private static final int[] SZ53P = new int[0x100];
    private static final int[] OV_ADD = {0, 0, 0, FV, FV, 0, 0, 0};
    private static final int[] OV_SUB = {0, FV, 0, 0, 0, 0, FV, 0};
    private static final int[] HC_ADD = {0, FH, FH, FH, 0, 0, 0, FH};
    private static final int[] HC_SUB = {0, 0, FH, 0, FH, 0, FH, FH};

    static {
        for (int i = 0; i < 0x100; i++) {
            int j = i, parity = 0;
            SZ53[i] = i & (F3 | F5 | FS);
            for (int k = 0; k < 8; k++) {
                parity ^= j & 1;
                j >>= 1;
            }
            PARITY[i] = parity != 0 ? 0 : FP;
            SZ53P[i] = SZ53[i] | PARITY[i];
        }
        SZ53[0] |= FZ;
        SZ53P[0] |= FZ;
    }

    // ---- state indices for saveState / loadState ----
    public static final int S_AF = 0, S_BC = 1, S_DE = 2, S_HL = 3, S_AF2 = 4, S_BC2 = 5,
            S_DE2 = 6, S_HL2 = 7, S_IX = 8, S_IY = 9, S_SP = 10, S_PC = 11, S_I = 12,
            S_R = 13, S_R7 = 14, S_IFF1 = 15, S_IFF2 = 16, S_IM = 17, S_HALTED = 18;
    /** Length of the array used by {@link #saveState} and {@link #loadState}. */
    public static final int STATE_INTS = 19;

    private final Z80Bus bus;

    private int a, f, b, c, d, e, h, l;
    private int af2, bc2, de2, hl2;
    private int ix, iy, sp, pc;
    private int i;
    /**
     * R as the C code keeps it: a counter whose low 7 bits are the register (bit 7 is r7).
     * Kept unmasked; the C 16-bit value is {@code r & 0xFFFF}.
     */
    private int r;
    private int r7;
    private int iff1, iff2, im;
    private boolean halted;

    private long tstates;
    private long interruptsEnabledAt;

    private boolean iline;
    private boolean nmiPending;
    private boolean haltSkip = true;

    public Z80(Z80Bus bus) {
        if (bus == null) throw new NullPointerException("bus");
        this.bus = bus;
    }

    // =====================================================================
    // Z80Cpu

    @Override
    public void reset() {
        a = f = b = c = d = e = h = l = 0;
        af2 = bc2 = de2 = hl2 = 0;
        ix = iy = 0;
        i = r = r7 = 0;
        sp = pc = 0;
        iff1 = iff2 = im = 0;
        halted = false;
        interruptsEnabledAt = 0;
        tstates = 0;
        nmiPending = false;
    }

    @Override
    public long cycles() {
        return tstates;
    }

    @Override
    public void setIrq(boolean asserted) {
        iline = asserted;
    }

    @Override
    public void nmi() {
        nmiPending = true;
    }

    @Override
    public long runUntil(long target) {
        while (tstates < target) {
            if (halted && haltSkip && !nmiPending && !(iline && iff1 != 0)
                    && (bus.read(pc) & 0xFF) == 0x76) {
                // Each pass of the HALT loop is one opcode fetch (4 T-states, R + 1);
                // nothing can end it before target, so take all passes at once.
                long n = (target - tstates + 3) >> 2;
                tstates += n << 2;
                r += (int) n;
                break;
            }
            step();
        }
        return tstates;
    }

    @Override
    public int pc() {
        return pc;
    }

    // =====================================================================
    // extra API (tests, board)

    /**
     * One step: a latched NMI, or an accepted maskable interrupt, or one instruction
     * (z80_do_opcode). Returns the T-states it took.
     */
    public int step() {
        long t0 = tstates;
        if (nmiPending) {
            nmiPending = false;
            takeNmi();
        } else if (!(iline && takeInterrupt())) {
            int op = rb(pc);
            tstates++;
            pc = (pc + 1) & 0xFFFF;
            r++;
            if (op < 0x40) ops00(op);
            else if (op < 0x80) opsLd(op);
            else if (op < 0xC0) opsAlu(op);
            else opsC0(op);
        }
        return (int) (tstates - t0);
    }

    /**
     * When on (default), {@link #runUntil} takes a HALT loop that nothing can end before
     * the target in one go. It then skips the loop's opcode reads, so the bus's
     * {@link Z80Bus#read} must have no side effects. Off: every pass runs as in the C code.
     */
    public void setHaltSkip(boolean on) {
        haltSkip = on;
    }

    public boolean halted() {
        return halted;
    }

    /** T-state count at the last EI (fuse interrupts_enabled_at). */
    public long eiCycle() {
        return interruptsEnabledAt;
    }

    /**
     * Same registers as {@code s} (from {@link #saveState}) apart from R, and no NMI waiting:
     * then the next instructions run exactly as they did from the moment {@code s} was taken,
     * as long as memory and ports give the same values.
     */
    boolean sameState(int[] s) {
        return !nmiPending && s[S_PC] == pc && s[S_AF] == ((a << 8) | f) && s[S_BC] == ((b << 8) | c)
            && s[S_DE] == ((d << 8) | e) && s[S_HL] == ((h << 8) | l) && s[S_SP] == sp && s[S_IX] == ix
            && s[S_IY] == iy && s[S_AF2] == af2 && s[S_BC2] == bc2 && s[S_DE2] == de2 && s[S_HL2] == hl2
            && s[S_I] == i && s[S_R7] == r7 && s[S_IFF1] == iff1 && s[S_IFF2] == iff2 && s[S_IM] == im
            && s[S_HALTED] == (halted ? 1 : 0);
    }

    /**
     * Moves time on by {@code cycles} T-states and R by {@code rSteps}, as if a loop that
     * changes nothing else had run that long (see the sound board's idle skip). The EI cycle
     * moves with it: when the loop has an EI, its last one is then where it would be; when
     * not, the old EI cycle stays behind the current time either way.
     */
    void skip(long cycles, long rSteps) {
        tstates += cycles;
        interruptsEnabledAt += cycles;
        r += (int) rSteps;
    }

    /** R as counted (all bits), for the idle skip. */
    int rCount() {
        return r;
    }

    /** Copies the registers into {@code s} (length {@link #STATE_INTS}); R as 16 bits. */
    public void saveState(int[] s) {
        s[S_AF] = (a << 8) | f;
        s[S_BC] = (b << 8) | c;
        s[S_DE] = (d << 8) | e;
        s[S_HL] = (h << 8) | l;
        s[S_AF2] = af2;
        s[S_BC2] = bc2;
        s[S_DE2] = de2;
        s[S_HL2] = hl2;
        s[S_IX] = ix;
        s[S_IY] = iy;
        s[S_SP] = sp;
        s[S_PC] = pc;
        s[S_I] = i;
        s[S_R] = r & 0xFFFF;
        s[S_R7] = r7;
        s[S_IFF1] = iff1;
        s[S_IFF2] = iff2;
        s[S_IM] = im;
        s[S_HALTED] = halted ? 1 : 0;
    }

    /** Sets every register, the T-state count and the EI cycle. Pending NMI is cleared. */
    public void loadState(int[] s, long cycles, long eiCycle) {
        a = (s[S_AF] >> 8) & 0xFF;
        f = s[S_AF] & 0xFF;
        b = (s[S_BC] >> 8) & 0xFF;
        c = s[S_BC] & 0xFF;
        d = (s[S_DE] >> 8) & 0xFF;
        e = s[S_DE] & 0xFF;
        h = (s[S_HL] >> 8) & 0xFF;
        l = s[S_HL] & 0xFF;
        af2 = s[S_AF2] & 0xFFFF;
        bc2 = s[S_BC2] & 0xFFFF;
        de2 = s[S_DE2] & 0xFFFF;
        hl2 = s[S_HL2] & 0xFFFF;
        ix = s[S_IX] & 0xFFFF;
        iy = s[S_IY] & 0xFFFF;
        sp = s[S_SP] & 0xFFFF;
        pc = s[S_PC] & 0xFFFF;
        i = s[S_I] & 0xFF;
        r = s[S_R] & 0xFFFF;
        r7 = s[S_R7] & 0xFF;
        iff1 = s[S_IFF1] & 0xFF;
        iff2 = s[S_IFF2] & 0xFF;
        im = s[S_IM] & 0xFF;
        halted = s[S_HALTED] != 0;
        tstates = cycles;
        interruptsEnabledAt = eiCycle;
        nmiPending = false;
    }

    // =====================================================================
    // interrupts (z80.c)

    /** z80_interrupt(). */
    private boolean takeInterrupt() {
        if (iff1 == 0) return false;
        // If interrupts have just been enabled, don't accept the interrupt now,
        // but check after the next instruction has been executed.
        if (tstates == interruptsEnabledAt) return false;
        if (halted) {
            pc = (pc + 1) & 0xFFFF;
            halted = false;
        }
        iff1 = iff2 = 0;
        sp = (sp - 1) & 0xFFFF;
        wb(sp, pc >> 8);
        sp = (sp - 1) & 0xFFFF;
        wb(sp, pc & 0xFF);
        r++;
        switch (im) {
            case 0:
            case 1:
                pc = 0x0038;
                tstates += 7;
                break;
            case 2: {
                int t = (i << 8) | 0xFF;
                int lo = rb(t);
                pc = (pc & 0xFF00) | lo;
                int hi = rb((t + 1) & 0xFFFF);
                pc = (hi << 8) | (pc & 0xFF);
                tstates += 7;
                break;
            }
            default:
                break;
        }
        return true;
    }

    /** z80_nmi(). */
    private void takeNmi() {
        if (halted) {
            pc = (pc + 1) & 0xFFFF;
            halted = false;
        }
        iff1 = 0;
        sp = (sp - 1) & 0xFFFF;
        wb(sp, pc >> 8);
        sp = (sp - 1) & 0xFFFF;
        wb(sp, pc & 0xFF);
        tstates += 11;
        pc = 0x0066;
    }

    // =====================================================================
    // bus access (z80.h: T-states first, then the callback)

    private int rb(int addr) {
        tstates += 3;
        return bus.read(addr & 0xFFFF) & 0xFF;
    }

    private void wb(int addr, int v) {
        tstates += 3;
        bus.write(addr & 0xFFFF, v & 0xFF);
    }

    private int rp(int port) {
        tstates += 4;
        return bus.in(port & 0xFFFF) & 0xFF;
    }

    private void wp(int port, int v) {
        tstates += 4;
        bus.out(port & 0xFFFF, v & 0xFF);
    }

    /** Z80_RB_MACRO(PC++). */
    private int fetch() {
        int v = rb(pc);
        pc = (pc + 1) & 0xFFFF;
        return v;
    }

    /** Fetches a 16-bit little-endian operand. */
    private int fetch16() {
        int lo = fetch();
        return lo | (fetch() << 8);
    }

    private int bc() { return (b << 8) | c; }
    private int de() { return (d << 8) | e; }
    private int hl() { return (h << 8) | l; }
    private void setBC(int v) { b = (v >> 8) & 0xFF; c = v & 0xFF; }
    private void setDE(int v) { d = (v >> 8) & 0xFF; e = v & 0xFF; }
    private void setHL(int v) { h = (v >> 8) & 0xFF; l = v & 0xFF; }

    /** PUSH16(low, high) with the word. */
    private void push16(int v) {
        sp = (sp - 1) & 0xFFFF;
        wb(sp, v >> 8);
        sp = (sp - 1) & 0xFFFF;
        wb(sp, v & 0xFF);
    }

    /** POP16 into a word. */
    private int pop16() {
        int lo = rb(sp);
        sp = (sp + 1) & 0xFFFF;
        int hi = rb(sp);
        sp = (sp + 1) & 0xFFFF;
        return (hi << 8) | lo;
    }

    // =====================================================================
    // macros (z80_macros.h)

    private void and8(int v) {
        a &= v;
        f = FH | SZ53P[a];
    }

    private void adc8(int v) {
        int t = a + v + (f & FC);
        int lookup = ((a & 0x88) >> 3) | ((v & 0x88) >> 2) | ((t & 0x88) >> 1);
        a = t & 0xFF;
        f = ((t & 0x100) != 0 ? FC : 0) | HC_ADD[lookup & 0x07] | OV_ADD[lookup >> 4] | SZ53[a];
    }

    private void add8(int v) {
        int t = a + v;
        int lookup = ((a & 0x88) >> 3) | ((v & 0x88) >> 2) | ((t & 0x88) >> 1);
        a = t & 0xFF;
        f = ((t & 0x100) != 0 ? FC : 0) | HC_ADD[lookup & 0x07] | OV_ADD[lookup >> 4] | SZ53[a];
    }

    private void cp8(int v) {
        int t = a - v;
        int lookup = ((a & 0x88) >> 3) | ((v & 0x88) >> 2) | ((t & 0x88) >> 1);
        f = ((t & 0x100) != 0 ? FC : (t != 0 ? 0 : FZ)) | FN | HC_SUB[lookup & 0x07]
                | OV_SUB[lookup >> 4] | (v & (F3 | F5)) | (t & FS);
    }

    private void or8(int v) {
        a |= v;
        f = SZ53P[a];
    }

    private void sbc8(int v) {
        int t = a - v - (f & FC);
        int lookup = ((a & 0x88) >> 3) | ((v & 0x88) >> 2) | ((t & 0x88) >> 1);
        a = t & 0xFF;
        f = ((t & 0x100) != 0 ? FC : 0) | FN | HC_SUB[lookup & 0x07] | OV_SUB[lookup >> 4] | SZ53[a];
    }

    private void sub8(int v) {
        int t = a - v;
        int lookup = ((a & 0x88) >> 3) | ((v & 0x88) >> 2) | ((t & 0x88) >> 1);
        a = t & 0xFF;
        f = ((t & 0x100) != 0 ? FC : 0) | FN | HC_SUB[lookup & 0x07] | OV_SUB[lookup >> 4] | SZ53[a];
    }

    private void xor8(int v) {
        a ^= v;
        f = SZ53P[a];
    }

    private int inc8(int v) {
        v = (v + 1) & 0xFF;
        f = (f & FC) | (v == 0x80 ? FV : 0) | ((v & 0x0F) != 0 ? 0 : FH) | SZ53[v];
        return v;
    }

    private int dec8(int v) {
        f = (f & FC) | ((v & 0x0F) != 0 ? 0 : FH) | FN;
        v = (v - 1) & 0xFF;
        f |= (v == 0x7F ? FV : 0) | SZ53[v];
        return v;
    }

    /** ADD16(value1, value2): returns the new value1. */
    private int add16(int v1, int v2) {
        int t = v1 + v2;
        int lookup = ((v1 & 0x0800) >> 11) | ((v2 & 0x0800) >> 10) | ((t & 0x0800) >> 9);
        f = (f & (FV | FZ | FS)) | ((t & 0x10000) != 0 ? FC : 0) | ((t >> 8) & (F3 | F5))
                | HC_ADD[lookup];
        return t & 0xFFFF;
    }

    private void adc16(int v) {
        int hlv = hl();
        int t = hlv + v + (f & FC);
        int lookup = ((hlv & 0x8800) >> 11) | ((v & 0x8800) >> 10) | ((t & 0x8800) >> 9);
        setHL(t);
        f = ((t & 0x10000) != 0 ? FC : 0) | OV_ADD[lookup >> 4] | (h & (F3 | F5 | FS))
                | HC_ADD[lookup & 0x07] | ((t & 0xFFFF) != 0 ? 0 : FZ);
    }

    private void sbc16(int v) {
        int hlv = hl();
        int t = hlv - v - (f & FC);
        int lookup = ((hlv & 0x8800) >> 11) | ((v & 0x8800) >> 10) | ((t & 0x8800) >> 9);
        setHL(t);
        f = ((t & 0x10000) != 0 ? FC : 0) | FN | OV_SUB[lookup >> 4] | (h & (F3 | F5 | FS))
                | HC_SUB[lookup & 0x07] | ((t & 0xFFFF) != 0 ? 0 : FZ);
    }

    private void bit(int n, int v) {
        f = (f & FC) | FH | (v & (F3 | F5));
        if ((v & (1 << n)) == 0) f |= FP | FZ;
        if (n == 7 && (v & 0x80) != 0) f |= FS;
    }

    private void bitI(int n, int v, int addr) {
        f = (f & FC) | FH | ((addr >> 8) & (F3 | F5));
        if ((v & (1 << n)) == 0) f |= FP | FZ;
        if (n == 7 && (v & 0x80) != 0) f |= FS;
    }

    /** RLC RRC RL RR SLA SRA SLL SRL, selected by bits 3-5 of a CB opcode. */
    private int shift(int k, int v) {
        int t;
        switch (k) {
            case 0: // RLC
                v = ((v << 1) | (v >> 7)) & 0xFF;
                f = (v & FC) | SZ53P[v];
                return v;
            case 1: // RRC
                f = v & FC;
                v = ((v >> 1) | (v << 7)) & 0xFF;
                f |= SZ53P[v];
                return v;
            case 2: // RL
                t = v;
                v = ((v << 1) | (f & FC)) & 0xFF;
                f = (t >> 7) | SZ53P[v];
                return v;
            case 3: // RR
                t = v;
                v = ((v >> 1) | (f << 7)) & 0xFF;
                f = (t & FC) | SZ53P[v];
                return v;
            case 4: // SLA
                f = v >> 7;
                v = (v << 1) & 0xFF;
                f |= SZ53P[v];
                return v;
            case 5: // SRA
                f = v & FC;
                v = (v & 0x80) | (v >> 1);
                f |= SZ53P[v];
                return v;
            case 6: // SLL
                f = v >> 7;
                v = ((v << 1) | 0x01) & 0xFF;
                f |= SZ53P[v];
                return v;
            default: // SRL
                f = v & FC;
                v >>= 1;
                f |= SZ53P[v];
                return v;
        }
    }

    /** Register by opcode field: 0 B, 1 C, 2 D, 3 E, 4 H, 5 L, 7 A (6 is not a register). */
    private int getReg(int k) {
        switch (k) {
            case 0: return b;
            case 1: return c;
            case 2: return d;
            case 3: return e;
            case 4: return h;
            case 5: return l;
            default: return a;
        }
    }

    private void setReg(int k, int v) {
        switch (k) {
            case 0: b = v; break;
            case 1: c = v; break;
            case 2: d = v; break;
            case 3: e = v; break;
            case 4: h = v; break;
            case 5: l = v; break;
            default: a = v; break;
        }
    }

    /** JR(): the offset byte, 5 internal T-states, then the jump (caller does PC++). */
    private void jr() {
        int off = (byte) rb(pc);
        tstates += 5;
        pc = (pc + off) & 0xFFFF;
    }

    /** JP(). */
    private void jp() {
        int lo = rb(pc);
        int hi = rb((pc + 1) & 0xFFFF);
        pc = (hi << 8) | lo;
    }

    /** CALL(). */
    private void call() {
        int lo = fetch();
        int hi = rb(pc);
        tstates++;
        pc = (pc + 1) & 0xFFFF;
        push16(pc);
        pc = (hi << 8) | lo;
    }

    /** Conditional JP or CALL not taken: two operand reads' worth of time, no access. */
    private void skip16() {
        tstates += 6;
        pc = (pc + 2) & 0xFFFF;
    }

    /** Conditional JR not taken (caller does PC++). */
    private void noJr() {
        tstates += 3;
    }

    // =====================================================================
    // opcodes_base.c 0x00-0x3F

    private void ops00(int op) {
        switch (op) {
            case 0x00: // NOP
                break;
            case 0x01: // LD BC,nnnn
                c = fetch();
                b = fetch();
                break;
            case 0x02: // LD (BC),A
                wb(bc(), a);
                break;
            case 0x03: // INC BC
                tstates += 2;
                setBC(bc() + 1);
                break;
            case 0x04: b = inc8(b); break;
            case 0x05: b = dec8(b); break;
            case 0x06: b = fetch(); break;
            case 0x07: // RLCA
                a = ((a << 1) | (a >> 7)) & 0xFF;
                f = (f & (FP | FZ | FS)) | (a & (FC | F3 | F5));
                break;
            case 0x08: { // EX AF,AF'
                int t = (a << 8) | f;
                a = af2 >> 8;
                f = af2 & 0xFF;
                af2 = t;
                break;
            }
            case 0x09: // ADD HL,BC
                tstates += 7;
                setHL(add16(hl(), bc()));
                break;
            case 0x0A: a = rb(bc()); break;
            case 0x0B: // DEC BC
                tstates += 2;
                setBC(bc() - 1);
                break;
            case 0x0C: c = inc8(c); break;
            case 0x0D: c = dec8(c); break;
            case 0x0E: c = fetch(); break;
            case 0x0F: // RRCA
                f = (f & (FP | FZ | FS)) | (a & FC);
                a = ((a >> 1) | (a << 7)) & 0xFF;
                f |= a & (F3 | F5);
                break;
            case 0x10: // DJNZ offset
                tstates++;
                b = (b - 1) & 0xFF;
                if (b != 0) jr();
                else noJr();
                pc = (pc + 1) & 0xFFFF;
                break;
            case 0x11: // LD DE,nnnn
                e = fetch();
                d = fetch();
                break;
            case 0x12: wb(de(), a); break;
            case 0x13: // INC DE
                tstates += 2;
                setDE(de() + 1);
                break;
            case 0x14: d = inc8(d); break;
            case 0x15: d = dec8(d); break;
            case 0x16: d = fetch(); break;
            case 0x17: { // RLA
                int t = a;
                a = ((a << 1) | (f & FC)) & 0xFF;
                f = (f & (FP | FZ | FS)) | (a & (F3 | F5)) | (t >> 7);
                break;
            }
            case 0x18: // JR offset
                jr();
                pc = (pc + 1) & 0xFFFF;
                break;
            case 0x19: // ADD HL,DE
                tstates += 7;
                setHL(add16(hl(), de()));
                break;
            case 0x1A: a = rb(de()); break;
            case 0x1B: // DEC DE
                tstates += 2;
                setDE(de() - 1);
                break;
            case 0x1C: e = inc8(e); break;
            case 0x1D: e = dec8(e); break;
            case 0x1E: e = fetch(); break;
            case 0x1F: { // RRA
                int t = a;
                a = ((a >> 1) | (f << 7)) & 0xFF;
                f = (f & (FP | FZ | FS)) | (a & (F3 | F5)) | (t & FC);
                break;
            }
            case 0x20: // JR NZ,offset
                if ((f & FZ) == 0) jr();
                else noJr();
                pc = (pc + 1) & 0xFFFF;
                break;
            case 0x21: // LD HL,nnnn
                l = fetch();
                h = fetch();
                break;
            case 0x22: { // LD (nnnn),HL
                int t = fetch16();
                wb(t, l);
                wb((t + 1) & 0xFFFF, h);
                break;
            }
            case 0x23: // INC HL
                tstates += 2;
                setHL(hl() + 1);
                break;
            case 0x24: h = inc8(h); break;
            case 0x25: h = dec8(h); break;
            case 0x26: h = fetch(); break;
            case 0x27: { // DAA
                int add = 0, carry = f & FC;
                if ((f & FH) != 0 || (a & 0x0F) > 9) add = 6;
                if (carry != 0 || a > 0x99) add |= 0x60;
                if (a > 0x99) carry = FC;
                if ((f & FN) != 0) sub8(add);
                else add8(add);
                f = (f & ~(FC | FP)) | carry | PARITY[a];
                break;
            }
            case 0x28: // JR Z,offset
                if ((f & FZ) != 0) jr();
                else noJr();
                pc = (pc + 1) & 0xFFFF;
                break;
            case 0x29: { // ADD HL,HL
                tstates += 7;
                int t = hl();
                setHL(add16(t, t));
                break;
            }
            case 0x2A: { // LD HL,(nnnn)
                int t = fetch16();
                l = rb(t);
                h = rb((t + 1) & 0xFFFF);
                break;
            }
            case 0x2B: // DEC HL
                tstates += 2;
                setHL(hl() - 1);
                break;
            case 0x2C: l = inc8(l); break;
            case 0x2D: l = dec8(l); break;
            case 0x2E: l = fetch(); break;
            case 0x2F: // CPL
                a ^= 0xFF;
                f = (f & (FC | FP | FZ | FS)) | (a & (F3 | F5)) | (FN | FH);
                break;
            case 0x30: // JR NC,offset
                if ((f & FC) == 0) jr();
                else noJr();
                pc = (pc + 1) & 0xFFFF;
                break;
            case 0x31: // LD SP,nnnn
                sp = fetch16();
                break;
            case 0x32: // LD (nnnn),A
                wb(fetch16(), a);
                break;
            case 0x33: // INC SP
                tstates += 2;
                sp = (sp + 1) & 0xFFFF;
                break;
            case 0x34: { // INC (HL)
                int t = rb(hl());
                tstates++;
                t = inc8(t);
                wb(hl(), t);
                break;
            }
            case 0x35: { // DEC (HL)
                int t = rb(hl());
                tstates++;
                t = dec8(t);
                wb(hl(), t);
                break;
            }
            case 0x36: { // LD (HL),nn
                int v = fetch();
                wb(hl(), v);
                break;
            }
            case 0x37: // SCF
                f = (f & (FP | FZ | FS)) | (a & (F3 | F5)) | FC;
                break;
            case 0x38: // JR C,offset
                if ((f & FC) != 0) jr();
                else noJr();
                pc = (pc + 1) & 0xFFFF;
                break;
            case 0x39: // ADD HL,SP
                tstates += 7;
                setHL(add16(hl(), sp));
                break;
            case 0x3A: // LD A,(nnnn)
                a = rb(fetch16());
                break;
            case 0x3B: // DEC SP
                tstates += 2;
                sp = (sp - 1) & 0xFFFF;
                break;
            case 0x3C: a = inc8(a); break;
            case 0x3D: a = dec8(a); break;
            case 0x3E: a = fetch(); break;
            default: // 0x3F CCF
                f = (f & (FP | FZ | FS)) | ((f & FC) != 0 ? FH : FC) | (a & (F3 | F5));
                break;
        }
    }

    // =====================================================================
    // opcodes_base.c 0x40-0x7F: LD r,r' / LD r,(HL) / LD (HL),r / HALT

    private void opsLd(int op) {
        switch (op) {
            case 0x40: break;
            case 0x41: b = c; break;
            case 0x42: b = d; break;
            case 0x43: b = e; break;
            case 0x44: b = h; break;
            case 0x45: b = l; break;
            case 0x46: b = rb(hl()); break;
            case 0x47: b = a; break;
            case 0x48: c = b; break;
            case 0x49: break;
            case 0x4A: c = d; break;
            case 0x4B: c = e; break;
            case 0x4C: c = h; break;
            case 0x4D: c = l; break;
            case 0x4E: c = rb(hl()); break;
            case 0x4F: c = a; break;
            case 0x50: d = b; break;
            case 0x51: d = c; break;
            case 0x52: break;
            case 0x53: d = e; break;
            case 0x54: d = h; break;
            case 0x55: d = l; break;
            case 0x56: d = rb(hl()); break;
            case 0x57: d = a; break;
            case 0x58: e = b; break;
            case 0x59: e = c; break;
            case 0x5A: e = d; break;
            case 0x5B: break;
            case 0x5C: e = h; break;
            case 0x5D: e = l; break;
            case 0x5E: e = rb(hl()); break;
            case 0x5F: e = a; break;
            case 0x60: h = b; break;
            case 0x61: h = c; break;
            case 0x62: h = d; break;
            case 0x63: h = e; break;
            case 0x64: break;
            case 0x65: h = l; break;
            case 0x66: h = rb(hl()); break;
            case 0x67: h = a; break;
            case 0x68: l = b; break;
            case 0x69: l = c; break;
            case 0x6A: l = d; break;
            case 0x6B: l = e; break;
            case 0x6C: l = h; break;
            case 0x6D: break;
            case 0x6E: l = rb(hl()); break;
            case 0x6F: l = a; break;
            case 0x70: wb(hl(), b); break;
            case 0x71: wb(hl(), c); break;
            case 0x72: wb(hl(), d); break;
            case 0x73: wb(hl(), e); break;
            case 0x74: wb(hl(), h); break;
            case 0x75: wb(hl(), l); break;
            case 0x76: // HALT
                halted = true;
                pc = (pc - 1) & 0xFFFF;
                break;
            case 0x77: wb(hl(), a); break;
            case 0x78: a = b; break;
            case 0x79: a = c; break;
            case 0x7A: a = d; break;
            case 0x7B: a = e; break;
            case 0x7C: a = h; break;
            case 0x7D: a = l; break;
            case 0x7E: a = rb(hl()); break;
            default: break; // 0x7F LD A,A
        }
    }

    // =====================================================================
    // opcodes_base.c 0x80-0xBF: ADD ADC SUB SBC AND XOR OR CP with r or (HL)

    private void opsAlu(int op) {
        int k = op & 7;
        int v = k == 6 ? rb(hl()) : getReg(k);
        alu((op >> 3) & 7, v);
    }

    private void alu(int k, int v) {
        switch (k) {
            case 0: add8(v); break;
            case 1: adc8(v); break;
            case 2: sub8(v); break;
            case 3: sbc8(v); break;
            case 4: and8(v); break;
            case 5: xor8(v); break;
            case 6: or8(v); break;
            default: cp8(v); break;
        }
    }

    // =====================================================================
    // opcodes_base.c 0xC0-0xFF

    private void opsC0(int op) {
        switch (op) {
            case 0xC0: // RET NZ
                tstates++;
                if ((f & FZ) == 0) pc = pop16();
                break;
            case 0xC1: setBC(pop16()); break;
            case 0xC2: if ((f & FZ) == 0) jp(); else skip16(); break;
            case 0xC3: jp(); break;
            case 0xC4: if ((f & FZ) == 0) call(); else skip16(); break;
            case 0xC5: tstates++; push16(bc()); break;
            case 0xC6: add8(fetch()); break;
            case 0xC7: tstates++; push16(pc); pc = 0x00; break;
            case 0xC8: // RET Z
                tstates++;
                if ((f & FZ) != 0) pc = pop16();
                break;
            case 0xC9: pc = pop16(); break;
            case 0xCA: if ((f & FZ) != 0) jp(); else skip16(); break;
            case 0xCB: execCB(); break;
            case 0xCC: if ((f & FZ) != 0) call(); else skip16(); break;
            case 0xCD: call(); break;
            case 0xCE: adc8(fetch()); break;
            case 0xCF: tstates++; push16(pc); pc = 0x08; break;
            case 0xD0: // RET NC
                tstates++;
                if ((f & FC) == 0) pc = pop16();
                break;
            case 0xD1: setDE(pop16()); break;
            case 0xD2: if ((f & FC) == 0) jp(); else skip16(); break;
            case 0xD3: { // OUT (nn),A
                int port = (fetch() + (a << 8)) & 0xFFFF;
                wp(port, a);
                break;
            }
            case 0xD4: if ((f & FC) == 0) call(); else skip16(); break;
            case 0xD5: tstates++; push16(de()); break;
            case 0xD6: sub8(fetch()); break;
            case 0xD7: tstates++; push16(pc); pc = 0x10; break;
            case 0xD8: // RET C
                tstates++;
                if ((f & FC) != 0) pc = pop16();
                break;
            case 0xD9: { // EXX
                int t = bc();
                setBC(bc2);
                bc2 = t;
                t = de();
                setDE(de2);
                de2 = t;
                t = hl();
                setHL(hl2);
                hl2 = t;
                break;
            }
            case 0xDA: if ((f & FC) != 0) jp(); else skip16(); break;
            case 0xDB: { // IN A,(nn)
                int port = (fetch() + (a << 8)) & 0xFFFF;
                a = rp(port);
                break;
            }
            case 0xDC: if ((f & FC) != 0) call(); else skip16(); break;
            case 0xDD: execDDFD(false); break;
            case 0xDE: sbc8(fetch()); break;
            case 0xDF: tstates++; push16(pc); pc = 0x18; break;
            case 0xE0: // RET PO
                tstates++;
                if ((f & FP) == 0) pc = pop16();
                break;
            case 0xE1: setHL(pop16()); break;
            case 0xE2: if ((f & FP) == 0) jp(); else skip16(); break;
            case 0xE3: { // EX (SP),HL
                int lo = rb(sp);
                int hi = rb((sp + 1) & 0xFFFF);
                tstates++;
                wb((sp + 1) & 0xFFFF, h);
                wb(sp, l);
                tstates += 2;
                l = lo;
                h = hi;
                break;
            }
            case 0xE4: if ((f & FP) == 0) call(); else skip16(); break;
            case 0xE5: tstates++; push16(hl()); break;
            case 0xE6: and8(fetch()); break;
            case 0xE7: tstates++; push16(pc); pc = 0x20; break;
            case 0xE8: // RET PE
                tstates++;
                if ((f & FP) != 0) pc = pop16();
                break;
            case 0xE9: pc = hl(); break; // JP HL (not indirect)
            case 0xEA: if ((f & FP) != 0) jp(); else skip16(); break;
            case 0xEB: { // EX DE,HL
                int t = d;
                d = h;
                h = t;
                t = e;
                e = l;
                l = t;
                break;
            }
            case 0xEC: if ((f & FP) != 0) call(); else skip16(); break;
            case 0xED: execED(); break;
            case 0xEE: xor8(fetch()); break;
            case 0xEF: tstates++; push16(pc); pc = 0x28; break;
            case 0xF0: // RET P
                tstates++;
                if ((f & FS) == 0) pc = pop16();
                break;
            case 0xF1: { // POP AF
                int t = pop16();
                a = t >> 8;
                f = t & 0xFF;
                break;
            }
            case 0xF2: if ((f & FS) == 0) jp(); else skip16(); break;
            case 0xF3: iff1 = iff2 = 0; break; // DI
            case 0xF4: if ((f & FS) == 0) call(); else skip16(); break;
            case 0xF5: tstates++; push16((a << 8) | f); break;
            case 0xF6: or8(fetch()); break;
            case 0xF7: tstates++; push16(pc); pc = 0x30; break;
            case 0xF8: // RET M
                tstates++;
                if ((f & FS) != 0) pc = pop16();
                break;
            case 0xF9: tstates += 2; sp = hl(); break; // LD SP,HL
            case 0xFA: if ((f & FS) != 0) jp(); else skip16(); break;
            case 0xFB: // EI: not accepted until after the next instruction
                iff1 = iff2 = 1;
                interruptsEnabledAt = tstates;
                break;
            case 0xFC: if ((f & FS) != 0) call(); else skip16(); break;
            case 0xFD: execDDFD(true); break;
            case 0xFE: cp8(fetch()); break;
            default: tstates++; push16(pc); pc = 0x38; break; // 0xFF RST 38
        }
    }

    // =====================================================================
    // z80_cb.c

    private void execCB() {
        int op = rb(pc);
        tstates++;
        pc = (pc + 1) & 0xFFFF;
        r++;
        int k = op & 7;
        int y = (op >> 3) & 7;
        switch (op >> 6) {
            case 0: // rotate / shift
                if (k == 6) {
                    int adr = hl();
                    int v = rb(adr);
                    tstates++;
                    v = shift(y, v);
                    wb(adr, v);
                } else {
                    setReg(k, shift(y, getReg(k)));
                }
                break;
            case 1: // BIT y
                if (k == 6) {
                    int v = rb(hl());
                    tstates++;
                    bit(y, v);
                } else {
                    bit(y, getReg(k));
                }
                break;
            case 2: // RES y
                if (k == 6) {
                    int adr = hl();
                    int v = rb(adr);
                    tstates++;
                    wb(adr, v & ~(1 << y));
                } else {
                    setReg(k, getReg(k) & ~(1 << y));
                }
                break;
            default: // SET y
                if (k == 6) {
                    int adr = hl();
                    int v = rb(adr);
                    tstates++;
                    wb(adr, v | (1 << y));
                } else {
                    setReg(k, getReg(k) | (1 << y));
                }
                break;
        }
    }

    // =====================================================================
    // z80_ed.c

    /** Z80_IN(reg, BC): returns the value, sets the flags. */
    private int inC() {
        int v = rp(bc());
        f = (f & FC) | SZ53P[v];
        return v;
    }

    private void execED() {
        int op = rb(pc);
        tstates++;
        pc = (pc + 1) & 0xFFFF;
        r++;
        if (op < 0x40 || op > 0xBB) return; // NOPD (0xFB slttrap is a NOP here too)
        if (op < 0x80) ed40(op);
        else if (op >= 0xA0) edBlock(op);
        // 0x80-0x9F: NOPD
    }

    private void ed40(int op) {
        switch (op) {
            case 0x40: b = inC(); break;
            case 0x41: wp(bc(), b); break;
            case 0x42: tstates += 7; sbc16(bc()); break;
            case 0x43: ld16nn(c, b); break;
            case 0x44: case 0x4C: case 0x54: case 0x5C:
            case 0x64: case 0x6C: case 0x74: case 0x7C: { // NEG
                int t = a;
                a = 0;
                sub8(t);
                break;
            }
            case 0x45: case 0x4D: case 0x55: case 0x5D:
            case 0x65: case 0x6D: case 0x75: case 0x7D: // RETN
                iff1 = iff2;
                pc = pop16();
                break;
            case 0x46: case 0x4E: case 0x66: case 0x6E: im = 0; break;
            case 0x47: tstates++; i = a; break; // LD I,A
            case 0x48: c = inC(); break;
            case 0x49: wp(bc(), c); break;
            case 0x4A: tstates += 7; adc16(bc()); break;
            case 0x4B: { // LD BC,(nnnn)
                int t = fetch16();
                c = rb(t);
                b = rb((t + 1) & 0xFFFF);
                break;
            }
            case 0x4F: tstates++; r = a; r7 = a; break; // LD R,A
            case 0x50: d = inC(); break;
            case 0x51: wp(bc(), d); break;
            case 0x52: tstates += 7; sbc16(de()); break;
            case 0x53: ld16nn(e, d); break;
            case 0x56: case 0x76: im = 1; break;
            case 0x57: // LD A,I
                tstates++;
                a = i;
                f = (f & FC) | SZ53[a] | (iff2 != 0 ? FV : 0);
                break;
            case 0x58: e = inC(); break;
            case 0x59: wp(bc(), e); break;
            case 0x5A: tstates += 7; adc16(de()); break;
            case 0x5B: { // LD DE,(nnnn)
                int t = fetch16();
                e = rb(t);
                d = rb((t + 1) & 0xFFFF);
                break;
            }
            case 0x5E: case 0x7E: im = 2; break;
            case 0x5F: // LD A,R
                tstates++;
                a = (r & 0x7F) | (r7 & 0x80);
                f = (f & FC) | SZ53[a] | (iff2 != 0 ? FV : 0);
                break;
            case 0x60: h = inC(); break;
            case 0x61: wp(bc(), h); break;
            case 0x62: { tstates += 7; sbc16(hl()); break; }
            case 0x63: ld16nn(l, h); break;
            case 0x67: { // RRD
                int t = rb(hl());
                tstates += 4;
                wb(hl(), (a << 4) | (t >> 4));
                a = (a & 0xF0) | (t & 0x0F);
                f = (f & FC) | SZ53P[a];
                break;
            }
            case 0x68: l = inC(); break;
            case 0x69: wp(bc(), l); break;
            case 0x6A: { tstates += 7; adc16(hl()); break; }
            case 0x6B: { // LD HL,(nnnn)
                int t = fetch16();
                l = rb(t);
                h = rb((t + 1) & 0xFFFF);
                break;
            }
            case 0x6F: { // RLD
                int t = rb(hl());
                tstates += 4;
                wb(hl(), (t << 4) | (a & 0x0F));
                a = (a & 0xF0) | (t >> 4);
                f = (f & FC) | SZ53P[a];
                break;
            }
            case 0x70: inC(); break; // IN F,(C)
            case 0x71: wp(bc(), 0); break; // OUT (C),0
            case 0x72: tstates += 7; sbc16(sp); break;
            case 0x73: ld16nn(sp & 0xFF, sp >> 8); break;
            case 0x78: a = inC(); break;
            case 0x79: wp(bc(), a); break;
            case 0x7A: tstates += 7; adc16(sp); break;
            case 0x7B: // LD SP,(nnnn)
            {
                int t = fetch16();
                int lo = rb(t);
                sp = (sp & 0xFF00) | lo;
                int hi = rb((t + 1) & 0xFFFF);
                sp = (hi << 8) | (sp & 0xFF);
                break;
            }
            default: break; // NOPD
        }
    }

    /** LD16_NNRR(regl, regh). */
    private void ld16nn(int lo, int hi) {
        int t = fetch16();
        wb(t, lo);
        wb((t + 1) & 0xFFFF, hi);
    }

    /** INI/OUTI family flags; {@code k} is the value moved, {@code k2} its sum. */
    private void ioFlags(int k, int k2) {
        f = ((k & 0x80) != 0 ? FN : 0) | (k2 < k ? FH | FC : 0)
                | (PARITY[(k2 & 0x07) ^ b] != 0 ? FP : 0) | SZ53[b];
    }

    /** LDI/LDD family flags; {@code t} is the byte moved. */
    private void ldFlags(int t) {
        t = (t + a) & 0xFF;
        f = (f & (FC | FZ | FS)) | (bc() != 0 ? FV : 0) | (t & F3) | ((t & 0x02) != 0 ? F5 : 0);
    }

    private void edBlock(int op) {
        switch (op) {
            case 0xA0: { // LDI
                int t = rb(hl());
                setBC(bc() - 1);
                wb(de(), t);
                tstates += 2;
                setDE(de() + 1);
                setHL(hl() + 1);
                ldFlags(t);
                break;
            }
            case 0xA1: { // CPI
                int value = rb(hl());
                int bt = (a - value) & 0xFF;
                int lookup = ((a & 0x08) >> 3) | ((value & 0x08) >> 2) | ((bt & 0x08) >> 1);
                tstates += 5;
                setHL(hl() + 1);
                setBC(bc() - 1);
                cpEnd(bt, lookup);
                break;
            }
            case 0xA2: { // INI
                tstates++;
                int t = rp(bc());
                wb(hl(), t);
                b = (b - 1) & 0xFF;
                setHL(hl() + 1);
                ioFlags(t, (t + c + 1) & 0xFF);
                break;
            }
            case 0xA3: { // OUTI
                tstates++;
                int t = rb(hl());
                b = (b - 1) & 0xFF; // This does happen first, despite what the specs say
                wp(bc(), t);
                setHL(hl() + 1);
                ioFlags(t, (t + l) & 0xFF);
                break;
            }
            case 0xA8: { // LDD
                int t = rb(hl());
                setBC(bc() - 1);
                wb(de(), t);
                tstates += 2;
                setDE(de() - 1);
                setHL(hl() - 1);
                ldFlags(t);
                break;
            }
            case 0xA9: { // CPD
                int value = rb(hl());
                int bt = (a - value) & 0xFF;
                int lookup = ((a & 0x08) >> 3) | ((value & 0x08) >> 2) | ((bt & 0x08) >> 1);
                tstates += 5;
                setHL(hl() - 1);
                setBC(bc() - 1);
                cpEnd(bt, lookup);
                break;
            }
            case 0xAA: { // IND
                tstates++;
                int t = rp(bc());
                wb(hl(), t);
                b = (b - 1) & 0xFF;
                setHL(hl() - 1);
                ioFlags(t, (t + c - 1) & 0xFF);
                break;
            }
            case 0xAB: { // OUTD
                tstates++;
                int t = rb(hl());
                b = (b - 1) & 0xFF;
                wp(bc(), t);
                setHL(hl() - 1);
                ioFlags(t, (t + l) & 0xFF);
                break;
            }
            case 0xB0: { // LDIR
                int t = rb(hl());
                wb(de(), t);
                tstates += 2;
                setBC(bc() - 1);
                ldFlags(t);
                if (bc() != 0) {
                    tstates += 5;
                    pc = (pc - 2) & 0xFFFF;
                }
                setHL(hl() + 1);
                setDE(de() + 1);
                break;
            }
            case 0xB1: { // CPIR
                int value = rb(hl());
                int bt = (a - value) & 0xFF;
                int lookup = ((a & 0x08) >> 3) | ((value & 0x08) >> 2) | ((bt & 0x08) >> 1);
                tstates += 5;
                setBC(bc() - 1);
                cpEnd(bt, lookup);
                if ((f & (FV | FZ)) == FV) {
                    tstates += 5;
                    pc = (pc - 2) & 0xFFFF;
                }
                setHL(hl() + 1);
                break;
            }
            case 0xB2: { // INIR
                tstates++;
                int t = rp(bc());
                wb(hl(), t);
                b = (b - 1) & 0xFF;
                ioFlags(t, (t + c + 1) & 0xFF);
                if (b != 0) {
                    tstates += 5;
                    pc = (pc - 2) & 0xFFFF;
                }
                setHL(hl() + 1);
                break;
            }
            case 0xB3: { // OTIR
                tstates++;
                int t = rb(hl());
                b = (b - 1) & 0xFF;
                wp(bc(), t);
                setHL(hl() + 1);
                ioFlags(t, (t + l) & 0xFF);
                if (b != 0) {
                    tstates += 5;
                    pc = (pc - 2) & 0xFFFF;
                }
                break;
            }
            case 0xB8: { // LDDR
                int t = rb(hl());
                wb(de(), t);
                tstates += 2;
                setBC(bc() - 1);
                ldFlags(t);
                if (bc() != 0) {
                    tstates += 5;
                    pc = (pc - 2) & 0xFFFF;
                }
                setHL(hl() - 1);
                setDE(de() - 1);
                break;
            }
            case 0xB9: { // CPDR
                int value = rb(hl());
                int bt = (a - value) & 0xFF;
                int lookup = ((a & 0x08) >> 3) | ((value & 0x08) >> 2) | ((bt & 0x08) >> 1);
                tstates += 5;
                setBC(bc() - 1);
                cpEnd(bt, lookup);
                if ((f & (FV | FZ)) == FV) {
                    tstates += 5;
                    pc = (pc - 2) & 0xFFFF;
                }
                setHL(hl() - 1);
                break;
            }
            case 0xBA: { // INDR
                tstates++;
                int t = rp(bc());
                wb(hl(), t);
                b = (b - 1) & 0xFF;
                ioFlags(t, (t + c - 1) & 0xFF);
                if (b != 0) {
                    tstates += 5;
                    pc = (pc - 2) & 0xFFFF;
                }
                setHL(hl() - 1);
                break;
            }
            case 0xBB: { // OTDR
                tstates++;
                int t = rb(hl());
                b = (b - 1) & 0xFF;
                wp(bc(), t);
                setHL(hl() - 1);
                ioFlags(t, (t + l) & 0xFF);
                if (b != 0) {
                    tstates += 5;
                    pc = (pc - 2) & 0xFFFF;
                }
                break;
            }
            default: break; // NOPD
        }
    }

    /** CPI family: F from the difference {@code bt} (BC already decremented). */
    private void cpEnd(int bt, int lookup) {
        f = (f & FC) | (bc() != 0 ? (FV | FN) : FN) | HC_SUB[lookup] | (bt != 0 ? 0 : FZ)
                | (bt & FS);
        if ((f & FH) != 0) bt = (bt - 1) & 0xFF;
        f |= (bt & F3) | ((bt & 0x02) != 0 ? F5 : 0);
    }

    // =====================================================================
    // z80_ddfd.c

    /** (REGISTER + dd) operand: offset read, 5 internal T-states. */
    private int idx(int xy) {
        int off = (byte) rb(pc);
        tstates += 5;
        pc = (pc + 1) & 0xFFFF;
        return (xy + off) & 0xFFFF;
    }

    private void execDDFD(boolean useIY) {
        int op = rb(pc);
        tstates++;
        pc = (pc + 1) & 0xFFFF;
        r++;
        int xy = useIY ? iy : ix;
        switch (op) {
            case 0x09: tstates += 7; xy = add16(xy, bc()); break;
            case 0x19: tstates += 7; xy = add16(xy, de()); break;
            case 0x21: xy = fetch16(); break;
            case 0x22: { // LD (nnnn),REGISTER
                int t = fetch16();
                wb(t, xy & 0xFF);
                wb((t + 1) & 0xFFFF, xy >> 8);
                break;
            }
            case 0x23: tstates += 2; xy = (xy + 1) & 0xFFFF; break;
            case 0x24: xy = (inc8(xy >> 8) << 8) | (xy & 0xFF); break;
            case 0x25: xy = (dec8(xy >> 8) << 8) | (xy & 0xFF); break;
            case 0x26: xy = (fetch() << 8) | (xy & 0xFF); break;
            case 0x29: tstates += 7; xy = add16(xy, xy); break;
            case 0x2A: { // LD REGISTER,(nnnn)
                int t = fetch16();
                int lo = rb(t);
                xy = (xy & 0xFF00) | lo;
                int hi = rb((t + 1) & 0xFFFF);
                xy = (hi << 8) | (xy & 0xFF);
                break;
            }
            case 0x2B: tstates += 2; xy = (xy - 1) & 0xFFFF; break;
            case 0x2C: xy = (xy & 0xFF00) | inc8(xy & 0xFF); break;
            case 0x2D: xy = (xy & 0xFF00) | dec8(xy & 0xFF); break;
            case 0x2E: xy = (xy & 0xFF00) | fetch(); break;
            case 0x34: { // INC (REGISTER+dd)
                int adr = idx(xy);
                int t = rb(adr);
                tstates++;
                t = inc8(t);
                wb(adr, t);
                break;
            }
            case 0x35: { // DEC (REGISTER+dd)
                int adr = idx(xy);
                int t = rb(adr);
                tstates++;
                t = dec8(t);
                wb(adr, t);
                break;
            }
            case 0x36: { // LD (REGISTER+dd),nn
                int off = (byte) fetch();
                int v = rb(pc);
                tstates += 2;
                pc = (pc + 1) & 0xFFFF;
                wb((xy + off) & 0xFFFF, v);
                break;
            }
            case 0x39: tstates += 7; xy = add16(xy, sp); break;
            case 0x44: b = xy >> 8; break;
            case 0x45: b = xy & 0xFF; break;
            case 0x46: b = rb(idx(xy)); break;
            case 0x4C: c = xy >> 8; break;
            case 0x4D: c = xy & 0xFF; break;
            case 0x4E: c = rb(idx(xy)); break;
            case 0x54: d = xy >> 8; break;
            case 0x55: d = xy & 0xFF; break;
            case 0x56: d = rb(idx(xy)); break;
            case 0x5C: e = xy >> 8; break;
            case 0x5D: e = xy & 0xFF; break;
            case 0x5E: e = rb(idx(xy)); break;
            case 0x60: xy = (b << 8) | (xy & 0xFF); break;
            case 0x61: xy = (c << 8) | (xy & 0xFF); break;
            case 0x62: xy = (d << 8) | (xy & 0xFF); break;
            case 0x63: xy = (e << 8) | (xy & 0xFF); break;
            case 0x64: break;
            case 0x65: xy = ((xy & 0xFF) << 8) | (xy & 0xFF); break;
            case 0x66: h = rb(idx(xy)); break;
            case 0x67: xy = (a << 8) | (xy & 0xFF); break;
            case 0x68: xy = (xy & 0xFF00) | b; break;
            case 0x69: xy = (xy & 0xFF00) | c; break;
            case 0x6A: xy = (xy & 0xFF00) | d; break;
            case 0x6B: xy = (xy & 0xFF00) | e; break;
            case 0x6C: xy = (xy & 0xFF00) | (xy >> 8); break;
            case 0x6D: break;
            case 0x6E: l = rb(idx(xy)); break;
            case 0x6F: xy = (xy & 0xFF00) | a; break;
            case 0x70: wb(idx(xy), b); break;
            case 0x71: wb(idx(xy), c); break;
            case 0x72: wb(idx(xy), d); break;
            case 0x73: wb(idx(xy), e); break;
            case 0x74: wb(idx(xy), h); break;
            case 0x75: wb(idx(xy), l); break;
            case 0x77: wb(idx(xy), a); break;
            case 0x7C: a = xy >> 8; break;
            case 0x7D: a = xy & 0xFF; break;
            case 0x7E: a = rb(idx(xy)); break;
            case 0x84: add8(xy >> 8); break;
            case 0x85: add8(xy & 0xFF); break;
            case 0x86: add8(rb(idx(xy))); break;
            case 0x8C: adc8(xy >> 8); break;
            case 0x8D: adc8(xy & 0xFF); break;
            case 0x8E: adc8(rb(idx(xy))); break;
            case 0x94: sub8(xy >> 8); break;
            case 0x95: sub8(xy & 0xFF); break;
            case 0x96: sub8(rb(idx(xy))); break;
            case 0x9C: sbc8(xy >> 8); break;
            case 0x9D: sbc8(xy & 0xFF); break;
            case 0x9E: sbc8(rb(idx(xy))); break;
            case 0xA4: and8(xy >> 8); break;
            case 0xA5: and8(xy & 0xFF); break;
            case 0xA6: and8(rb(idx(xy))); break;
            case 0xAC: xor8(xy >> 8); break;
            case 0xAD: xor8(xy & 0xFF); break;
            case 0xAE: xor8(rb(idx(xy))); break;
            case 0xB4: or8(xy >> 8); break;
            case 0xB5: or8(xy & 0xFF); break;
            case 0xB6: or8(rb(idx(xy))); break;
            case 0xBC: cp8(xy >> 8); break;
            case 0xBD: cp8(xy & 0xFF); break;
            case 0xBE: cp8(rb(idx(xy))); break;
            case 0xCB: execDDFDCB(xy); break;
            case 0xE1: xy = pop16(); break;
            case 0xE3: { // EX (SP),REGISTER
                int lo = rb(sp);
                int hi = rb((sp + 1) & 0xFFFF);
                tstates++;
                wb((sp + 1) & 0xFFFF, xy >> 8);
                wb(sp, xy & 0xFF);
                tstates += 2;
                xy = (hi << 8) | lo;
                break;
            }
            case 0xE5: tstates++; push16(xy); break;
            case 0xE9: pc = xy; break; // JP REGISTER (not indirect)
            case 0xF9: tstates += 2; sp = xy; break;
            default:
                // Instruction did not involve H or L: back up and run it as a plain
                // opcode on the next step (the C code's "break; // FIXME!").
                pc = (pc - 1) & 0xFFFF;
                r--;
                break;
        }
        if (useIY) iy = xy;
        else ix = xy;
    }

    // =====================================================================
    // z80_ddfdcb.c

    private void execDDFDCB(int xy) {
        int adr = (xy + (byte) rb(pc)) & 0xFFFF;
        pc = (pc + 1) & 0xFFFF;
        int op = rb(pc);
        tstates += 2;
        pc = (pc + 1) & 0xFFFF;
        int k = op & 7;
        int y = (op >> 3) & 7;
        switch (op >> 6) {
            case 0: { // [LD r,] rotate/shift (REGISTER+dd)
                int v = rb(adr);
                tstates++;
                v = shift(y, v);
                if (k != 6) setReg(k, v);
                wb(adr, v);
                break;
            }
            case 1: { // BIT y,(REGISTER+dd)
                int v = rb(adr);
                tstates++;
                bitI(y, v, adr);
                break;
            }
            case 2: { // [LD r,] RES y,(REGISTER+dd)
                int v = rb(adr) & ~(1 << y);
                tstates++;
                if (k != 6) setReg(k, v);
                wb(adr, v);
                break;
            }
            default: { // [LD r,] SET y,(REGISTER+dd)
                int v = rb(adr) | (1 << y);
                tstates++;
                if (k != 6) setReg(k, v);
                wb(adr, v);
                break;
            }
        }
    }
}
