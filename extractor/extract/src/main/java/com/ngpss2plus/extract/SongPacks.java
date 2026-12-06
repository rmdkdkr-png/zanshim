package com.ngpss2plus.extract;

import com.ngpss2plus.extract.song.Cancel;
import com.ngpss2plus.extract.song.SongMeasure;
import com.ngpss2plus.extract.song.SongPackMaker;
import com.ngpss2plus.extract.song.SongRecipe;
import com.ngpss2plus.extract.song.SongTable;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.zip.CRC32;

/**
 * 곡 팩(song-ss1 · song-ss2 · song-ss3 · song-ss4) 만들기 — 네오지오 세트(사무라이 쇼다운 · 2 · 3 · 4)마다 한 팩.
 * 유저의 소리 롬(M1 + V)으로 song 패키지(SongPackMaker)가 그 세트의 곡 파일(Ogg Vorbis)과 map 줄을 만든다.
 * 곡마다의 프레임 값(첫 소리 · 반복 자리 · 길이)은 SongTable 에 있다(그 롬으로 SongMeasure 가 잰 값 — 만들 때 다시 재지 않는다).
 * 이 파일에는 결과 확인용 경로 · 크기 · sha256 만 있다.
 * 곡 파일은 임시 폴더에 파일로 쓰고(메모리에 모으지 않는다) 결과가 아래 표와 같을 때만 팩으로 받는다.
 * 세트끼리 기대는 값이 없어서 세트 하나가 없어도 다른 세트의 팩은 만든다.
 * 팩 안 차례 = map 조각(ss2_sndpack/map-songs-ssN.tsv) → 곡 파일 이름 ASCII 오름차순(본 앱 표와 같은 차례).
 * 안드로이드에 기대지 않는 순수 자바다.
 */
public final class SongPacks {
    public static final String SS1 = "song-ss1", SS2 = "song-ss2", SS3 = "song-ss3", SS4 = "song-ss4";
    public static final String[] IDS = {SS1, SS2, SS3, SS4};
    /** 곡 레시피 판(= SongTable 판 — 바뀌면 아래 표도 새로) */
    public static final int RECIPE = SongTable.VERSION;
    /** 곡 파일이 들어가는 시스템 폴더 아래 폴더 */
    static final String DIR = "ss2_sndpack/";

    /** 필요한 롬 파일 하나(크기·CRC32 로만 알아본다) */
    public static final class Part {
        public final int size, crc32;
        Part(int size, int crc32) { this.size = size; this.crc32 = crc32; }
    }

    /** 팩 id → 소리 롬 세트 */
    static SongRecipe.Rom rom(String id) {
        if (SS1.equals(id)) return SongRecipe.Rom.SAMSHO;
        if (SS2.equals(id)) return SongRecipe.Rom.SAMSHO2;
        if (SS3.equals(id)) return SongRecipe.Rom.SAMSHO3;
        if (SS4.equals(id)) return SongRecipe.Rom.SAMSHO4;
        throw new IllegalArgumentException(String.valueOf(id));
    }

    /** map 조각 경로(시스템 폴더 아래) */
    public static String mapPath(String id) {
        rom(id);
        return DIR + "map-songs-ss" + id.charAt(id.length() - 1) + ".tsv";
    }

    /** 이 팩에 필요한 롬 파일(m1, v1, v2, …) — 값은 SongRecipe 의 것 */
    public static Part[] parts(String id) {
        SongRecipe.Rom r = rom(id);
        SongRecipe.RomFile[] v = r.vFiles();
        Part[] out = new Part[1 + v.length];
        out[0] = new Part(r.m1.size, r.m1.crc32);
        for (int i = 0; i < v.length; i++) out[1 + i] = new Part(v[i].size, v[i].crc32);
        return out;
    }

    /** 이 팩의 결과 확인 표(경로 · 크기 · sha256). 첫 줄 = map 조각, 그다음 곡 파일 이름 차례 */
    static String[][] rows(String id) {
        if (SS1.equals(id)) return SS1_ROWS;
        if (SS2.equals(id)) return SS2_ROWS;
        if (SS3.equals(id)) return SS3_ROWS;
        if (SS4.equals(id)) return SS4_ROWS;
        throw new IllegalArgumentException(String.valueOf(id));
    }

