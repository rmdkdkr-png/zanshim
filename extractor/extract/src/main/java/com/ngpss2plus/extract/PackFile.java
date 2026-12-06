/* 2026-12-06: Updated for the Zanshim R37 optional sound pack. */
package com.ngpss2plus.extract;

import com.ngpss2plus.extract.snd.SndPacks;
import com.ngpss2plus.extract.song.Cancel;
import com.ngpss2plus.extract.stage.StagePacks;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 본 앱(NGP SS2 Plus)에 넘기는 팩 파일: zip 하나(ngpss2plus-pack.zip).
 * 항목 = manifest.json(정보용 — 본 앱은 믿지 않고 자기 표의 크기·sha256 으로만 확인) + 만든 팩의 파일.
 * 항목 경로는 본 앱 시스템 폴더 아래 경로다(ss2ex.bin · ss2_stage_ss1.bin · ss2_sndpack/cv_1C_13.wav …).
 * 항목 차례는 늘 같다: manifest.json → 신캐 EX → 무대 사쇼1 → 무대 사쇼2 → 소리 사쇼2 → 소리 사쇼4 → 곡 사쇼1 → 곡 사쇼2 →
 * 곡 사쇼3 → 곡 사쇼4(팩 안은 만든 차례 — 소리·곡 팩은 map 조각 다음 파일 이름 ASCII 차례).
 * 압축하지 않고(STORED) 시각은 2026-01-01 00:00:00 으로 고정 — 같은 팩이면 어느 폰에서나 같은 바이트. 안드로이드에 기대지 않는다.
 * 곡 파일은 크므로 바이트가 아니라 임시 폴더의 파일로 들고 있다가 zip 에 쓸 때 흘려 쓴다.
 */
public final class PackFile {
    public static final String NAME = "ngpss2plus-pack.zip";
    public static final String MIME = "application/zip";
    public static final String MAKER = "com.ngpss2plus.extract";
    public static final int MAKER_VERSION = 8;
    /** 신캐 EX 팩 id */
    public static final String EX = "ex";
    /** 팩 id 차례(zip 안 차례) */
    public static final String[] ORDER = {EX, StagePacks.SS1, StagePacks.SS2, SndPacks.SS2, SndPacks.SS4,
            SongPacks.SS1, SongPacks.SS2, SongPacks.SS3, SongPacks.SS4};
    /** 고정 DOS 시각 · 날짜(2026-01-01 00:00:00) */
    static final int DOS_TIME = 0x0000, DOS_DATE = 0x5C21;

    /** 팩 파일 하나 — 팩 id · 시스템 폴더 아래 경로 · 바이트(또는 파일 · 크기 · sha256) */
    public static final class Item {
        public final String pack, path;
        /** 바이트 항목의 내용(파일 항목은 null) */
        public final byte[] data;
        /** 파일 항목: 내용이 든 파일 · 크기 · sha256(소문자 16진) — zip 에 쓸 때 다시 읽어 맞춰 본다 */
        public final File file;
        public final long size;
        public final String sha256;
        public Item(String pack, String path, byte[] data) {
            this.pack = pack; this.path = path; this.data = data; this.file = null; this.size = data.length; this.sha256 = null;
        }
        public Item(String pack, String path, File file, long size, String sha256) {
            this.pack = pack; this.path = path; this.data = null; this.file = file; this.size = size; this.sha256 = sha256;
        }
    }

    private static int order(String pack) {
        for (int i = 0; i < ORDER.length; i++) if (ORDER[i].equals(pack)) return i;
        throw new IllegalArgumentException(pack);
    }

    /** 팩 차례대로 고르게 늘어놓은 사본(같은 팩 안은 받은 차례) */
    static List<Item> sorted(List<Item> items) {
        List<Item> out = new ArrayList<>(items.size());
        for (String id : ORDER) for (Item it : items) if (it.pack.equals(id)) out.add(it);
        if (out.size() != items.size()) for (Item it : items) order(it.pack);   /* 모르는 팩 id → IllegalArgumentException */
        return out;
    }

