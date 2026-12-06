package com.ngpss2plus.extract.stage;

/**
 * 무대마다의 먼 경치 안개 숫자를 이 롬으로 방금 만든 그림에서 잰다(정수 연산만 — 어느 기기에서나 같은 값).
 * 밝기는 재지 않고 레시피 값(StageRecipe 칸 6)을 쓴다. 아래 1단계 밝기 f1 은 안개색·안개 세기를 재는 데만 쓴다.
 *
 * 입력 v = StageMaker.resample(자동 애니 프레임 0 판): Q8, 줄 112 × 열 368 × 3, 배열 열 = 그림 열 + 16.
 * 영역 {r0, r1, c0, c1} = 줄 r0..r1 · 그림 열 c0..c1 (양 끝 포함).
 * 8비트 그림 p = min((x + 128) >> 8, 255), x = (v · F + 128) >> 8 (F = 밝기 Q8).
 * L*·256: p → 선형(LIN8, Q16) → Y = Rec.709 무게 합(Q16) → L* 식(정수 세제곱근). 평균·표준편차도 정수로 센다.
 *
 *   1. 안개 평균색 M = MEAN 영역의 채널마다 평균(반올림).
 *   2. 밝기 f1: STEP1_PCT 를 큰 것부터 보고, 그 밝기를 곱한 그림의 BAND 평균 L* 가 흐리지 않으면서(≥ 20, 1.0 은 늘 됨)
 *      싸움꾼 몸 L*(BODY) 와 12 이상 떨어지는 첫 값. 없으면 1.0.
 *   3. 안개색 HZ: 그 띠가 BODY 보다 어두우면 M × 0.8, 아니면 M + (1 − M) × 0.3.
 *   4. 안개 세기 K = 0.5 + (f1 그림 FAR 영역 L* 표준편차) / 40 을 0.6..1.1 로 자름(Q16). 레시피 덮어쓰기가 있으면 그 값.
 */
final class StageMeasure {
    /** sRGB 8비트 → 선형 Q16 = round(65536 · s), s = i/255/12.92 (i/255 ≤ 0.04045) 또는 ((i/255 + 0.055)/1.055)^2.4 — 공식으로 만든 표 */
    static final int[] LIN8 = {
            0, 20, 40, 60, 80, 99, 119, 139, 159, 179, 199, 219, 241, 264, 288, 313, 340, 367, 396, 427, 458, 491, 526, 562,
            599, 637, 677, 718, 761, 805, 851, 898, 947, 997, 1048, 1101, 1156, 1212, 1270, 1330, 1391, 1453, 1517, 1583,
            1651, 1720, 1791, 1863, 1937, 2013, 2090, 2170, 2250, 2333, 2418, 2504, 2592, 2681, 2773, 2866, 2961, 3058,
            3157, 3258, 3360, 3464, 3570, 3678, 3788, 3900, 4014, 4129, 4247, 4366, 4488, 4611, 4736, 4864, 4993, 5124,
            5257, 5392, 5530, 5669, 5810, 5953, 6099, 6246, 6395, 6547, 6701, 6856, 7014, 7174, 7336, 7500, 7666, 7834,
            8004, 8177, 8352, 8529, 8708, 8889, 9072, 9258, 9446, 9636, 9828, 10022, 10219, 10418, 10619, 10822, 11028,
            11236, 11446, 11658, 11873, 12090, 12309, 12531, 12754, 12981, 13209, 13440, 13673, 13909, 14147, 14387, 14629,
            14874, 15122, 15372, 15624, 15878, 16135, 16394, 16656, 16920, 17187, 17456, 17727, 18001, 18278, 18556, 18838,
            19121, 19408, 19696, 19988, 20281, 20578, 20876, 21178, 21481, 21788, 22096, 22408, 22722, 23038, 23357, 23679,
            24003, 24329, 24659, 24991, 25325, 25662, 26002, 26344, 26689, 27036, 27387, 27739, 28095, 28453, 28813, 29177,
            29543, 29911, 30283, 30657, 31033, 31413, 31795, 32180, 32567, 32957, 33350, 33746, 34144, 34545, 34949, 35355,
            35765, 36177, 36591, 37009, 37429, 37852, 38278, 38707, 39138, 39572, 40009, 40449, 40892, 41337, 41786, 42237,
            42691, 43147, 43607, 44069, 44534, 45003, 45474, 45947, 46424, 46904, 47386, 47871, 48360, 48851, 49345, 49842,
            50342, 50844, 51350, 51859, 52370, 52884, 53402, 53922, 54445, 54972, 55501, 56033, 56568, 57106, 57647, 58191,
            58738, 59288, 59841, 60397, 60956, 61518, 62083, 62651, 63222, 63796, 64373, 64953, 65536};
    /** Y 무게 Q16 = round(65536 × 0.2126) · round(65536 × 0.7152) · round(65536 × 0.0722), 합 65536 */
    private static final long WR = 13933, WG = 46871, WB = 4732;

