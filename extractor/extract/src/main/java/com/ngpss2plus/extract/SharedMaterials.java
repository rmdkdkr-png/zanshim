/* SPDX-License-Identifier: GPL-2.0-or-later */
package com.ngpss2plus.extract;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.UUID;

final class SharedMaterials {
    private final PrivateLibrary.Session session;
    private final Context context;
    private final SharedPreferences published;
    private final File folder;
    private final String[] failures = new String[PrivateLibrary.FILES.length];
    private final byte[] buffer = new byte[131072];
    private int prepared, visible;
    private String folderIssue;

    SharedMaterials(Context context, PrivateLibrary.Session session, File storage) throws IOException {
        this.context=context;
        this.session=session;
        this.published=context.getSharedPreferences("shared-materials-v1",Context.MODE_PRIVATE);
        this.folder=new File(storage.getCanonicalFile(),"Zanshim");
    }

    void publish() throws IOException {
        for (int i=0;i<PrivateLibrary.FILES.length;i++) {
            if (PrivateLibrary.available(context,i)) prepared |= 1<<i;
        }
        if (prepared==0) return;
        try {
            if (Files.isSymbolicLink(folder.toPath()) || (!folder.isDirectory() && !folder.mkdir())) {
                folderIssue="내장 저장소/Zanshim 폴더를 열거나 만들 수 없습니다. 같은 이름의 파일과 저장소 권한을 확인하세요.";
                return;
            }
            discardInterruptedCopy();
        } catch(IOException|SecurityException error) {
            folderIssue="내장 저장소/Zanshim에 쓸 수 없습니다. 저장 공간과 권한을 확인하세요.";
            return;
        }
        for (int i=0;i<PrivateLibrary.FILES.length;i++) {
            if ((prepared & (1<<i))==0) continue;
            session.checkCancel();
            String name=PrivateLibrary.FILES[i];
            try {
                publishFile(i,new File(folder,name));
                visible |= 1<<i;
            } catch(IOException|SecurityException e) {
                String reason=e instanceof SecurityException ? "저장소 접근 권한이 없습니다" : e.getMessage();
                failures[i]=name+" · "+(reason==null ? "공용 폴더에 준비하지 못했습니다" : reason);
            }
        }
    }

    private void publishFile(int slot,File target) throws IOException {
        String hash=PrivateLibrary.hash(context,slot);
        File verified=PrivateLibrary.file(context,hash);
        if (Files.exists(target.toPath(),LinkOption.NOFOLLOW_LINKS)) {
            acceptExisting(slot,target,hash,verified.length());
            return;
        }
        long free=folder.getUsableSpace();
        if (free>0 && free<verified.length()) throw new IOException("공용 폴더 저장 공간 부족");
        // A durable, unique name lets the next scan remove only our interrupted work.
        String partName=".zanshim-"+UUID.randomUUID()+".part";
        Path temp=new File(folder,partName).toPath();
        if (!published.edit().putString("pending",partName).commit()) throw new IOException("임시 파일 이름을 기록할 수 없습니다");
        Files.createFile(temp);
        try {
            try (InputStream in=new FileInputStream(verified);FileOutputStream out=new FileOutputStream(temp.toFile())) {
                String actual=copyAndHash(in,out);
                if(!hash.equals(actual)) throw new IOException("준비본의 SHA-256 불일치");
                out.getFD().sync();
            }
            session.checkCancel();
            try {
                // Same directory, default move options: never request replacement of an existing entry.
                Files.move(temp,target.toPath());
            } catch(FileAlreadyExistsException simultaneous) {
                acceptExisting(slot,target,hash,verified.length());
                return;
            }
            record(slot,target,hash);
        } finally {
            if (!Files.exists(temp) || Files.deleteIfExists(temp)) published.edit().remove("pending").commit();
        }
    }

    private void acceptExisting(int slot,File target,String expected,long size) throws IOException {
        boolean regular=Files.isRegularFile(target.toPath(),LinkOption.NOFOLLOW_LINKS);
        if (regular && target.length()==size) {
            long modified=target.lastModified();
            SharedPreferences privatePrefs=PrivateLibrary.prefs(context);
            boolean checkedSource=target.getPath().equals(privatePrefs.getString("source-"+slot,""))
                    && modified==privatePrefs.getLong("mtime-"+slot,-1) && size==privatePrefs.getLong("source-size-"+slot,-1);
            boolean checkedPublic=expected.equals(published.getString("sha-"+slot,null))
                    && modified==published.getLong("mtime-"+slot,-1) && size==published.getLong("bytes-"+slot,-1);
            if (modified>0 && (checkedSource || checkedPublic)) {
                if (!checkedPublic) record(slot,target,expected);
                return;
            }
            try (InputStream in=new FileInputStream(target)) {
                if(expected.equals(copyAndHash(in,null))) {
                    record(slot,target,expected);
                    return;
                }
            }
        }
        throw new IOException("같은 이름의 다른 파일이 있어 기존 파일을 유지했습니다");
    }

    private void record(int slot,File target,String hash) {
        published.edit().putString("sha-"+slot,hash).putLong("mtime-"+slot,target.lastModified())
                .putLong("bytes-"+slot,target.length()).apply();
    }

    private String copyAndHash(InputStream in,OutputStream out) throws IOException {
        MessageDigest digest=PrivateLibrary.digest("SHA-256");
        for (int n;(n=in.read(buffer))!=-1;) {
            session.checkCancel();
            if (n==0) throw new IOException("파일 읽기 실패");
            if (out!=null) out.write(buffer,0,n);
            digest.update(buffer,0,n);
        }
        return PrivateLibrary.hex(digest.digest());
    }

    private void discardInterruptedCopy() throws IOException {
        String name=published.getString("pending",null);
        if (name==null) return;
        if (name.matches("\\.zanshim-[0-9a-fA-F-]{36}\\.part")) Files.deleteIfExists(new File(folder,name).toPath());
        published.edit().remove("pending").commit();
    }

    String result(int found,String[] sourceFailures) {
        int total=Integer.bitCount(prepared), count=Integer.bitCount(visible);
        StringBuilder result=new StringBuilder();
        if (total==0) result.append("이번 스캔에서 확인한 원본 · 0개");
        else if (visible==prepared) result.append("준비 완료 · ").append(total).append("개\n내장 저장소/Zanshim · ").append(count).append("개");
        else result.append("내장 저장소/Zanshim에 ").append(total).append("개 중 ").append(count).append("개 저장");
        if (folderIssue!=null) result.append('\n').append(folderIssue);
        for (int i=0;i<failures.length;i++) {
            if (sourceFailures[i]!=null && (found & (1<<i))==0) {
                result.append('\n').append(sourceFailures[i]);
                if ((prepared & (1<<i))!=0) result.append(" · 이전 준비본 사용 가능");
            }
            if (failures[i]!=null) result.append('\n').append(failures[i]);
        }
        if ((prepared & (1<<MediaIdentity.BASE))!=0) {
            if (visible!=prepared) result.append("\n잔심에서는 추출기에 보관한 검증본을 사용할 수 있습니다.");
            result.append("\n잔심 본앱을 직접 실행하세요.");
        }
        return result.toString();
    }

    String cancelled() {
        return "공용 폴더 복사를 취소했습니다. 내장 저장소/Zanshim에서 확인한 파일 · "+Integer.bitCount(visible)+"개";
    }
}
