/* SPDX-License-Identifier: GPL-2.0-or-later */
package com.ngpss2plus.extract;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.Arrays;
import java.util.List;

public final class LibraryProvider extends ContentProvider {
    private static final String PLAYER = "com.dudu.zanview.naive";
    private static final String SIGNER = "7caa3f5a8bbad30d7977efd98e2cd0fe976edb2bed7e7d4146415aca28fca4e3";
    private static final String[] COLUMNS = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE, "sha256"};
    @Override public boolean onCreate() {return true;}

    @SuppressWarnings("deprecation")
    private void requireReader() {
        int uid = Binder.getCallingUid();
        if(uid==android.os.Process.myUid()) return;
        Context context=getContext();
        PackageManager pm=context.getPackageManager();
        try {
            String[] names=pm.getPackagesForUid(uid);
            if(names==null || names.length!=1 || !PLAYER.equals(names[0])) throw new SecurityException("잔심에서만 읽을 수 있습니다");
            PackageInfo info=pm.getPackageInfo(PLAYER,Build.VERSION.SDK_INT>=28
                    ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES);
            Signature[] signing=Build.VERSION.SDK_INT>=28 ? info.signingInfo.getApkContentsSigners() : info.signatures;
            if(signing!=null && signing.length==1 && SIGNER.equals(PrivateLibrary.hex(PrivateLibrary.digest("SHA-256").digest(signing[0].toByteArray())))) return;
        } catch (PackageManager.NameNotFoundException ignored) { }
        throw new SecurityException("잔심 배포 서명을 확인할 수 없습니다");
    }
    private int slotFor(Uri uri) {
        List<String> path=uri.getPathSegments();
        if (!PrivateLibrary.AUTHORITY.equals(uri.getAuthority()) || path.size()!=3 || !"materials".equals(path.get(0))) return -1;
        int slot=Arrays.asList(PrivateLibrary.FILES).indexOf(path.get(2));
        return slot>=0 && path.get(1).equals(PrivateLibrary.hash(getContext(),slot)) ? slot : -1;
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order) {
        requireReader();
        String[] cols=projection==null?COLUMNS:projection;
        MatrixCursor cursor=new MatrixCursor(cols);
        synchronized(PrivateLibrary.LOCK) {
            boolean list=PrivateLibrary.MATERIALS.equals(uri);
            int selected=list?-1:slotFor(uri);
            if(!list && selected<0) return cursor;
            for(int slot=0;slot<PrivateLibrary.FILES.length;slot++) {
                if((!list && slot!=selected) || !PrivateLibrary.available(getContext(),slot)) continue;
                String hash=PrivateLibrary.hash(getContext(),slot);
                File file=PrivateLibrary.file(getContext(),hash);
                MatrixCursor.RowBuilder row=cursor.newRow();
                for(String col:cols) {
                    if(OpenableColumns.DISPLAY_NAME.equals(col)) row.add(PrivateLibrary.FILES[slot]);
                    else if(OpenableColumns.SIZE.equals(col)) row.add(file.length());
                    else if("sha256".equals(col)) row.add(hash);
                    else if(Document.COLUMN_LAST_MODIFIED.equals(col)) row.add(file.lastModified());
                    else row.add(null);
                }
            }
        }
        return cursor;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode) throws FileNotFoundException {
        requireReader();
        if(!"r".equals(mode)) throw new SecurityException("읽기 전용입니다");
        synchronized(PrivateLibrary.LOCK) {
            int slot=slotFor(uri);
            if(slot<0 || !PrivateLibrary.available(getContext(),slot)) throw new FileNotFoundException();
            return ParcelFileDescriptor.open(PrivateLibrary.file(getContext(),PrivateLibrary.hash(getContext(),slot)),ParcelFileDescriptor.MODE_READ_ONLY);
        }
    }
    @Override public String getType(Uri uri) {
        requireReader();
        return PrivateLibrary.MATERIALS.equals(uri) ? "vnd.android.cursor.dir/vnd.zanshim.material"
                : slotFor(uri)>=0 ? "application/octet-stream" : null;
    }
    @Override public Uri insert(Uri uri,ContentValues v) {throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String where,String[] args) {throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues v,String where,String[] args) {throw new UnsupportedOperationException();}
}

