package com.ngpss2plus.extract;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 신캐 EX 팩(ss2ex.bin) 만들기 — PC 용 파이썬 팩 도구((묶음 밖 도구) · (묶음 밖 도구))를 그대로 옮긴 것(같은 바이트가 나온다).
 * 안드로이드에 기대지 않는 순수 자바라 PC JVM 에서도 시험할 수 있다. 롬 자료는 들어 있지 않다.
 *
 * 입력: 흑백 NGP 사무라이 쇼다운! 원본(.ngp) + NGPC 사무라이 쇼다운! 2 원본(.ngc). 둘 다 md5 로 원본인지 먼저 본다.
 * 흑백 롬의 칼한조·잔쿠로 그림·동작을 사쇼2 형식으로 바꿔 흑백 롬 빈자리(0x3CB000~)에 얹은 2MB 위쪽 롬 + 칸 정보.
 * 코어가 위쪽 롬을 4MB 카트의 0x800000 에 단다.
 *
 * ss2ex.bin (리틀 엔디언)
 *   0  'SS2EX\0\0\1'
 *   8  u32 판(1)    12 u32 위쪽 롬 크기(0x200000)    16 u32 캐릭터 수
 *   20 캐릭터마다 32바이트: u8 CS u8 TS u8 CM u8 TM, u32 그림표 u32 프레임 바탕 u32 표 자리 u32 표 자리 크기 u32 BOXBASE u32 0 u32 0
 *   그다음 위쪽 롬 2MB.
 */
public final class ExPackMaker {
    public static final String SS1_MD5 = "d13f954b2f1c703bdf857837c24e332e";   // 흑백 NGP 사무라이 쇼다운! 원본
    public static final String SS2_MD5 = "8d6a36acd3b171970d87d2fca6796a4a";   // NGPC 사무라이 쇼다운! 2 원본
    public static final String FILE = "ss2ex.bin";
    public static final int SIZE = 2097236;
    public static final String SHA256 = "dda87781af245627d5bc785c44dc34eb3a0566c5c6b7270cbb5f015c32e40f7a";

    private static final int D = 0x600000;          // 흑백 주소 0x2xxxxx → 위쪽 0x8xxxxx
    private static final int FREE = 0x9CB000;       // 흑백 롬 0x3CAA45 부터 비어 있음
    private static final int LIMIT = 0x9F0000;
    private static final int BOXBASE = 0x18B4;      // 사쇼2 판정표 길이(0x18B1) 올림
    private static final int AREA = 0x3000;         // 캐릭터마다 실행 때 표 자리
    private static final int[][] CHARS = {          // CS, TS, CM, TM — 칼한조, 잔쿠로
            {6, 0x18, 6, 0x18},
            {3, 0x0C, 10, 0x28},
    };

    /** 입력이 확인된 원본이 아님. which = "ss1" 또는 "ss2". */
    public static final class BadInput extends Exception {
        public final String which;
        BadInput(String which) { super(which); this.which = which; }
    }

    /** 원본 두 개로 ss2ex.bin 을 만든다. 나온 결과의 크기·sha256 도 정해진 값과 맞춰 본다(틀리면 IllegalStateException). */
    public static byte[] make(byte[] ss1, byte[] ss2) throws BadInput {
        if (ss1 == null || !SS1_MD5.equals(hex("MD5", ss1))) throw new BadInput("ss1");
        if (ss2 == null || !SS2_MD5.equals(hex("MD5", ss2))) throw new BadInput("ss2");
        byte[] out = build(ss1, ss2);
        if (out.length != SIZE || !SHA256.equals(hex("SHA-256", out)))
            throw new IllegalStateException("ss2ex.bin mismatch");
        return out;
    }

