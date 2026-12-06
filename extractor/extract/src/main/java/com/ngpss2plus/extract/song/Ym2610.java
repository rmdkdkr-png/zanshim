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
 * YM2610 (OPNB): 4 FM channels, SSG 3 channels, ADPCM-A 6 channels, ADPCM-B 1 channel,
 * timers A/B. Written from the chip's documented behaviour; details that the documents leave
 * open (output scaling, pipeline delays, ADPCM end and overflow rules, ADPCM-A level curve,
 * LFO step shapes and hold) were measured against the reference tool with synthetic register
 * scripts; each such rule says so. One pass of the render loop is one output
 * frame (144 master clocks). Integer arithmetic only; tables are built with StrictMath or
 * written as integers, and their CRC-32 is checked when the class loads.
 *
 * <p>FM channel numbering: 0..3 = port A offsets 1, 2 and port B offsets 1, 2 (the chip has no
 * FM channel at offset 0). Channel 1 (port A offset 2) has the per-operator frequency mode.
 * Operators are S1..S4; register offsets +0/+4/+8/+12 address S1/S3/S2/S4.
 *
 * <p>Output frame = clip16((FM + 8 * ADPCM-A + ADPCM-B) >> 1) + (SSG sum) / 5, clipped again.
 * FM = sum of carrier outputs (14-bit each), ADPCM-A = sum of {@code (acc * A_GAIN[att]) >> 15},
 * ADPCM-B = {@code (x * level) >> 8}, SSG = sum of the three channel levels (0..32767 each),
 * averaged over the frame.
 *
 * <p>Known limits (synthetic register scripts): SSG-EG, the channel-1 special frequency and CSM
 * modes, and the SSG do not match the reference; the songs of {@link SongTable} do not use them
 * ({@link LoopFinder#unsupported} finds such writes).
 */
public final class Ym2610 implements SoundChip {

    // ------------------------------------------------------------------ tables

    /** -log2(sin) of a half sine wave (512 steps), 8 fractional bits. */
    private static final int[] LOGSIN = new int[512];
    /** 2^(-x/256) for x = 0..255, as 13-bit magnitudes (8168 at x = 0). */
    private static final int[] EXP4 = new int[256];
    /** Envelope increments per effective rate (64) and counter phase (8). */
    private static final int[] EG_INC = new int[64 * 8];
    /** Detune per DT (0..7) and key code (0..31), signed. */
    private static final int[] DT = new int[8 * 32];
    private static final int[] DT_ROM = {
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 3, 3, 3, 4, 4, 4, 5, 5, 6, 6, 7, 8, 8, 8, 8,
        1, 1, 1, 1, 2, 2, 2, 2, 2, 3, 3, 3, 4, 4, 4, 5, 5, 6, 6, 7, 8, 8, 9, 10, 11, 12, 13, 14, 16, 16, 16, 16,
        2, 2, 2, 2, 2, 3, 3, 3, 4, 4, 4, 5, 5, 6, 6, 7, 8, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 20, 22, 22, 22, 22
    };
    /** ADPCM-A step sizes. */
    private static final int[] A_STEP = {
        16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157,
        173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166,
        1282, 1411, 1552};
    private static final int[] A_IDX = {-1, -1, -1, -1, 2, 5, 7, 9};
    /** ADPCM-B step scale (x/64). */
    private static final int[] B_SCALE = {57, 57, 57, 57, 77, 102, 128, 153};
    /**
     * LFO frames per step for the 8 LFO frequencies: round(55555.6 / (128 f)) - 1 for the
     * datasheet frequencies f = 3.98, 5.56, 6.02, 6.37, 6.88, 9.63, 48.1, 72.2 Hz.
     */
    private static final int[] LFO_DIV = {108, 77, 71, 67, 62, 44, 8, 5};
    /**
     * ADPCM-A gain per attenuation (0..94, 0.75 dB nominal steps) in 1/32768 of
     * 15/8: within each 6 dB the gain falls in eight equal linear steps (15/15 .. 8/15) and
     * every eight steps halve it; 63 and above is silent. The linear steps (instead of exact
     * 0.75 dB) were measured with synthetic register scripts.
     */
    private static final int[] A_GAIN = new int[95];
    /** Vibrato depth at full swing per PMS, as a fraction of the F-number in 1/65536. */
    private static final int[] PM_DEPTH = new int[8];
    /** SSG output per 5-bit level (1.5 dB steps, 32767 at level 31). */
    private static final int[] SSG_LVL = new int[32];
    /** SSG register read-back masks. */
    private static final int[] SSG_MASK = {
        0xFF, 0x0F, 0xFF, 0x0F, 0xFF, 0x0F, 0x1F, 0xFF, 0x1F, 0x1F, 0x1F, 0xFF, 0xFF, 0x0F, 0xFF, 0xFF};
    /** CRC-32 of the built tables on the PC JVM; a different value means different chip output. */
    static final long TABLE_CRC = 0xFE42A8E7L;

    static {
        double ln2 = StrictMath.log(2.0);
        for (int i = 0; i < 256; i++) {
            double s = StrictMath.sin((2 * i + 1) * StrictMath.PI / 1024.0);
            int v = (int) StrictMath.floor(-StrictMath.log(s) / ln2 * 256.0 + 0.5);
            LOGSIN[i] = v;
            LOGSIN[511 - i] = v;
        }
        for (int i = 0; i < 256; i++) {
            int e = (int) StrictMath.floor((StrictMath.pow(2.0, (255 - i) / 256.0) - 1.0) * 1024.0 + 0.5);
            EXP4[i] = (e + 1024) << 2;
        }
        int[][] low = {
            {0, 1, 0, 1, 0, 1, 0, 1}, {0, 1, 0, 1, 1, 1, 0, 1}, {0, 1, 1, 1, 0, 1, 1, 1}, {0, 1, 1, 1, 1, 1, 1, 1}};
        int[][] high = {
            {1, 1, 1, 1, 1, 1, 1, 1}, {1, 1, 1, 2, 1, 1, 1, 2}, {1, 2, 1, 2, 1, 2, 1, 2}, {1, 2, 2, 2, 1, 2, 2, 2}};
        for (int r = 0; r < 64; r++) {
            for (int k = 0; k < 8; k++) {
                int v;
                if (r < 2) v = 0;
                else if (r < 48) v = low[r & 3][k];
                else if (r < 60) v = high[r & 3][k] << ((r - 48) >> 2);
                else v = 8;
                EG_INC[r * 8 + k] = v;
            }
        }
        for (int d = 0; d < 4; d++) {
            for (int k = 0; k < 32; k++) {
                DT[d * 32 + k] = DT_ROM[d * 32 + k];
                DT[(d + 4) * 32 + k] = -DT_ROM[d * 32 + k];
            }
        }
        double[] cents = {0, 3.4, 6.7, 10, 14, 20, 40, 80};
        for (int i = 0; i < 8; i++) {
            PM_DEPTH[i] = (int) StrictMath.floor((StrictMath.pow(2.0, cents[i] / 1200.0) - 1.0) * 65536.0 + 0.5);
        }
        SSG_LVL[0] = 0;
        for (int i = 1; i < 32; i++) {
            SSG_LVL[i] = (int) StrictMath.floor(32767.0 * StrictMath.pow(10.0, -(31 - i) * 0.075) + 0.5);
        }
        for (int att = 0; att < A_GAIN.length; att++) {
            int octave = att / 8, stepInOctave = att % 8;
            A_GAIN[att] = att >= 63 ? 0 : (15 - stepInOctave) << (12 - octave);
        }
        TableCheck.verify("Ym2610", TABLE_CRC, LOGSIN, EXP4, EG_INC, DT, PM_DEPTH, SSG_LVL, A_GAIN);
    }

    private static final int EG_ATT = 0, EG_DEC = 1, EG_SUS = 2, EG_REL = 3;
    /** Total attenuation from which an operator output is 0 whatever the phase. */
    private static final int SILENT = 0x340;
    /** ADPCM-A step per frame in 1/65536 nibble (the reference's rate: 3.000046 frames per nibble). */
    private static final int A_RATE = 21845;
    /** SSG sub-steps per frame (fM / 16). */
    private static final int SSG_SUB = 9;

    // ------------------------------------------------------------------ FM state

    /** One FM operator. */
    private static final class Op {
        int dt, mul, tl3, ks, ar, dr, sr, sl, rr, amMask, ssg;
        int phase, inc, state = EG_REL, att = 0x3FF, kc, vol = 0x3FF;
        int rAr, rDr, rSr, rRr;
        boolean key, inv;
    }

    /** One FM channel: operators S1..S4 and the output history the pipeline needs. */
    private static final class Ch {
        final Op s1 = new Op(), s2 = new Op(), s3 = new Op(), s4 = new Op();
        final Op[] op = {s1, s2, s3, s4};
        int fn, blk, alg, fb, ams, pms;
        boolean l = true, r = true, silent = true;
        /** S1 one and two frames ago, S2 one frame ago. */
        int p1, p1b, p2;
        /** Connection masks of the current algorithm (see CONNECT). */
        int m2p1 = -1, m3p1b, m3p2 = -1, m4o3 = -1, m4p1, m4p2, out2, out3, out1;
    }

    private final byte[] rom;
    /** Bit mask of muted parts (test only): bits 0..3 FM, 4..9 ADPCM-A, 10 ADPCM-B, 11..13 SSG. */
    private int mute;

    private int addrA, addrB;
    private final int[] regA = new int[256];

    private Ch[] ch;
    private int fnLatch, fnLatch3;
    private final int[] sp3Fn = new int[3], sp3Blk = new int[3];
    private int ch3Mode;

    private int egDiv, egCnt;
    private boolean lfoOn;
    /** LFO: rate select, frames into the current step, step 0..127, AM attenuation now. */
    private int lfoFreq, lfoSub, lfoStep, lfoAm;

    // timers
    private int na, nb;
    private boolean taRun, tbRun, taEn, tbEn, flagA, flagB;
    private int taCnt, tbCnt;

    // ADPCM-A
    private final int[] aStart = new int[6], aEnd = new int[6], aAddr = new int[6], aAcc = new int[6];
    private final int[] aIdx = new int[6], aLvl = new int[6], aGain = new int[6], aPos = new int[6];
    private final boolean[] aL = new boolean[6], aR = new boolean[6];
    private int aOnMask, aTl, aFlags, aMask;

    // ADPCM-B
    private boolean bOn, bRepeat, bL, bR;
    private int bStart, bEnd, bAddr, bDeltaN, bLevel, bPos, bX, bPrevX, bStep;
    private int bFlag, bMask;

    // SSG
    private final int[] gTp = new int[3], gTc = new int[3], gTo = new int[3], gVol = new int[3];
    private int gMix, gNp, gNc, gLfsr, gNo, gEp, gEc, gEs, gShape;
    private boolean gAtt, gHolding, gActive;
    /** Sub-steps not yet applied while all SSG channels are silent. */
    private long gPending;

    /**
     * Silent chip: only the state the sound program can read is kept (timers and flags, ADPCM
     * addresses and end flags, register read-back, the LFO and envelope counters); FM, SSG
     * and ADPCM output are not made and every frame is 0. The program's writes are the same
     * as with the full chip.
     */
    private final boolean silent;

    public Ym2610(byte[] vrom) {
        this(vrom, false);
    }

    Ym2610(byte[] vrom, boolean silent) {
        rom = vrom;
        this.silent = silent;
        reset();
    }

    /** Test hook: mutes parts of the output (time still advances for them). */
    public void setMute(int mask) { mute = mask; }

    @Override
    public void reset() {
        addrA = addrB = 0;
        Arrays.fill(regA, 0);
        ch = new Ch[] {new Ch(), new Ch(), new Ch(), new Ch()};
        int[][] zs = {sp3Fn, sp3Blk, aStart, aEnd, aAddr, aAcc, aIdx, aLvl, aGain, aPos, gTp, gTc, gTo, gVol};
        for (int[] z : zs) Arrays.fill(z, 0);
        Arrays.fill(aL, false);
        Arrays.fill(aR, false);
        fnLatch = fnLatch3 = 0;
        ch3Mode = 0;
        egDiv = egCnt = 0;
        lfoOn = false;
        lfoFreq = lfoSub = lfoStep = lfoAm = 0;
        na = nb = 0;
        taRun = tbRun = taEn = tbEn = flagA = flagB = false;
        taCnt = tbCnt = 0;
        aOnMask = aTl = aFlags = aMask = 0;
        for (int i = 0; i < 6; i++) setAVol(i);
        bOn = bRepeat = bL = bR = false;
        bStart = bEnd = bAddr = bDeltaN = bLevel = bPos = bX = bPrevX = 0;
        bStep = 127;
        bFlag = bMask = 0;
        gMix = 0;
        gNp = gNc = gNo = gEp = gEc = gEs = gShape = 0;
        gLfsr = 1;
        gAtt = gHolding = gActive = false;
        gPending = 0;
        for (Ch c : ch) for (Op o : c.op) calcRates(o);
    }

    // ------------------------------------------------------------------ bus

    @Override
    public void write(int port, int val, long z80Cycle) {
        val &= 0xFF;
        switch (port & 3) {
            case 0: addrA = val; break;
            case 1: writeA(addrA, val); break;
            case 2: addrB = val; break;
            default: writeB(addrB, val); break;
        }
    }

    /**
     * Status A has no busy bit here: the reference never reports busy, and the sound drivers'
     * write timing must stay the same as there.
     */
    @Override
    public int read(int port, long z80Cycle) {
        switch (port & 3) {
            case 0: return (flagB ? 2 : 0) | (flagA ? 1 : 0);
            case 1: return addrA < 0x10 ? regA[addrA] & SSG_MASK[addrA] : 0;
            case 2: return aFlags | bFlag;
            default: return 0;
        }
    }

    @Override
    public boolean irq() { return flagA || flagB; }

    @Override
    public int framesToTimerEvent() {
        int t = Integer.MAX_VALUE;
        if (taRun) t = taCnt;
        if (tbRun && tbCnt < t) t = tbCnt;
        return t;
    }

    private void writeA(int a, int v) {
        if (a < 0x10) {
            ssgFlush();
            regA[a] = v;
            ssgWrite(a, v);
            return;
        }
        regA[a] = v;
        if (a < 0x20) bWrite(a, v);
        else if (a < 0x30) commonWrite(a, v);
        else fmWrite(0, a, v);
    }

    private void writeB(int a, int v) {
        if (a < 0x30) aWrite(a, v);
        else fmWrite(1, a, v);
    }

    private void commonWrite(int a, int v) {
        switch (a) {
            case 0x22: {
                // disabling holds the LFO counter and silences AM/PM; enabling resumes from the
                // held position (as the reference does)
                boolean on = (v & 8) != 0;
                lfoFreq = v & 7;
                if (on != lfoOn) {
                    lfoOn = on;
                    lfoAm = on ? lfoTremolo(lfoStep) : 0;
                    for (int c = 0; c < 4; c++) updateIncCh(c);
                }
                break;
            }
            case 0x24: na = (na & 3) | (v << 2); break;
            case 0x25: na = (na & 0x3FC) | (v & 3); break;
            case 0x26: nb = v; break;
            case 0x27: {
                int mode = v >> 6;
                if (mode != ch3Mode) {
                    ch3Mode = mode;
                    updateIncCh(1);
                }
                taEn = (v & 4) != 0;
                tbEn = (v & 8) != 0;
                if ((v & 0x10) != 0) flagA = false;
                if ((v & 0x20) != 0) flagB = false;
                boolean ra = (v & 1) != 0, rb = (v & 2) != 0;
                // the load bits start a timer on 0 -> 1 only; rewriting 1 keeps it counting
                if (ra && !taRun) taCnt = 1024 - na;
                if (rb && !tbRun) tbCnt = 16 * (256 - nb);
                taRun = ra;
                tbRun = rb;
                break;
            }
            case 0x28: {
                int c = chOfKey(v & 7);
                if (c < 0) break;
                Op[] ops = ch[c].op;
                for (int o = 0; o < 4; o++) {
                    if ((v & (0x10 << o)) != 0) keyOn(ops[o]); else keyOff(ops[o]);
                }
                break;
            }
            default: break;
        }
    }

    private static int chOfKey(int k) {
        switch (k) {
            case 1: return 0;
            case 2: return 1;
            case 5: return 2;
            case 6: return 3;
            default: return -1;
        }
    }

    /** Register offset (+0/+4/+8/+12) to operator S1..S4. */
    private static final int[] OPMAP = {0, 2, 1, 3};

    private void fmWrite(int port, int a, int v) {
        int off = a & 3;
        if (off == 3) return;
        if (a >= 0xA0) {
            if (a < 0xA8) {
                if (a >= 0xA4) {
                    fnLatch = v & 0x3F;
                    return;
                }
                if (off == 0) return;
                int c = port * 2 + off - 1;
                ch[c].fn = ((fnLatch & 7) << 8) | v;
                ch[c].blk = (fnLatch >> 3) & 7;
                updateIncCh(c);
                return;
            }
            if (a < 0xB0) {
                if (port != 0) return;
                if (a >= 0xAC) {
                    fnLatch3 = v & 0x3F;
                    return;
                }
                // A8 -> S3, A9 -> S1, AA -> S2 (per-operator frequencies of channel 1)
                sp3Fn[off] = ((fnLatch3 & 7) << 8) | v;
                sp3Blk[off] = (fnLatch3 >> 3) & 7;
                updateIncCh(1);
                return;
            }
            if (off == 0) return;
            Ch c = ch[port * 2 + off - 1];
            if (a < 0xB4) {
                c.alg = v & 7;
                c.fb = (v >> 3) & 7;
                connect(c);
            } else if (a < 0xB8) {
                c.l = (v & 0x80) != 0;
                c.r = (v & 0x40) != 0;
                c.ams = (v >> 4) & 3;
                if (c.pms != (v & 7)) {
                    c.pms = v & 7;
                    updateIncCh(port * 2 + off - 1);
                }
            }
            return;
        }
        if (off == 0) return;
        int c = port * 2 + off - 1;
        int k = OPMAP[(a >> 2) & 3];
        Op o = ch[c].op[k];
        switch (a & 0xF0) {
            case 0x30:
                o.dt = (v >> 4) & 7;
                o.mul = v & 15;
                updateInc(c, k);
                break;
            case 0x40: o.tl3 = (v & 0x7F) << 3; break;
            case 0x50:
                o.ks = v >> 6;
                o.ar = v & 31;
                calcRates(o);
                break;
            case 0x60:
                o.amMask = (v & 0x80) != 0 ? -1 : 0;
                o.dr = v & 31;
                calcRates(o);
                break;
            case 0x70:
                o.sr = v & 31;
                calcRates(o);
                break;
            case 0x80: {
                int sl = v >> 4;
                o.sl = sl == 15 ? 0x3E0 : sl << 5;
                o.rr = v & 15;
                calcRates(o);
                break;
            }
            case 0x90: o.ssg = v & 15; break;
            default: break;
        }
    }

    // ------------------------------------------------------------------ FM phase and rates

    private static int keyCode(int fn, int blk) {
        int f11 = (fn >> 10) & 1;
        int hi = (fn >> 7) & 7;
        int n3 = f11 != 0 ? (hi != 0 ? 1 : 0) : (hi == 7 ? 1 : 0);
        return (blk << 2) | (f11 << 1) | n3;
    }

    private void updateIncCh(int c) {
        for (int k = 0; k < 4; k++) updateInc(c, k);
    }

    private void updateInc(int c, int k) {
        Ch h = ch[c];
        Op o = h.op[k];
        int fn, blk;
        if (c == 1 && ch3Mode != 0 && k != 3) {
            int r = k == 0 ? 1 : k == 1 ? 2 : 0;
            fn = sp3Fn[r];
            blk = sp3Blk[r];
        } else {
            fn = h.fn;
            blk = h.blk;
        }
        int kc = keyCode(fn, blk);
        if (kc != o.kc) {
            o.kc = kc;
            calcRates(o);
        }
        if (h.pms != 0 && lfoOn) fn = (fn + vibrato(fn, h.pms, lfoStep >> 2)) & 0xFFF;
        int base = ((fn << blk) >> 1) + DT[o.dt * 32 + kc];
        base &= 0x1FFFF;
        o.inc = (o.mul == 0 ? base >> 1 : base * o.mul) & 0xFFFFF;
    }

    private static void calcRates(Op o) {
        int ksv = o.kc >> (3 - o.ks);
        o.rAr = effRate(o.ar, ksv);
        o.rDr = effRate(o.dr, ksv);
        o.rSr = effRate(o.sr, ksv);
        o.rRr = effRate(o.rr * 2 + 1, ksv);
    }

    private static int effRate(int r, int ksv) {
        if (r == 0) return 0;
        int e = 2 * r + ksv;
        return e > 63 ? 63 : e;
    }

    /**
     * Vibrato: F-number offset at vibrato phase {@code ph} (0..31, one phase per four LFO
     * steps). The datasheet gives a triangle of the PMS depth in cents; the 32 phases with
     * seven levels per quarter (0, 1 .. 7, 7 .. 1, 0, -1 ..) were fitted to the reference
     * with synthetic register scripts.
     */
    private static int vibrato(int fn, int pms, int ph) {
        int t = vibratoLevel(ph);
        if (t == 0) return 0;
        long m = (long) fn * PM_DEPTH[pms] * Math.abs(t) / (7L * 65536L);
        return t < 0 ? -(int) m : (int) m;
    }

    /** Triangle level -7..7 of vibrato phase 0..31: rises over phases 0..7, falls to 0 at 16, mirrored below. */
    static int vibratoLevel(int ph) {
        int q = ph & 15;
        int lvl = q < 8 ? q : 15 - q;
        return ph < 16 ? lvl : -lvl;
    }

    /**
     * Tremolo attenuation at LFO step 0..127: a triangle 0 .. 126 .. 0 in envelope units
     * (126 units = 11.8 dB, the datasheet's largest AM depth), fitted to the reference with
     * synthetic register scripts.
     */
    static int lfoTremolo(int step) {
        return 2 * Math.min(step, 127 - step);
    }

    /**
     * Tremolo for a channel's AMS: the datasheet depths 1.4, 5.9 and 11.8 dB are 1/8, 1/2
     * and all of the 11.8 dB swing.
     */
    private static int amDepth(int am, int ams) {
        switch (ams) {
            case 1: return am >> 3;
            case 2: return am >> 1;
            case 3: return am;
            default: return 0;
        }
    }

    // ------------------------------------------------------------------ FM envelope

    private static void keyOn(Op o) {
        if (o.key) return;
        o.key = true;
        o.phase = 0;
        o.inv = (o.ssg & 0xC) == 0xC;
        // the attack (also the instant one of rate 62/63) starts at the next envelope tick
        o.state = EG_ATT;
    }

    private static void keyOff(Op o) {
        if (!o.key) return;
        o.key = false;
        if (o.inv) {
            o.att = (0x200 - o.att) & 0x3FF;
            o.inv = false;
        }
        o.state = EG_REL;
    }

    /**
     * Envelope tick (every third frame). It steps the envelopes and latches each operator's
     * total attenuation (envelope + TL): output frames use the latched value, so a TL write or a
     * key-on shows up at the next tick.
     */
    private void egTick() {
        int cnt = egCnt;
        for (int c = 0; c < 4; c++) {
            Ch h = ch[c];
            egOp(h.s1, cnt);
            egOp(h.s2, cnt);
            egOp(h.s3, cnt);
            egOp(h.s4, cnt);
            h.silent = h.s1.vol >= SILENT && h.s2.vol >= SILENT && h.s3.vol >= SILENT && h.s4.vol >= SILENT;
        }
    }

    private static void egOp(Op o, int cnt) {
        int st = o.state;
        int att = o.att;
        if (st != EG_REL || att < 0x3FF) {
            boolean ssg = (o.ssg & 8) != 0;
            if (ssg && st != EG_REL && att >= 0x200) {
                ssgEgCycle(o);
                st = o.state;
                att = o.att;
            }
            int rate = st == EG_ATT ? o.rAr : st == EG_DEC ? o.rDr : st == EG_SUS ? o.rSr : o.rRr;
            int inc;
            if (rate < 48) {
                int sh = 11 - (rate >> 2);
                inc = (cnt & ((1 << sh) - 1)) != 0 ? 0 : EG_INC[rate * 8 + ((cnt >> sh) & 7)];
            } else inc = EG_INC[rate * 8 + (cnt & 7)];
            if (st == EG_ATT) {
                if (rate >= 62) {
                    att = 0;
                    o.state = EG_DEC;
                } else if (inc != 0) {
                    att += (~att * inc) >> 4;
                    if (att <= 0) {
                        att = 0;
                        o.state = EG_DEC;
                    }
                }
            } else {
                if (ssg) {
                    if (att < 0x200) att += inc << 2;
                } else att += inc;
                if (att > 0x3FF) att = 0x3FF;
                if (st == EG_DEC && att >= o.sl) o.state = EG_SUS;
            }
            o.att = att;
        }
        int e = o.inv ? ((0x200 - att) & 0x3FF) : att;
        e += o.tl3;
        o.vol = e > 0x3FF ? 0x3FF : e;
    }

    private static void ssgEgCycle(Op o) {
        int m = o.ssg;
        boolean hold = (m & 1) != 0, alt = (m & 2) != 0;
        if (alt) {
            if (hold) o.inv = true;
            else o.inv = !o.inv;
        }
        if (!hold) {
            if (!alt) o.phase = 0;
            if (o.state != EG_ATT) {
                if (o.rAr >= 62) {
                    o.att = 0;
                    o.state = EG_DEC;
                } else o.state = EG_ATT;
            }
        } else o.att = 0x3FF;
    }

    // ------------------------------------------------------------------ FM output

    private static int op(Op o, int mod, int am) {
        int e = o.vol + (am & o.amMask);
        if (e >= SILENT) return 0;
        int p = ((o.phase + mod) >> 10) & 0x3FF;
        int l = LOGSIN[p & 511] + (e << 2);
        int v = EXP4[l & 255] >> (l >> 8);
        return (p & 512) != 0 ? -v : v;
    }

    /**
     * One frame of FM channel h (sum of carriers). Modulation is added to the phase in 1/1024
     * steps (operator output * 512; feedback (S1 + S1') << FB). Measured pipeline: S1 reaches the
     * other operators and the output one frame late (two frames for S3 in algorithms 1 and 5), S2
     * one frame late, S3 -> S4 within the frame.
     */
    private int chanOut(Ch h) {
        int am = amDepth(lfoAm, h.ams);
        int p1 = h.p1, p1b = h.p1b, p2 = h.p2;
        int fb = h.fb;
        int o1 = op(h.s1, fb == 0 ? 0 : (p1 + p1b) << fb, am);
        int o2 = op(h.s2, (p1 & h.m2p1) << 9, am);
        int o3 = op(h.s3, ((p1b & h.m3p1b) + (p2 & h.m3p2)) << 9, am);
        int o4 = op(h.s4, ((o3 & h.m4o3) + (p1 & h.m4p1) + (p2 & h.m4p2)) << 9, am);
        h.p1b = p1;
        h.p1 = o1;
        h.p2 = o2;
        return o4 + (o2 & h.out2) + (o3 & h.out3) + (p1 & h.out1);
    }

    /**
     * Connection masks per algorithm (-1 = connected). Inputs: S2 <- S1'; S3 <- S1'' + S2';
     * S4 <- S3 + S1' + S2'; output = S4 + S2 + S3 + S1' (' = one frame ago, '' = two frames ago).
     */
    private static final int[][] CONNECT = {
        // m2p1 m3p1b m3p2 m4o3 m4p1 m4p2 out2 out3 out1
        {-1, 0, -1, -1, 0, 0, 0, 0, 0},
        {0, -1, -1, -1, 0, 0, 0, 0, 0},
        {0, 0, -1, -1, -1, 0, 0, 0, 0},
        {-1, 0, 0, -1, 0, -1, 0, 0, 0},
        {-1, 0, 0, -1, 0, 0, -1, 0, 0},
        {-1, -1, 0, 0, -1, 0, -1, -1, 0},
        {-1, 0, 0, 0, 0, 0, -1, -1, 0},
        {0, 0, 0, 0, 0, 0, -1, -1, -1}};

    private static void connect(Ch h) {
        int[] m = CONNECT[h.alg];
        h.m2p1 = m[0];
        h.m3p1b = m[1];
        h.m3p2 = m[2];
        h.m4o3 = m[3];
        h.m4p1 = m[4];
        h.m4p2 = m[5];
        h.out2 = m[6];
        h.out3 = m[7];
        h.out1 = m[8];
    }
    private static void advance(Ch h) {
        h.s1.phase = (h.s1.phase + h.s1.inc) & 0xFFFFF;
        h.s2.phase = (h.s2.phase + h.s2.inc) & 0xFFFFF;
        h.s3.phase = (h.s3.phase + h.s3.inc) & 0xFFFFF;
        h.s4.phase = (h.s4.phase + h.s4.inc) & 0xFFFFF;
    }

    // ------------------------------------------------------------------ ADPCM-A

    private void aWrite(int a, int v) {
        if (a == 0x00) {
            if ((v & 0x80) != 0) {
                aOnMask &= ~v & 0x3F;
            } else {
                for (int i = 0; i < 6; i++) {
                    if ((v & (1 << i)) != 0) {
                        aOnMask |= 1 << i;
                        aAddr[i] = aStart[i] << 9;
                        aAcc[i] = 0;
                        aIdx[i] = 0;
                        aPos[i] = 0;
                    }
                }
            }
            return;
        }
        if (a == 0x01) {
            aTl = v & 0x3F;
            for (int i = 0; i < 6; i++) setAVol(i);
            return;
        }
        if (a >= 0x08 && a <= 0x0D) {
            int i = a - 0x08;
            aL[i] = (v & 0x80) != 0;
            aR[i] = (v & 0x40) != 0;
            aLvl[i] = v & 0x1F;
            setAVol(i);
            return;
        }
        int i = a & 7;
        if (i > 5) return;
        switch (a & 0x38) {
            case 0x10: aStart[i] = (aStart[i] & 0xFF00) | v; break;
            case 0x18: aStart[i] = (aStart[i] & 0x00FF) | (v << 8); break;
            case 0x20: aEnd[i] = (aEnd[i] & 0xFF00) | v; break;
            case 0x28: aEnd[i] = (aEnd[i] & 0x00FF) | (v << 8); break;
            default: break;
        }
    }

    /** Channel gain from the total level (6 bits) and the channel level (5 bits), both attenuations. */
    private void setAVol(int i) {
        aGain[i] = A_GAIN[(0x3F - aTl) + (0x1F - aLvl[i])];
    }

    /** Nibble address of the first nibble of the last byte of 256-byte page {@code page}. */
    private static int lastByteNibble(int page) {
        return page * 512 + 510;
    }

    private int nibble(int na) {
        int ba = na >>> 1;
        if (ba >= rom.length) return 0;
        int b = rom[ba] & 0xFF;
        return (na & 1) == 0 ? b >> 4 : b & 15;
    }

    /**
     * ADPCM-A step of channel i for this frame. A nibble is decoded when the 16.16 position
     * passes 1. The channel stops when the nibble address reaches the first nibble of the last
     * byte of the end page (measured, as for ADPCM-B). The accumulator is 12 bits; a sum that
     * leaves -4096..2047 keeps its low 12 bits and is read as -4096..-1. That overflow rule
     * was measured on random nibbles.
     */
    private void aStep(int i) {
        int pos = aPos[i] + A_RATE;
        if (pos < 0x10000) {
            aPos[i] = pos;
            return;
        }
        aPos[i] = pos - 0x10000;
        int na = aAddr[i];
        if (na == lastByteNibble(aEnd[i])) {
            aOnMask &= ~(1 << i);
            aAcc[i] = 0;
            if ((aMask & (1 << i)) == 0) aFlags |= 1 << i;
            return;
        }
        int n = nibble(na);
        aAddr[i] = na + 1;
        int d = ((2 * (n & 7) + 1) * A_STEP[aIdx[i]]) >> 3;
        int acc = (n & 8) != 0 ? aAcc[i] - d : aAcc[i] + d;
        if (acc > 2047 || acc < -4096) acc = (acc & 0xFFF) - 4096;
        aAcc[i] = acc;
        int idx = aIdx[i] + A_IDX[n & 7];
        aIdx[i] = idx < 0 ? 0 : idx > 48 ? 48 : idx;
    }

    // ------------------------------------------------------------------ ADPCM-B

    private void bWrite(int a, int v) {
        switch (a) {
            case 0x10:
                bRepeat = (v & 0x10) != 0;
                if ((v & 0x80) != 0) {
                    bOn = true;
                    bRestart();
                    bPos = 0;
                }
                if ((v & 0x01) != 0) bOn = false;
                break;
            case 0x11:
                bL = (v & 0x80) != 0;
                bR = (v & 0x40) != 0;
                break;
            case 0x12: bStart = (bStart & 0xFF00) | v; break;
            case 0x13: bStart = (bStart & 0x00FF) | (v << 8); break;
            case 0x14: bEnd = (bEnd & 0xFF00) | v; break;
            case 0x15: bEnd = (bEnd & 0x00FF) | (v << 8); break;
            case 0x19: bDeltaN = (bDeltaN & 0xFF00) | v; break;
            case 0x1A: bDeltaN = (bDeltaN & 0x00FF) | (v << 8); break;
            case 0x1B: bLevel = v; break;
            case 0x1C:
                // flag control: a 1 bit clears that end flag and masks it while set
                aMask = v & 0x3F;
                aFlags &= ~v & 0x3F;
                bMask = v & 0x80;
                bFlag &= ~v & 0x80;
                break;
            default: break;
        }
    }

    /**
     * Starts the sample from its start page with an empty decoder (value 0, smallest step).
     * Used by key-on and by the repeat at the end; that a repeat starts exactly like a key-on
     * was measured with a synthetic register script.
     */
    private void bRestart() {
        bAddr = bStart * 512;
        bX = 0;
        bPrevX = 0;
        bStep = 127;
    }

    /** Stops the sample at its end: output 0, end flag unless masked. */
    private void bStop() {
        bOn = false;
        if (bMask == 0) bFlag = 0x80;
        bX = 0;
        bPrevX = 0;
    }

    /** Decodes the next nibble: the value moves by an odd multiple of step/8, the step scales. */
    private void bDecode() {
        int n = nibble(bAddr++);
        int d = ((2 * (n & 7) + 1) * bStep) >> 3;
        bPrevX = bX;
        bX = clip16((n & 8) != 0 ? bX - d : bX + d);
        bStep = Math.max(127, Math.min(24576, (bStep * B_SCALE[n & 7]) >> 6));
    }

    /**
     * One ADPCM-B frame: deltaN / 65536 nibbles per frame; between two decoded values the
     * output moves linearly from the older to the newer one. At the first nibble of the last
     * byte of the end page the sample restarts (repeat) or stops (measured with a synthetic
     * register script).
     */
    private int bOut() {
        bPos += bDeltaN;
        while (bPos >= 0x10000) {
            bPos -= 0x10000;
            if (bAddr == lastByteNibble(bEnd)) {
                if (!bRepeat) {
                    bStop();
                    return 0;
                }
                bRestart();
            }
            bDecode();
        }
        long y = ((long) bPrevX * (0x10000 - bPos) + (long) bX * bPos) >> 16;
        return ((int) y * bLevel) >> 8;
    }

    // ------------------------------------------------------------------ SSG

    private void ssgWrite(int a, int v) {
        switch (a) {
            case 0: case 1: case 2: case 3: case 4: case 5: {
                int c = a >> 1;
                gTp[c] = regA[c * 2] | ((regA[c * 2 + 1] & 15) << 8);
                break;
            }
            case 6: gNp = v & 31; break;
            case 7: gMix = v; break;
            case 8: case 9: case 10: gVol[a - 8] = v & 31; break;
            case 11: case 12: gEp = regA[11] | (regA[12] << 8); break;
            case 13:
                gShape = v & 15;
                gEc = 0;
                gEs = 0;
                gHolding = false;
                gAtt = (gShape & 4) != 0;
                break;
            default: break;
        }
        gActive = gVol[0] != 0 || gVol[1] != 0 || gVol[2] != 0;
    }

    /** Applies sub-steps that passed while the SSG was silent. */
    private void ssgFlush() {
        if (gPending != 0) {
            ssgSkip(gPending);
            gPending = 0;
        }
    }

    /** One frame of SSG output: sum of the three channel levels averaged over the frame. */
    private int ssgOut() {
        int sum = 0;
        for (int k = 0; k < SSG_SUB; k++) {
            ssgSkip(1);
            int ev = gAtt ? gEs : 31 - gEs;
            for (int c = 0; c < 3; c++) {
                int vr = gVol[c];
                if (vr == 0 || (mute & (0x800 << c)) != 0) continue;
                boolean t = gTo[c] != 0 || (gMix & (1 << c)) != 0;
                boolean n = gNo != 0 || (gMix & (8 << c)) != 0;
                if (t && n) sum += SSG_LVL[(vr & 16) != 0 ? ev : ((vr & 15) * 2 + 1)];
            }
        }
        return sum / SSG_SUB;
    }

    /** Advances the SSG counters by n sub-steps (fM / 16 each). */
    private void ssgSkip(long n) {
        for (int c = 0; c < 3; c++) {
            long per = (gTp[c] == 0 ? 1 : gTp[c]) * 2L;
            long t = gTc[c] + n;
            if (t >= per) {
                long k = t / per;
                t -= k * per;
                if ((k & 1) != 0) gTo[c] ^= 1;
            }
            gTc[c] = (int) t;
        }
        long np = (gNp == 0 ? 1 : gNp) * 4L;
        long nc = gNc + n;
        long steps = nc / np;
        gNc = (int) (nc - steps * np);
        for (long k = 0; k < steps; k++) {
            int bit = (gLfsr ^ (gLfsr >> 3)) & 1;
            gLfsr = (gLfsr >> 1) | (bit << 16);
        }
        gNo = gLfsr & 1;
        if (!gHolding) {
            long ep = (gEp == 0 ? 1 : gEp) * 2L;
            long ec = gEc + n;
            long es = ec / ep;
            gEc = (int) (ec - es * ep);
            if (es > 64 && (gShape & 8) != 0 && (gShape & 1) == 0) es = 64 + (es & 63);
            for (long k = 0; k < es && !gHolding; k++) envStep();
        }
    }

    private void envStep() {
        if (++gEs <= 31) return;
        if ((gShape & 8) == 0) {
            gHolding = true;
            gEs = 31;
            gAtt = false;
        } else if ((gShape & 1) != 0) {
            gHolding = true;
            gEs = 31;
            if ((gShape & 2) != 0) gAtt = !gAtt;
        } else {
            gEs = 0;
            if ((gShape & 2) != 0) gAtt = !gAtt;
        }
    }

    // ------------------------------------------------------------------ render

    @Override
    public void render(short[] lr, int off, int frames) {
        if (silent) {
            renderSilent(frames);
            if (lr != null) Arrays.fill(lr, off, off + 2 * frames, (short) 0);
            return;
        }
        int o = off;
        final Ch c0 = ch[0], c1 = ch[1], c2 = ch[2], c3 = ch[3];
        for (int f = 0; f < frames; f++) {
            if (lfoOn && ++lfoSub >= LFO_DIV[lfoFreq]) {
                lfoSub = 0;
                int phase = lfoStep >> 2;
                lfoStep = (lfoStep + 1) & 127;
                lfoAm = lfoTremolo(lfoStep);
                if (lfoStep >> 2 != phase) {
                    for (int c = 0; c < 4; c++) if (ch[c].pms != 0) updateIncCh(c);
                }
            }
            if (++egDiv >= 3) {
                egDiv = 0;
                egCnt = (egCnt + 1) & 0xFFF;
                egTick();
            }
            int fl = 0, fr = 0;
            if (mute == 0) {
                int v;
                if (!c0.silent || (c0.p1 | c0.p1b | c0.p2) != 0) {
                    v = chanOut(c0);
                    if (c0.l) fl += v;
                    if (c0.r) fr += v;
                }
                if (!c1.silent || (c1.p1 | c1.p1b | c1.p2) != 0) {
                    v = chanOut(c1);
                    if (c1.l) fl += v;
                    if (c1.r) fr += v;
                }
                if (!c2.silent || (c2.p1 | c2.p1b | c2.p2) != 0) {
                    v = chanOut(c2);
                    if (c2.l) fl += v;
                    if (c2.r) fr += v;
                }
                if (!c3.silent || (c3.p1 | c3.p1b | c3.p2) != 0) {
                    v = chanOut(c3);
                    if (c3.l) fl += v;
                    if (c3.r) fr += v;
                }
            } else {
                for (int c = 0; c < 4; c++) {
                    Ch h = ch[c];
                    if (!h.silent || (h.p1 | h.p1b | h.p2) != 0) {
                        int v = chanOut(h);
                        if ((mute & (1 << c)) == 0) {
                            if (h.l) fl += v;
                            if (h.r) fr += v;
                        }
                    }
                }
            }
            advance(c0);
            advance(c1);
            advance(c2);
            advance(c3);
            int al = 0, ar = 0;
            if (aOnMask != 0) {
                for (int i = 0; i < 6; i++) {
                    if ((aOnMask & (1 << i)) == 0) continue;
                    aStep(i);
                    if ((aOnMask & (1 << i)) == 0 || (mute & (0x10 << i)) != 0) continue;
                    int v = (aAcc[i] * aGain[i]) >> 15;
                    if (aL[i]) al += v;
                    if (aR[i]) ar += v;
                }
            }
            int bl = 0, br = 0;
            if (bOn) {
                int bv = bOut();
                if ((mute & 0x400) == 0) {
                    if (bL) bl = bv;
                    if (bR) br = bv;
                }
            }
            int yl = clip16((fl + (al << 3) + bl) >> 1);
            int yr = clip16((fr + (ar << 3) + br) >> 1);
            if (gActive) {
                ssgFlush();
                int sg = ssgOut() / 5;
                yl = clip16(yl + sg);
                yr = clip16(yr + sg);
            } else gPending += SSG_SUB;
            if (lr != null) {
                lr[o++] = (short) yl;
                lr[o++] = (short) yr;
            }
            // timers count at the end of the frame
            if (taRun && --taCnt == 0) {
                taCnt = 1024 - na;
                if (taEn) flagA = true;
                if (ch3Mode == 2) csmKey();
            }
            if (tbRun && --tbCnt == 0) {
                tbCnt = 16 * (256 - nb);
                if (tbEn) flagB = true;
            }
        }
    }

    /**
     * The frames of {@link #render} for the silent chip: the LFO and envelope counters, ADPCM
     * addresses (end and repeat as in {@link #aStep} and {@link #bOut}, without decoding) and
     * the timers.
     */
    private void renderSilent(int frames) {
        for (int f = 0; f < frames; f++) {
            if (lfoOn && ++lfoSub >= LFO_DIV[lfoFreq]) {
                lfoSub = 0;
                lfoStep = (lfoStep + 1) & 127;
            }
            if (++egDiv >= 3) {
                egDiv = 0;
                egCnt = (egCnt + 1) & 0xFFF;
            }
            if (aOnMask != 0) {
                for (int i = 0; i < 6; i++) {
                    if ((aOnMask & (1 << i)) == 0) continue;
                    int pos = aPos[i] + A_RATE;
                    if (pos < 0x10000) {
                        aPos[i] = pos;
                        continue;
                    }
                    aPos[i] = pos - 0x10000;
                    if (aAddr[i] == lastByteNibble(aEnd[i])) {
                        aOnMask &= ~(1 << i);
                        if ((aMask & (1 << i)) == 0) aFlags |= 1 << i;
                    } else {
                        aAddr[i]++;
                    }
                }
            }
            if (bOn) {
                bPos += bDeltaN;
                while (bPos >= 0x10000) {
                    bPos -= 0x10000;
                    if (bAddr == lastByteNibble(bEnd)) {
                        if (!bRepeat) {
                            bOn = false;
                            if (bMask == 0) bFlag = 0x80;
                            break;
                        }
                        bAddr = bStart * 512;
                    }
                    bAddr++;
                }
            }
            if (taRun && --taCnt == 0) {
                taCnt = 1024 - na;
                if (taEn) flagA = true;
            }
            if (tbRun && --tbCnt == 0) {
                tbCnt = 16 * (256 - nb);
                if (tbEn) flagB = true;
            }
        }
    }

    /**
     * CSM mode: a timer A overflow keys the operators of channel 1 on and at once off again
     * (datasheet), so they go to release. Not checked against the reference (a synthetic register
     * script does not match); no song of {@link SongTable} uses it.
     */
    private void csmKey() {
        for (Op o : ch[1].op) {
            if (!o.key) {
                keyOn(o);
                keyOff(o);
            }
        }
    }

    private static int clip16(int v) {
        return v > 32767 ? 32767 : v < -32768 ? -32768 : v;
    }
}
