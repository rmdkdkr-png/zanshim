package com.ngpss2plus.extract.snd;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.io.DataInputStream;
import java.io.IOException;

/**
 * 짧은 소리 팩(snd-ss2 · snd-ss4) 만들기 — 유저의 네오지오 롬(M1 + V)에서 음성·효과음 WAV 와 map 조각을 만든다.
 * 안드로이드에 기대지 않는 순수 자바(정수 연산만)라 PC JVM 에서도 시험할 수 있고, 어느 기기에서나
 * 같은 바이트가 나온다. 롬 자료는 들어 있지 않다(무엇을 어디서 읽을지 적은 표와 결과 크기·sha256 만).
 *
 * 만드는 법(파일마다):
 *   1. M1 의 소리 기록(사쇼2 = 11바이트 표 넷, 효과음 번호는 이음표로 · 사쇼4 = 가족 포인터 표의 6바이트 기록)에서
 *      V 의 시작·끝(256 바이트 단위)과 칩 음량 IL(아래 5비트)을 읽는다.
 *   2. V(v1, v2, … 를 이어 붙인 주소)의 그 구간을 ADPCM-A 로 풀고 IL 의 음량 표(Q16)로 16비트로 만든다.
 *   3. 44100 Hz 로 바꿔 16비트 모노 WAV 로 쓴다. 앞뒤에 무음을 붙이지 않는다.
 * 팩 안 순서: map 조각 → WAV 이름 ASCII 오름차순.
 */
public final class SndPacks {
    public static final String SS2 = "snd-ss2", SS4 = "snd-ss4";
    public static final String[] IDS = {SS2, SS4};
    /** 소리 레시피 판(레시피를 바꾸면 올리고 결과 크기·sha256 도 새로) */
    public static final int RECIPE = SndRecipe.RECIPE;

    /** 필요한 롬 파일 하나(이름은 참고, 크기·CRC32 로만 알아본다). */
    public static final class Part {
        public final String role;
        public final int size, crc32;
        Part(String role, int size, int crc32) { this.role = role; this.size = size; this.crc32 = crc32; }
    }

    /** 파일 하나를 만들 때마다(WAV 기준) 부른다. */
    public interface Progress { void step(int done, int total); }

    /** 필요한 롬 파일이 없거나 크기·CRC32 가 다름. crc32 = 그 부품의 표 값. */
    public static final class BadInput extends Exception {
        private static final long serialVersionUID = 1L;
        public final int crc32;
        BadInput(int crc32) {
            super(Long.toHexString(0x100000000L | (crc32 & 0xFFFFFFFFL)).substring(1));
            this.crc32 = crc32;
        }
    }

    /** 만든 파일 하나. path = 시스템 폴더 아래 경로(예 "ss2_sndpack/cv_1C_13.wav"). */
    public static final class Out {
        public final String path;
        public final byte[] data;
        Out(String path, byte[] data) { this.path = path; this.data = data; }
    }

    /** 이 팩에 필요한 롬 파일(m1, v1, v2, …) */
    public static Part[] parts(String id) {
        SndRecipe.Pack pk = pack(id);
        Part[] out = new Part[pk.roles.length];
        for (int i = 0; i < out.length; i++) out[i] = new Part(pk.roles[i], pk.sizes[i], pk.crcs[i]);
        return out;
    }

    /** Read only finished map/WAV entries, using the same recipe sizes and digests as make(). */
    public static List<Out> readSaved(ZipFile archive, String id) throws IOException {
        SndRecipe.Pack recipe = pack(id);
        List<Out> out = new ArrayList<>();
        if (archive.getEntry(recipe.mapPath) == null) return out;
        out.add(readSavedEntry(archive, recipe.mapPath, recipe.mapSize, recipe.mapSha256));
        for (SndRecipe.Row row : recipe.rows)
            out.add(readSavedEntry(archive, row.path, row.size, row.sha256));
        return out;
    }

    private static Out readSavedEntry(ZipFile zip, String path, int size, String digest) throws IOException {
        ZipEntry entry = zip.getEntry(path);
        if (entry == null || entry.getSize() != size) throw new IOException(path);
        byte[] data = new byte[size];
        try (DataInputStream in = new DataInputStream(zip.getInputStream(entry))) {
            in.readFully(data);
        }
        if (!sha256(data).equals(digest)) throw new IOException(path);
        return new Out(path, data);
    }

    /**
     * 팩 하나를 만든다. byCrc = CRC32 → 롬 파일 바이트(다른 팩 것이 섞여 있어도 됨). 크기·CRC32 를 먼저 다시 잰다.
     * 결과 파일마다 크기·sha256 을 정해진 값과 맞춰 본다(값이 있는 것만, 틀리면 IllegalStateException).
     */
    public static List<Out> make(String id, Map<Integer, byte[]> byCrc, Progress p) throws BadInput {
        SndRecipe.Pack pk = pack(id);
        byte[][] got = new byte[pk.roles.length][];
        for (int i = 0; i < got.length; i++) {
            byte[] b = byCrc == null ? null : byCrc.get(pk.crcs[i]);
            if (b == null || b.length != pk.sizes[i] || crc32(b) != pk.crcs[i]) throw new BadInput(pk.crcs[i]);
            got[i] = b;
        }
        Records rec = new Records(pk.game, got);
        List<Out> out = new ArrayList<>(1 + pk.rows.length);
        StringBuilder sb = new StringBuilder();
        for (String ln : pk.mapLines) sb.append(ln).append('\n');
        byte[] map = sb.toString().getBytes(StandardCharsets.US_ASCII);
        check(pk.mapPath, map, pk.mapSize, pk.mapSha256);
        out.add(new Out(pk.mapPath, map));
        for (int i = 0; i < pk.rows.length; i++) {
            SndRecipe.Row r = pk.rows[i];
            byte[] wav = render(rec, r);
            check(r.path, wav, r.size, r.sha256);
            out.add(new Out(r.path, wav));
            if (p != null) p.step(i + 1, pk.rows.length);
        }
        return out;
    }

