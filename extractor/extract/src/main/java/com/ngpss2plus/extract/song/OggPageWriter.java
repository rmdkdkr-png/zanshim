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

import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;

/**
 * Ogg page writer for one logical stream (RFC 3533). Packets are laced into pages; a page
 * is closed when its body reaches {@link #PAGE_BODY} bytes or the next packet would need
 * more than 255 lacing values. The page that holds the last packet is written only by
 * {@link #finish} so it can carry the end-of-stream flag. CRC: polynomial 0x04C11DB7,
 * initial value 0, no reflection, no final xor, computed with the CRC field zeroed.
 */
final class OggPageWriter {
    static final int PAGE_BODY = 4096;

    private static final int[] CRC = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int r = i << 24;
            for (int b = 0; b < 8; b++) r = (r & 0x80000000) != 0 ? (r << 1) ^ 0x04C11DB7 : r << 1;
            CRC[i] = r;
        }
    }

    static int crc(byte[] b, int off, int len) {
        int c = 0;
        for (int i = 0; i < len; i++) c = (c << 8) ^ CRC[((c >>> 24) ^ b[off + i]) & 0xFF];
        return c;
    }

    private final OutputStream out;
    private final int serial;
    private int seq;
    private long bytes;

    private final int[] lace = new int[255];
    private int laceCount;
    private byte[] body = new byte[PAGE_BODY + 512];
    private int bodyLen;
    private long granule = -1;
    private boolean continued;
    private boolean bos = true;

    OggPageWriter(OutputStream out, int serial) {
        this.out = out;
        this.serial = serial;
    }

    long bytesWritten() {
        return bytes;
    }

    /**
     * Adds a packet that ends at {@code granuleEnd}. When {@code ownPage} is true the
     * packet goes on a fresh page and that page is closed after it (header packets).
     */
    void packet(byte[] p, long granuleEnd, boolean ownPage) throws IOException {
        if (ownPage && laceCount > 0) flush(false);
        int need = p.length / 255 + 1;
        if (laceCount > 0 && (laceCount + need > 255 || bodyLen >= PAGE_BODY)) flush(false);
        int pos = 0;
        for (;;) {
            int left = p.length - pos;
            int room = 255 - laceCount;
            int full = left / 255;
            if (full < room) {
                for (int i = 0; i < full; i++) lace[laceCount++] = 255;
                lace[laceCount++] = left % 255;
                append(p, pos, left);
                granule = granuleEnd;
                break;
            }
            // the packet continues on the next page
            for (int i = 0; i < room; i++) lace[laceCount++] = 255;
            append(p, pos, room * 255);
            pos += room * 255;
            flush(false);
            continued = true;
        }
        if (ownPage) flush(false);
    }

    /** Closes the open page, if any (the first audio packet must start a new page). */
    void closePage() throws IOException {
        if (laceCount > 0) flush(false);
    }

    private void append(byte[] p, int off, int len) {
        if (bodyLen + len > body.length) body = Arrays.copyOf(body, Math.max(body.length * 2, bodyLen + len));
        System.arraycopy(p, off, body, bodyLen, len);
        bodyLen += len;
    }

    /** Writes the last page with the end-of-stream flag and granule {@code lastGranule}. */
    void finish(long lastGranule) throws IOException {
        granule = lastGranule;
        flush(true);
        out.flush();
    }

    private void flush(boolean eos) throws IOException {
        int hl = 27 + laceCount;
        byte[] pg = new byte[hl + bodyLen];
        pg[0] = 'O';
        pg[1] = 'g';
        pg[2] = 'g';
        pg[3] = 'S';
        pg[4] = 0;
        int flags = (continued ? 1 : 0) | (bos ? 2 : 0) | (eos ? 4 : 0);
        pg[5] = (byte) flags;
        long g = granule;
        for (int i = 0; i < 8; i++) pg[6 + i] = (byte) (g >>> (8 * i));
        for (int i = 0; i < 4; i++) pg[14 + i] = (byte) (serial >>> (8 * i));
        for (int i = 0; i < 4; i++) pg[18 + i] = (byte) (seq >>> (8 * i));
        pg[26] = (byte) laceCount;
        for (int i = 0; i < laceCount; i++) pg[27 + i] = (byte) lace[i];
        System.arraycopy(body, 0, pg, hl, bodyLen);
        int c = crc(pg, 0, pg.length);
        for (int i = 0; i < 4; i++) pg[22 + i] = (byte) (c >>> (8 * i));
        out.write(pg);
        bytes += pg.length;
        seq++;
        laceCount = 0;
        bodyLen = 0;
        granule = -1;
        continued = false;
        bos = false;
    }
}
