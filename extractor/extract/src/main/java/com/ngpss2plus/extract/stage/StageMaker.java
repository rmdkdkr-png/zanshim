package com.ngpss2plus.extract.stage;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 무대 팩 파일 만들기(정수 연산만 — 어느 기기에서나 같은 바이트).
 *
 * 1. 롬 판: 네오 화면 640×224 RGB. 앞 블록(x 0, 줄 (y+304) mod 높이) 위에, 앞이 투명한 곳만 뒤 블록,
 *    둘 다 없으면 바탕색. 자동 애니 프레임 s: 속성 비트 3 타일은 s&7, 비트 2 타일은 s&3.
 *    뒤 블록(사쇼2, 무대 표가 가리킬 때만)은 한 규칙: 판 가운데 맞춤 ox = (640 − 폭)/2 · oy 0 · 좌우 거울.
 * 2. 줄이기: 판을 대칭 거울로 덧댐(위 8 · 아래 40 · 좌우 200) → 1/207 화소 단위 정수 면적 평균(배율 207/415),
 *    출력 줄 a 칸 [1656+415a, 2071+415a), 열 c 칸 [41240+415c, 41655+415c). 값 Q8.
 * 3. 먼 경치 안개 숫자는 StageMeasure 가 프레임 0 의 2번 결과에서 잰다(무대마다 한 번, 고리 상태도 같은 숫자). 밝기는 레시피 값.
 *    먼 경치 안개·밝기(Q16/Q8 정수식) → 4비트(art·고리)와 8비트(소개·고르기 그림).
 * 4. 고리: 프레임 0..7 판이 다 같으면 없음, f 와 f-4 가 같으면 4 상태, 아니면 8 상태. 상태 0 과 다른 화소만 싣는다.
 *
 * 파일(리틀 엔디언, 칸마다 4바이트 정렬, 빈 칸은 길이 0):
 *   0 "SS2STG\0\1" · 8 u32 형식 1 · 12 u32 파일 크기 · 16 u32 레시피 판 · 20 u16 첫 번호 · 22 u16 수 · 24 u16 352 · 26 u16 112
 *   28 u16 그림 수 · 30 u16 먼 겹 수(0) · 32 u32 고리 수 · 36 u32 phase 바이트 · 40 u32 idx 수 · 44 u32 val 수
 *   48~88 u32 ×11 칸 자리(looks pics loops art far farrow phase idx val intro sel) · 92 u32 0
 *   looks 4B(pic, alt 255, rule 0, 0) · pics 12B(u16 밝기 Q8, u16 첫 고리, u8 고리 수, u8 먼 겹 255, u16 0, u16 0, u16 0)
 *   loops 20B(u32 ph0, u16 period, u8 상태 수, u8 0, u32 px0, u32 npx, u32 val0) · art 그림마다 352×112 u16 0x0BGR
 *   phase u8 · idx u16(y*352+x) · val u16 · intro 무대마다 112×352 RGB · sel 무대마다 35×60 RGB
 */
final class StageMaker {
    static final int W = 352, H = 112, CW = 640, CH = 224;
    private static final int COL0 = -16, NCOL = W + 16;     // 출력 열 -16..351 (소개 그림 열 i = 출력 열 i-16)

    static final int[] LUT6 = {0, 4, 8, 11, 14, 17, 21, 25, 30, 34, 38, 41, 44, 47, 51, 55, 64, 67, 71, 75, 77, 81, 85,
            89, 94, 97, 101, 105, 107, 111, 115, 119, 136, 140, 144, 148, 150, 154, 158, 161, 166, 170, 174, 178, 180, 184,
            188, 191, 200, 204, 208, 211, 214, 217, 221, 225, 230, 234, 238, 241, 244, 247, 251, 255};
    private static final int[] RAMP_MID = {64750, 63962, 63171, 62378, 61583, 60784, 59983, 59180, 58374, 57565, 56753,
            55938, 55120, 54299, 53475, 52648, 51817, 50984, 50147, 49306, 48462, 47614, 46762, 45906, 45046, 44183, 43314,
            42442, 41565, 40684, 39797, 38906, 38009, 37108, 36200, 35287, 34368, 33443, 32511, 31573, 30628, 29675, 28715,
            27746, 26769, 25783, 24787, 23782, 22765, 21737, 20697, 19644, 18576, 17492, 16392, 15273, 14133, 12969, 11779,
            10557, 9299, 7997, 6640, 5208, 3668, 1938};
    /** 안개 경사 Q16, 줄 0..111 (위 9줄 65536, 바닥 쪽 37줄 0) */
    static final int[] RAMP_Q16 = new int[H];

