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

import java.nio.charset.StandardCharsets;

/**
 * Fixed stream configuration of the song encoder and its three header packets.
 *
 * <ul>
 *   <li>Two channels, one block size 2048 (blocksize_0 = blocksize_1), one mode, blockflag 0.
 *   <li>Floor 1: 25 posts, multiplier 2 (range 128), one scalar codebook for all posts.
 *   <li>Residue 2 over the interleaved pair (magnitude, angle), bins 0..735, partitions of
 *       16 values, 7 classes by the largest value: 0, 1 (4-D book), 2, 4, 8, 16 (2-D books)
 *       and an escape class (coarse book of steps of 33, then the 16 book).
 *   <li>Mapping 0: one submap, one coupling step (magnitude 0, angle 1).
 * </ul>
 * Code lengths come from fixed parametric models (geometric / Laplacian weights built with
 * StrictMath; the few parameters were fitted to symbol counts of test material), so the
 * setup header is the same bytes everywhere.
 */
final class VorbisSetup {
    static final int CHANNELS = 2;
    static final int BLOCK_LOG2 = 11;
    static final int BINS = 1024;
    /** Bins carried by the residue; bin width is rate/2048, so 736 bins = 19.97 kHz at 55555 Hz. */
    static final int CODED_BINS = 736;

    static final int FLOOR_MULT = 2;
    static final int FLOOR_RANGE = 128;
    static final int FLOOR_YBITS = 7;
    static final int FLOOR_RANGEBITS = 10;
    /** Floor posts in frequency order (bins); 0 and 1024 are the two implicit end posts. */
    static final int[] POSTS = {0, 2, 4, 7, 10, 14, 19, 25, 32, 41, 52, 64, 80, 100, 124, 152,
        186, 228, 280, 340, 412, 496, 600, 736, 1024};

    static final int PART = 16;
    static final int CLASSES = 7;
    /** Largest |value| each residue class can carry. */
    static final int[] CLASS_MAX = {0, 1, 2, 4, 8, 16, 511};
    /** Lattice step of the escape (coarse) book: values 33*a + b, |a| <= 15, |b| <= 16. */
    static final int COARSE_STEP = 33;

    /**
     * Vendor string of the comment header: recipe version . encoder version, so raising
     * {@link SongTable#VERSION} or {@link VorbisEncoder#VERSION} changes the bytes of every file.
     */
    static final String VENDOR = "NGP SS2 Plus song " + SongTable.VERSION + "." + VorbisEncoder.VERSION;
    /** CRC-32 of the default setup packet (all code lengths) on the PC JVM (see {@link TableCheck}). */
    static final long SETUP_CRC = 0x730F433EL;

    /** Parameters of the code length models. */
    static final class Model {
        double floorZero = 0.53;
        double floorDecay = 0.1522;
        double[] classWeight = {0.2614, 0.5052, 0.1071, 0.0374, 0.0323, 0.0315, 0.0251};
        double classSame = 1.864;
        /**
         * Lattice books B1 (4-D), B2, B4, B8, B16 and the coarse book: weight of the point is
         * exp(-d0 |m| - d1 |a|) over its (magnitude, angle) values, times z when all are 0.
         * Rows are {d0, d1, z}.
         */
        double[][] lattice = {{0.6623, 1.6399, 9.313}, {0.2399, 0.8144, 8.0}, {0.3063, 0.6378, 11.314},
            {0.3912, 1.5004, 2.0}, {0.1471, 0.3912, 8.0}, {1.9159, 3.1238, 2.0}};
        int maxLen = 20;
    }

    /** One codebook: lengths, codewords (bit-reversed) and the optional lattice. */
    static final class Book {
        final int dim, entries;
        final int[] len, code;
        /** Lattice half width R (values -R..R times step), or -1 for a scalar book. */
        final int r, step;

        Book(int dim, int[] len, int r, int step) {
            this.dim = dim;
            this.entries = len.length;
            this.len = len;
            this.code = VorbisHuffman.codewords(len);
            this.r = r;
            this.step = step;
        }

        void put(VorbisBits b, int entry) {
            b.write(code[entry] & 0xFFFFFFFFL, len[entry]);
        }

        /** Entry of the 2-D lattice point (a, b), both in -r..r. */
        int entry(int a, int b) {
            return (a + r) + (b + r) * (2 * r + 1);
        }

        int bits(int a, int b) {
            return len[entry(a, b)];
        }

        /** Entry of a 4-D lattice point, values in -r..r, first value in the lowest digit. */
        int entry4(int a, int b, int c, int d) {
            int l = 2 * r + 1;
            return (a + r) + l * ((b + r) + l * ((c + r) + l * (d + r)));
        }

        void writeConfig(VorbisBits b) {
            b.write(0x564342, 24);
            b.write(dim, 16);
            b.write(entries, 24);
            b.write(0, 1); // not ordered
            b.write(0, 1); // not sparse
            for (int l : len) b.write(l - 1, 5);
            if (r < 0) {
                b.write(0, 4);
                return;
            }
            b.write(1, 4);
            b.write(float32(-r * step), 32);
            b.write(float32(step), 32);
            int vb = VorbisBits.ilog(2 * r);
            b.write(vb - 1, 4);
            b.write(0, 1); // sequence_p
            for (int j = 0; j <= 2 * r; j++) b.write(j, vb);
        }
    }

