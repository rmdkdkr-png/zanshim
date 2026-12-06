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
 * Code lengths and codewords of Vorbis codebooks. Lengths come from a Huffman tree built
 * from integer weights with fixed tie-breaking; codewords follow the assignment rule of
 * the Vorbis I specification (section 3.2.1) so a decoder rebuilds the same tree from the
 * lengths alone.
 */
final class VorbisHuffman {
    private VorbisHuffman() {}

    /** Largest weight accepted; keeps the sort key (weight, index) inside a long. */
    static final long MAX_WEIGHT = 1L << 40;
    /** Most entries per book: the sort key keeps the entry index in its low 11 bits. */
    static final int MAX_ENTRIES = 2048;

    /**
     * Huffman code lengths for {@code weights} (each 1..MAX_WEIGHT), none longer than
     * {@code maxLen}. Too long codes are removed by adding a growing constant to all weights.
     */
    static int[] lengths(long[] weights, int maxLen) {
        int n = weights.length;
        if (n < 2) throw new IllegalArgumentException("codebook needs two entries");
        if (n > MAX_ENTRIES) throw new IllegalArgumentException("codebook over " + MAX_ENTRIES + " entries");
        for (long w : weights) {
            if (w < 1 || w > MAX_WEIGHT) throw new IllegalArgumentException("weight " + w);
        }
        long add = 0;
        for (;;) {
            int[] len = build(weights, add);
            int max = 0;
            for (int l : len) max = Math.max(max, l);
            if (max <= maxLen) return len;
            add = add == 0 ? 1 : add * 2;
            if (add > MAX_WEIGHT) throw new IllegalStateException("cannot limit lengths");
        }
    }

    private static int[] build(long[] w0, long add) {
        int n = w0.length;
        long[] key = new long[n];
        for (int i = 0; i < n; i++) key[i] = Math.min(MAX_WEIGHT, w0[i] + add) * MAX_ENTRIES + i;
        Arrays.sort(key);
        int[] leaf = new int[n];
        long[] leafW = new long[n];
        for (int i = 0; i < n; i++) {
            leaf[i] = (int) (key[i] % MAX_ENTRIES);
            leafW[i] = key[i] / MAX_ENTRIES;
        }
        int total = 2 * n - 1;
        int[] parent = new int[total];
        long[] innerW = new long[n - 1];
        int li = 0, ii = 0, made = 0;
        while (made < n - 1) {
            int[] pick = new int[2];
            long sum = 0;
            for (int t = 0; t < 2; t++) {
                boolean takeLeaf;
                if (li >= n) takeLeaf = false;
                else if (ii >= made) takeLeaf = true;
                else takeLeaf = leafW[li] <= innerW[ii];
                if (takeLeaf) {
                    pick[t] = leaf[li];
                    sum += leafW[li];
                    li++;
                } else {
                    pick[t] = n + ii;
                    sum += innerW[ii];
                    ii++;
                }
            }
            int node = n + made;
            innerW[made] = sum;
            parent[pick[0]] = node;
            parent[pick[1]] = node;
            made++;
        }
        int[] depth = new int[total];
        for (int id = total - 2; id >= 0; id--) depth[id] = depth[parent[id]] + 1;
        return Arrays.copyOf(depth, n);
    }

    /** Depth value of a code-tree node without any free position below it. */
    private static final int FULL = Integer.MAX_VALUE;

    /**
     * Codewords for {@code len} (0 = unused entry). The Vorbis I specification (3.2.1)
     * assigns them in entry order, each entry taking the lowest-numbered codeword of its
     * length that is still free (not a prefix of, nor prefixed by, an earlier codeword). They
     * are returned bit-reversed so that writing {@code len[i]} bits LSB first puts the first
     * tree bit first. Throws if a length finds no free codeword, or if the tree is left with
     * free positions (allowed only when exactly one entry is used).
     *
     * <p>The code tree is kept as a trie. Each node stores the depth of the shallowest free
     * position inside its subtree (a missing child at depth d is a free position at depth d);
     * an entry of length L walks down from the root, taking branch 0 whenever that side still
     * has a free position no deeper than L, else branch 1.
     */
    static int[] codewords(int[] len) {
        int n = len.length;
        int nodes = 1;
        for (int l : len) {
            if (l < 0 || l > 32) throw new IllegalArgumentException("length " + l);
            nodes += l;
        }
        int[] child0 = new int[nodes], child1 = new int[nodes], parent = new int[nodes];
        int[] depth = new int[nodes], free = new int[nodes];
        int count = 1;
        free[0] = 0;
        int[] out = new int[n];
        int used = 0;
        for (int i = 0; i < n; i++) {
            int l = len[i];
            if (l == 0) continue;
            used++;
            int node = 0;
            long code = 0;
            for (int d = 0; d < l; d++) {
                int a = child0[node], b = child1[node];
                int f0 = a == 0 ? d + 1 : free[a];
                int f1 = b == 0 ? d + 1 : free[b];
                int bit;
                if (f0 <= l) bit = 0;
                else if (f1 <= l) bit = 1;
                else throw new IllegalStateException("overpopulated tree");
                int next = bit == 0 ? a : b;
                if (next == 0) {
                    next = count++;
                    depth[next] = d + 1;
                    free[next] = d + 1;
                    parent[next] = node;
                    if (bit == 0) child0[node] = next;
                    else child1[node] = next;
                }
                code = (code << 1) | bit;
                node = next;
            }
            if (child0[node] != 0 || child1[node] != 0) throw new IllegalStateException("overpopulated tree");
            free[node] = FULL;
            while (node != 0) {
                node = parent[node];
                int d = depth[node];
                int f0 = child0[node] == 0 ? d + 1 : free[child0[node]];
                int f1 = child1[node] == 0 ? d + 1 : free[child1[node]];
                free[node] = Math.min(f0, f1);
            }
            out[i] = reverse(code, l);
        }
        if (used > 1 && free[0] != FULL) throw new IllegalStateException("underpopulated tree");
        return out;
    }

    /** The low {@code l} bits of {@code code} in reverse order. */
    private static int reverse(long code, int l) {
        long r = 0;
        for (int b = 0; b < l; b++) {
            r = (r << 1) | ((code >>> b) & 1);
        }
        return (int) r;
    }
}
