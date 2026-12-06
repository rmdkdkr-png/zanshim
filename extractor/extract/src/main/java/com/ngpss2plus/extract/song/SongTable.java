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

import com.ngpss2plus.extract.song.SongRecipe.Kind;
import com.ngpss2plus.extract.song.SongRecipe.Rom;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The song list: 63 files made from samsho, samsho2, samsho3 and samsho4 sound ROMs (file
 * name, ROM set, song command, kind, frame numbers), and the 80 bgm/stage rows of map.tsv that
 * point at them. The kinds are what the scenes are: ONCE for the stage intro (2E), the talk
 * before the ending (45), continue (42) and game over (46); WHOLE for the title (2D), which the
 * pack plays again from its start; LOOP for the rest. The bgm gains are set by ear (100, and 80,
 * 100, 70 for the three samsho4 songs); a stage row of a bgm file takes that file's gain.
 *
 * <p>The frame numbers of every file (first sound, loop start, length) were measured from these
 * ROMs with {@link SongMeasure}, which is integer arithmetic on runs of the sound board from
 * reset: the same ROMs give the same numbers. They are kept here so that a file is made without
 * measuring it again (measuring takes several times longer than making the file). The ROM files
 * are recognised by size and CRC-32 before anything is made, and the made files are checked by
 * size and SHA-256. Only the gain of the stage-only files ({@link #AUTO}) is measured when the
 * file is made, from the file itself.
 */
public final class SongTable {
    private SongTable() {}

    /**
     * Recipe version: raise it when a value of this table (for example frame numbers measured
     * again after a rule of {@link SongMeasure} changed) or the board output of a song changes;
     * a rule change alone changes no file made from these rows. It is part of the Vorbis comment
     * vendor string ({@link VorbisSetup#VENDOR}), so raising it changes the bytes of every file
     * and the hash table must be made again.
     */
    public static final int VERSION = 2;

    /** Gain measured from the file ({@link SongPackMaker#loudnessGain}). */
    public static final int AUTO = -1;

    /** One bgm or stage row. Loop flag and loop start come from the file's kind and frame numbers. */
    public static final class MapRow {
        public final String kind;   // "bgm" or "stage"
        public final String key;    // bank fingerprint[.track] for bgm, stage number for stage
        public final String file;
        /** Gain in percent, or {@link #AUTO}. */
        public final int gainPct;

        MapRow(String kind, String key, String file, int gainPct) {
            this.kind = kind;
            this.key = key;
            this.file = file;
            this.gainPct = gainPct;
        }
    }

    private static SongRecipe s(String file, Rom rom, int song, Kind kind, long onset, long loopStart, long length) {
        return new SongRecipe(file, rom, song, kind, onset, loopStart, length);
    }

    /**
     * File, ROM set, song command, kind, then the frame numbers as {@link SongMeasure#measure}
     * gives them for these ROMs: onset (board frame from reset that is file frame 0), loop start
     * (file frame; 0 for ONCE and WHOLE) and length (file frames).
     */
    public static final List<SongRecipe> SONGS = Collections.unmodifiableList(Arrays.asList(
        s("bgm_07_2D.ogg",  Rom.SAMSHO2,  0x2D, Kind.WHOLE, 58609,       0,  3112055),
        s("bgm_07_38.ogg",  Rom.SAMSHO2,  0x38, Kind.LOOP,  58285,  216594,  1125906),
        s("bgm_07_2E.ogg",  Rom.SAMSHO2,  0x2E, Kind.ONCE,  58287,       0,   271874),
        s("bgm_07_3B.ogg",  Rom.SAMSHO2,  0x3B, Kind.LOOP,  58775,   45439,  1814911),
        s("bgm_07_45.ogg",  Rom.SAMSHO2,  0x45, Kind.ONCE,  58229,       0,  1432262),
        s("bgm_07_44.ogg",  Rom.SAMSHO2,  0x44, Kind.LOOP,  58853, 1469915,  7663067),
        s("bgm_07_42.ogg",  Rom.SAMSHO2,  0x42, Kind.ONCE,  58181,       0,   624545),
        s("bgm_ss4_51.ogg", Rom.SAMSHO4,  0x51, Kind.LOOP,  57761, 1864597,  8017771),
        s("bgm_ss4_31.ogg", Rom.SAMSHO4,  0x31, Kind.LOOP,  58350,  128773,  4916980),
        s("bgm_07_21.ogg",  Rom.SAMSHO2,  0x21, Kind.LOOP,  58670,  544644,  5638468),
        s("bgm_07_28.ogg",  Rom.SAMSHO2,  0x28, Kind.LOOP,  58283, 1429145,  5534649),
        s("bgm_07_25.ogg",  Rom.SAMSHO2,  0x25, Kind.LOOP,  58753,  694133,  6801269),
        s("bgm_ss4_53.ogg", Rom.SAMSHO4,  0x53, Kind.LOOP,  57848,  117232,  4590421),
        s("bgm_07_31.ogg",  Rom.SAMSHO2,  0x31, Kind.LOOP,  58293, 1241529,  6363833),
        s("bgm_07_26.ogg",  Rom.SAMSHO2,  0x26, Kind.LOOP,  58396,  431447,  4394327),
        s("bgm_07_2C.ogg",  Rom.SAMSHO2,  0x2C, Kind.LOOP,  58800,  446037,  6132789),
        s("bgm_07_32.ogg",  Rom.SAMSHO2,  0x32, Kind.LOOP,  58361,  138793,  3375145),
        s("bgm_07_2B.ogg",  Rom.SAMSHO2,  0x2B, Kind.LOOP,  58230, 1416974,  4734734),
        s("bgm_07_22.ogg",  Rom.SAMSHO2,  0x22, Kind.LOOP,  58804,  220103,  4906343),
        s("bgm_07_29.ogg",  Rom.SAMSHO2,  0x29, Kind.LOOP,  58810,  310138,  7879546),
        s("bgm_07_23.ogg",  Rom.SAMSHO2,  0x23, Kind.LOOP,  58204, 1305801, 11685321),
        s("bgm_07_33.ogg",  Rom.SAMSHO2,  0x33, Kind.LOOP,  58827, 1176392,  4770632),
        s("bgm_07_24.ogg",  Rom.SAMSHO2,  0x24, Kind.LOOP,  58169,   92475,  5120315),
        s("bgm_07_27.ogg",  Rom.SAMSHO2,  0x27, Kind.LOOP,  58846, 1209137,  4950833),
        s("bgm_07_46.ogg",  Rom.SAMSHO2,  0x46, Kind.ONCE,  58236,       0,   153861),
        s("stg_ss1_21.ogg", Rom.SAMSHO,   0x21, Kind.LOOP,  58229,  277092,  6821588),
        s("stg_ss1_42.ogg", Rom.SAMSHO,   0x42, Kind.LOOP,  58216,  466811,  4116347),
        s("stg_ss1_41.ogg", Rom.SAMSHO,   0x41, Kind.LOOP,  58151, 1936888,  5600568),
        s("stg_ss1_40.ogg", Rom.SAMSHO,   0x40, Kind.LOOP,  58208,  703283,  4117811),
        s("stg_ss1_25.ogg", Rom.SAMSHO,   0x25, Kind.LOOP,  58277, 1821106,  5138866),
        s("stg_ss1_22.ogg", Rom.SAMSHO,   0x22, Kind.LOOP,  58249,  235303,  5689239),
        s("stg_ss1_44.ogg", Rom.SAMSHO,   0x44, Kind.LOOP,  58277,  186163,  3565363),
        s("stg_ss1_23.ogg", Rom.SAMSHO,   0x23, Kind.LOOP,  58057,  735842,  6142562),
        s("stg_ss1_28.ogg", Rom.SAMSHO,   0x28, Kind.LOOP,  58361, 1706302,  5134654),
        s("stg_ss1_24.ogg", Rom.SAMSHO,   0x24, Kind.LOOP,  58057,  253610,  3179690),
        s("stg_ss1_43.ogg", Rom.SAMSHO,   0x43, Kind.LOOP,  58217,  109117,  3598909),
        s("stg_ss1_45.ogg", Rom.SAMSHO,   0x45, Kind.LOOP,  58232,  114353,  2823857),
        s("stg_ss1_2A.ogg", Rom.SAMSHO,   0x2A, Kind.LOOP,  58236,   37982,   521822),
        s("stg_ss2_30.ogg", Rom.SAMSHO2,  0x30, Kind.LOOP,  58745,  582791,  3673223),
        s("stg_ss2_34.ogg", Rom.SAMSHO2,  0x34, Kind.LOOP,  58367,  906394,  4398458),
        s("stg_ss2_2A.ogg", Rom.SAMSHO2,  0x2A, Kind.LOOP,  58352,  454508,  6637868),
        s("stg_ss3_21.ogg", Rom.SAMSHO3,  0x21, Kind.LOOP,  58583,  429677,  7028333),
        s("stg_ss3_24.ogg", Rom.SAMSHO3,  0x24, Kind.LOOP,  58255,  314104,  5556088),
        s("stg_ss3_2B.ogg", Rom.SAMSHO3,  0x2B, Kind.LOOP,  58448,  122384,  4266512),
        s("stg_ss3_27.ogg", Rom.SAMSHO3,  0x27, Kind.LOOP,  58238,  134306,  5305362),
        s("stg_ss3_23.ogg", Rom.SAMSHO3,  0x23, Kind.LOOP,  58226, 1953739,  5818315),
        s("stg_ss3_26.ogg", Rom.SAMSHO3,  0x26, Kind.LOOP,  58802,  707120,  5160288),
        s("stg_ss3_22.ogg", Rom.SAMSHO3,  0x22, Kind.LOOP,  58733, 1300765,  9825565),
        s("stg_ss3_25.ogg", Rom.SAMSHO3,  0x25, Kind.LOOP,  58156,  502599,  5433159),
        s("stg_ss3_28.ogg", Rom.SAMSHO3,  0x28, Kind.LOOP,  58283, 1025967,  5660847),
        s("stg_ss3_2A.ogg", Rom.SAMSHO3,  0x2A, Kind.LOOP,  58262,  205309,  7214749),
        s("stg_ss3_29.ogg", Rom.SAMSHO3,  0x29, Kind.LOOP,  58573, 4981857, 11347041),
        s("stg_ss3_2D.ogg", Rom.SAMSHO3,  0x2D, Kind.LOOP,  58463,  120784,  4367824),
        s("stg_ss3_2C.ogg", Rom.SAMSHO3,  0x2C, Kind.LOOP,  58176,  196727,  5014007),
        s("stg_ss3_2E.ogg", Rom.SAMSHO3,  0x2E, Kind.LOOP,  58235,  182413,  5727373),
        s("stg_ss4_27.ogg", Rom.SAMSHO4,  0x27, Kind.LOOP,  57631,  166943,  6002102),
        s("stg_ss4_36.ogg", Rom.SAMSHO4,  0x36, Kind.LOOP,  58008, 2286614,  7532363),
        s("stg_ss4_35.ogg", Rom.SAMSHO4,  0x35, Kind.LOOP,  58008, 1638561,  6884643),
        s("stg_ss4_25.ogg", Rom.SAMSHO4,  0x25, Kind.LOOP,  58184,  633044,  2702306),
        s("stg_ss4_28.ogg", Rom.SAMSHO4,  0x28, Kind.LOOP,  57647,  446204,  3401912),
        s("stg_ss4_34.ogg", Rom.SAMSHO4,  0x34, Kind.LOOP,  58023,  360338,  3379982),
        s("stg_ss4_26.ogg", Rom.SAMSHO4,  0x26, Kind.LOOP,  57630,  648201,  7841667),
        s("stg_ss4_32.ogg", Rom.SAMSHO4,  0x32, Kind.LOOP,  57422, 5474087, 10015541)
    ));

    public static final List<MapRow> ROWS = Collections.unmodifiableList(Arrays.asList(
        new MapRow("bgm", "ACCC61DB", "bgm_07_2D.ogg", 100),
        new MapRow("bgm", "CA2310ED", "bgm_07_38.ogg", 100),
        new MapRow("bgm", "9B3CF6E4", "bgm_07_2E.ogg", 100),
        new MapRow("bgm", "6276B6EC", "bgm_07_3B.ogg", 100),
        new MapRow("bgm", "6AFBF1DB", "bgm_07_45.ogg", 100),
        new MapRow("bgm", "E5EFF3F0", "bgm_07_44.ogg", 100),
        new MapRow("bgm", "C442B6AF", "bgm_07_42.ogg", 100),
        new MapRow("bgm", "34ACD778", "bgm_ss4_51.ogg", 80),
        new MapRow("bgm", "1F160907", "bgm_ss4_31.ogg", 100),
        new MapRow("bgm", "82A32634", "bgm_07_21.ogg", 100),
        new MapRow("bgm", "1D26891B", "bgm_07_28.ogg", 100),
        new MapRow("bgm", "FAA3E44D", "bgm_07_25.ogg", 100),
        new MapRow("bgm", "107F37A4", "bgm_ss4_53.ogg", 70),
        new MapRow("bgm", "FAC762E6", "bgm_07_31.ogg", 100),
        new MapRow("bgm", "EE96007A", "bgm_07_26.ogg", 100),
        new MapRow("bgm", "D6AB0025", "bgm_07_2C.ogg", 100),
        new MapRow("bgm", "542317ED", "bgm_07_32.ogg", 100),
        new MapRow("bgm", "E392CEC1", "bgm_07_2B.ogg", 100),
        new MapRow("bgm", "E6D4C901", "bgm_07_22.ogg", 100),
        new MapRow("bgm", "7616A80A", "bgm_07_29.ogg", 100),
        new MapRow("bgm", "E0B25DFA", "bgm_07_23.ogg", 100),
        new MapRow("bgm", "5F23C924", "bgm_07_33.ogg", 100),
        new MapRow("bgm", "E92FA87B", "bgm_07_24.ogg", 100),
        new MapRow("bgm", "07DDC0DE", "bgm_07_27.ogg", 100),
        new MapRow("bgm", "C442B6AF.1", "bgm_07_46.ogg", 100),
        new MapRow("stage", "21", "stg_ss1_21.ogg", AUTO),
        new MapRow("stage", "22", "stg_ss1_42.ogg", AUTO),
        new MapRow("stage", "23", "stg_ss1_41.ogg", AUTO),
        new MapRow("stage", "24", "stg_ss1_40.ogg", AUTO),
        new MapRow("stage", "25", "stg_ss1_25.ogg", AUTO),
        new MapRow("stage", "26", "stg_ss1_22.ogg", AUTO),
        new MapRow("stage", "27", "stg_ss1_44.ogg", AUTO),
        new MapRow("stage", "28", "stg_ss1_23.ogg", AUTO),
        new MapRow("stage", "29", "stg_ss1_28.ogg", AUTO),
        new MapRow("stage", "30", "stg_ss1_24.ogg", AUTO),
        new MapRow("stage", "31", "stg_ss1_43.ogg", AUTO),
        new MapRow("stage", "32", "stg_ss1_45.ogg", AUTO),
        new MapRow("stage", "33", "stg_ss1_2A.ogg", AUTO),
        new MapRow("stage", "34", "bgm_07_21.ogg", 100),
        new MapRow("stage", "35", "bgm_07_25.ogg", 100),
        new MapRow("stage", "36", "bgm_07_31.ogg", 100),
        new MapRow("stage", "37", "bgm_07_26.ogg", 100),
        new MapRow("stage", "38", "bgm_07_2B.ogg", 100),
        new MapRow("stage", "39", "bgm_07_22.ogg", 100),
        new MapRow("stage", "40", "stg_ss2_30.ogg", AUTO),
        new MapRow("stage", "41", "bgm_07_2C.ogg", 100),
        new MapRow("stage", "42", "bgm_07_23.ogg", 100),
        new MapRow("stage", "43", "bgm_07_29.ogg", 100),
        new MapRow("stage", "44", "bgm_07_32.ogg", 100),
        new MapRow("stage", "45", "bgm_07_28.ogg", 100),
        new MapRow("stage", "46", "stg_ss2_34.ogg", AUTO),
        new MapRow("stage", "47", "bgm_07_33.ogg", 100),
        new MapRow("stage", "48", "stg_ss2_2A.ogg", AUTO),
        new MapRow("stage", "49", "bgm_07_24.ogg", 100),
        new MapRow("stage", "50", "bgm_07_27.ogg", 100),
        new MapRow("stage", "51", "stg_ss3_21.ogg", AUTO),
        new MapRow("stage", "52", "stg_ss3_24.ogg", AUTO),
        new MapRow("stage", "53", "stg_ss3_2B.ogg", AUTO),
        new MapRow("stage", "54", "stg_ss3_27.ogg", AUTO),
        new MapRow("stage", "55", "stg_ss3_23.ogg", AUTO),
        new MapRow("stage", "56", "stg_ss3_26.ogg", AUTO),
        new MapRow("stage", "57", "stg_ss3_22.ogg", AUTO),
        new MapRow("stage", "58", "stg_ss3_25.ogg", AUTO),
        new MapRow("stage", "59", "stg_ss3_28.ogg", AUTO),
        new MapRow("stage", "60", "stg_ss3_2A.ogg", AUTO),
        new MapRow("stage", "61", "stg_ss3_29.ogg", AUTO),
        new MapRow("stage", "62", "stg_ss3_2D.ogg", AUTO),
        new MapRow("stage", "63", "stg_ss3_2C.ogg", AUTO),
        new MapRow("stage", "64", "stg_ss3_2E.ogg", AUTO),
        new MapRow("stage", "65", "stg_ss3_2E.ogg", AUTO),
        new MapRow("stage", "66", "stg_ss4_27.ogg", AUTO),
        new MapRow("stage", "67", "stg_ss4_36.ogg", AUTO),
        new MapRow("stage", "68", "stg_ss4_35.ogg", AUTO),
        new MapRow("stage", "69", "stg_ss4_27.ogg", AUTO),
        new MapRow("stage", "70", "stg_ss4_25.ogg", AUTO),
        new MapRow("stage", "71", "stg_ss4_28.ogg", AUTO),
        new MapRow("stage", "72", "stg_ss4_34.ogg", AUTO),
        new MapRow("stage", "73", "stg_ss4_26.ogg", AUTO),
        new MapRow("stage", "74", "stg_ss4_27.ogg", AUTO),
        new MapRow("stage", "75", "stg_ss4_32.ogg", AUTO)
    ));

    public static SongRecipe byFile(String file) {
        for (SongRecipe r : SONGS) if (r.file.equals(file)) return r;
        return null;
    }
}