    static final VorbisSetup DEFAULT = new VorbisSetup(new Model());

    static {
        TableCheck.verify("VorbisSetup", SETUP_CRC, DEFAULT.setupPacket);
    }

    /** Floor post X values in header order: 0, 1024, then coarse to fine. */
    final int[] xlist;
    /** For header index i >= 2: header indices of the low and high neighbours. */
    final int[] lo, hi;
    /** Header indices sorted by X. */
    final int[] sorted;
    /** Index into {@link #POSTS} of each header index. */
    final int[] postOf;

    final Book floorBook, classBook;
    /** Residue books: B1, B2, B4, B8, B16, coarse. */
    final Book[] res;
    /** Book of class c in pass 0 and pass 1 (null = none). */
    final Book[][] classBooks;
    private final byte[] setupPacket;

    VorbisSetup(Model m) {
        int np = POSTS.length;
        xlist = new int[np];
        postOf = new int[np];
        xlist[0] = 0;
        postOf[0] = 0;
        xlist[1] = 1024;
        postOf[1] = np - 1;
        int k = 2;
        // the top coded post first, then midpoints breadth first
        xlist[k] = POSTS[np - 2];
        postOf[k++] = np - 2;
        int[] qlo = new int[4 * np], qhi = new int[4 * np];
        int qh = 0, qt = 0;
        qlo[qt] = 1;
        qhi[qt++] = np - 3;
        while (qh < qt) {
            int a = qlo[qh], z = qhi[qh++];
            if (a > z) continue;
            int mid = (a + z) >>> 1;
            xlist[k] = POSTS[mid];
            postOf[k++] = mid;
            qlo[qt] = a;
            qhi[qt++] = mid - 1;
            qlo[qt] = mid + 1;
            qhi[qt++] = z;
        }
        if (k != np) throw new IllegalStateException("posts");
        lo = new int[np];
        hi = new int[np];
        for (int i = 2; i < np; i++) {
            int bl = -1, bh = -1;
            for (int j = 0; j < i; j++) {
                if (xlist[j] < xlist[i] && (bl < 0 || xlist[j] > xlist[bl])) bl = j;
                if (xlist[j] > xlist[i] && (bh < 0 || xlist[j] < xlist[bh])) bh = j;
            }
            lo[i] = bl;
            hi[i] = bh;
        }
        sorted = new int[np];
        for (int i = 0; i < np; i++) sorted[postOf[i]] = i;

        floorBook = new Book(1, lengths(floorWeights(m), m.maxLen), -1, 0);
        classBook = new Book(2, lengths(classWeights(m), m.maxLen), -1, 0);
        res = new Book[6];
        int[] rr = {1, 2, 4, 8, 16, 15};
        res[0] = new Book(4, lengths(lattice4Weights(m.lattice[0]), m.maxLen), 1, 1);
        for (int i = 1; i < 6; i++) {
            res[i] = new Book(2, lengths(latticeWeights(rr[i], m.lattice[i]), m.maxLen), rr[i], i == 5 ? COARSE_STEP : 1);
        }
        classBooks = new Book[CLASSES][2];
        for (int c = 1; c <= 5; c++) classBooks[c][0] = res[c - 1];
        classBooks[6][0] = res[5];
        classBooks[6][1] = res[4];
        setupPacket = buildSetup();
    }

    private static int[] lengths(double[] p, int maxLen) {
        double max = 0;
        for (double v : p) max = Math.max(max, v);
        long[] w = new long[p.length];
        for (int i = 0; i < p.length; i++) {
            w[i] = Math.max(1L, (long) StrictMath.floor(p[i] / max * (double) VorbisHuffman.MAX_WEIGHT + 0.5));
        }
        return VorbisHuffman.lengths(w, maxLen);
    }

    private static double[] floorWeights(Model m) {
        double[] p = new double[FLOOR_RANGE];
        p[0] = m.floorZero;
        double s = 0;
        for (int v = 1; v < FLOOR_RANGE; v++) {
            p[v] = StrictMath.exp(-m.floorDecay * v);
            s += p[v];
        }
        for (int v = 1; v < FLOOR_RANGE; v++) p[v] = p[v] / s * (1.0 - m.floorZero);
        return p;
    }

    private static double[] classWeights(Model m) {
        double[] p = new double[CLASSES * CLASSES];
        for (int a = 0; a < CLASSES; a++) {
            for (int b = 0; b < CLASSES; b++) {
                p[a * CLASSES + b] = m.classWeight[a] * m.classWeight[b] * (a == b ? m.classSame : 1.0);
            }
        }
        return p;
    }

