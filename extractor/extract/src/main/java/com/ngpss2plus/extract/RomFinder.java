/* 2026-12-06: Updated for the Zanshim R37 optional sound pack. */
package com.ngpss2plus.extract;

import com.ngpss2plus.extract.snd.SndPacks;
import com.ngpss2plus.extract.stage.StagePacks;
import com.ngpss2plus.pocketcore.Archives;
import com.ngpss2plus.pocketcore.RomIdentity;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 롬을 실제 내용으로 알아본다. 파일 이름·압축 여부와 상관없다.
 * · 원본 롬 두 가지(흑백 NGP 사무라이 쇼다운!, NGPC 사무라이 쇼다운! 2) = md5. 본 앱의 Archives(zip·7z 읽기)·RomIdentity(원본 md5 표)를 그대로 쓴다.
 * · 네오지오 세트(사무라이 쇼다운 · 2 · 4 · 3)의 롬 파일 = 크기 + CRC32(무대·소리·곡 팩이 쓰는 것만 — StagePacks·SndPacks·SongPacks 의 부품 표).
 *   zip 은 중앙 목록의 크기·CRC32 가 표와 같은 항목만 풀고, 낱파일은 이름(세 자리 번호와 «-» 로 시작하는 .bin · .p1 · .sp2 · .c1 ·
 *   .m1 · .v1 · .s1 꼴)과 크기가 맞을 때만 읽는다. 읽은 바이트는 크기·CRC32 를 다시 재서 맞을 때만 받아 둔다. 네오지오 세트의 7z 는 보지 않는다.
 * 안드로이드에 기대지 않는다(폴더 훑기는 MainActivity 가 문서 선택기로, «ROM 스캔»은 PhoneScan 이 File 로 한다).
 */
public final class RomFinder {
    /** 무대·소리·곡 팩 id(만드는 차례) */
    public static final String[] NEO_PACKS = {StagePacks.SS1, StagePacks.SS2, SndPacks.SS2, SndPacks.SS4,
            SongPacks.SS1, SongPacks.SS2, SongPacks.SS3, SongPacks.SS4};
    /** 네오지오 세트(«롬» 카드 차례): 사무라이 쇼다운 · 2 · 4 · 3(3 은 나중에 더해 끝에) — 세트마다 그 세트 롬을 쓰는 팩 */
    public static final String[][] NEO_SETS = {{StagePacks.SS1, SongPacks.SS1}, {StagePacks.SS2, SndPacks.SS2, SongPacks.SS2},
            {SndPacks.SS4, SongPacks.SS4}, {SongPacks.SS3}};
    /** 롬 파일 하나 크기 상한(네오지오 부품 표의 가장 큰 것) */
    public static final int MAX_PART = 4 << 20;
    static final int POCKET_SIZE = 2 << 20;
    private static final int SS1_CRC = 0x32e4696a, SS2_CRC = 0x4f7fb156;

    /** .bin 은 세트의 롬 번호 꼴(«045-p1.bin» 등)만 — 다른 게임기의 .bin 롬을 하나하나 읽지 않게 */
    private static final Pattern NEO_NAME = Pattern.compile("\\d{3}-.*\\.bin|.*\\.(p|sp|c|m|v|s)\\d+");
    private static final Pattern HNG_ARCHIVE = Pattern.compile("sams64(?:_2)?(?:_full)?\\.zip");
    /** CRC32 → 크기(부품 표 전부 — 찾기만 한다) */
    private static final Map<Integer, Integer> SIZES = new HashMap<>();
    /** 팩 id → 그 팩 부품의 CRC32(표 순서) */
    private static final Map<String, int[]> PACK_CRCS = new HashMap<>();
    static {
        for (String id : NEO_PACKS) {
            int[] crcs;
            if (id.startsWith("stage-")) {
                StagePacks.Part[] ps = StagePacks.parts(id);
                crcs = new int[ps.length];
                for (int i = 0; i < ps.length; i++) { crcs[i] = ps[i].crc32; SIZES.put(ps[i].crc32, ps[i].size); }
            } else if (id.startsWith("song-")) {
                SongPacks.Part[] ps = SongPacks.parts(id);
                crcs = new int[ps.length];
                for (int i = 0; i < ps.length; i++) { crcs[i] = ps[i].crc32; SIZES.put(ps[i].crc32, ps[i].size); }
            } else {
                SndPacks.Part[] ps = SndPacks.parts(id);
                crcs = new int[ps.length];
                for (int i = 0; i < ps.length; i++) { crcs[i] = ps[i].crc32; SIZES.put(ps[i].crc32, ps[i].size); }
            }
            PACK_CRCS.put(id, crcs);
        }
    }

