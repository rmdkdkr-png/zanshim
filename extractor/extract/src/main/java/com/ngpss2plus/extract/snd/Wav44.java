package com.ngpss2plus.extract.snd;

/**
 * 원래 율(8 000 000 / 432 Hz) 표본을 44100 Hz 로 바꿔(정수 선형) 16비트 모노 WAV 바이트로 만든다.
 * 입력 한 칸 = 출력 11907/5000 칸(정확). 출력 k: p = 5000k, i = p / 11907, f = p % 11907,
 * 값 = s[i] + floorDiv((s[min(i+1, N−1)] − s[i])·f, 11907). 출력 수 = (N−1)·11907 / 5000 + 1.
 * WAV = 44 바이트 머리(RIFF · WAVE · fmt 16 · PCM 1 · 모노 · 44100 · 88200 · 2 · 16 · data) + 표본, 다른 덩이 없음.
 */
final class Wav44 {
    static final int RATE = 44100;
    static final int NUM = 5000, DEN = 11907;

    static byte[] make(int[] s, int n) {
        int m = n == 0 ? 0 : (int) ((long) (n - 1) * DEN / NUM + 1);
        int L = 2 * m;
        byte[] w = new byte[44 + L];
        put4(w, 0, 0x46464952);          // "RIFF"
        put4(w, 4, 36 + L);
        put4(w, 8, 0x45564157);          // "WAVE"
        put4(w, 12, 0x20746D66);         // "fmt "
        put4(w, 16, 16);
        put2(w, 20, 1);
        put2(w, 22, 1);
        put4(w, 24, RATE);
        put4(w, 28, RATE * 2);
        put2(w, 32, 2);
        put2(w, 34, 16);
        put4(w, 36, 0x61746164);         // "data"
        put4(w, 40, L);
        int last = n - 1;
        for (int k = 0; k < m; k++) {
            long p = (long) k * NUM;
            int i = (int) (p / DEN), f = (int) (p % DEN);
            int a = s[i], b = s[i < last ? i + 1 : last];
            int v = a + (int) Math.floorDiv((long) (b - a) * f, (long) DEN);
            put2(w, 44 + 2 * k, v);
        }
        return w;
    }

    private static void put2(byte[] w, int o, int v) {
        w[o] = (byte) v;
        w[o + 1] = (byte) (v >> 8);
    }

    private static void put4(byte[] w, int o, int v) {
        w[o] = (byte) v;
        w[o + 1] = (byte) (v >> 8);
        w[o + 2] = (byte) (v >> 16);
        w[o + 3] = (byte) (v >> 24);
    }

    private Wav44() { }
}
