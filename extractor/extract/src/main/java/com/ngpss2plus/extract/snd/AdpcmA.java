package com.ngpss2plus.extract.snd;

/**
 * YM2610 ADPCM-A 풀기(정수만).
 * 한 바이트에 4비트 부호 둘, 위 니블 먼저. 부호마다 차이 = (2·(n&amp;7)+1)·걸음 / 8 (n&amp;8 이면 뺌),
 * 누산은 12비트에서 감싸고(부호 있음), 걸음 번호는 n&amp;7 에 따라 −1·−1·−1·−1·+2·+5·+7·+9 하고 0..48 로 묶는다.
 * 기록마다 누산·걸음 번호를 0 에서 시작한다.
 */
final class AdpcmA {
    /** 걸음 크기 49 개 */
    private static final int[] STEP = {
            16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
            157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
            1060, 1166, 1282, 1411, 1552};
    /** 걸음 번호 바꿈(부호의 아래 3비트) */
    private static final int[] ADJ = {-1, -1, -1, -1, 2, 5, 7, 9};

    /**
     * src[off .. off+len) 를 풀어 12비트 값(−2048..2047)에 칩 음량 mul(Q16)을 곱한 16비트 표본을 dst[at..] 에 쓴다.
     * 표본 = clamp16((값·16·mul + 32768) &gt;&gt; 16). 쓴 표본 수(= 2·len)를 돌려준다.
     */
    static int decode(byte[] src, int off, int len, int mul, int[] dst, int at) {
        int acc = 0, si = 0, k = at;
        for (int i = 0; i < len; i++) {
            int b = src[off + i] & 0xFF;
            for (int h = 0; h < 2; h++) {
                int n = h == 0 ? b >> 4 : b & 15;
                int d = ((2 * (n & 7) + 1) * STEP[si]) >> 3;
                acc = ((n & 8) != 0 ? acc - d : acc + d) & 0xFFF;
                if (acc >= 0x800) acc -= 0x1000;
                long x = ((long) acc * 16 * mul + 32768) >> 16;
                dst[k++] = x < -32768 ? -32768 : (x > 32767 ? 32767 : (int) x);
                si += ADJ[n & 7];
                if (si < 0) si = 0;
                else if (si > 48) si = 48;
            }
        }
        return k - at;
    }

    private AdpcmA() { }
}
