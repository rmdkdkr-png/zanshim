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
 * One output song file: which sound ROMs, which command bytes, what kind of song it is and its
 * frame numbers (first sound, loop start, length). The rows of {@link SongTable} carry the frame
 * numbers measured from these ROMs with {@link SongMeasure}; a recipe without them is measured
 * when the file is made.
 */
public final class SongRecipe {

    /** Sound ROM set: M1 (Z80 program) and the V-ROM files, concatenated in this order. */
    public enum Rom {
        SAMSHO("samsho", new RomFile("045-m1.bin", 131_072, 0x95170640),
                new RomFile("045-v1.bin", 2_097_152, 0x37f78a9b),
                new RomFile("045-v2.bin", 2_097_152, 0x568b20cf)),
        SAMSHO2("samsho2", new RomFile("063-m1.bin", 131_072, 0x56675098),
                new RomFile("063-v1.bin", 2_097_152, 0x37703f91),
                new RomFile("063-v2.bin", 2_097_152, 0x0142bde8),
                new RomFile("063-v3.bin", 2_097_152, 0xd07fa5ca),
                new RomFile("063-v4.bin", 1_048_576, 0x24aab4bb)),
        SAMSHO3("samsho3", new RomFile("087-m1.bin", 131_072, 0x8e6440eb),
                new RomFile("087-v1.bin", 4_194_304, 0x84bdd9a0),
                new RomFile("087-v2.bin", 2_097_152, 0xac0f261a)),
        SAMSHO4("samsho4", new RomFile("222-m1.bin", 131_072, 0x7615bc1b),
                new RomFile("222-v1.bin", 4_194_304, 0x7d6ba95f),
                new RomFile("222-v2.bin", 4_194_304, 0x6c33bb5d),
                new RomFile("222-v3.bin", 2_097_152, 0x831ea8c0));

        public final String set;
        public final RomFile m1;
        private final RomFile[] v;

        Rom(String set, RomFile m1, RomFile... v) {
            this.set = set;
            this.m1 = m1;
            this.v = v;
        }

        /** V-ROM files in load order. ADPCM-A and ADPCM-B both read this one image. */
        public RomFile[] vFiles() { return v.clone(); }

        public int vSize() {
            int s = 0;
            for (RomFile f : v) s += f.size;
            return s;
        }
    }

    public static final class RomFile {
        public final String name;
        public final int size;
        public final int crc32;

        RomFile(String name, int size, int crc32) {
            this.name = name;
            this.size = size;
            this.crc32 = crc32;
        }
    }

    /**
     * LOOP  = the driver repeats a section; file = first sound .. loop start + loop length, map loop 1.
     * ONCE  = the song ends; file = until the last non-zero frame, map loop 0.
     * WHOLE = the song ends but the pack repeats it from the start, map loop 1 with loop start 0.
     */
    public enum Kind { LOOP, ONCE, WHOLE }

    /** Frames rendered past the file length and fed to the encoder, then cut off by the last granule. */
    public static final int TAIL_FRAMES = 4096;

    public final String file;
    public final Rom rom;
    public final int song;
    public final Kind kind;
    /**
     * Frame numbers as in {@link SongMeasure.Plan}: board frame that is file frame 0, loop start
     * and length in file frames; -1 when the recipe has none.
     */
    public final long onset, loopStart, length;

    /** A recipe without frame numbers: they are measured when the file is made. */
    public SongRecipe(String file, Rom rom, int song, Kind kind) {
        this(file, rom, song, kind, -1, -1, -1);
    }

    /** A recipe with its frame numbers (as {@link SongMeasure#measure} gives them for these ROMs). */
    public SongRecipe(String file, Rom rom, int song, Kind kind, long onset, long loopStart, long length) {
        this.file = file;
        this.rom = rom;
        this.song = song;
        this.kind = kind;
        this.onset = onset;
        this.loopStart = loopStart;
        this.length = length;
    }

    /** Whether the frame numbers are given; then the file is made without measuring. */
    public boolean hasFrames() {
        return onset >= 0 && loopStart >= 0 && length > loopStart;
    }

    /** Command bytes sent on the NMI latch, at {@link Clocks#CMD0_CYCLE} and {@link Clocks#CMD1_CYCLE}. */
    public int[] commands() { return new int[] {0x07, song}; }

    /** map.tsv loop column. */
    public int mapLoop() { return kind == Kind.ONCE ? 0 : 1; }
}