    static {
        if (9 + RAMP_MID.length + 37 != H) throw new IllegalStateException("ramp");
        for (int a = 0; a < 9; a++) RAMP_Q16[a] = 65536;
        System.arraycopy(RAMP_MID, 0, RAMP_Q16, 9, RAMP_MID.length);
    }

    /** 정수 칸 겹침: 출력 k 칸 [e0+step*k, e0+step*(k+1)), 입력 j 칸 [cell*j, cell*(j+1)) → 줄마다 {j0, ov0, j1, ov1, …} */
    private static int[][] weights(int e0, int step, int nOut, int cell) {
        int[][] out = new int[nOut][];
        for (int k = 0; k < nOut; k++) {
            int a0 = e0 + step * k, a1 = a0 + step;
            int[] tmp = new int[16];
            int n = 0;
            for (int j = Math.floorDiv(a0, cell); j <= Math.floorDiv(a1 - 1, cell); j++) {
                int ov = Math.min(a1, cell * j + cell) - Math.max(a0, cell * j);
                if (ov > 0) { tmp[n++] = j; tmp[n++] = ov; }
            }
            out[k] = Arrays.copyOf(tmp, n);
        }
        return out;
    }

    private static final int[][] ROWW = weights(1656, 415, H, 207);
    private static final int[][] COLW = weights(41240 + 415 * COL0, 415, NCOL, 207);
    private static final int[][] SELW_R = weights(0, 93, 35, 35);
    private static final int[][] SELW_C = weights(0, 8, 60, 3);
    private static final int[] PROWS = new int[CH + 48], PCOLS = new int[CW + 400];

    static {
        for (int j = 0; j < PROWS.length; j++) PROWS[j] = sym(j - 8, CH);
        for (int i = 0; i < PCOLS.length; i++) PCOLS[i] = sym(i - 200, CW);
    }

    private static int sym(int i, int n) {
        if (i < 0) i = -i - 1;
        if (i >= n) i = 2 * n - 1 - i;
        return i;
    }

    static int rgb888(int word) {
        int dark = (word >> 15) & 1;
        int r = (((word >> 8) & 0xF) << 2) | (((word >> 14) & 1) << 1) | dark;
        int g = (((word >> 4) & 0xF) << 2) | (((word >> 13) & 1) << 1) | dark;
        int b = ((word & 0xF) << 2) | (((word >> 12) & 1) << 1) | dark;
        return (LUT6[r] << 16) | (LUT6[g] << 8) | LUT6[b];
    }

    /* ── 무대 하나 ─────────────────────────────────────────────── */

    private static final class Layer {
        final StageRom.Block block;
        final int ox, oy;
        final boolean mirror;
        Layer(StageRom.Block block, int ox, int oy, boolean mirror) {
            this.block = block; this.ox = ox; this.oy = oy; this.mirror = mirror;
        }
    }

    private static final class Stage {
        final StageRom rom;
        final int[] e;                  // StageRecipe 줄
        final int[] rgb = new int[4096];
        final List<Layer> layers = new ArrayList<>();
        final int bdWord, bd, hold;

        Stage(StageRom rom, boolean ss1, int[] e) {
            this.rom = rom;
            this.e = e;
            int sv = e[1];
            int[] pal = new int[4096];
            if (ss1) {
                int pa = rom.l(0x358C + rom.u8(0x17B4 + sv) * 4);
                for (int k = 0; k < 160 * 16; k++) pal[96 * 16 + k] = rom.w(pa + 2 * k);
                layers.add(new Layer(rom.blockSs1(rom.u8(0x38D8 + sv)), 0, 304, false));
                hold = (rom.w(0x2BC96 + 2 * sv) >> 8) + 1;
            } else {
                int a = 0x7E46 + sv * 4;
                int pa = rom.l(0xFC58 + sv * 4);
                for (int k = 0; k < 48 * 16; k++) pal[208 * 16 + k] = rom.w(pa + 2 * k);
                layers.add(new Layer(rom.blockSs2(rom.u8(a + 2)), 0, 304, false));
                int bb = rom.u8(a + 3);
                if (bb != 0) {
                    StageRom.Block back = rom.blockSs2(bb);
                    layers.add(new Layer(back, Math.floorDiv(CW - back.nc * 16, 2), 0, true));
                }
                hold = (rom.w(a) >> 8) + 1;
            }
            for (int k = 0; k < 4096; k++) rgb[k] = rgb888(pal[k]);
            bdWord = e[3] == 1 ? rom.w(e[4]) : pal[e[4]];
            bd = rgb888(bdWord);
        }