    /** 이 팩 파일 크기 합(표 값, map 조각 포함) */
    public static long size(String id) {
        long s = 0;
        for (String[] r : rows(id)) s += Long.parseLong(r[1]);
        return s;
    }

    /* 결과 확인 표 — 크기·sha256 만(곡마다의 프레임 값은 SongTable) */
    /** song-ss1 — 14 줄, 12637503 B */
    static final String[][] SS1_ROWS = {
        {"ss2_sndpack/map-songs-ss1.tsv", "473", "633fcb74ef793564220234d3e70d3ab011e9ad8a5e9408ac876a5d523f2bc00c"},
        {"ss2_sndpack/stg_ss1_21.ogg", "1239934", "5da2508b887fd04f9369b8271f8afcaeba6a2a6fffcce63cafeae37df02628cd"},
        {"ss2_sndpack/stg_ss1_22.ogg", "1669400", "f6c3d820d92c6f3c79fb4f9496456ec29a3bf1a9dc223fd62614dd29639d9236"},
        {"ss2_sndpack/stg_ss1_23.ogg", "2120393", "4eff7c7a8f7a7d1f3c542e3766f3ccfc82292830d6a6983f5200b7d977ec4a08"},
        {"ss2_sndpack/stg_ss1_24.ogg", "1086491", "a4af2d39176da108a77c87fff5a21d47bb2763deff2229d830bbd2e508830b70"},
        {"ss2_sndpack/stg_ss1_25.ogg", "992753", "ca1248755d278963bd53436fa77737f49098321df2ba33988188f0a2a365b462"},
        {"ss2_sndpack/stg_ss1_28.ogg", "1033533", "3bace72e60987a37eba5d80384ee634fd8700df7ac992499a7ec460c1b7db658"},
        {"ss2_sndpack/stg_ss1_2A.ogg", "139067", "b5878aaa0a4328a72a9056a459c57525024d94aa392a41fb40c862bff5b23b91"},
        {"ss2_sndpack/stg_ss1_40.ogg", "937655", "c1a13a1800b958092ad44be431d4f0cb87a1d03c432b7200d2245e17785f00ee"},
        {"ss2_sndpack/stg_ss1_41.ogg", "1003765", "c1559092288d2db3db7b3b240316c73dcf6ea0056d41020d779ab28fdbbdb391"},
        {"ss2_sndpack/stg_ss1_42.ogg", "663552", "9e39d558c4843f51d4afa9d84f968469205d039ac341b3f0295d0626854e182b"},
        {"ss2_sndpack/stg_ss1_43.ogg", "582058", "f155e48015ace6f6f9e4e105f2bf222c767d14c0d7054e81f86dc8ae8a38e21e"},
        {"ss2_sndpack/stg_ss1_44.ogg", "683834", "9b4f1ed3b62f94315c32ab11ff5862638d569214937bd7976f4c52cbd4f88e76"},
        {"ss2_sndpack/stg_ss1_45.ogg", "484595", "b3b9a635cfdad4af2c4a8fbad6cba42592ccd02e4fcef83b2d33f93b23e554c9"},
    };
    /** song-ss2 — 26 줄, 25499428 B */
    static final String[][] SS2_ROWS = {
        {"ss2_sndpack/map-songs-ss2.tsv", "1480", "87729ad608575c3d79a7c9444824ce6d6220603bdc876b0dffd20f06e61c945c"},
        {"ss2_sndpack/bgm_07_21.ogg", "1572809", "021b4a9c4d4918a1a98cc209aa03155ab2a6d016ecf08aacba0fbc5d8de2286a"},
        {"ss2_sndpack/bgm_07_22.ogg", "1031849", "255f47c959139fb2f68c361eeaa4b040632529455b51db675d2615fb82305454"},
        {"ss2_sndpack/bgm_07_23.ogg", "2496266", "681366aae4be0e7de519bf7040a851d9cb7ee14b50c5904202ec9c84d9847875"},
        {"ss2_sndpack/bgm_07_24.ogg", "929132", "86d68c67dccd3d69e7d82a00547eebd81beb546e4bd468c060473ee8866c1df7"},
        {"ss2_sndpack/bgm_07_25.ogg", "1325565", "2b75ad767ab9f1ab6314145072643273f55decbdd77d4560d4dfd6d1a8c9a169"},
        {"ss2_sndpack/bgm_07_26.ogg", "1137731", "6a0466864098bdd112206953cf56d0da9f90440d611fad797dfd1854aca280d6"},
        {"ss2_sndpack/bgm_07_27.ogg", "1157801", "a45ce3988c86c85a664179f9f46d5c09e04e0ae1d0e60f9dc742e63692257364"},
        {"ss2_sndpack/bgm_07_28.ogg", "1077049", "d026b64a632075a5228e276bf86c71f93ed381e10d7872013e9bde9ea70ebb2c"},
        {"ss2_sndpack/bgm_07_29.ogg", "1591495", "36ba253e0ec0af67459b12c18afff53ea0df63258e170f2d2560b599bbb5460f"},
        {"ss2_sndpack/bgm_07_2B.ogg", "916497", "0129baaf433c2732a7199e90e25fe050a25b9ed03a2efdd3897b71aa2f309237"},
        {"ss2_sndpack/bgm_07_2C.ogg", "1757665", "03d43f604270d55d07e220b19d5fa40c7d3ce3d72c900c02684f7cf3c6b7d1b8"},
        {"ss2_sndpack/bgm_07_2D.ogg", "679506", "fd3c4c308f22c2a2d9280f584aa91b9eb2ac5df7a620de24540e91cff50c02ea"},
        {"ss2_sndpack/bgm_07_2E.ogg", "51494", "e1db27323d794c8beb18a0a1203a90dbb736d1cc6115257f01be52914a943e80"},
        {"ss2_sndpack/bgm_07_31.ogg", "1758170", "9fa8aa32ffcbadc92db3ea489be2ac2b5e423ba38ac43177eca0fe74a60da95e"},
        {"ss2_sndpack/bgm_07_32.ogg", "1086786", "64e26bd0f37242d3fdb05c1e31d4cc7a9a3be5c40c425db9592c3f2d4e161153"},
        {"ss2_sndpack/bgm_07_33.ogg", "1253851", "b46e14e2f1327f0127fff7f73215b10e4caa9c69a8d79beefa354038d5461984"},
        {"ss2_sndpack/bgm_07_38.ogg", "269247", "78be658d78432435b0a3e68409a5192f78bc7b2b5201c3eb37d8a33963ff10c4"},
        {"ss2_sndpack/bgm_07_3B.ogg", "365727", "73c87aa8cb2e09350232e57f02fc8fd3a7f7d726f5babbe6df027ceb1aef2e9e"},
        {"ss2_sndpack/bgm_07_42.ogg", "167193", "77c470e6c4e4c653357d000fc46173c83f644ff221bb287f1120c7a5762e23cd"},
        {"ss2_sndpack/bgm_07_44.ogg", "1691742", "e9e5d3ea1f528af07e3f515f41186b4dfe35c14c166df48c6ee95fb7a5336ea5"},
        {"ss2_sndpack/bgm_07_45.ogg", "257579", "56f8bdedb3323969f686037845256dd193e2cda248c20edc9b8402278e451b6c"},
        {"ss2_sndpack/bgm_07_46.ogg", "39977", "f991417185dc97ca686ae8c357fe9393297aa2fd69d48f8a5934a581665dece9"},
        {"ss2_sndpack/stg_ss2_2A.ogg", "1134377", "f8ed486c42060bb314fe97c910955a6b6673cc25a6630405ce7b60e96d5363b1"},
        {"ss2_sndpack/stg_ss2_30.ogg", "729367", "849b09d0de2ea764a0f8c1700fab93fee8c81966b9ae64f07d8c4ad23b02320c"},
        {"ss2_sndpack/stg_ss2_34.ogg", "1019073", "ebfe228b9df3231baf8a76f6778adb866e3000e362588023dcda7b28fb2901c0"},
    };
    /** song-ss3 — 15 줄, 19953185 B */
    static final String[][] SS3_ROWS = {
        {"ss2_sndpack/map-songs-ss3.tsv", "550", "7a99be92b925885cd8715216c933407c56c59a93ce8d9eb972c843ebb8047143"},
        {"ss2_sndpack/stg_ss3_21.ogg", "1393582", "2d7e9f827af98ca890256f90c3e514f9621a6a014b523f54f6380d8d9d05f091"},
        {"ss2_sndpack/stg_ss3_22.ogg", "2422912", "7ba5759483fe0450b25e374aed7793477a7470bdbdfcb8024551c52bfe833e42"},
        {"ss2_sndpack/stg_ss3_23.ogg", "1217118", "b7180fea29d83e21db1b9acc5daede5b9b236a285cc03ceb875b9a7d308c7507"},
        {"ss2_sndpack/stg_ss3_24.ogg", "1174402", "24297994b493c393c1e852658063b40b7b1c26f4e4d91d40f3d1c1ef95f8fa2e"},
        {"ss2_sndpack/stg_ss3_25.ogg", "1087006", "3325bef28ac800e837be43146d06b05141a2937ed9e1d8a437718dec589d1b9a"},
        {"ss2_sndpack/stg_ss3_26.ogg", "1017917", "e0a2f2885a3b6940aec3530e9abf83251d643cc6247b333ca19e38301d42718b"},
        {"ss2_sndpack/stg_ss3_27.ogg", "985171", "0d05c4dd42751c8294f56426ffb9682f9aa955ae8825c28cf451e0104a3d420d"},
        {"ss2_sndpack/stg_ss3_28.ogg", "1201943", "cdb8f9a1a0926ff22483b1011057f1bd263752741c87c515efab729db7e97bc2"},
        {"ss2_sndpack/stg_ss3_29.ogg", "3790217", "642ef886097b88c5ab130a5a9592a5c87ab499afac00072c9b256fd072d1fe8d"},
        {"ss2_sndpack/stg_ss3_2A.ogg", "1193263", "bd5ee778faa8393afedb53de25da66c92e29bcbdf737b468315fe83c336bd79b"},
        {"ss2_sndpack/stg_ss3_2B.ogg", "1033678", "9f8fa1191544407142029aa9c660d72d3aa6e281f0d179e99eded7885a6777b2"},
        {"ss2_sndpack/stg_ss3_2C.ogg", "1455840", "022861d4782a2e81a686057fbdf675328f3640d3b1b99c0f9bfd9fb99398b4f1"},
        {"ss2_sndpack/stg_ss3_2D.ogg", "1088479", "5d4b3d946068c8dd4eb8cd3c0dfb7fb9ea1f446a6ced9563b693a312c0b3c185"},
        {"ss2_sndpack/stg_ss3_2E.ogg", "891107", "a0b463b7aeee75ce1906afa933dec29d3f9e0d55f0f5c45f5a113f41f0266689"},
    };
    /** song-ss4 — 12 줄, 16624385 B */
    static final String[][] SS4_ROWS = {
        {"ss2_sndpack/map-songs-ss4.tsv", "494", "49e780f7b9a5de841ad3211808a5b1d18168f1332ac728a67847c4f9ca218860"},
        {"ss2_sndpack/bgm_ss4_31.ogg", "979065", "41a50a3fbb51a51866f53d5ea3f59f65847961fc991a837bdcc8eaf25431a57f"},
        {"ss2_sndpack/bgm_ss4_51.ogg", "2095771", "a6242eb63b92d8a475d4efdbced9315b6b814d5127c7bee6c8f7ef0f0db80580"},
        {"ss2_sndpack/bgm_ss4_53.ogg", "919727", "d357b31f4919dfe8c3112255a4b8bb1ed14960d135bb00d42238dd67e1a19220"},
        {"ss2_sndpack/stg_ss4_25.ogg", "717939", "ae1484421e1746a8532437c7557cd97a94e2d719660dd28428b6a30eae20e291"},
        {"ss2_sndpack/stg_ss4_26.ogg", "3271322", "5919de53171096d5ed5500e5eb08fc7391064775724b89ef4559195bad33ecee"},
        {"ss2_sndpack/stg_ss4_27.ogg", "2262756", "3e74341499dfd1b174b2dcf74b34a5c29efa1d864a2154392f83b0726e34763e"},
        {"ss2_sndpack/stg_ss4_28.ogg", "800764", "85f9052414f7f684755849cb1200d56bb60e10063a203c4fb4f0edd03a737078"},
        {"ss2_sndpack/stg_ss4_32.ogg", "2084230", "5afab3e5f5bae79ce4d4ee1a914c1183092527663f35b911c5059e948eec63c4"},
        {"ss2_sndpack/stg_ss4_34.ogg", "708234", "a6d18f292d137c9b23f04783749f482c0ec9a3cd1aa290ff94e42075c751709d"},
        {"ss2_sndpack/stg_ss4_35.ogg", "1328360", "3bf1632987b08cbeea49b8302ff2f8820af060cbfe5bd1920b87a8d36a354cb3"},
        {"ss2_sndpack/stg_ss4_36.ogg", "1455723", "ded8f42f48db11f0d5b0fe0a5f54314d91fa8f28f12cfd979e7b040dbbebf31f"},
    };

