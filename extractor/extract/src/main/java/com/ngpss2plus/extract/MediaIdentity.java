/* SPDX-License-Identifier: GPL-2.0-or-later */
package com.ngpss2plus.extract;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

final class MediaIdentity {
    static final int BASE = 5, MOTION = 6;
    static final int MOTION_SIZE = 7_009_189;
    private static final String MOTION_HASH = "547b1a379705abcfcadd4269ebb7dcd33db15ec45e7602813dfe46d62ca7b9d7";

    static String display(int index, String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (index == BASE && lower.endsWith(".zip")) return "Pocket-SS2.zip";
        if (index == BASE && lower.endsWith(".7z")) return "Pocket-SS2.7z";
        return ArcadeSources.FILES[index];
    }

    static boolean motion(InputStream in) throws IOException {
        if (in == null) return false;
        MessageDigest hash;
        try { hash = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        byte[] buffer = new byte[65536];
        long count = 0;
        for (int n; (n = in.read(buffer)) != -1;) {
            if (n == 0 || (count += n) > MOTION_SIZE) return false;
            hash.update(buffer, 0, n);
        }
        if (count != MOTION_SIZE) return false;
        StringBuilder hex = new StringBuilder(64);
        for (byte b : hash.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
        return MOTION_HASH.contentEquals(hex);
    }

    private MediaIdentity() {}
}