    /* ── 안쪽 ─────────────────────────────────────────────────── */

    private static SndRecipe.Pack pack(String id) {
        for (SndRecipe.Pack pk : SndRecipe.PACKS) if (pk.id.equals(id)) return pk;
        throw new IllegalArgumentException(String.valueOf(id));
    }

    /** 소리 기록 하나: V 바이트 구간 [s<<8, (e<<8)|0xFF], 되풀이(사쇼2 만), 칩 음량 */
    private static final class Rec {
        int s, e, rep, ls, le, il;
    }

    private static final class Records {
        final boolean ss2;
        final byte[] m1;
        final byte[][] v;
        final long[] vbase;
        final long vsize;
        final int[] famBase = new int[SndRecipe.SS4_FAMILIES.length];

        Records(String game, byte[][] parts) {
            ss2 = "ss2".equals(game);
            m1 = parts[0];
            v = new byte[parts.length - 1][];
            vbase = new long[v.length];
            long a = 0;
            for (int i = 0; i < v.length; i++) {
                v[i] = parts[i + 1];
                vbase[i] = a;
                a += v[i].length;
            }
            vsize = a;
            if (!ss2) {
                for (int k = 0; k < famBase.length; k++) famBase[k] = u16(SndRecipe.SS4_FAMILY_PTR + 2 * k);
            }
        }

        int u8(int a) {
            if (a < 0 || a >= m1.length) throw new IllegalStateException("m1 " + a);
            return m1[a] & 0xFF;
        }

        int u16(int a) { return u8(a) | u8(a + 1) << 8; }

        Rec rec(int tab, int idx) {
            Rec r = new Rec();
            if (ss2) {
                int a = SndRecipe.SS2_TABLE_BASE[tab] + idx * SndRecipe.SS2_REC;
                r.s = u16(a + 1);
                r.e = u16(a + 3);
                r.rep = u8(a + 5);
                r.ls = u16(a + 6);
                r.le = u16(a + 8);
                r.il = u8(a + SndRecipe.SS2_VOL) & 31;
            } else {
                int a = famBase[tab] + idx * SndRecipe.SS4_REC;
                r.s = u16(a + 1);
                r.e = u16(a + 3);
                r.il = u8(a + SndRecipe.SS4_VOL) & 31;
            }
            return r;
        }

        Rec single(int code) {
            if (!ss2) throw new IllegalStateException("single");
            return rec(0, u8(SndRecipe.SS2_SINGLE_MAP + code - SndRecipe.SS2_SINGLE_FIRST));
        }

        /** V 바이트 [lo, hi] (hi 포함) */
        byte[] span(long lo, long hi) {
            if (lo < 0 || hi < lo || hi >= vsize) throw new IllegalStateException("sample range");
            byte[] out = new byte[(int) (hi - lo + 1)];
            for (int i = 0; i < v.length; i++) {
                long s = Math.max(lo, vbase[i]), e = Math.min(hi + 1, vbase[i] + v[i].length);
                if (s < e) System.arraycopy(v[i], (int) (s - vbase[i]), out, (int) (s - lo), (int) (e - s));
            }
            return out;
        }
    }

    /** 한 파일의 조각들: 기록 구간(되풀이 포함)을 차례로 잇는다 */
    private static byte[] render(Records rd, SndRecipe.Row row) {
        int[] mul = SndRecipe.MUL[row.mul];
        // 조각마다: 바이트(ADPCM-A) + 음량 Q16
        List<byte[]> chunks = new ArrayList<>();
        List<Integer> arg = new ArrayList<>();
        long total = 0;
        for (int i = 0; i < row.segs.length; i += 3) {
            int kind = row.segs[i], x = row.segs[i + 1], y = row.segs[i + 2];
            Rec r = kind == SndRecipe.SEG_CODE ? rd.single(y) : rd.rec(x, y);
            if (r.s > r.e) throw new IllegalStateException("record " + row.path);
            int m = mul[r.il];
            if (r.rep == 0) {
                chunks.add(rd.span((long) r.s << 8, ((long) r.e << 8) | 0xFF));
                arg.add(m);
            } else {
                chunks.add(rd.span((long) r.s << 8, ((long) r.le << 8) | 0xFF));
                arg.add(m);
                for (int k = 0; k < r.rep; k++) {
                    chunks.add(rd.span((long) r.ls << 8, ((long) r.e << 8) | 0xFF));
                    arg.add(m);
                }
            }
        }
        for (byte[] c : chunks) total += 2L * c.length;
        if (total > Integer.MAX_VALUE / 4) throw new IllegalStateException("too long " + row.path);
        int[] s = new int[(int) total];
        int at = 0;
        for (int i = 0; i < chunks.size(); i++) {
            byte[] c = chunks.get(i);
            at += AdpcmA.decode(c, 0, c.length, arg.get(i), s, at);
        }
        return Wav44.make(s, at);
    }

    private static int crc32(byte[] b) {
        CRC32 c = new CRC32();
        c.update(b, 0, b.length);
        return (int) c.getValue();
    }

    private static void check(String path, byte[] data, int size, String sha256) {
        if (sha256 == null) return;
        if (data.length != size || !sha256.equals(sha256(data)))
            throw new IllegalStateException(path + " mismatch");
    }

    static String sha256(byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256", e);
        }
    }

    private SndPacks() { }
}
