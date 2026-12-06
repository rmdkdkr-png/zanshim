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

/** Receives interleaved signed 16-bit stereo PCM (L,R,L,R...). */
public interface PcmSink {
    /** {@code frames} stereo frames starting at {@code lr[off]}. The array may be reused by the caller. */
    void pcm(short[] lr, int off, int frames) throws IOException;
}
