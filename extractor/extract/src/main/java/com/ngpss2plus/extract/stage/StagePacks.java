package com.ngpss2plus.extract.stage;

import java.security.MessageDigest;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * 무대 팩 만들기 — 사용자가 가진 네오지오 롬(사무라이 쇼다운 · 사무라이 쇼다운 2)으로 무대 21~33 · 34~50 그림을 만든다.
 * 안드로이드에 기대지 않는 순수 자바(정수 연산만)라 PC JVM 과 폰에서 같은 바이트가 나온다. 롬 자료는 들어 있지 않다.
 *
 * 입력: 롬 파일 바이트를 CRC32 로 찾는 표(크기·CRC32 를 여기서 다시 잰다). 이름은 보지 않는다.
 * 출력: 시스템 폴더의 ss2_stage_ss1.bin / ss2_stage_ss2.bin 바이트(형식은 StageMaker 머리 주석).
 */
public final class StagePacks {
    public static final String SS1 = "stage-ss1", SS2 = "stage-ss2";
    public static final String[] IDS = {SS1, SS2};
    /** 무대 레시피 판(레시피를 바꾸면 올리고 결과 크기·sha256 도 새로) */
    public static final int RECIPE = StageRecipe.VERSION;

    /** 결과 검사 값(크기·sha256). null 이면 검사하지 않는다. */
    static final Integer SS1_SIZE = 3238772;
    static final String SS1_SHA256 = "793b5f4c574fc925f61bdb0e790e8622996d3dc9ec4fc0fd7adcf586cb0eee0c";
    static final Integer SS2_SIZE = 4008416;
    static final String SS2_SHA256 = "b6ca627f37abb28e1fd6e09eb94a3b0b66a623c9d3298784631907f877c4f9ad";

    /** 필요한 롬 파일 하나: 역할(p1 · p2 · c1 …) · 크기 · CRC32 */
    public static final class Part {
        public final String role;
        public final int size, crc32;
        Part(String role, int size, int crc32) { this.role = role; this.size = size; this.crc32 = crc32; }
    }

    /** 진행: 무대 하나가 끝날 때마다 (끝난 수, 전체) */
    public interface Progress { void step(int done, int total); }

    /** 필요한 롬 파일이 없거나 크기·CRC32 가 다름. crc32 = 그 파일의 표 값. */
    public static final class BadInput extends Exception {
        private static final long serialVersionUID = 1L;
        public final int crc32;
        BadInput(int crc32) { super(String.format("%08x", crc32)); this.crc32 = crc32; }
    }

    private static final Part[] SS1_PARTS = {
            new Part("p1", 0x100000, 0xdfe51bf0), new Part("p2", 0x100000, 0x46745b94),
            new Part("c1", 0x200000, 0x2e5873a4), new Part("c2", 0x200000, 0x04febb10),
            new Part("c3", 0x200000, 0xf3dabd1e), new Part("c4", 0x200000, 0x935c62f0),
            new Part("c5", 0x100000, 0x81932894), new Part("c6", 0x100000, 0xbe30612e),
    };
    private static final Part[] SS2_PARTS = {
            new Part("p1", 0x200000, 0x22368892),
            new Part("c1", 0x200000, 0x86cd307c), new Part("c2", 0x200000, 0xcdfcc4ca),
            new Part("c3", 0x200000, 0x7a63ccc7), new Part("c4", 0x200000, 0x751025ce),
            new Part("c5", 0x200000, 0x20d3a475), new Part("c6", 0x200000, 0xae4c0a88),
            new Part("c7", 0x200000, 0x2df3cbcf), new Part("c8", 0x200000, 0x1ffc6dfa),
    };

    /** 팩 파일 이름(시스템 폴더 아래) */
    public static String file(String id) {
        if (SS1.equals(id)) return "ss2_stage_ss1.bin";
        if (SS2.equals(id)) return "ss2_stage_ss2.bin";
        throw new IllegalArgumentException(id);
    }

    /** 필요한 롬 파일 목록(표 순서). */
    public static Part[] parts(String id) {
        if (SS1.equals(id)) return SS1_PARTS.clone();
        if (SS2.equals(id)) return SS2_PARTS.clone();
        throw new IllegalArgumentException(id);
    }

    /**
     * 팩 파일 바이트를 만든다. byCrc = CRC32 → 롬 파일 바이트(읽기만 한다). p 는 null 이어도 된다.
     * 결과의 크기·sha256 을 정해진 값과 맞춰 본다(틀리면 IllegalStateException).
     */
    public static byte[] make(String id, Map<Integer, byte[]> byCrc, Progress p) throws BadInput {
        Part[] ps = parts(id);
        byte[][] data = new byte[ps.length][];
        for (int k = 0; k < ps.length; k++) {
            byte[] b = byCrc == null ? null : byCrc.get(ps[k].crc32);
            if (b == null || b.length != ps[k].size || crc32(b) != ps[k].crc32) throw new BadInput(ps[k].crc32);
            data[k] = b;
        }
        boolean ss1 = SS1.equals(id);
        byte[] out = StageMaker.build(ss1, data, p);
        Integer size = ss1 ? SS1_SIZE : SS2_SIZE;
        String sha = ss1 ? SS1_SHA256 : SS2_SHA256;
        if ((size != null && out.length != size) || (sha != null && !sha.equals(sha256(out))))
            throw new IllegalStateException(file(id) + " mismatch");
        return out;
    }

    static int crc32(byte[] b) {
        CRC32 c = new CRC32();
        c.update(b, 0, b.length);
        return (int) c.getValue();
    }

    public static String sha256(byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256", e);
        }
    }

    private StagePacks() { }
}
