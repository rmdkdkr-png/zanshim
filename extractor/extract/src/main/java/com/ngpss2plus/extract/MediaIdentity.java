/* SPDX-License-Identifier: GPL-2.0-or-later */
package com.ngpss2plus.extract;

import com.ngpss2plus.pocketcore.Archives;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;

final class MediaIdentity {
    static final int BASE=5, MOTION=6, POCKET_SIZE=2_097_152, MOTION_SIZE=7_009_189;
    static final String MOTION_HASH="547b1a379705abcfcadd4269ebb7dcd33db15ec45e7602813dfe46d62ca7b9d7";
    // Each entire archive below was verified against the actual uncompressed chips.
    // A different valid repack is verified by its individual chips on first use.
    private static final String[] VERIFIED_ARCHIVES = {
        "a36d606c67f0ee885e343d18866dce38ac0a0fc335eb949d1d6a5638af9a26e0",
        "f3a0960d9c72c2de6ee3a941065ccde91bfd9439dc464e9318527350fdeb2c27",
        "279b1d787a6066a487c2b6f671c801c8bca78de50c69e4eb52912be797d9bcdc",
        "4a363168ab17931d580f94dc0014ccb8d723ca0351868d42216ab047931f3d96",
        "f0946d780b5d6a4c9f44955962a616b6fb1b620b4a027c9d9be2b4343d53d776"
    };
    static boolean knownArchive(int slot,String sha256) {
        return slot>=0 && slot<VERIFIED_ARCHIVES.length && VERIFIED_ARCHIVES[slot].equals(sha256);
    }
    static boolean base(byte[] bytes) {
        return bytes!=null && bytes.length==POCKET_SIZE && "8d6a36acd3b171970d87d2fca6796a4a".equals(PrivateLibrary.hex(PrivateLibrary.digest("MD5").digest(bytes)));
    }
    static byte[] pocket(InputStream raw) throws IOException {
        if(raw==null) return null;
        byte[] bytes=new byte[POCKET_SIZE];
        DataInputStream in=new DataInputStream(raw);
        try {in.readFully(bytes);} catch(EOFException wrong){return null;}
        return in.read()==-1 && base(bytes) ? bytes : null;
    }
    static class Match {
        final int slot; final byte[] pocket;
        Match(int slot,byte[] pocket) {this.slot=slot;this.pocket=pocket;}
    }
    private static Map<Integer,ZipEntry> entries(ZipFile zip) {
        HashMap<Integer,ZipEntry> entries=new HashMap<>();
        for(Enumeration<? extends ZipEntry> it=zip.entries();it.hasMoreElements();) {
            ZipEntry e=it.nextElement();
            if(!e.isDirectory()) entries.put((int)e.getCrc(),e);
        }
        return entries;
    }
    private static boolean matches(Map<Integer,ZipEntry> entries,int slot) {
        int[] chips=ChipTable.REQUIRED[slot];
        for(int i=0;i<chips.length;i+=2) {
            ZipEntry e=entries.get(chips[i]);
            if(e==null || e.getSize()!=chips[i+1]) return false;
        }
        return true;
    }
    static Match inspect(File file,String name,boolean needPocket) throws IOException {
        if(name.toLowerCase(Locale.ROOT).endsWith(".7z")) {
            if(!needPocket) return null;
            final byte[][] found={null};
            Archives.forEachRom(file,name,(entry,bytes)-> {
                if(base(bytes)) found[0]=bytes;
                return found[0]==null;
            });
            return found[0]==null?null:new Match(BASE,found[0]);
        }
        try(ZipFile zip=new ZipFile(file,StandardCharsets.ISO_8859_1)) {
            int expected=SourceScan.namedSlot(name);
            if(zip.size()>4096) {
                if(expected>=0 && expected<BASE)throw new IOException("지원하는 ZIP 항목 수(4096개) 초과");
                return null;
            }
            Map<Integer,ZipEntry> entries=entries(zip);
            if(needPocket) {
                ZipEntry e=entries.get(0x4f7fb156);
                if(e!=null && e.getSize()==POCKET_SIZE && Archives.isRomName(e.getName())) {
                    try(InputStream in=zip.getInputStream(e)) {
                        byte[] bytes=pocket(in);
                        if(bytes!=null) return new Match(BASE,bytes);
                    }
                }
            }
            for(int i=0;i<BASE;i++) if(matches(entries,i)) return new Match(i,null);
            if(expected>=0 && expected<BASE) {
                int[] chips=ChipTable.REQUIRED[expected];
                for(int i=0;i<chips.length;i+=2) {
                    ZipEntry e=entries.get(chips[i]);
                    String id=String.format(Locale.ROOT,"%08X",chips[i]);
                    if(e==null) throw new IOException("필수 칩을 찾을 수 없습니다 (CRC32 "+id+")");
                    if(e.getSize()!=chips[i+1]) throw new IOException(e.getName()+" 칩 크기 불일치");
                }
            }
            return null;
        } catch(IllegalArgumentException ex) {throw new IOException("ZIP 목록을 읽을 수 없습니다",ex);}
    }
    static boolean verifyZip(File file,int slot,AtomicBoolean cancel) throws IOException {
        try(ZipFile zip=new ZipFile(file,StandardCharsets.ISO_8859_1)) {
            if(zip.size()>4096) return false;
            Map<Integer,ZipEntry> entries=entries(zip);
            if(!matches(entries,slot)) return false;
            int[] chips=ChipTable.REQUIRED[slot];
            byte[] buffer=new byte[131072];
            for(int i=0;i<chips.length;i+=2) {
                CRC32 crc=new CRC32(); long count=0;
                try(InputStream in=zip.getInputStream(entries.get(chips[i]))) {
                    for(int n;(n=in.read(buffer))!=-1;) {
                        if(cancel.get()) throw new CancellationException();
                        if(n==0 || (count+=n)>chips[i+1]) return false;
                        crc.update(buffer,0,n);
                    }
                }
                if(count!=chips[i+1] || (int)crc.getValue()!=chips[i]) return false;
            }
            return true;
        }
    }
    private MediaIdentity(){}
}