    private final Set<Integer> arcadeSets = new HashSet<>();
    private volatile boolean includePlus;
    private boolean motionFound;
    synchronized void foundMotion() { motionFound = true; }
    boolean pocketComplete() { return ss2 != null && (!includePlus || ss1 != null); }

    public RomFinder() { this(true); }
    RomFinder(boolean includePlus) { this.includePlus = includePlus; }
    boolean includesPlus() { return includePlus; }
    void setIncludePlus(boolean enable) { includePlus = enable; }
    private Map<Integer,Integer> wantedChips() { return includePlus ? SIZES : Collections.emptyMap(); }

    // R37 stage palettes and tiles. The sound-board part tables for 1–4 are already in SongPacks.
    private static final int[][] LATER_STAGE_CRCS = {
        {0xe86ca4af,0x07a233bc,0x7a413592},
        {0x1a5cb56d,0x68f2ed95,0xa6e9aff0,0x9cfbb22d,0x685efc32},
        {0xfb7a6bba,0x63492ea6,0x4f97661a,0xa3afda4f,0x8c3c7502,0x32d5e2e2,0x6ce085bc,0x05c8dc8e,0x1417b742,0xd49773cd}
    };
    private static final int[][] LATER_STAGE_MIB = {{1,4,4}, {1,4,4,4,4}, {4,4,8,8,8,8,8,8,8,8}};

    private static int arcadeSet(Map<Integer,Long> chips) {
        for (int i=0; i<5; i++) {
            boolean full = true;
            if (i < 2) {
                for (StagePacks.Part p : StagePacks.parts(StagePacks.IDS[i]))
                    full &= chips.getOrDefault(p.crc32,-1L) == p.size;
            } else {
                for (int j=0; j<LATER_STAGE_CRCS[i-2].length; j++)
                    full &= chips.getOrDefault(LATER_STAGE_CRCS[i-2][j],-1L) == (LATER_STAGE_MIB[i-2][j] << 20);
            }
            if (i < 4) {
                for (SongPacks.Part p : SongPacks.parts(SongPacks.IDS[i]))
                    full &= chips.getOrDefault(p.crc32,-1L) == p.size;
            } else {
                full &= chips.getOrDefault(0xadeebf40,-1L) == 524288
                        && chips.getOrDefault(0x76a94127,-1L) == (8 << 20)
                        && chips.getOrDefault(0x4ba507f1,-1L) == (8 << 20);
            }
            if (full) return i;
        }
        return -1;
    }

    synchronized void foundArcadeSet(int index) { arcadeSets.add(index); }
    synchronized int arcadeCount() { return arcadeSets.size(); }
    private synchronized boolean allArcades() { return arcadeSets.size() == 5; }

    private volatile byte[] ss1, ss2;
    /** 받아 둔 네오지오 롬 파일: CRC32 → 바이트(이 객체 잠금 안에서만) */
    private final Map<Integer, byte[]> parts = new HashMap<>();

    public byte[] ss1() { return ss1; }
    public byte[] ss2() { return ss2; }
    /** 원본 둘(신캐 EX 재료)을 다 찾았나 */
    public boolean done() { return ss1 != null && ss2 != null; }

    /** 그 팩(무대·소리·곡)의 롬 파일을 다 찾았나 */
    public synchronized boolean ready(String id) {
        int[] crcs = PACK_CRCS.get(id);
        if (crcs == null) return false;
        for (int c : crcs) if (!parts.containsKey(c)) return false;
        return true;
    }

    /** 네오지오 세트 하나(NEO_SETS 차례)의 찾은 정도 — 0 없음 · 1 일부 · 2 다 */
    public synchronized int setState(int set) {
        return state(NEO_SETS[set]);
    }