        /** 네오 판 640×224 (0xRRGGBB), 자동 애니 프레임 f */
        int[] canvas(int f) {
            int[] c = new int[CW * CH];
            Arrays.fill(c, -1);
            for (Layer L : layers) {
                int[] img = rom.blockIndex(L.block, f);
                int w = L.block.nc * 16, h = L.block.nt * 16;
                boolean wrap = h >= CH;
                int[] bx = new int[CW];
                for (int x = 0; x < CW; x++) {
                    int v = x - L.ox;
                    if (L.mirror) {
                        v = Math.floorMod(v, 2 * w);
                        if (v >= w) v = 2 * w - 1 - v;
                    } else if (v < 0 || v >= w) v = -1;
                    bx[x] = v;
                }
                for (int y = 0; y < CH; y++) {
                    int by = wrap ? Math.floorMod(y + L.oy, h) : y + L.oy;
                    if (by < 0 || by >= h) continue;
                    int row = by * w, o = y * CW;
                    for (int x = 0; x < CW; x++) {
                        if (c[o + x] >= 0 || bx[x] < 0) continue;
                        int v = img[row + bx[x]];
                        if (v >= 0) c[o + x] = v;
                    }
                }
            }
            for (int i = 0; i < c.length; i++) c[i] = c[i] >= 0 ? rgb[c[i]] : bd;
            return c;
        }
    }

    /** 판 → Q8 (H × NCOL × 3) : 거울 덧댐 + 정수 면적 평균 */
    static int[] resample(int[] cv) {
        int i0 = COLW[0][0], i1 = COLW[NCOL - 1][COLW[NCOL - 1].length - 2];
        int nI = i1 - i0 + 1;
        int[] R = new int[H * nI * 3];
        for (int a = 0; a < H; a++) {
            int[] wr = ROWW[a];
            for (int q = 0; q < wr.length; q += 2) {
                int src = PROWS[wr[q]] * CW, ov = wr[q + 1];
                for (int i = 0; i < nI; i++) {
                    int p = cv[src + PCOLS[i0 + i]];
                    int o = (a * nI + i) * 3;
                    R[o] += ov * ((p >> 16) & 0xFF);
                    R[o + 1] += ov * ((p >> 8) & 0xFF);
                    R[o + 2] += ov * (p & 0xFF);
                }
            }
        }
        int[] v = new int[H * NCOL * 3];
        for (int a = 0; a < H; a++) {
            for (int c = 0; c < NCOL; c++) {
                int[] wc = COLW[c];
                long n0 = 0, n1 = 0, n2 = 0;
                for (int q = 0; q < wc.length; q += 2) {
                    int o = (a * nI + wc[q] - i0) * 3;
                    long ov = wc[q + 1];
                    n0 += ov * R[o]; n1 += ov * R[o + 1]; n2 += ov * R[o + 2];
                }
                int o = (a * NCOL + c) * 3;
                v[o] = (int) Math.floorDiv(n0 * 256 + 86112, 172225L);
                v[o + 1] = (int) Math.floorDiv(n1 * 256 + 86112, 172225L);
                v[o + 2] = (int) Math.floorDiv(n2 * 256 + 86112, 172225L);
            }
        }
        return v;
    }

    /** 먼 경치 안개 + 밝기: Q8 → c4 (같은 모양). nums = {밝기 Q8, 안개 세기 Q16, 평균색 r g b, 안개색 r g b} */
    static int[] treat(int[] v, int[] nums) {
        long K = nums[1], F = nums[0];
        long[] M = {nums[2], nums[3], nums[4]}, HZ = {nums[5], nums[6], nums[7]};
        int[] out = new int[v.length];
        for (int a = 0; a < H; a++) {
            long t = (RAMP_Q16[a] * K + 32768) >> 16;
            long s1 = 65536 - ((29491 * t) >> 16), s2 = 65536 - ((19661 * t) >> 16), s3 = (7864 * t) >> 16;
            for (int c = 0; c < NCOL; c++) {
                int o = (a * NCOL + c) * 3;
                long Y = (77L * v[o] + 150L * v[o + 1] + 29L * v[o + 2] + 128) >> 8;
                for (int ch = 0; ch < 3; ch++) {
                    long c1 = Y + (((v[o + ch] - Y) * s1) >> 16);
                    long c2 = M[ch] + (((c1 - M[ch]) * s2) >> 16);
                    long c3 = c2 + (((HZ[ch] - c2) * s3) >> 16);
                    c3 = Math.min(Math.max(c3, 0), 65280);
                    out[o + ch] = (int) ((c3 * F + 128) >> 8);
                }
            }
        }
        return out;
    }