    public static String hex(String algorithm, byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance(algorithm).digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(algorithm, e);
        }
    }

    /* ── 롬 읽기(ngfx_ex.Game) ─────────────────────────────────── */

    private static final class Game {
        final byte[] r;
        final int root;
        Game(byte[] r, int root) { this.r = r; this.root = root; }
        int off(int a, int n) {
            int o = (a & 0xFFFFFF) - 0x200000;
            if (o < 0 || o + n > r.length) throw new IllegalStateException("rom address " + Integer.toHexString(a));
            return o;
        }
        int u8(int a) { return r[off(a, 1)] & 0xFF; }
        int s8(int a) { return r[off(a, 1)]; }
        int u16(int a) { int o = off(a, 2); return (r[o] & 0xFF) | (r[o + 1] & 0xFF) << 8; }
        int u32(int a) {
            int o = off(a, 4);
            return (r[o] & 0xFF) | (r[o + 1] & 0xFF) << 8 | (r[o + 2] & 0xFF) << 16 | (r[o + 3] & 0xFF) << 24;
        }
        boolean ok(int a) { int x = a & 0xFFFFFF; return x >= 0x200000 && x < 0x200000 + r.length; }
        int atab(int t) { return u32(u32(root) + t) & 0xBFFFFF; }
        int fbase(int t) { return u32(u32(root + 4) + t) & 0xFFFFFF; }
        int nAnims(int t) {
            int a = atab(t), k = 0;
            while (k < 512) {
                int p = u32(a + 4 * k);
                if (p != 0 && !ok(p & 0xFFFFFF)) break;
                k++;
            }
            return k;
        }
    }

    private static final class Step {
        int dur, fl;
        int[] opt;
        int[][] pieces;     // x, y, hf, vf
        int[] tiles;
    }

    /** 흑백 단계: 머리 선택 단어(mask&0x1F), A(조각 수), 3바이트 타일 목록, 조각 (x,y) — 값>>1 이 자리, 낮은 비트가 뒤집기 */
    private static List<Step> monoSteps(Game g, int t, int anim) {
        int s = g.u32(g.atab(t) + anim) & 0xFFFFFF;
        List<Step> out = new ArrayList<>();
        for (int k = 0; k < 64; k++) {
            Step st = new Step();
            st.dur = g.u8(s + 4 * k);
            st.fl = g.u8(s + 4 * k + 1);
            int off = g.u16(s + 4 * k + 2);
            int h = s + off;
            int n = Integer.bitCount(st.fl & 0x1F);
            st.opt = new int[n];
            for (int i = 0; i < n; i++) st.opt[i] = g.u16(h + 2 * i);
            int p = h + 2 * n;
            int a = g.u8(p); p += 1;
            int lst = g.u8(p) | g.u8(p + 1) << 8 | g.u8(p + 2) << 16; p += 3;
            int cnt = a & 0x7F;
            st.pieces = new int[cnt][];
            for (int i = 0; i < cnt; i++) {
                int x = g.s8(p), y = g.s8(p + 1); p += 2;
                st.pieces[i] = new int[]{x >> 1, y >> 1, x & 1, y & 1};
            }
            if (g.ok(lst)) {
                st.tiles = new int[cnt];
                for (int i = 0; i < cnt; i++) st.tiles[i] = g.u16(lst + 2 * i);
            } else st.tiles = new int[0];
            out.add(st);
            if ((st.fl & 0x80) != 0) break;
        }
        return out;
    }

    /* ── 변환(make_expack.convert) ─────────────────────────────── */

    private static final class Blob {
        final int base;
        final ByteArrayOutputStream b = new ByteArrayOutputStream();
        Blob(int base) { this.base = base; }
        int here() { return base + b.size(); }
        void align(int n) { while (b.size() % n != 0) b.write(0); }
        int put(byte[] data) { int a = here(); b.write(data, 0, data.length); return a; }
    }

    private static final class Converted {
        byte[] blob;
        int tab, frameBase;
    }

    private static final class Hdr {
        int dur, fl;
        int[] opt;
        List<int[]> entries;   // fid, x, y
    }

    private static Converted convert(Game m, Game s, int tm, int ts, int outBase) {
        int nm = m.nAnims(tm), atabM = m.atab(tm);
        List<List<Step>> anims = new ArrayList<>();
        int maxtile = 0;
        for (int k = 0; k < nm; k++) {
            int p = m.u32(atabM + 4 * k);
            if (p == 0) { anims.add(null); continue; }
            List<Step> steps = monoSteps(m, tm, 4 * k);
            for (Step st : steps) for (int t : st.tiles) maxtile = Math.max(maxtile, t);
            anims.add(steps);
        }
        Blob blob = new Blob(outBase);
        int bankM = m.fbase(tm);
        blob.align(4);
        int from = bankM - 0x200000;
        if (from < 0 || from > m.r.length) throw new IllegalStateException("bank");
        int to = Math.min(m.r.length, from + (maxtile + 1) * 16);
        byte[] bank = new byte[to - from];
        System.arraycopy(m.r, from, bank, 0, bank.length);
        int bankAddr = blob.put(bank);
        blob.align(4);
        final int cell = blob.put(le32(bankAddr));

        final Map<String, Integer> frec = new HashMap<>();
        final ByteArrayOutputStream fblob = new ByteArrayOutputStream();
        // 빈 단계: 둘째 바이트 0xFF → 사쇼2 스프라이트 엔진·조각 세기가 건너뜀
        final int emptyFid = fblob.size();
        fblob.write(0x80); fblob.write(0xFF); write32(fblob, cell); write16(fblob, 0);

        List<List<Hdr>> scripts = new ArrayList<>();
        for (List<Step> steps : anims) {
            if (steps == null) { scripts.add(null); continue; }
            List<Hdr> hdrs = new ArrayList<>();
            for (Step st : steps) {
                int fl = st.fl, mask4 = fl & 0x0F;
                int nopt = Math.min(Integer.bitCount(mask4), st.opt.length);
                int[] opt = new int[nopt];
                for (int i = 0; i < nopt; i++) {
                    int w = st.opt[i];
                    opt[i] = (w & 0x8000) != 0 ? w : (w + BOXBASE) & 0xFFFF;
                }
                LinkedHashMap<Integer, List<int[]>> groups = new LinkedHashMap<>();
                int np = Math.min(st.pieces.length, st.tiles.length);
                for (int i = 0; i < np; i++) {
                    int[] pc = st.pieces[i];
                    int key = Math.floorMod(pc[0], 8) * 8 + Math.floorMod(pc[1], 8);
                    groups.computeIfAbsent(key, x -> new ArrayList<>())
                            .add(new int[]{pc[0], pc[1], pc[2], pc[3], st.tiles[i]});
                }
                List<int[]> entries = new ArrayList<>();
                for (List<int[]> lst : groups.values()) {
                    int ox = Integer.MAX_VALUE, oy = Integer.MAX_VALUE;
                    for (int[] q : lst) { ox = Math.min(ox, q[0]); oy = Math.min(oy, q[1]); }
                    // 프레임 레코드: 조각마다 (속성|끝 0x80, 자리) · u32 칸 · 타일 번호 u16 들
                    ByteArrayOutputStream rec = new ByteArrayOutputStream();
                    for (int i = 0; i < lst.size(); i++) {
                        int[] q = lst.get(i);
                        int col = (q[0] - ox) / 8, row = (q[1] - oy) / 8;
                        if (col < 0 || col >= 16 || row < 0 || row >= 16) throw new IllegalStateException("piece");
                        int attr = (q[2] != 0 ? 0x40 : 0) | (q[3] != 0 ? 0x20 : 0);
                        rec.write(attr | (i == lst.size() - 1 ? 0x80 : 0));
                        rec.write((row << 4) | col);
                    }
                    write32(rec, cell);
                    for (int[] q : lst) write16(rec, q[4]);
                    if (rec.size() % 2 != 0) rec.write(0);
                    byte[] r = rec.toByteArray();
                    // 조각·타일이 같으면 레코드 바이트도 같다(그 역도) — 바이트를 열쇠로 같은 프레임을 한 번만 싣는다
                    String key = new String(r, StandardCharsets.ISO_8859_1);
                    Integer fid = frec.get(key);
                    if (fid == null) {
                        fid = fblob.size();
                        fblob.write(r, 0, r.length);
                        frec.put(key, fid);
                    }
                    entries.add(new int[]{fid, ox, oy});
                }
                Hdr h = new Hdr();
                h.dur = st.dur; h.fl = (fl & 0xC0) | mask4; h.opt = opt; h.entries = entries;
                hdrs.add(h);
            }
            scripts.add(hdrs);
        }
        blob.align(4);
        int frameBase = blob.put(fblob.toByteArray());

        List<Integer> scriptAddr = new ArrayList<>();
        for (List<Hdr> hdrs : scripts) {
            if (hdrs == null) { scriptAddr.add(0); continue; }
            blob.align(2);
            int s0 = blob.here(), n = hdrs.size();
            byte[] body = new byte[4 * n];
            ByteArrayOutputStream tail = new ByteArrayOutputStream();
            for (int i = 0; i < n; i++) {
                Hdr h = hdrs.get(i);
                int rel = 4 * n + tail.size();
                if (h.dur > 0xFF || h.fl > 0xFF || rel > 0xFFFF) throw new IllegalStateException("step header");
                body[4 * i] = (byte) h.dur;
                body[4 * i + 1] = (byte) h.fl;
                body[4 * i + 2] = (byte) rel;
                body[4 * i + 3] = (byte) (rel >> 8);
                for (int w : h.opt) write16(tail, w);
                List<int[]> entries = h.entries;
                if (entries.isEmpty()) { entries = new ArrayList<>(); entries.add(new int[]{emptyFid, 0, 0}); }
                for (int j = 0; j < entries.size(); j++) {
                    int[] e = entries.get(j);
                    int last = j == entries.size() - 1 ? 0x8000 : 0;
                    write16(tail, (e[0] & 0x7FFF) | last);
                    tail.write(Math.max(-128, Math.min(127, e[1])) & 0xFF);
                    tail.write(Math.max(-128, Math.min(127, e[2])) & 0xFF);
                }
            }
            byte[] tb = tail.toByteArray();
            byte[] all = new byte[body.length + tb.length];
            System.arraycopy(body, 0, all, 0, body.length);
            System.arraycopy(tb, 0, all, body.length, tb.length);
            blob.put(all);
            scriptAddr.add(s0);
        }
        blob.align(4);
        int atabS = s.atab(ts);
        ByteArrayOutputStream tab = new ByteArrayOutputStream();
        write32(tab, s.u32(atabS));          // 사쇼2 빈 동작 0·1 (코어가 실행 때 올라간 롬 값으로 다시 씀)
        write32(tab, s.u32(atabS + 4));
        for (int a : scriptAddr) write32(tab, a);
        Converted c = new Converted();
        c.tab = blob.put(tab.toByteArray());
        c.frameBase = frameBase;
        c.blob = blob.b.toByteArray();
        return c;
    }

    /* ── 팩 한 파일(make_expack 본문) ──────────────────────────── */

    private static byte[] build(byte[] ss1, byte[] ss2) {
        Game m = new Game(ss1, 0x260000), s = new Game(ss2, 0x250000);
        if (ss1.length != 0x200000) throw new IllegalStateException("SS1 롬 크기");
        if (ss2.length < 0x2C || !"SAMURAI2".equals(new String(ss2, 0x24, 8, StandardCharsets.ISO_8859_1)))
            throw new IllegalStateException("SS2 롬이 아님");
        byte[] hi = ss1.clone();            // 위쪽 롬 = 흑백 롬 전체(흑백 대본·표가 0x8xxxxx 에서 그대로 읽힌다)
        int freeLo = FREE - D - 0x200000, freeHi = LIMIT - D - 0x200000;
        for (int i = freeLo + 1; i < freeHi; i++)
            if (hi[i] != hi[freeLo]) throw new IllegalStateException("흑백 롬 빈자리가 비어 있지 않음");
        int cur = FREE;
        List<int[]> recs = new ArrayList<>();
        for (int[] ch : CHARS) {
            Converted c = convert(m, s, ch[3], ch[1], cur);
            int o = cur - D - 0x200000;
            if (o + c.blob.length > hi.length) throw new IllegalStateException("EX 자리 넘침");
            System.arraycopy(c.blob, 0, hi, o, c.blob.length);
            cur = (cur + c.blob.length + 15) & ~15;
            recs.add(new int[]{ch[0], ch[1], ch[2], ch[3], c.tab, c.frameBase, 0, AREA});
        }
        for (int[] r : recs) { r[6] = cur; cur += AREA; }
        if (cur > LIMIT) throw new IllegalStateException("EX 자리 넘침");
        ByteArrayOutputStream out = new ByteArrayOutputStream(84 + hi.length);
        out.write(new byte[]{'S', 'S', '2', 'E', 'X', 0, 0, 1}, 0, 8);
        write32(out, 1);
        write32(out, hi.length);
        write32(out, recs.size());
        for (int[] r : recs) {
            out.write(r[0]); out.write(r[1]); out.write(r[2]); out.write(r[3]);
            write32(out, r[4]); write32(out, r[5]); write32(out, r[6]); write32(out, r[7]);
            write32(out, BOXBASE); write32(out, 0); write32(out, 0);
        }
        out.write(hi, 0, hi.length);
        return out.toByteArray();
    }

    private static byte[] le32(int v) {
        return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    private static void write32(ByteArrayOutputStream o, int v) { o.write(le32(v), 0, 4); }

    private static void write16(ByteArrayOutputStream o, int v) {
        if (v < 0 || v > 0xFFFF) throw new IllegalStateException("u16");
        o.write(v & 0xFF); o.write((v >> 8) & 0xFF);
    }

    private ExPackMaker() { }
}