    /** 한 팩 만들기 결과. items 가 null 이면 안 됨(줄은 «만들 수 있음»으로 남는다) */
    public static final class Result {
        public final String id;
        /** 팩 파일(map 조각 = 바이트 · 곡 = 임시 폴더의 파일) */
        public List<PackFile.Item> items;
        /** 쓴 스레드 수 · 걸린 ms · 프레임 값을 이 기기에서 잰 곡 수(SongTable 에 값이 없는 곡 — 지금은 0)
         *  · 그중 이음새 대체 규칙을 쓴 곡 수(SongMeasure.Plan.seamRatio 가 10 넘음) */
        public int threads, measured, seamOver;
        public long ms;
        /** 메모리가 모자라 한 스레드로 다시 만들었나 · 저장 공간 탓에 안 됨 · 롬 파일이 없거나 다름 */
        public boolean retried, noSpace, badInput;
        /** 안 된 까닭(로그용) */
        public String why = "";

        Result(String id) { this.id = id; }

        /** 로그 한 줄(화면 글 아님) */
        public String log() {
            return id + (items != null ? " ok" : " failed " + why) + " threads " + threads + (retried ? " (retried)" : "")
                    + " ms " + ms + " measured " + measured + " seamOver10 " + seamOver;
        }
    }

    /** 시험용: 0 이 아니면 이 스레드 수로 만든다 */
    static volatile int forceThreads;

