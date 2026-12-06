/* SPDX-License-Identifier: GPL-2.0-or-later */
package com.ngpss2plus.extract;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import com.ngpss2plus.pocketcore.Archives;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class SourceScan {
    static final long MAX_ARCHIVE=256L<<20;
    private static final int MAX_DEPTH=8, MAX_DIRS=4000, MAX_DOCS=4000;
    interface Progress {void update(int folders,int mask);}
    final Context context; final PrivateLibrary.Session session; final Progress progress;
    final AtomicBoolean cancel; final Set<String> visited=new HashSet<>();
    int mask, folders, errors,docs; boolean limited; String lastError;
    SourceScan(Context c,AtomicBoolean cancel,Progress progress) throws IOException {
        this.context=c.getApplicationContext(); this.cancel=cancel; this.progress=progress;
        this.session=new PrivateLibrary.Session(context,cancel);
    }
    boolean complete() {session.checkCancel();return mask==127;}
    boolean missing(int slot){return (mask & (1<<slot))==0;}
    void error(IOException e) {errors++;lastError=e.getMessage();}
    void handset(File root) throws IOException {
        File boundary=root.getCanonicalFile();
        walk(boundary,boundary,0);
    }
    void walk(File dir,File boundary,int depth) throws IOException {
        if(complete() || !visited.add(dir.getPath())) return;
        if(depth>MAX_DEPTH || ++folders>MAX_DIRS){limited=true;return;}
        progress.update(folders,mask);
        File[] list=dir.listFiles();
        if(list==null){errors++;return;}
        Arrays.sort(list);
        List<File> children=new ArrayList<>();
        for(File f:list) {
            if(complete())return;
            String name=f.getName();
            if(name.startsWith("."))continue;
            boolean isDir=f.isDirectory();
            if(!isDir && !want(name))continue;
            File real=f.getCanonicalFile();
            if(!real.toPath().startsWith(boundary.toPath()))continue;
            if(isDir) {
                if(depth!=0 || !name.equals("Android"))children.add(real);
            } else if(real.isFile()) {
                try {file(real,null,name,real.length(),real.lastModified());}
                catch(IOException e){error(e);}
            }
        }
        for(File child:children){if(complete())return;walk(child,boundary,depth+1);}
    }
    void tree(Uri tree) throws IOException {walk(tree,DocumentsContract.getTreeDocumentId(tree),0);}
    void walk(Uri tree,String parent,int depth) throws IOException {
        if(complete() || !visited.add(parent)) return;
        if(depth>MAX_DEPTH || ++folders>MAX_DIRS){limited=true;return;}
        progress.update(folders,mask);
        ArrayList<String> dirs=new ArrayList<>();List<Object[]> rows=new ArrayList<>();
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,parent);
        String[] cols={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED};
        try(Cursor c=context.getContentResolver().query(children,cols,null,null,null)) {
            if(c==null)throw new IOException("폴더를 읽을 수 없습니다");
            while(c.moveToNext()) {
                session.checkCancel();
                if(++docs>MAX_DOCS){limited=true;break;}
                String id=c.getString(0),name=c.getString(1);
                if(id==null || name==null) continue;
                if(Document.MIME_TYPE_DIR.equals(c.getString(2)))dirs.add(id);
                else if(want(name)) rows.add(new Object[]{id,name,c.isNull(3)?-1L:c.getLong(3),c.isNull(4)?0L:c.getLong(4)});
            }
        }
        for(Object[] row:rows) {
            if(complete())return;
            Uri doc=DocumentsContract.buildDocumentUriUsingTree(tree,(String)row[0]);
            try {file(null,doc,(String)row[1],(long)row[2],(long)row[3]);}
            catch(IOException e){error(e);}
        }
        for(String d:dirs) {
            if(complete() || docs>=MAX_DOCS) return;
            try {walk(tree,d,depth+1);} catch(IOException e){error(e);}
        }
    }
    boolean want(String name) {
        String lower=name.toLowerCase(Locale.ROOT);
        if(lower.endsWith(".zmp"))return missing(MediaIdentity.MOTION);
        if(Archives.isRomName(name) || lower.endsWith(".7z"))return missing(MediaIdentity.BASE);
        return lower.endsWith(".zip") && (mask & 63)!=63;
    }
    void file(File local,Uri doc,String name,long size,long mtime) throws IOException {
        if(size==0 || size>MAX_ARCHIVE || !want(name))return;
        String origin=local!=null?local.getPath():doc.toString();
        PrivateLibrary.Stream stream=()->local!=null?new FileInputStream(local):context.getContentResolver().openInputStream(doc);
        int slot=session.savedSlot(origin,size,mtime);
        if(slot>=0 && missing(slot)) {
            session.capture(slot,origin,size,mtime,stream,null);
            mask|=1<<slot;return;
        }
        byte[] base=null;
        if(name.toLowerCase(Locale.ROOT).endsWith(".zmp")) {
            if(size>0 && size!=MediaIdentity.MOTION_SIZE)return;
            slot=MediaIdentity.MOTION;
        } else if(Archives.isRomName(name)) {
            if(size>0 && size!=MediaIdentity.POCKET_SIZE)return;
            try(InputStream in=stream.open()){base=MediaIdentity.pocket(in);}
            if(base==null)return;
            slot=MediaIdentity.BASE;
        } else {
            MediaIdentity.Match m=inspect(local,doc,name,stream);
            if(m==null)return;
            slot=m.slot;base=m.pocket;
        }
        if(!missing(slot))return;
        session.capture(slot,origin,size,mtime,stream,base);
        mask|=1<<slot;
    }
    MediaIdentity.Match inspect(File local,Uri doc,String name,PrivateLibrary.Stream stream) throws IOException {
        boolean needBase=missing(MediaIdentity.BASE);
        if(local!=null)return MediaIdentity.inspect(local,name,needBase);
        try(ParcelFileDescriptor fd=context.getContentResolver().openFileDescriptor(doc,"r")) {
            if(fd!=null && fd.getStatSize()>MAX_ARCHIVE)return null;
            if(fd!=null && fd.getStatSize()>0)return MediaIdentity.inspect(new File("/proc/self/fd/"+fd.getFd()),name,needBase);
        } catch(java.util.zip.ZipException corrupt){return null;}
        catch(IOException unsupported){/* Stream-only document providers use a bounded temporary file. */}
        File temp=File.createTempFile("scan-",".part",context.getCacheDir());
        try {
            try(InputStream in=stream.open();OutputStream out=new FileOutputStream(temp)) {
                if(in==null)throw new IOException("원본을 열 수 없습니다");
                byte[] buf=new byte[131072];long total=0;
                for(int n;(n=in.read(buf))!=-1;) {
                    session.checkCancel();
                    if(n==0 || (total+=n)>MAX_ARCHIVE)throw new IOException("지원하는 압축 크기를 초과했습니다");
                    out.write(buf,0,n);
                }
            }
            return MediaIdentity.inspect(temp,name,needBase);
        } finally {temp.delete();}
    }
}