    /** 4-D book of values -1..1 over (m, a, m, a): exp(-d0 (|v0|+|v2|) - d1 (|v1|+|v3|)), z for all zero. */
    static double[] lattice4Weights(double[] d) {
        double[] p = new double[81];
        for (int e = 0; e < 81; e++) {
            int x = e, s0 = 0, s1 = 0;
            for (int i = 0; i < 4; i++) {
                int v = x % 3 - 1;
                x /= 3;
                if ((i & 1) == 0) s0 += Math.abs(v);
                else s1 += Math.abs(v);
            }
            double w = StrictMath.exp(-d[0] * s0 - d[1] * s1);
            p[e] = s0 + s1 == 0 ? w * d[2] : w;
        }
        return p;
    }

    static double[] latticeWeights(int r, double[] d) {
        int l = 2 * r + 1;
        double[] p = new double[l * l];
        for (int b = 0; b < l; b++) {
            for (int a = 0; a < l; a++) {
                double v = StrictMath.exp(-d[0] * Math.abs(a - r) - d[1] * Math.abs(b - r));
                p[a + b * l] = a == r && b == r ? v * d[2] : v;
            }
        }
        return p;
    }

    /** Vorbis float32 of a small integer (mantissa = |v|, exponent bias 788). */
    static long float32(int v) {
        if (v == 0) return 0;
        long s = v < 0 ? 0x80000000L : 0;
        return s | (788L << 21) | Math.abs(v);
    }

    static byte[] identification(int rate) {
        VorbisBits b = new VorbisBits(64);
        b.write(1, 8);
        b.writeBytes("vorbis".getBytes(StandardCharsets.US_ASCII));
        b.write(0, 32);
        b.write(CHANNELS, 8);
        b.write(rate & 0xFFFFFFFFL, 32);
        b.write(0, 32);
        b.write(0, 32);
        b.write(0, 32);
        b.write(BLOCK_LOG2, 4);
        b.write(BLOCK_LOG2, 4);
        b.write(1, 1);
        return b.toBytes();
    }

    static byte[] comment() {
        VorbisBits b = new VorbisBits(64);
        b.write(3, 8);
        b.writeBytes("vorbis".getBytes(StandardCharsets.US_ASCII));
        byte[] v = VENDOR.getBytes(StandardCharsets.US_ASCII);
        b.write(v.length, 32);
        b.writeBytes(v);
        b.write(0, 32);
        b.write(1, 1);
        return b.toBytes();
    }

    byte[] setup() {
        return setupPacket.clone();
    }

    private byte[] buildSetup() {
        VorbisBits b = new VorbisBits(8192);
        b.write(5, 8);
        b.writeBytes("vorbis".getBytes(StandardCharsets.US_ASCII));
        Book[] books = {floorBook, classBook, res[0], res[1], res[2], res[3], res[4], res[5]};
        b.write(books.length - 1, 8);
        for (Book k : books) k.writeConfig(b);
        // time domain transforms: one placeholder of type 0
        b.write(0, 6);
        b.write(0, 16);
        // floors: one of type 1
        b.write(0, 6);
        b.write(1, 16);
        int parts = POSTS.length - 2;
        b.write(parts, 5);
        for (int i = 0; i < parts; i++) b.write(0, 4);
        b.write(0, 3); // class 0: dimension 1
        b.write(0, 2); // no subclasses
        b.write(0 + 1, 8); // subclass book 0 = codebook 0
        b.write(FLOOR_MULT - 1, 2);
        b.write(FLOOR_RANGEBITS, 4);
        for (int i = 2; i < xlist.length; i++) b.write(xlist[i], FLOOR_RANGEBITS);
        // residues: one of type 2
        b.write(0, 6);
        b.write(2, 16);
        b.write(0, 24);
        b.write(2 * CODED_BINS, 24);
        b.write(PART - 1, 24);
        b.write(CLASSES - 1, 6);
        b.write(1, 8);
        int[] cascade = new int[CLASSES];
        for (int c = 0; c < CLASSES; c++) {
            for (int p = 0; p < 2; p++) if (classBooks[c][p] != null) cascade[c] |= 1 << p;
            b.write(cascade[c] & 7, 3);
            b.write(0, 1);
        }
        for (int c = 0; c < CLASSES; c++) {
            for (int p = 0; p < 2; p++) {
                if (classBooks[c][p] != null) b.write(bookIndex(classBooks[c][p]), 8);
            }
        }
        // mappings: one of type 0, one submap, one coupling step
        b.write(0, 6);
        b.write(0, 16);
        b.write(0, 1);
        b.write(1, 1);
        b.write(0, 8);
        b.write(0, 1); // magnitude channel 0
        b.write(1, 1); // angle channel 1
        b.write(0, 2);
        b.write(0, 8);
        b.write(0, 8);
        b.write(0, 8);
        // modes: one, short block flag, mapping 0
        b.write(0, 6);
        b.write(0, 1);
        b.write(0, 16);
        b.write(0, 16);
        b.write(0, 8);
        b.write(1, 1);
        return b.toBytes();
    }

    private int bookIndex(Book k) {
        if (k == floorBook) return 0;
        if (k == classBook) return 1;
        for (int i = 0; i < res.length; i++) if (res[i] == k) return 2 + i;
        throw new IllegalArgumentException();
    }
}