    /** 남은 힙에 맞춘 스레드 수: 96 MiB 이상 4 · 64 MiB 이상 2 · 그 밑 1(코어 수를 넘지 않게) */
    static int pickThreads(long avail, int cpus) {
        int t = avail >= (96L << 20) ? 4 : avail >= (64L << 20) ? 2 : 1;
        return Math.max(1, Math.min(t, cpus));
    }

    static int threads() {
        int f = forceThreads;
        if (f > 0) return f;
        Runtime rt = Runtime.getRuntime();
        rt.gc();                                  /* 앞 단계가 남긴 쓰레기를 «…»으로 세지 않게 */
        long avail = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory());
        return pickThreads(avail, rt.availableProcessors());
    }

    /**
     * 한 팩(한 세트)을 만든다. byCrc = CRC32 → 롬 파일 바이트(다른 세트 것이 섞여 있어도 됨, 크기·CRC32 를 다시 잰다).
     * 곡 파일은 dir 에 쓴다. 취소되면 이 세트 파일을 지우고 CancellationException 을 밖으로 낸다.
     * 메모리가 모자라면 한 스레드로 한 번 더 만든다. 그 밖의 실패(쓰기 · 표와 다름 · 표 검사 등)는 이 세트 파일을 지우고
     * items = null 로 돌려준다.
     */
    public static Result make(String id, Map<Integer, byte[]> byCrc, File dir, PackFile.Progress p, Cancel c) {
        final SongRecipe.Rom rom = rom(id);
        final Cancel cancel = c == null ? Cancel.NEVER : c;
        Result r = new Result(id);
        long t0 = System.nanoTime();
        try {
            if (cancel.cancelled()) throw new CancellationException();
            byte[] m1 = take(byCrc, rom.m1);
            byte[] v = m1 == null ? null : joinV(byCrc, rom);
            if (m1 == null || v == null) {
                r.badInput = true;
                r.why = "input";
                return r;
            }
            int th = threads();
            r.threads = th;
            final int[] shown = {-1};             /* 진행 글에 보인 가장 큰 셈 — 다시 만들 때도 이것보다 클 때만 알린다(숫자가 0 으로 돌아가 보이지 않게) */
            SongPackMaker.Result made;
            try {
                made = run(id, rom, m1, v, dir, th, p, cancel, shown);
            } catch (Throwable e) {
                if (!outOfMemory(e) || th <= 1) throw e;
                discard(dir, rom);                /* 메모리 부족 — 한 스레드로 한 번 더(느리지만 힙이 가장 적다) */
                r.retried = true;
                r.threads = 1;
                made = run(id, rom, m1, v, dir, 1, p, cancel, shown);
            }
            accept(r, made, rom, dir);
            if (r.items == null) discard(dir, rom);
        } catch (CancellationException e) {
            discard(dir, rom);
            throw e;
        } catch (IOException e) {
            discard(dir, rom);
            r.noSpace = noSpace(e, dir);
            r.why = r.noSpace ? "no space" : "io";
        } catch (Throwable e) {                   /* 메모리 부족 · 표 검사 실패(클래스 초기화) · 잴 수 없는 곡 등 */
            discard(dir, rom);
            r.why = e.getClass().getSimpleName();
        } finally {
            r.ms = (System.nanoTime() - t0) / 1_000_000L;
        }
        return r;
    }

    /** 한 세트만 주고 SongPackMaker 를 부른다(다른 세트는 null). 진행은 이 세트 곡만 센다.
     *  shown = 이 팩에서 이미 알린 가장 큰 셈(-1 = 아직 없음, 메모리 부족으로 다시 만들 때 이어 쓴다) — 그보다 클 때만 알린다. */
    private static SongPackMaker.Result run(final String id, final SongRecipe.Rom rom, final byte[] m1, final byte[] v,
                                            final File dir, int threads, final PackFile.Progress p, Cancel cancel,
                                            final int[] shown) throws IOException {
        final int n = count(rom);
        final int[] done = {0};
        if (p != null) synchronized (shown) {
            if (shown[0] < 0) { shown[0] = 0; p.step(id, 0, n); }
        }
        SongPackMaker.Roms roms = new SongPackMaker.Roms() {
            @Override public byte[] m1(SongRecipe.Rom r) { return r == rom ? m1 : null; }
            @Override public byte[] vrom(SongRecipe.Rom r) { return r == rom ? v : null; }
        };
        SongPackMaker.Out out = new SongPackMaker.Out() {
            @Override public OutputStream create(String file) throws IOException {
                return new BufferedOutputStream(new FileOutputStream(new File(dir, file)), 1 << 16);
            }
            @Override public void discard(String file) {
                if (!new File(dir, file).delete()) { /* 없으면 그만 */ }
            }
        };
        SongPackMaker.Progress prog = p == null ? null : (d, t, file) -> {
            SongRecipe s = SongTable.byFile(file);
            if (s == null || s.rom != rom) return;   /* 다른 세트(없음으로 건너뜀) */
            synchronized (shown) {                /* 셈과 알림을 한 잠금 안에서 — 숫자가 거꾸로 보이지 않게 */
                if (++done[0] > shown[0]) { shown[0] = done[0]; p.step(id, done[0], n); }
            }
        };
        return SongPackMaker.make(roms, out, threads, prog, cancel);
    }

    /** 결과가 표와 같으면 r.items 를 채운다(그 세트 곡을 다 만들었고, 크기·sha256 과 map 조각 바이트가 같을 때만) */
    private static void accept(Result r, SongPackMaker.Result made, SongRecipe.Rom rom, File dir) {
        String[][] rows = rows(r.id);
        if (count(rom) != rows.length - 1) { r.why = "table"; return; }
        for (String f : made.missing) if (SongTable.byFile(f).rom == rom) { r.why = "missing " + f; return; }
        StringBuilder sb = new StringBuilder();
        for (String ln : made.mapLines) sb.append(ln).append('\n');
        byte[] map = sb.toString().getBytes(StandardCharsets.US_ASCII);
        if (!rows[0][0].equals(mapPath(r.id)) || map.length != Long.parseLong(rows[0][1]) || !rows[0][2].equals(sha256(map))) {
            r.why = "map";
            return;
        }
        List<PackFile.Item> items = new ArrayList<>(rows.length);
        items.add(new PackFile.Item(r.id, rows[0][0], map));
        int measured = 0, seam = 0;
        for (int k = 1; k < rows.length; k++) {
            String path = rows[k][0], file = path.substring(DIR.length());
            Long size = made.size.get(file);
            String sha = made.sha256.get(file);
            SongRecipe s = SongTable.byFile(file);
            File f = new File(dir, file);
            if (s == null || s.rom != rom || size == null || size != Long.parseLong(rows[k][1]) || !rows[k][2].equals(sha)
                    || f.length() != size) {
                r.why = "differs " + file;
                return;
            }
            SongMeasure.Plan pl = made.plan.get(file);
            if (pl != null && pl.measured()) {
                measured++;
                if (pl.seamRatio > 10) seam++;
            }
            items.add(new PackFile.Item(r.id, path, f, size, sha));
        }
        r.measured = measured;
        r.seamOver = seam;
        r.items = items;
    }

    /** 그 세트의 곡 수 */
    static int count(SongRecipe.Rom rom) {
        int n = 0;
        for (SongRecipe s : SongTable.SONGS) if (s.rom == rom) n++;
        return n;
    }

    /** 그 세트의 곡 파일을 dir 에서 지운다(없으면 그만) */
    static void discard(File dir, SongRecipe.Rom rom) {
        for (SongRecipe s : SongTable.SONGS) {
            if (s.rom == rom && !new File(dir, s.file).delete()) { /* 없으면 그만 */ }
        }
    }

    /** 크기·CRC32 가 맞는 롬 파일 바이트, 아니면 null */
    private static byte[] take(Map<Integer, byte[]> byCrc, SongRecipe.RomFile f) {
        byte[] b = byCrc == null ? null : byCrc.get(f.crc32);
        if (b == null || b.length != f.size) return null;
        CRC32 c = new CRC32();
        c.update(b, 0, b.length);
        return (int) c.getValue() == f.crc32 ? b : null;
    }

    /** V 파일을 vFiles() 차례로 이은 바이트(세트 하나, 하나라도 없으면 null) */
    private static byte[] joinV(Map<Integer, byte[]> byCrc, SongRecipe.Rom rom) {
        SongRecipe.RomFile[] fs = rom.vFiles();
        byte[][] got = new byte[fs.length][];
        for (int i = 0; i < fs.length; i++) if ((got[i] = take(byCrc, fs[i])) == null) return null;
        byte[] v = new byte[rom.vSize()];
        int at = 0;
        for (byte[] b : got) {
            System.arraycopy(b, 0, v, at, b.length);
            at += b.length;
        }
        return v;
    }

    /** 원인 사슬에 메모리 부족이 있나 */
    static boolean outOfMemory(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof OutOfMemoryError) return true;
        return false;
    }

    /** 쓰기 실패가 저장 공간 탓인가(ENOSPC · EDQUOT, 또는 남은 자리가 거의 없음) */
    static boolean noSpace(Throwable e, File dir) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = t.getMessage();
            if (m != null && (m.contains("ENOSPC") || m.contains("EDQUOT") || m.contains("No space left"))) return true;
        }
        return dir != null && dir.getUsableSpace() < (4L << 20);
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

    private SongPacks() { }
}
