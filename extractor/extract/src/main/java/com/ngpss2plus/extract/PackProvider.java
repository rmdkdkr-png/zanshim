package com.ngpss2plus.extract;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.List;

/** Resolves arcade grants issued by older releases. This version uses LibraryProvider for new results. */
public final class PackProvider extends ContentProvider {
    public static final String AUTHORITY = "com.ngpss2plus.extract.files";

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("read only");
        if (ArcadeSources.isDeviceUri(uri)) return ArcadeSources.open(getContext(), uri);
        throw new FileNotFoundException();
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        if (ArcadeSources.isDeviceUri(uri)) return ArcadeSources.query(getContext(), uri, projection);
        return null;
    }
    @Override public String getType(Uri uri) { return ArcadeSources.isDeviceUri(uri) ? "application/octet-stream" : null; }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }

    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