    public synchronized int state(String... packs) {
        int have = 0, all = 0;
        for (String id : packs) for (int c : PACK_CRCS.get(id)) { all++; if (parts.containsKey(c)) have++; }
        return have == 0 ? 0 : have == all ? 2 : 1;
    }

    /** 네오지오 롬 파일을 다 찾았나 */
    public synchronized boolean neoDone() {
        return !includePlus || parts.size() >= SIZES.size();
    }

    /** 찾을 것을 다 찾았나(원본 둘 + 네오지오 롬 파일 전부) — 찾기를 멈춘다 */
    public synchronized boolean allFound() { return includePlus ? done() && neoDone() : allArcades() && ss2 != null && motionFound; }

    /** 만들 수 있는 팩이 하나라도 있나 */
    public boolean anyReady() {
        if (done()) return true;
        for (String id : NEO_PACKS) if (ready(id)) return true;
        return false;
    }

    /** 받아 둔 네오지오 롬 파일(CRC32 → 바이트, 찾기만 하는 사본 표) */
    public synchronized Map<Integer, byte[]> parts() { return Collections.unmodifiableMap(new HashMap<>(parts)); }

    /** 살펴볼 이름인가 — 롬(.ngp .ngc .npc) · 압축(.zip .7z) · 네오지오 롬 파일 이름 꼴. */
    public boolean wants(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        if (HNG_ARCHIVE.matcher(lower).matches()) return false;
        return (!includePlus && lower.endsWith(".zmp")) || Archives.isRomName(name) || Archives.isArchiveName(name) || (includePlus && neoName(name));
    }

    public static boolean wanted(String name) {
        return Archives.isRomName(name) || Archives.isArchiveName(name) || neoName(name);
    }

    public static boolean isArchive(String name) {
        return Archives.isArchiveName(name);
    }

    /** 네오지오 롬 파일 이름 꼴인가(«045-c1.bin» 꼴 .bin · .p1 · .sp2 · .c1 · .m1 · .v1 · .s1 …, 대소문자 무시) */
    public static boolean neoName(String name) {
        return name != null && NEO_NAME.matcher(name.toLowerCase(Locale.ROOT)).matches();
    }

    /** 이 크기의 파일이 네오지오 부품일 수 있나 */
    public boolean neoSize(long size) {
        if (size <= 0 || size > MAX_PART) return false;
        return wantedChips().containsValue((int)size);
    }

    /** 롬 바이트 하나를 본다. 찾던 원본이면 받아 두고 true. */
    public synchronized boolean offer(byte[] data) {
        if (data == null || data.length != POCKET_SIZE) return false;
        String md5 = RomIdentity.md5(data);
        if (includePlus && ss1 == null && ExPackMaker.SS1_MD5.equals(md5)) { ss1 = data; return true; }
        if (ss2 == null && ExPackMaker.SS2_MD5.equals(md5)) { ss2 = data; return true; }
        return false;
    }

    /** 네오지오 롬 파일 바이트 하나를 본다 — 크기·CRC32 가 부품 표와 같고 아직 없으면 받아 두고 true. */
    public boolean offerPart(byte[] data) {
        if (data == null || !neoSize(data.length)) return false;
        int crc = crc32(data);
        Integer size = wantedChips().get(crc);
        if (size == null || size != data.length) return false;
        synchronized (this) {
            if (parts.containsKey(crc)) return false;
            parts.put(crc, data);
            return true;
        }
    }

    private synchronized boolean has(int crc) { return parts.containsKey(crc); }

    static int crc32(byte[] b) {
        CRC32 c = new CRC32();
        c.update(b, 0, b.length);
        return (int) c.getValue();
    }

