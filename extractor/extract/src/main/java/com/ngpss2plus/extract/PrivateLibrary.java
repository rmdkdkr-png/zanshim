/* SPDX-License-Identifier: GPL-2.0-or-later */
package com.ngpss2plus.extract;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

final class PrivateLibrary {
    static final String AUTHORITY = "com.ngpss2plus.extract.library";
    static final Uri MATERIALS = Uri.parse("content://" + AUTHORITY + "/materials");
    static final Object LOCK = new Object();
    static final String[] FILES = ArcadeSources.FILES;
    private static final String PREF = "prepared-materials-v1";

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREF, Context.MODE_PRIVATE); }
    static File directory(Context c) { return new File(c.getNoBackupFilesDir(), "materials"); }
    static File file(Context c, String hash) { return new File(directory(c), hash); }
    static String hash(Context c, int slot) { return prefs(c).getString("sha-" + slot, null); }
    static boolean available(Context c, int slot) {
        String hash = hash(c,slot);
        return hash != null && file(c,hash).isFile() && file(c,hash).length() == prefs(c).getLong("bytes-"+slot,-1L);
    }

    static String hex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        String digits = "0123456789abcdef";
        for (int i=0;i<bytes.length;i++) {
            out[i*2] = digits.charAt((bytes[i] & 255) >>> 4);
            out[i*2+1] = digits.charAt(bytes[i] & 15);
        }
        return new String(out);
    }
    static MessageDigest digest(String algorithm) {
        try { return MessageDigest.getInstance(algorithm); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    interface Stream { InputStream open() throws IOException; }
    static final class Session {
        final Context context;
        final AtomicBoolean cancel;
        final File root;
        final String[] hashes = new String[FILES.length], sources = new String[FILES.length];
        final long[] sizes = new long[FILES.length], sourceSizes = new long[FILES.length], modified = new long[FILES.length];
        final File[] staged = new File[FILES.length];
        int reused, copied;

        Session(Context context, AtomicBoolean cancel) throws IOException {
            this.context = context.getApplicationContext();
            this.cancel = cancel;
            this.root = directory(context);
            Files.createDirectories(root.toPath());
            synchronized (LOCK) { collectOrphans(); }
        }
        void checkCancel() { if (cancel.get()) throw new CancellationException(); }
        int savedSlot(String source,long size,long mtime) {
            if (size<=0 || mtime<=0) return -1;
            SharedPreferences p=prefs(context);
            for(int i=0;i<FILES.length;i++) if(source.equals(p.getString("source-"+i,null))
                    && size==p.getLong("source-size-"+i,-1) && mtime==p.getLong("mtime-"+i,-1)
                    && available(context,i)) return i;
            return -1;
        }

        void capture(int slot, String source, long size, long mtime, Stream input, byte[] pocket) throws IOException {
            checkCancel();
            if (hashes[slot] != null) return;
            SharedPreferences p = prefs(context);
            sources[slot] = source;
            sourceSizes[slot] = size;
            modified[slot] = mtime;
            if (available(context,slot) && mtime > 0 && size > 0 && mtime == p.getLong("mtime-"+slot,-1)
                    && size == p.getLong("source-size-"+slot,-1) && source.equals(p.getString("source-"+slot,null))) {
                hashes[slot] = hash(context,slot);
                sizes[slot] = p.getLong("bytes-"+slot,-1);
                reused++;
                return;
            }
            File temp = File.createTempFile("scan-", ".part", root);
            try {
                MessageDigest sha = digest("SHA-256");
                long total = 0;
                long limit = slot == MediaIdentity.BASE ? MediaIdentity.POCKET_SIZE
                        : slot == MediaIdentity.MOTION ? MediaIdentity.MOTION_SIZE : SourceScan.MAX_ARCHIVE;
                if (slot == MediaIdentity.BASE && (pocket == null || pocket.length != limit)) throw new IOException("본롬을 읽을 수 없습니다");
                try (InputStream in = slot == MediaIdentity.BASE ? new ByteArrayInputStream(pocket) : input.open();
                     FileOutputStream out = new FileOutputStream(temp)) {
                    if (in == null) throw new IOException("원본을 열 수 없습니다");
                    byte[] buffer = new byte[131072];
                    for (int n; (n = in.read(buffer)) != -1;) {
                        checkCancel();
                        if (n == 0 || (total += n) > limit) throw new IOException("원본 크기가 일치하지 않습니다");
                        out.write(buffer,0,n);
                        sha.update(buffer,0,n);
                    }
                    if (total == 0 || (size > 0 && slot != MediaIdentity.BASE && total != size))
                        throw new IOException("복사 중 원본 크기가 바뀌었습니다");
                    out.getFD().sync();
                }
                String identity = hex(sha.digest());
                File existing = file(context,identity);
                if (existing.isFile() && existing.length()==total && identity.equals(hash(context,slot))) {
                    hashes[slot]=identity; sizes[slot]=total; reused++;
                    return;
                }
                if (slot == MediaIdentity.MOTION) {
                    if (total != MediaIdentity.MOTION_SIZE) throw new IOException("모션팩 크기 불일치");
                    if (!MediaIdentity.MOTION_HASH.equals(identity)) throw new IOException("모션팩 SHA-256 불일치");
                } else if (slot == MediaIdentity.BASE) {
                    if (!MediaIdentity.base(pocket))
                        throw new IOException("본롬 크기 또는 MD5 불일치");
                } else if (!MediaIdentity.knownArchive(slot,identity) && !MediaIdentity.verifyZip(temp, slot, cancel)) {
                    throw new IOException("무대·음원 칩의 크기 또는 CRC32 불일치");
                }
                checkCancel();
                hashes[slot]=identity; sizes[slot]=total; staged[slot]=temp; temp=null; copied++;
            } finally { if (temp!=null) temp.delete(); }
        }

        void finish() throws IOException {
            synchronized (LOCK) {
                try {
                    checkCancel();
                    SharedPreferences.Editor e=prefs(context).edit();
                    for (int slot=0;slot<FILES.length;slot++) {
                        if (hashes[slot]==null) continue;
                        File target=file(context,hashes[slot]);
                        if (staged[slot]!=null) {
                            Files.move(staged[slot].toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                            staged[slot]=null;
                        }
                        e.putString("sha-"+slot,hashes[slot]).putLong("bytes-"+slot,sizes[slot])
                                .putString("source-"+slot,sources[slot]).putLong("source-size-"+slot,sourceSizes[slot])
                                .putLong("mtime-"+slot,modified[slot]);
                    }
                    checkCancel();
                    if (!e.commit()) throw new IOException("자료 목록을 저장할 수 없습니다");
                } finally {
                    discard();
                    collectOrphans();
                }
            }
        }
        void discard() {
            for (File f:staged) if (f!=null) f.delete();
        }
        private void collectOrphans() {
            Set<String> keep=new HashSet<>();
            for(int i=0;i<FILES.length;i++) keep.add(hash(context,i));
            File[] files=root.listFiles();
            if(files==null) return;
            for(File f:files) if(!keep.contains(f.getName())) f.delete();
        }
    }
    private PrivateLibrary() {}
}