    /** manifest.json 내용(한 줄, 공백 없음, 키 차례 고정). items 는 sorted 결과. */
    static String manifest(List<Item> items) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"format\":1,\"maker\":\"").append(MAKER).append("\",\"maker_version\":").append(MAKER_VERSION).append(",\"packs\":[");
        String open = null;
        boolean firstPack = true, firstFile = true;
        for (Item it : items) {
            if (!it.pack.equals(open)) {
                if (open != null) sb.append("]}");
                if (!firstPack) sb.append(',');
                firstPack = false;
                open = it.pack;
                sb.append("{\"id\":\"").append(it.pack).append('"');
                int[] from = null;
                int recipe = 0;
                if (it.pack.startsWith("stage-")) {
                    StagePacks.Part[] ps = StagePacks.parts(it.pack);
                    from = new int[ps.length];
                    for (int i = 0; i < ps.length; i++) from[i] = ps[i].crc32;
                    recipe = StagePacks.RECIPE;
                } else if (it.pack.startsWith("snd-")) {
                    SndPacks.Part[] ps = SndPacks.parts(it.pack);
                    from = new int[ps.length];
                    for (int i = 0; i < ps.length; i++) from[i] = ps[i].crc32;
                    recipe = SndPacks.RECIPE;
                } else if (it.pack.startsWith("song-")) {
                    SongPacks.Part[] ps = SongPacks.parts(it.pack);
                    from = new int[ps.length];
                    for (int i = 0; i < ps.length; i++) from[i] = ps[i].crc32;
                    recipe = SongPacks.RECIPE;
                }
                if (from != null) {
                    sb.append(",\"recipe\":").append(recipe).append(",\"from\":[");
                    for (int i = 0; i < from.length; i++) sb.append(i > 0 ? "," : "").append('"').append(hex8(from[i])).append('"');
                    sb.append(']');
                }
                sb.append(",\"files\":[");
                firstFile = true;
            }
            if (!firstFile) sb.append(',');
            firstFile = false;
            sb.append("{\"path\":\"").append(it.path).append("\",\"size\":").append(it.size)
                    .append(",\"sha256\":\"").append(it.data != null ? ExPackMaker.hex("SHA-256", it.data) : it.sha256).append("\"}");
        }
        if (open != null) sb.append("]}");
        sb.append("]}");
        return sb.toString();
    }

    private static String hex8(int v) {
        return Long.toHexString(0x100000000L | (v & 0xFFFFFFFFL)).substring(1);
    }

    /** 신캐 EX 자료(ss2ex.bin 바이트)만으로 팩 zip 을 out 에 쓴다. out 은 닫지 않는다. */
    public static void writeEx(OutputStream out, byte[] ex) throws IOException {
        List<Item> items = new ArrayList<>();
        items.add(new Item(EX, ExPackMaker.FILE, ex));
        write(out, items);
    }

    static void writeSavedSounds(File full, OutputStream out) throws IOException {
        List<Item> items = new ArrayList<>();
        try (ZipFile zip = new ZipFile(full, StandardCharsets.ISO_8859_1)) {
            for (String id : SndPacks.IDS)
                for (SndPacks.Out saved : SndPacks.readSaved(zip, id))
                    items.add(new Item(id, saved.path, saved.data));
        }
        if (items.isEmpty()) throw new IOException("No prepared sounds");
        write(out, items);
    }

    /** 팩 파일들로 팩 zip 을 out 에 쓴다(manifest.json 먼저 · 팩 차례 고정 · STORED · 고정 시각). out 은 닫지 않는다.
     *  파일 항목은 두 번 읽는다 — 먼저 CRC32 · 길이 · sha256 을 재서 Item 과 맞춰 보고(STORED 는 머리에 CRC32 가 먼저 온다),
     *  다음에 흘려 쓰며 길이 · CRC32 를 다시 맞춰 본다. 다르면 IOException. 메모리에 올리는 것은 버퍼뿐이다. */
    public static void write(OutputStream out, List<Item> items) throws IOException {
        List<Item> list = sorted(items);
        if (list.isEmpty()) throw new IOException("no pack");
        Set<String> names = new HashSet<>();
        for (Item it : list) {
            if (!it.path.matches("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)?") || it.path.contains("..") || !names.add(it.path))
                throw new IOException("bad entry " + it.path);
            if (it.data == null && (it.file == null || it.sha256 == null || it.size < 0)) throw new IOException("bad entry " + it.path);
        }
        int count = 1 + list.size();
        if (count > 0xFFFF) throw new IOException("too many entries");
        byte[] manifest = manifest(list).getBytes(StandardCharsets.UTF_8);
        byte[] buf = new byte[1 << 16];

        ByteArrayOutputStream central = new ByteArrayOutputStream();
        long offset = 0;
        for (int i = 0; i < count; i++) {
            Item it = i == 0 ? null : list.get(i - 1);
            byte[] name = (it == null ? "manifest.json" : it.path).getBytes(StandardCharsets.US_ASCII);
            byte[] data = it == null ? manifest : it.data;
            long length;
            int crc;
            if (data != null) {
                CRC32 c = new CRC32();
                c.update(data, 0, data.length);
                crc = (int) c.getValue();
                length = data.length;
            } else {
                crc = scan(it, buf);
                length = it.size;
            }
            if (offset + 30 + name.length + length > 0xFFFFFFFFL) throw new IOException("too large");
            byte[] local = new byte[30];
            le32(local, 0, 0x04034b50);
            le16(local, 4, 10);                 /* 풀 때 필요한 판 1.0 */
            le16(local, 6, 0);                  /* 일반 플래그 */
            le16(local, 8, 0);                  /* STORED */
            le16(local, 10, DOS_TIME);
            le16(local, 12, DOS_DATE);
            le32(local, 14, crc);
            le32(local, 18, (int) length);
            le32(local, 22, (int) length);
            le16(local, 26, name.length);
            le16(local, 28, 0);                 /* extra 없음 */
            out.write(local);
            out.write(name);
            if (data != null) out.write(data);
            else copy(it, out, buf, crc);
            byte[] dir = new byte[46];
            le32(dir, 0, 0x02014b50);
            le16(dir, 4, 20);                   /* 만든 판 2.0(MS-DOS) */
            le16(dir, 6, 10);
            le16(dir, 8, 0);
            le16(dir, 10, 0);
            le16(dir, 12, DOS_TIME);
            le16(dir, 14, DOS_DATE);
            le32(dir, 16, crc);
            le32(dir, 20, (int) length);
            le32(dir, 24, (int) length);
            le16(dir, 28, name.length);
            /* extra · 설명 · 디스크 번호 · 속성 = 0 */
            le32(dir, 42, (int) offset);
            central.write(dir);
            central.write(name);
            offset += 30 + name.length + length;
        }
        byte[] cd = central.toByteArray();
        if (offset + cd.length > 0xFFFFFFFFL) throw new IOException("too large");
        out.write(cd);
        byte[] end = new byte[22];
        le32(end, 0, 0x06054b50);
        le16(end, 8, count);
        le16(end, 10, count);
        le32(end, 12, cd.length);
        le32(end, 16, (int) offset);
        out.write(end);
        out.flush();
    }

    /** 파일 항목 첫 읽기: CRC32 — 길이 · sha256 이 Item 과 다르면(임시 파일이 바뀌었거나 지워짐) IOException */
    private static int scan(Item it, byte[] buf) throws IOException {
        MessageDigest md;
        try { md = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IOException("SHA-256", e); }
        CRC32 c = new CRC32();
        long n = 0;
        try (InputStream in = new FileInputStream(it.file)) {
            for (int k; (k = in.read(buf)) > 0;) {
                c.update(buf, 0, k);
                md.update(buf, 0, k);
                n += k;
            }
        }
        if (n != it.size || !it.sha256.equals(hex(md.digest()))) throw new IOException("changed " + it.path);
        return (int) c.getValue();
    }

    /** 파일 항목 둘째 읽기: 흘려 쓰며 길이 · CRC32 를 첫 읽기와 맞춰 본다 */
    private static void copy(Item it, OutputStream out, byte[] buf, int crc) throws IOException {
        CRC32 c = new CRC32();
        long n = 0;
        try (InputStream in = new FileInputStream(it.file)) {
            for (int k; (k = in.read(buf)) > 0;) {
                if ((n += k) > it.size) throw new IOException("changed " + it.path);
                c.update(buf, 0, k);
                out.write(buf, 0, k);
            }
        }
        if (n != it.size || (int) c.getValue() != crc) throw new IOException("changed " + it.path);
    }

    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return sb.toString();
    }

    private static void le16(byte[] b, int at, int v) { b[at] = (byte) v; b[at + 1] = (byte) (v >>> 8); }
    private static void le32(byte[] b, int at, int v) { le16(b, at, v); le16(b, at + 2, v >>> 16); }

    /** 팩 zip 을 file 에 쓴다(fsync). 곡 팩 파일을 못 읽거나 쓰다가 실패하면(저장 공간 · 임시 파일이 지워짐)
     *  곡 팩을 빼고 한 번 더 쓰고 m.noSpace 를 켠다. 곡 팩 말고 남는 것이 없거나 그래도 안 되면 IOException. */
    public static void writeFile(File file, Made m) throws IOException {
        try {
            writeOnce(file, m.items);
            return;
        } catch (IOException e) {
            if (!file.delete()) { /* 없으면 그만 */ }
            if (!m.dropSongs()) throw e;
            m.noSpace = true;
            if (m.items.isEmpty()) throw e;
        }
        writeOnce(file, m.items);
    }

    private static void writeOnce(File file, List<Item> items) throws IOException {
        try (FileOutputStream fo = new FileOutputStream(file)) {
            BufferedOutputStream out = new BufferedOutputStream(fo, 1 << 16);
            write(out, items);
            out.flush();
            fo.getFD().sync();
        }
    }

    /* ── 만들기 ────────────────────────────────────────────────── */

    /** 만들기 진행 — 팩 id 와, 무대 팩이면 끝난 무대 수 · 전체, 곡 팩이면 끝난 곡 수 · 전체(그 밖은 0, 0). 일하는 스레드에서 불린다. */
    public interface Progress { void step(String pack, int done, int total); }

    /** 만든 결과 — 팩 파일(팩 차례) · 만든 팩 · 안 된 팩 · 안 된 까닭에 입력 확인 실패가 있었나 · 저장 공간 탓에 못 만든 곡 팩이 있나 ·
     *  곡 팩마다 로그 한 줄(화면 글 아님) */
    public static final class Made {
        public final List<Item> items = new ArrayList<>();
        public final List<String> made = new ArrayList<>(), failed = new ArrayList<>();
        public boolean badInput, noSpace;
        public final List<String> log = new ArrayList<>();
        /** 저장 공간 탓에 안 된 곡 팩(noSpace 를 켠 팩) */
        public final List<String> noRoom = new ArrayList<>();

        /** 곡 팩을 결과에서 뺀다(안 된 팩으로 — 저장 공간 탓). 뺀 것이 있으면 true */
        boolean dropSongs() {
            boolean any = false;
            for (Iterator<Item> i = items.iterator(); i.hasNext();) {
                if (i.next().pack.startsWith("song-")) { i.remove(); any = true; }
            }
            for (Iterator<String> i = made.iterator(); i.hasNext();) {
                String id = i.next();
                if (id.startsWith("song-")) { i.remove(); failed.add(id); noRoom.add(id); any = true; }
            }
            return any;
        }
    }

    /** 안 된 곡 팩(SongPacks.IDS 차례) — room 이 true 면 저장 공간 탓인 것, false 면 그 밖의 까닭(메모리 부족 · 표와 다름 등)인 것 */
    public static List<String> songsNotMade(Made m, boolean room) {
        List<String> out = new ArrayList<>();
        for (String id : SongPacks.IDS) {
            if (m.failed.contains(id) && !m.made.contains(id) && m.noRoom.contains(id) == room) out.add(id);
        }
        return out;
    }

    /** 무대 팩의 무대 수(진행 글의 전체) */
    static int stageCount(String id) { return StagePacks.SS1.equals(id) ? 13 : 17; }

    /** 곡 팩을 만들기 전에 남겨 둘 여유 */
    static final long ROOM_MARGIN = 16L << 20;
    /** 시험용: 0 이상이면 남은 자리를 이 값으로 본다 */
    static volatile long fakeUsable = -1;

    /** zip 안에서 항목 하나가 내용 밖으로 차지하는 바이트(머리 30 + 중앙 목록 46 + 이름 둘 + manifest 줄) 어림 상한 */
    private static long entryRoom(String path) { return 30 + 46 + 2L * path.length() + 120 + path.length(); }

    /** 이 곡 팩을 만들어 zip 에 넣을 자리가 있나: 임시 곡 파일(표 크기) + zip 전체(이미 만든 팩 + 이 팩) + 여유 */
    static boolean roomFor(String id, Made m, File dir) {
        long zip = 22 + entryRoom("manifest.json") + 512;
        for (Item it : m.items) zip += it.size + entryRoom(it.path);
        long pack = 0;
        for (String[] r : SongPacks.rows(id)) {
            long s = Long.parseLong(r[1]);
            pack += s;
            zip += s + entryRoom(r[0]);
        }
        long usable = fakeUsable >= 0 ? fakeUsable : dir.getUsableSpace();
        return usable >= pack + zip + ROOM_MARGIN;
    }

    private static void stopIf(Cancel c) {
        if (c.cancelled()) throw new CancellationException();
    }

    /** make(finder, p, null, null) — 곡 팩은 만들지 않는다 */
    public static Made make(RomFinder finder, Progress p) { return make(finder, p, null, null); }

    /** 찾은 롬으로 만들 수 있는 팩을 다 만든다(팩마다 따로 — 하나가 안 돼도 나머지는 만든다). 결과 확인(크기·sha256)은 각 팩 만들기가 한다.
     *  곡 팩은 songDir(임시 폴더, null 이면 곡 팩을 만들지 않음)에 곡 파일을 쓰고, 자리가 모자란 곡 팩은 건너뛴다(m.noSpace).
     *  cancel 이 true 가 되면 팩 사이 · 곡 사이에서 CancellationException(만든 곡 파일은 songDir 에 남을 수 있다). */
    public static Made make(RomFinder finder, Progress p, File songDir, BooleanSupplier cancel) {
        return make(finder, p, songDir, cancel, false);
    }

    /** A standalone sound pack uses the same scan and the same recipe as the full pack. */
    public static Made make(RomFinder finder, Progress p, File songDir, BooleanSupplier cancel, boolean soundsOnly) {
        final Cancel stop = () -> cancel != null && cancel.getAsBoolean();
        Made m = new Made();
        if (!soundsOnly && finder.done()) {
            stopIf(stop);
            if (p != null) p.step(EX, 0, 0);
            try {
                m.items.add(new Item(EX, ExPackMaker.FILE, ExPackMaker.make(finder.ss1(), finder.ss2())));
                m.made.add(EX);
            } catch (ExPackMaker.BadInput e) {
                m.badInput = true; m.failed.add(EX);
            } catch (RuntimeException e) {
                m.failed.add(EX);
            }
        }
        java.util.Map<Integer, byte[]> parts = finder.parts();
        for (final String id : soundsOnly ? SndPacks.IDS : RomFinder.NEO_PACKS) {
            if (!finder.ready(id) || id.startsWith("song-")) continue;   /* 곡 팩은 아래에서 */
            stopIf(stop);
            try {
                if (id.startsWith("stage-")) {
                    if (p != null) p.step(id, 0, stageCount(id));
                    byte[] b = StagePacks.make(id, parts, p == null ? null : (done, total) -> p.step(id, done, total));
                    m.items.add(new Item(id, StagePacks.file(id), b));
                } else {
                    if (p != null) p.step(id, 0, 0);
                    List<Item> got = new ArrayList<>();
                    for (SndPacks.Out o : SndPacks.make(id, parts, null)) got.add(new Item(id, o.path, o.data));
                    m.items.addAll(got);
                }
                m.made.add(id);
            } catch (StagePacks.BadInput | SndPacks.BadInput e) {
                m.badInput = true; m.failed.add(id);
            } catch (RuntimeException e) {
                m.failed.add(id);
            }
        }
        if (soundsOnly) return m;
        for (String id : SongPacks.IDS) {
            if (songDir == null || !finder.ready(id)) continue;
            stopIf(stop);
            if ((!songDir.isDirectory() && !songDir.mkdirs()) || !roomFor(id, m, songDir)) {
                m.noSpace = true;
                m.failed.add(id);
                m.noRoom.add(id);
                m.log.add(id + " skipped: no space");
                continue;
            }
            SongPacks.Result r = SongPacks.make(id, parts, songDir, p, stop);   /* 취소는 CancellationException 으로 밖에 */
            m.log.add(r.log());
            if (r.items != null) {
                m.items.addAll(r.items);
                m.made.add(id);
            } else {
                m.failed.add(id);
                if (r.badInput) m.badInput = true;
                if (r.noSpace) { m.noSpace = true; m.noRoom.add(id); }
            }
        }
        return m;
    }

    /* ── 만든 팩 zip 에 든 팩 ─────────────────────────────────── */

    private static String cachedKey;
    private static Set<String> cachedIds = Collections.emptySet();

    /** 만든 팩 zip 에 든 팩 id(팩마다 대표 항목 이름으로) — 없거나 못 읽으면 빈 집합. 크기·수정 시각이 같으면 지난번 결과 */
    public static synchronized Set<String> contents(File zip) {
        if (zip == null || !zip.isFile()) return Collections.emptySet();
        String key = zip.getPath() + ":" + zip.length() + ":" + zip.lastModified();
        if (key.equals(cachedKey)) return cachedIds;
        Set<String> ids = new HashSet<>();
        try (ZipFile z = new ZipFile(zip, StandardCharsets.ISO_8859_1)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (ExPackMaker.FILE.equals(n)) ids.add(EX);
                else if (StagePacks.file(StagePacks.SS1).equals(n)) ids.add(StagePacks.SS1);
                else if (StagePacks.file(StagePacks.SS2).equals(n)) ids.add(StagePacks.SS2);
                else if ("ss2_sndpack/map-ss2.tsv".equals(n)) ids.add(SndPacks.SS2);
                else if ("ss2_sndpack/map-ss4.tsv".equals(n)) ids.add(SndPacks.SS4);
                else for (String id : SongPacks.IDS) if (SongPacks.mapPath(id).equals(n)) ids.add(id);
            }
        } catch (IOException | RuntimeException unreadable) {
            ids.clear();
        }
        cachedKey = key;
        cachedIds = Collections.unmodifiableSet(ids);
        return cachedIds;
    }

    /** 이 판이 만든 팩 zip 인가 — manifest.json 머리(판 번호까지)가 이 판이 쓰는 것과 같은지. 옛 판의 zip 에는 본 앱 표와 맞지 않는 팩이 들 수 있다 */
    public static boolean current(File zip) {
        if (zip == null || !zip.isFile()) return false;
        byte[] want = ("{\"format\":1,\"maker\":\"" + MAKER + "\",\"maker_version\":" + MAKER_VERSION + ",").getBytes(StandardCharsets.UTF_8);
        try (ZipFile z = new ZipFile(zip, StandardCharsets.ISO_8859_1)) {
            ZipEntry e = z.getEntry("manifest.json");
            if (e == null) return false;
            byte[] got = new byte[want.length];
            int n = 0;
            try (InputStream in = z.getInputStream(e)) {
                for (int k; n < got.length && (k = in.read(got, n, got.length - n)) > 0;) n += k;
            }
            if (n != got.length) return false;
            if (Arrays.equals(want, got)) return true;
            // Version 7 uses the same recipes and file layout as version 8.
            want[want.length - 2] = (byte) '7';
            return Arrays.equals(want, got);
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
    }

    private PackFile() { }
}