    /** 이 압축을 아직 열어 볼 까닭이 있나 — 원본 둘을 다 못 찾았거나, zip 이고 네오지오 롬 파일을 다 못 찾았을 때.
     *  false 면 열지 않는다(«…»으로도 세지 않는다). */
    public boolean needsArchive(String name) {
        if (!pocketComplete()) return true;
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".zip") && (!neoDone() || !allArcades());
    }

    /** 압축 파일 안의 롬을 본다 — 원본 롬(둘 다 찾으면 그만 푼다)과, zip 이면 네오지오 롬 파일.
     *  true = 압축 안에 원본 롬 또는 부품 표와 크기·CRC32 가 같은 항목이 있었음, 또는 원본을 이미 다 찾아 롬 항목은 볼 까닭이 없었음
     *  (zip 이면 중앙 목록은 열렸음). false 면 부르는 쪽이 holdsNoRom 으로 «…»을 가린다. */
    public boolean offerArchive(File archive) {
        return offerArchive(archive, archive.getName());
    }

    public boolean offerArchive(File archive, String name) {
        if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            try { inspectZip(archive); return true; }
            catch (IOException unreadable) { return false; }
        }
        if (pocketComplete()) return true;
        final boolean[] seen = {false};
        Archives.forEachRom(archive, name, (entry, data) -> {
            seen[0] = true;
            offer(data);
            return !pocketComplete();
        });
        return seen[0];
    }

    /** Open one central directory to identify an arcade source, pocket ROMs and all needed chips.
     * A readable ZIP with no matching game returns -1. Only an I/O failure calls for another access method. */
    int inspectZip(File archive) throws IOException {
        try (ZipFile zip = new ZipFile(archive, StandardCharsets.ISO_8859_1)) {
            Map<Integer,Long> chips = zip.size() <= 512 ? new HashMap<>() : null;
            for (Enumeration<? extends ZipEntry> it = zip.entries(); it.hasMoreElements();) {
                ZipEntry entry = it.nextElement();
                if (entry.isDirectory()) continue;
                int crc = (int)entry.getCrc();
                long size = entry.getSize();
                if (chips != null) chips.put(crc, size);
                boolean pocket = size == POCKET_SIZE && ((includePlus && crc == SS1_CRC && ss1 == null)
                        || (crc == SS2_CRC && ss2 == null)) && Archives.isRomName(entry.getName());
                Integer wanted = wantedChips().get(crc);
                boolean chip = wanted != null && size == wanted && !has(crc);
                if (!pocket && !chip) continue;
                try (InputStream in = zip.getInputStream(entry)) {
                    byte[] data = readExactly(in, (int)size);
                    if (pocket) offer(data);
                    if (chip) offerPart(data);
                } catch (IOException | RuntimeException badEntry) { /* Check remaining independent entries. */ }
            }
            return chips == null || chips.size() < 5 ? -1 : arcadeSet(chips);
        } catch (IllegalArgumentException badArchive) {
            throw new IOException("unreadable ZIP", badArchive);
        }
    }

    /** 스트림에서 꼭 n 바이트 — 모자라거나 남으면 null */
    static byte[] readExactly(InputStream in, int n) throws IOException {
        if (in == null || n <= 0) return null;
        byte[] b = new byte[n];
        int at = 0;
        while (at < n) {
            int r = in.read(b, at, n - at);
            if (r < 0) return null;
            if (r == 0) throw new IOException("read stalled");
            at += r;
        }
        return in.read() < 0 ? b : null;
    }

    /** offerArchive 가 롬을 하나도 못 봤을 때: 압축은 멀쩡하고 롬 이름 항목이 없을 뿐인가(사진 묶음 등 — «…»으로 세지 않는다).
     *  zip 은 항목 이름까지 본다(롬 이름 항목이 있는데 못 봤으면 false). 7z 는 머리 서명만 본다(항목 목록은 Archives 안에만 있음). */
    public static boolean holdsNoRom(File archive, String name) {
        if (name != null && name.toLowerCase(Locale.ROOT).endsWith(".7z")) {
            byte[] sig = new byte[6];
            try (FileInputStream in = new FileInputStream(archive)) {
                return in.read(sig) == 6 && (sig[0] & 0xFF) == 0x37 && (sig[1] & 0xFF) == 0x7A && (sig[2] & 0xFF) == 0xBC
                        && (sig[3] & 0xFF) == 0xAF && (sig[4] & 0xFF) == 0x27 && (sig[5] & 0xFF) == 0x1C;
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }
        for (Charset cs : new Charset[]{StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1}) {   /* 이름이 UTF-8 이 아닌 zip 도 */
            try (ZipFile z = new ZipFile(archive, cs)) {
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (!e.isDirectory() && Archives.isRomName(Archives.baseName(e.getName()))) return false;
                }
                return true;
            } catch (IOException | RuntimeException e) {
                /* 다음 글자 판으로 */
            }
        }
        return false;
    }
}
