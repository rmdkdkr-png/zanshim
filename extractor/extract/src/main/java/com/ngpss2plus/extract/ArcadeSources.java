/* SPDX-License-Identifier: GPL-2.0-or-later */
package com.ngpss2plus.extract;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** A device scan shares only ROM files recognised by the game chip table.
 * Each grant identifies an immutable file location; rescanning never retargets a player's grant. */
final class ArcadeSources {
    static final String[] FILES = {"samsho.zip", "samsho2.zip", "samsho3.zip", "samsho4.zip", "samsh5sp.zip", "Samurai Shodown! 2.ngc", "Zanshim-Motion-98.zmp"};
    static final String[] LABELS = {"사쇼 1 · 무대 13곳", "사쇼 2 · 무대 17곳", "사쇼 3 · 무대 15곳",
            "사쇼 4 · 무대 10곳", "제로 스페셜 · 무대 12곳", "사무라이 쇼다운! 2 (NGPC 본롬)", "모션팩 (선택)"};
    private static final String PREFS = "zanshim-arcade-sources";
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, 0); }

    static boolean isDeviceUri(Uri uri) {
        List<String> segments = uri.getPathSegments();
        return PackProvider.AUTHORITY.equals(uri.getAuthority()) && segments.size() == 3
                && segments.get(0).equals("arcade") && (Arrays.asList(FILES).contains(segments.get(2)) || segments.get(2).equals("Pocket-SS2.zip") || segments.get(2).equals("Pocket-SS2.7z"));
    }

    private static File target(Context c, Uri uri) throws FileNotFoundException {
        if (!isDeviceUri(uri)) throw new FileNotFoundException();
        String id = uri.getPathSegments().get(1);
        if (!uri.getLastPathSegment().equals(prefs(c).getString("name-" + id, null)))
            throw new FileNotFoundException();
        String path = prefs(c).getString("file-" + id, null);
        if (path != null) try {
            File file = new File(path);
            if (file.getCanonicalPath().equals(path) && file.isFile() && file.canRead()) return file;
        } catch (IOException ignored) { }
        throw new FileNotFoundException();
    }

    private static Uri document(Context c, Uri uri) {
        if (!isDeviceUri(uri)) return null;
        String id = uri.getPathSegments().get(1);
        if (!uri.getLastPathSegment().equals(prefs(c).getString("name-" + id, null))) return null;
        String doc = prefs(c).getString("doc-" + id, null);
        return doc == null ? null : Uri.parse(doc);
    }

    static ParcelFileDescriptor open(Context c, Uri uri) throws FileNotFoundException {
        Uri doc = document(c, uri);
        if (doc != null) return c.getContentResolver().openFileDescriptor(doc, "r");
        return ParcelFileDescriptor.open(target(c, uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    static Cursor query(Context c, Uri uri, String[] projection) {
        String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor rows = new MatrixCursor(cols);
        try {
            Uri doc = document(c, uri);
            if (doc != null) {
                try (Cursor src = c.getContentResolver().query(doc, cols, null, null, null)) {
                    if (src != null && src.moveToFirst()) {
                        MatrixCursor.RowBuilder row = rows.newRow();
                        for (String col : cols) {
                            int i = src.getColumnIndex(col);
                            if (OpenableColumns.DISPLAY_NAME.equals(col)) row.add(uri.getLastPathSegment());
                            else if (i >= 0 && !src.isNull(i) && src.getType(i) == Cursor.FIELD_TYPE_INTEGER) row.add(src.getLong(i));
                            else row.add(null);
                        }
                    }
                }
                return rows;
            }
            File file = target(c, uri);
            MatrixCursor.RowBuilder row = rows.newRow();
            for (String col : cols) {
                if (OpenableColumns.DISPLAY_NAME.equals(col)) row.add(uri.getLastPathSegment());
                else if (OpenableColumns.SIZE.equals(col)) row.add(file.length());
                else if (Document.COLUMN_LAST_MODIFIED.equals(col)) row.add(file.lastModified());
                else row.add(null);
            }
        } catch (FileNotFoundException ignored) { }
        return rows;
    }

    private ArcadeSources() {}
}
