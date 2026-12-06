/* 2026-12-06: Updated for the Zanshim R37 optional sound pack. */
package com.ngpss2plus.extract;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Log;
import com.ngpss2plus.extract.snd.SndPacks;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Set;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.List;

/**
 * 만든 팩 하나(캐시의 ngpss2plus-pack.zip)만 읽기 전용으로 내주는 제공자.
 * exported=false · grantUriPermissions=true — 이 앱이 인텐트로 읽기 허락을 준 앱(NGP SS2 Plus)만 읽는다.
 */
public final class PackProvider extends ContentProvider {
    public static final String AUTHORITY = "com.ngpss2plus.extract.files";
    static final Uri FULL_PACK_SOUNDS = new Uri.Builder().scheme("content").authority(AUTHORITY)
            .appendPath("sounds-from-full-pack").appendPath(PackFile.NAME).build();

    static Uri preferredSounds(Context context) {
        File sounds = file(context, true), full = file(context, false);
        if (!sounds.isFile() || full.lastModified() > sounds.lastModified()) {
            Set<String> groups = PackFile.contents(full);
            if (groups.contains(SndPacks.SS2) || groups.contains(SndPacks.SS4)) return FULL_PACK_SOUNDS;
        }
        return sounds.isFile() ? uri(true) : null;
    }

    public static Uri uri(boolean shortSounds) {
        Uri.Builder path = new Uri.Builder().scheme("content").authority(AUTHORITY);
        if (shortSounds) path.appendPath("zanshim");
        return path.appendPath(PackFile.NAME).build();
    }

    public static File file(Context context, boolean shortSounds) {
        return new File(new File(context.getCacheDir(), shortSounds ? "zanshim-pack" : "pack"), PackFile.NAME);
    }

    @Override public boolean onCreate() { return true; }

    private boolean ours(Uri uri) {
        List<String> seg = uri.getPathSegments();
        return (seg.size() == 1 && PackFile.NAME.equals(seg.get(0)))
                || (seg.size() == 2 && "zanshim".equals(seg.get(0)) && PackFile.NAME.equals(seg.get(1)));
    }

    private File target(Uri uri) throws FileNotFoundException {
        File f = ours(uri) ? file(getContext(), uri.getPathSegments().size() == 2) : null;
        if (f == null || !f.isFile()) throw new FileNotFoundException(uri.toString());
        return f;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("read only");
        if (ArcadeSources.isDeviceUri(uri)) return ArcadeSources.open(getContext(), uri);
        if (FULL_PACK_SOUNDS.equals(uri)) {
            File full = file(getContext(), false);
            if (!full.isFile()) throw new FileNotFoundException(PackFile.NAME);
            return openPipeHelper(uri, PackFile.MIME, null, full, (pipe, name, mime, options, pack) -> {
                try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe)) {
                    PackFile.writeSavedSounds(pack, out);
                } catch (IOException failure) {
                    Log.w("NgpSs2PlusExtract", "Could not share saved sounds", failure);
                }
            });
        }
        return ParcelFileDescriptor.open(target(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        if (ArcadeSources.isDeviceUri(uri)) return ArcadeSources.query(getContext(), uri, projection);
        File f;
        boolean fromFull = FULL_PACK_SOUNDS.equals(uri);
        try { f = fromFull ? file(getContext(), false) : target(uri); } catch (FileNotFoundException e) { return null; }
        String[] want = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        List<String> cols = new ArrayList<>();
        List<Object> row = new ArrayList<>();
        for (String c : want) {
            if (OpenableColumns.DISPLAY_NAME.equals(c)) { cols.add(c); row.add(PackFile.NAME); }
            else if (OpenableColumns.SIZE.equals(c)) { cols.add(c); row.add(fromFull ? null : Long.valueOf(f.length())); }
        }
        MatrixCursor cursor = new MatrixCursor(cols.toArray(new String[0]), 1);
        cursor.addRow(row.toArray());
        return cursor;
    }

    @Override public String getType(Uri uri) { return ArcadeSources.isDeviceUri(uri) || ours(uri) || FULL_PACK_SOUNDS.equals(uri) ? PackFile.MIME : null; }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }

    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