    /** 싸움꾼 몸 색의 평균 L* 39.3 × 256 — 모든 무대에 같은 전역 값 하나 */
    static final int BODY_Q8 = 10061;
    /** 사람이 정한 값(× 256): 띠와 몸의 L* 차 목표 12 · 흐리지 않음 L* 20 */
    static final int T_DL = 3072, FLOOR_L = 5120;
    /** 안개 세기 범위 0.6 · 1.1 (Q16, 사람이 정한 값) */
    static final int K_MIN = 39322, K_MAX = 72090;
    /** 밝기 후보(백분, 사람이 고른 목록, 큰 것부터) */
    static final int[] STEP1_PCT = {100, 92, 85, 78, 72, 66, 60};
    /** 영역 {r0, r1, c0, c1}: 싸움꾼 띠 · 먼 경치 · 평균색(판 위쪽) */
    static final int[] BAND = {37, 104, 87, 232}, FAR = {10, 73, 87, 232}, MEAN = {8, 73, 80, 239};

    private static final int OFF = 16, NCOL = StageMaker.W + 16;
    /** Y(Q16, 0..65536) → L*·256 */
    private static final int[] LQ8 = new int[65537];

    static {
        if (LIN8.length != 256) throw new IllegalStateException("LIN8");
        for (int y = 0; y <= 65536; y++) {
            long yy = y;
            LQ8[y] = yy * 24389 > 14155776
                    ? (int) (((116 * icbrt(yy << 32) - 1048576) + 128) >> 8)
                    : (int) ((yy * 24389 + 3456) / 6912);
        }
    }

    /** c³ ≤ n 인 가장 큰 c (0 ≤ n ≤ 2^48, 이분법) */
    static long icbrt(long n) {
        long lo = 0, hi = 65536;
        while (lo < hi) {
            long mid = (lo + hi + 1) >> 1;
            if (mid * mid * mid <= n) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }

    /** c² ≤ n 인 가장 큰 c (0 ≤ n, 이분법) */
    static long isqrt(long n) {
        long lo = 0, hi = Math.min(n, 3037000499L);
        while (lo < hi) {
            long mid = (lo + hi + 1) >> 1;
            if (mid * mid <= n) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }

    static int lq8(int y) { return LQ8[y]; }

    /** 백분 h → 밝기 Q8 */
    static int fOf(int h) { return (h * 256 + 50) / 100; }

    /** v 에 밝기 f(Q8)를 곱한 8비트 그림의 영역 L*·256 합 · 제곱 합 · 화소 수 */
    private static long[] lstats(int[] v, int f, int[] reg) {
        long s = 0, q = 0, n = 0;
        for (int a = reg[0]; a <= reg[1]; a++) {
            for (int c = reg[2]; c <= reg[3]; c++) {
                int o = (a * NCOL + c + OFF) * 3;
                int r = p8(v[o], f), g = p8(v[o + 1], f), b = p8(v[o + 2], f);
                int y = (int) ((WR * LIN8[r] + WG * LIN8[g] + WB * LIN8[b] + 32768) >> 16);
                long l = LQ8[y];
                s += l;
                q += l * l;
                n++;
            }
        }
        return new long[]{s, q, n};
    }

    private static int p8(int c, int f) {
        int x = (c * f + 128) >> 8;
        return Math.min((x + 128) >> 8, 255);
    }

    /**
     * {밝기 Q8, 안개 세기 Q16, 평균색 Q8 r g b, 안개색 Q8 r g b} (StageMaker.treat 가 받는 순서). 밝기는 받은 값 그대로,
     * 나머지는 v 에서 잰다. kOverride ≠ 0 이면 안개 세기는 그 값.
     */
    static int[] measure(int[] v, int kOverride, int brightQ8) {
        long[] sum = new long[3];
        long n = 0;
        for (int a = MEAN[0]; a <= MEAN[1]; a++) {
            for (int c = MEAN[2]; c <= MEAN[3]; c++) {
                int o = (a * NCOL + c + OFF) * 3;
                for (int ch = 0; ch < 3; ch++) sum[ch] += v[o + ch];
                n++;
            }
        }
        int[] m = new int[3];
        for (int ch = 0; ch < 3; ch++) m[ch] = (int) ((sum[ch] + n / 2) / n);
        // 밝기 f1(안개 재기용)
        long[][] ev = new long[STEP1_PCT.length][];
        for (int i = 0; i < STEP1_PCT.length; i++) ev[i] = lstats(v, fOf(STEP1_PCT[i]), BAND);
        long nb = ev[0][2];
        int i1 = 0;
        for (int i = 0; i < STEP1_PCT.length; i++) {
            long s = ev[i][0];
            if ((s >= FLOOR_L * nb || STEP1_PCT[i] == 100) && Math.abs(nb * BODY_Q8 - s) >= T_DL * nb) {
                i1 = i;
                break;
            }
        }
        int f1 = STEP1_PCT[i1];
        long sa = ev[i1][0];
        boolean dark = sa < nb * BODY_Q8;
        int[] hz = new int[3];
        for (int ch = 0; ch < 3; ch++)
            hz[ch] = dark ? (4 * m[ch] + 2) / 5 : m[ch] + (3 * (65280 - m[ch]) + 5) / 10;
        // 안개 세기
        long[] st = lstats(v, fOf(f1), FAR);
        long ns = st[2];
        long var = ns * st[1] - st[0] * st[0];
        long k = 32768 + (isqrt(var) * 32 + (5 * ns) / 2) / (5 * ns);
        k = Math.min(Math.max(k, K_MIN), K_MAX);
        if (kOverride != 0) k = kOverride;
        return new int[]{brightQ8, (int) k, m[0], m[1], m[2], hz[0], hz[1], hz[2]};
    }

    private StageMeasure() { }
}