    private static int q12(int c4) { return Math.min(Math.floorDiv(c4 + 2176, 4352), 15); }

    private static int q8(int c4) { return Math.min((c4 + 128) >> 8, 255); }

    /** c4 → art 352×112 (0x0BGR, 출력 열 0..351) */
    private static int[] art(int[] c4) {
        int[] a = new int[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int o = (y * NCOL + x - COL0) * 3;
                a[y * W + x] = (q12(c4[o + 2]) << 8) | (q12(c4[o + 1]) << 4) | q12(c4[o]);
            }
        }
        return a;
    }

    private static final class Result {
        int[] art;
        byte[] intro, sel;
        int nst, hold, bright;
        int[] idx, vals;      // vals = 상태 × 화소
    }

    private static Result buildStage(Stage st) {
        int[] e = st.e;
        boolean anim = e[5] != 0;
        int[][] cv = new int[anim ? 8 : 1][];
        for (int f = 0; f < cv.length; f++) cv[f] = st.canvas(f);
        int n;
        boolean same = true;
        for (int f = 1; f < cv.length && same; f++) same = Arrays.equals(cv[f], cv[0]);
        if (!anim || same) n = 0;
        else {
            boolean four = true;
            for (int f = 4; f < 8 && four; f++) four = Arrays.equals(cv[f], cv[f - 4]);
            n = four ? 4 : 8;
        }
        int[] v0 = resample(cv[0]);
        int[] nums = StageMeasure.measure(v0, e[2], e[6]);
        int[] c40 = treat(v0, nums);
        Result r = new Result();
        r.bright = nums[0];
        r.art = art(c40);
        r.intro = new byte[H * W * 3];
        int[] q8 = new int[H * NCOL * 3];
        for (int i = 0; i < q8.length; i++) q8[i] = q8(c40[i]);
        for (int y = 0; y < H; y++)
            for (int i = 0; i < W; i++)
                for (int ch = 0; ch < 3; ch++) r.intro[(y * W + i) * 3 + ch] = (byte) q8[(y * NCOL + i) * 3 + ch];
        r.sel = sel(q8);
        // 자기 검사: 소개 줄 8..111 · 열 96..255 와 art 열 80..239 (4비트 ×17) 차이 평균 ≤ 12
        long sad = 0;
        int cnt = 0;
        for (int y = 8; y < H; y++) {
            for (int x = 80; x < 240; x++) {
                int o = (y * NCOL + x - COL0) * 3;
                for (int ch = 0; ch < 3; ch++) {
                    sad += Math.abs(q8[o + ch] - q12(c40[o + ch]) * 17);
                    cnt++;
                }
            }
        }
        if (sad > 12L * cnt) throw new IllegalStateException("stage " + e[0] + ": intro window does not match the art");
        r.hold = st.hold;
        if (n > 0) {
            int[][] arts = new int[n][];
            arts[0] = r.art;
            for (int s = 1; s < n; s++) arts[s] = art(treat(resample(cv[s]), nums));
            int npx = 0;
            boolean[] ch = new boolean[W * H];
            for (int i = 0; i < W * H; i++) {
                for (int s = 1; s < n && !ch[i]; s++) ch[i] = arts[s][i] != r.art[i];
                if (ch[i]) npx++;
            }
            if (npx > 0) {
                r.nst = n;
                r.idx = new int[npx];
                r.vals = new int[n * npx];
                int k = 0;
                for (int i = 0; i < W * H; i++) {
                    if (!ch[i]) continue;
                    r.idx[k] = i;
                    for (int s = 0; s < n; s++) r.vals[s * npx + k] = arts[s][i];
                    k++;
                }
            }
        }
        return r;
    }

    /** 고르기 작은 그림 60×35: q8 줄 15..107 · 열 80..239 를 정수 면적 평균 */
    private static byte[] sel(int[] q8) {
        int[] R = new int[35 * 160 * 3];
        for (int j = 0; j < 35; j++) {
            int[] wr = SELW_R[j];
            for (int q = 0; q < wr.length; q += 2) {
                int y = 15 + wr[q], ov = wr[q + 1];
                for (int x = 0; x < 160; x++) {
                    int s = (y * NCOL + 80 + x - COL0) * 3, o = (j * 160 + x) * 3;
                    for (int ch = 0; ch < 3; ch++) R[o + ch] += ov * q8[s + ch];
                }
            }
        }
        byte[] out = new byte[35 * 60 * 3];
        for (int j = 0; j < 35; j++) {
            for (int k = 0; k < 60; k++) {
                int[] wc = SELW_C[k];
                for (int ch = 0; ch < 3; ch++) {
                    int n = 0;
                    for (int q = 0; q < wc.length; q += 2) n += wc[q + 1] * R[(j * 160 + wc[q]) * 3 + ch];
                    out[(j * 60 + k) * 3 + ch] = (byte) Math.floorDiv(n + 372, 744);
                }
            }
        }
        return out;
    }

    /* ── 팩 파일 ───────────────────────────────────────────────── */

    private static final class Out {
        final ByteArrayOutputStream b = new ByteArrayOutputStream();
        void u8(int v) { b.write(v & 0xFF); }
        void u16(int v) {
            if (v < 0 || v > 0xFFFF) throw new IllegalStateException("u16");
            b.write(v & 0xFF); b.write((v >> 8) & 0xFF);
        }
        void u32(int v) { b.write(v & 0xFF); b.write((v >> 8) & 0xFF); b.write((v >> 16) & 0xFF); b.write((v >> 24) & 0xFF); }
        byte[] bytes() { return b.toByteArray(); }
    }

    static byte[] build(boolean ss1, byte[][] parts, StagePacks.Progress progress) {
        int[][] rec = ss1 ? StageRecipe.SS1 : StageRecipe.SS2;
        int first = ss1 ? StageRecipe.FIRST_SS1 : StageRecipe.FIRST_SS2;
        StageRom rom = new StageRom(ss1, parts);
        int count = rec.length;
        Result[] res = new Result[count];
        for (int k = 0; k < count; k++) {
            if (rec[k][0] != first + k) throw new IllegalStateException("recipe order");
            res[k] = buildStage(new Stage(rom, ss1, rec[k]));
            if (progress != null) progress.step(k + 1, count);
        }
        Out looks = new Out(), pics = new Out(), loops = new Out(), art = new Out(), phase = new Out(), idx = new Out(),
                val = new Out(), intro = new Out(), sel = new Out();
        int nl = 0, nphase = 0, nidx = 0, nval = 0;
        for (int k = 0; k < count; k++) {
            Result r = res[k];
            looks.u8(k); looks.u8(255); looks.u8(0); looks.u8(0);
            pics.u16(r.bright); pics.u16(nl); pics.u8(r.idx == null ? 0 : 1); pics.u8(255); pics.u16(0); pics.u16(0); pics.u16(0);
            if (r.idx != null) {
                int npx = r.idx.length;
                loops.u32(nphase); loops.u16(r.nst * r.hold); loops.u8(r.nst); loops.u8(0);
                loops.u32(nidx); loops.u32(npx); loops.u32(nval);
                for (int s = 0; s < r.nst; s++) for (int h = 0; h < r.hold; h++) phase.u8(s);
                for (int i : r.idx) idx.u16(i);
                for (int v : r.vals) val.u16(v);
                nphase += r.nst * r.hold; nidx += npx; nval += r.vals.length;
                nl++;
            }
            for (int v : r.art) art.u16(v);
            intro.b.write(r.intro, 0, r.intro.length);
            sel.b.write(r.sel, 0, r.sel.length);
        }
        byte[][] secs = {looks.bytes(), pics.bytes(), loops.bytes(), art.bytes(), new byte[0], new byte[0], phase.bytes(),
                idx.bytes(), val.bytes(), intro.bytes(), sel.bytes()};
        int[] offs = new int[secs.length];
        int pos = 96;
        for (int s = 0; s < secs.length; s++) {
            pos += (-pos) & 3;
            offs[s] = pos;
            pos += secs[s].length;
        }
        Out o = new Out();
        o.b.write(new byte[]{'S', 'S', '2', 'S', 'T', 'G', 0, 1}, 0, 8);
        o.u32(1); o.u32(pos); o.u32(StageRecipe.VERSION);
        o.u16(first); o.u16(count); o.u16(W); o.u16(H); o.u16(count); o.u16(0);
        o.u32(nl); o.u32(nphase); o.u32(nidx); o.u32(nval);
        for (int off : offs) o.u32(off);
        o.u32(0);
        for (int s = 0; s < secs.length; s++) {
            while (o.b.size() < offs[s]) o.u8(0);
            o.b.write(secs[s], 0, secs[s].length);
        }
        byte[] out = o.bytes();
        if (out.length != pos) throw new IllegalStateException("size");
        return out;
    }

    private StageMaker() { }
}
