/* SPDX-License-Identifier: GPL-2.0-or-later */
package com.ngpss2plus.extract;

import android.content.Context;
import com.ngpss2plus.pocketcore.Archives;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipException;

final class SourceScan {
    static final long MAX_ARCHIVE=256L<<20;
    private static final int MAX_DEPTH=8, MAX_DIRS=4000;
    interface Progress {void update(int folders,int mask);}
    final Context context;
    final PrivateLibrary.Session session;
    final Progress progress;
    final Set<String> visited=new HashSet<>();
    final String[] failures=new String[PrivateLibrary.FILES.length];
    int mask, folders;

    SourceScan(Context context,AtomicBoolean cancel,Progress progress) throws IOException {
        this.context=context.getApplicationContext();
        this.progress=progress;
        this.session=new PrivateLibrary.Session(this.context,cancel);
    }

    boolean complete() {session.checkCancel();return mask==127;}
    boolean missing(int slot){return (mask & (1<<slot))==0;}

    void handset(File root) throws IOException {
        File boundary=root.getCanonicalFile();
        walk(boundary,boundary,0);
    }
    void walk(File dir,File boundary,int depth) {
        if(complete() || !visited.add(dir.getPath())) return;
        if(depth>MAX_DEPTH || ++folders>MAX_DIRS)return;
        progress.update(folders,mask);
        File[] list=dir.listFiles();
        if(list==null)return;
        Arrays.sort(list);
        List<File> children=new ArrayList<>();
        for(File f:list) {
            if(complete())return;
            String name=f.getName();
            if(name.startsWith("."))continue;
            boolean isDir=f.isDirectory();
            if(!isDir && !want(name))continue;
            try {
                File real=f.getCanonicalFile();
                if(!real.toPath().startsWith(boundary.toPath()))continue;
                if(isDir) {
                    if(depth!=0 || !name.equals("Android"))children.add(real);
                } else if(real.isFile()) {
                    file(real,name);
                }
            } catch(IOException failure) {
                if(!isDir) record(namedSlot(name),name,failure);
            }
        }
        for(File child:children){if(complete())return;walk(child,boundary,depth+1);}
    }

    boolean want(String name) {
        String lower=name.toLowerCase(Locale.ROOT);
        if(lower.endsWith(".zmp"))return missing(MediaIdentity.MOTION);
        if(Archives.isRomName(name) || lower.endsWith(".7z"))return missing(MediaIdentity.BASE);
        return lower.endsWith(".zip") && (mask & 63)!=63;
    }

    static int namedSlot(String name) {
        for(int i=0;i<PrivateLibrary.FILES.length;i++) {
            if(PrivateLibrary.FILES[i].equalsIgnoreCase(name))return i;
        }
        return -1;
    }

    private void record(int slot,String name,IOException failure) {
        if(slot<0 || !missing(slot))return;
        String reason=failure.getMessage();
        if(failure instanceof ZipException) reason="ZIP 압축 데이터를 읽을 수 없습니다";
        else if(failure instanceof FileNotFoundException) reason="파일을 열 수 없습니다";
        else if(reason==null || reason.isEmpty()) reason="파일 읽기 또는 저장 중 오류";
        failures[slot]=name.replace('\n',' ').replace('\r',' ')+" · "+reason;
    }

    private void file(File local,String name) throws IOException {
        long size=local.length(), mtime=local.lastModified();
        int expected=namedSlot(name);
        if(size==0 || size>MAX_ARCHIVE) {
            if(expected>=0)record(expected,name,new IOException(size==0 ? "빈 파일" : "지원하는 파일 크기 초과"));
            return;
        }
        if(!want(name))return;
        String origin=local.getPath();
        PrivateLibrary.Stream stream=()->new FileInputStream(local);
        int slot=session.savedSlot(origin,size,mtime);
        byte[] base=null;
        if(slot<0 || !missing(slot)) {
            if(name.toLowerCase(Locale.ROOT).endsWith(".zmp")) {
                if(size!=MediaIdentity.MOTION_SIZE) {
                    if(expected==MediaIdentity.MOTION)record(expected,name,new IOException("모션팩 크기 불일치"));
                    return;
                }
                slot=MediaIdentity.MOTION;
            } else if(Archives.isRomName(name)) {
                if(size!=MediaIdentity.POCKET_SIZE) {
                    if(expected==MediaIdentity.BASE)record(expected,name,new IOException("본롬 크기 불일치"));
                    return;
                }
                try(InputStream in=stream.open()){base=MediaIdentity.pocket(in);}
                if(base==null) {
                    if(expected==MediaIdentity.BASE)record(expected,name,new IOException("본롬 MD5 불일치"));
                    return;
                }
                slot=MediaIdentity.BASE;
            } else {
                MediaIdentity.Match match=MediaIdentity.inspect(local,name,missing(MediaIdentity.BASE));
                if(match==null)return;
                slot=match.slot;base=match.pocket;
            }
        }
        if(!missing(slot))return;
        try {
            session.capture(slot,origin,size,mtime,stream,base);
            mask|=1<<slot;
        } catch(IOException failure) {
            record(slot,name,failure);
        }
    }
}
