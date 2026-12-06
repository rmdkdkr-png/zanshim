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

/**
 * Streaming PCM to Ogg Vorbis encoder (class {@code VorbisEncoder}). The three header packets
 * are written by the constructor; audio pages are written while PCM arrives.
 *
 * <p>Output bytes depend only on the PCM given, the constructor arguments and the encoder
 * version constant; never on time, thread count, JIT or platform.
 */
public interface SongEncoder extends PcmSink {
    /**
     * Ends the stream. {@code totalFrames} is the length the decoder must output (the
     * granule position of the last page); it may be smaller than the frames given, so the
     * last block can be encoded from real audio that is then cut off. Flushes the last page
     * (end-of-stream flag set). No calls after this.
     */
    void finish(long totalFrames) throws IOException;

    /** Bytes written so far (headers included). */
    long bytesWritten();
}
