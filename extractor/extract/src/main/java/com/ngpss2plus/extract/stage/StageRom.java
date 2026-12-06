package com.ngpss2plus.extract.stage;

/**
 * 네오지오 롬 보기(읽기만): 68K 주소 공간(P 롬 고정 0x000000 + 뱅크 0x200000)과 C 롬 타일.
 * C 롬은 짝(홀 파일 = 평면 0·1, 짝 파일 = 평면 2·3)으로 이어 붙인 것처럼 읽는다(복사하지 않음).
 * 타일 하나 = 64 바이트씩 두 파일: [반쪽 0 = 오른쪽 8 화소 · 1 = 왼쪽][줄 16][평면 2], 비트 b = 반쪽 안 열 b.
 */
final class StageRom {
    final byte[] m = new byte[0x300000];
    private final byte[][] odd, even;
    private final int[] start;          // 짝마다 타일 바이트 시작
    final int nTiles;

    /** ss1: parts = p1, p2, c1..c6 · ss2: parts = p1, c1..c8 (StagePacks 표 순서) */
    StageRom(boolean ss1, byte[][] parts) {
        int c0;
        if (ss1) {
            swapInto(parts[0], 0, m, 0, 0x100000);
            swapInto(parts[1], 0, m, 0x200000, 0x100000);
            c0 = 2;
        } else {
            swapInto(parts[0], 0x100000, m, 0, 0x100000);       // 파일 뒤 1MB → 0x000000
            swapInto(parts[0], 0, m, 0x200000, 0x100000);       // 파일 앞 1MB → 0x200000
            c0 = 1;
        }
        int np = (parts.length - c0) / 2;
        odd = new byte[np][];
        even = new byte[np][];
        start = new int[np + 1];
        for (int k = 0; k < np; k++) {
            odd[k] = parts[c0 + 2 * k];
            even[k] = parts[c0 + 2 * k + 1];
            if (odd[k].length != even[k].length || (odd[k].length & 63) != 0) throw new IllegalStateException("C rom pair");
            start[k + 1] = start[k] + odd[k].length;
        }
        nTiles = start[np] / 64;
    }

    /** 16비트 바이트 바꿈(롬 파일 → 68K 빅 엔디언) */
    private static void swapInto(byte[] src, int from, byte[] dst, int to, int n) {
        for (int i = 0; i < n; i += 2) {
            dst[to + i] = src[from + i + 1];
            dst[to + i + 1] = src[from + i];
        }
    }

    int u8(int a) { return m[a] & 0xFF; }

    int w(int a) { return (u8(a) << 8) | u8(a + 1); }

    /** 32비트(위 비트가 서면 음수 int) */
    int l(int a) { return (w(a) << 16) | w(a + 2); }

    /** 타일 t 를 풀어 out[16 * 줄 + 열] 에 화소 0..15 (t 는 타일 수로 감쌈) */
    void tile(int t, int[] out) {
        t = Math.floorMod(t, nTiles);
        int base = t * 64, k = 0;
        while (base >= start[k + 1]) k++;
        byte[] o = odd[k], e = even[k];
        int off = base - start[k];
        for (int r = 0; r < 16; r++) {
            for (int half = 0; half < 2; half++) {
                int q = off + half * 32 + r * 2;
                int o0 = o[q] & 0xFF, o1 = o[q + 1] & 0xFF, e0 = e[q] & 0xFF, e1 = e[q + 1] & 0xFF;
                int col0 = half == 1 ? 0 : 8;
                for (int b = 0; b < 8; b++) {
                    out[r * 16 + col0 + b] = ((o0 >> b) & 1) | (((o1 >> b) & 1) << 1) | (((e0 >> b) & 1) << 2) | (((e1 >> b) & 1) << 3);
                }
            }
        }
    }

    /** 무대 블록: 열 nc × 타일 nt, (타일 단어, 속성 단어), 쓰는 칸 */
    static final class Block {
        final int nc, nt;
        final int[] tw, at;
        final boolean[] used;
        Block(int nc, int nt) {
            this.nc = nc; this.nt = nt;
            tw = new int[nc * nt]; at = new int[nc * nt]; used = new boolean[nc * nt];
        }
    }

    /** 사쇼1 블록 i: 표 0x4C000, 40열 · 열마다 줄 9..31 다음 0..2 (줄 3..8 은 비움) */
    Block blockSs1(int i) {
        int q = l(0x4C000 + i * 4);
        Block b = new Block(40, 32);
        for (int c = 0; c < 40; c++) {
            for (int s = 0; s < 26; s++) {
                int r = s < 23 ? 9 + s : s - 23;
                int k = c * 32 + r;
                b.tw[k] = w(q); b.at[k] = w(q + 2); b.used[k] = true;
                q += 4;
            }
        }
        return b;
    }

    /** 사쇼2 블록 i: 서술자 0x2B5000 + (i-1)*8 = 열-1, 타일-1, -, -, 주소(비트 31 = 원시 단어 쌍, 아니면 바탕 단어 + 3바이트씩) */
    Block blockSs2(int i) {
        int a = 0x2B5000 + (i - 1) * 8;
        Block b = new Block(u8(a) + 1, u8(a + 1) + 1);
        int p = l(a + 4);
        if ((p & 0x80000000) != 0) {
            int q = p & 0x7FFFFFFF;
            for (int c = 0; c < b.nc; c++) {
                for (int t = 0; t < b.nt; t++) {
                    int k = c * b.nt + t;
                    b.tw[k] = w(q); b.at[k] = w(q + 2); b.used[k] = true;
                    q += 4;
                }
            }
        } else {
            int q = p;
            int d0 = w(q);
            q += 2;
            for (int c = 0; c < b.nc; c++) {
                for (int t = 0; t < b.nt; t++) {
                    int b1 = u8(q), b2 = u8(q + 1), b3 = u8(q + 2);
                    q += 3;
                    d0 = (d0 & 0xFF00) | b1;
                    int d2 = (b2 << 8) | b3;
                    int k = c * b.nt + t;
                    b.tw[k] = (d0 + ((d2 & 0xE0) << 3)) & 0xFFFF;
                    b.at[k] = d2 & 0xFF1F;
                    b.used[k] = true;
                }
            }
        }
        return b;
    }

    /** 블록 → 팔레트 번호 그림(줄 = 타일*16, 열 = 열*16, -1 = 투명), 자동 애니 프레임 f */
    int[] blockIndex(Block b, int f) {
        int w = b.nc * 16, h = b.nt * 16;
        int[] img = new int[w * h];
        java.util.Arrays.fill(img, -1);
        int[] px = new int[256];
        for (int c = 0; c < b.nc; c++) {
            for (int t = 0; t < b.nt; t++) {
                int k = c * b.nt + t;
                if (!b.used[k]) continue;
                int at = b.at[k];
                int tile = b.tw[k] | ((at & 0xF0) << 12);
                if ((at & 8) != 0) tile = (tile & ~7) | (f & 7);
                else if ((at & 4) != 0) tile = (tile & ~3) | (f & 3);
                tile(tile, px);
                int pb = ((at >> 8) & 0xFF) * 16;
                boolean vf = (at & 2) != 0, hf = (at & 1) != 0;
                for (int r = 0; r < 16; r++) {
                    int sr = vf ? 15 - r : r;
                    int row = (t * 16 + r) * w + c * 16;
                    for (int x = 0; x < 16; x++) {
                        int v = px[sr * 16 + (hf ? 15 - x : x)];
                        img[row + x] = v != 0 ? pb + v : -1;
                    }
                }
            }
        }
        return img;
    }
}
