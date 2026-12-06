/* 2026-12-06: Updated for the Zanshim R37 optional sound pack. */
package com.ngpss2plus.extract;

import com.ngpss2plus.pocketcore.Archives;
import com.ngpss2plus.pocketcore.RomIdentity;
import java.io.File;
import java.io.InputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * «ROM 스캔»: 폰 저장소 맨 위부터 File 로 걸으며 원본 롬과 네오지오 세트의 롬 파일을 찾는다. 안드로이드에 기대지 않는다(JVM 에서 시험한다).
 * 살펴보는 파일 종류(.ngp .ngc .npc .zip .7z · 네오지오 롬 파일 이름 꼴)·크기 한도·압축 처리는 «롬 폴더 고르기» 찾기와 같고, 알아보기는 RomFinder 가 한다.
 * 한 폴더에서 파일을 먼저 보고 하위 폴더로 내려간다. 맨 위의 Android 폴더(앱 자료)와 점으로 시작하는 이름은 건너뛴다.
 * 맨 위 = 0단계, 8단계 폴더까지 · 폴더 4000개까지. 맨 위 밖을 가리키는 링크는 따라가지 않고, 같은 폴더는 한 번만 본다.
 */
public final class PhoneScan {
    public static final int MAX_DEPTH = 8, MAX_DIRS = 4000;
    public static final long MAX_ARCHIVE = 256L * 1024 * 1024;

    /** 폴더 하나를 열 때마다(지금까지 연 폴더 수). 찾는 스레드에서 불린다. */
    public interface Progress { void folders(int count); }
    public interface ArcadeHit { void found(int index, File file) throws IOException; }

    private final RomFinder finder;
    private final AtomicBoolean cancelled;
    private final Progress progress;
    private final ArcadeHit arcadeHit;
    private final Set<String> visited = new HashSet<>();
    private Path boundary;
    public int directories, unreadable;
    public boolean limited;

    public PhoneScan(RomFinder finder, AtomicBoolean cancelled, Progress progress) {
        this(finder, cancelled, progress, null);
    }

    public PhoneScan(RomFinder finder, AtomicBoolean cancelled, Progress progress, ArcadeHit arcadeHit) {
        this.finder = finder;
        this.cancelled = cancelled;
        this.progress = progress;
        this.arcadeHit = arcadeHit;
    }

    /** root 아래를 걷는다. 찾을 롬을 다 찾았거나(RomFinder.allFound) 취소되면 멈춘다. */
    public void run(File root) {
        if (root == null || stop()) return;
        File top;
        try { top = root.getCanonicalFile(); }
        catch (IOException | RuntimeException e) { unreadable++; return; }
        if (!top.isDirectory()) { unreadable++; return; }
        boundary = top.toPath();
        walk(top, 0);
    }

    private boolean stop() {
        return finder.allFound() || cancelled.get();
    }

    private void walk(File dir, int depth) {
        if (stop() || !visited.add(dir.getPath())) return;
        if (depth > MAX_DEPTH || directories >= MAX_DIRS) { limited = true; return; }
        directories++;
        if (progress != null) progress.folders(directories);
        File[] list;
        try { list = dir.listFiles(); }
        catch (RuntimeException e) { list = null; }
        if (list == null) { unreadable++; return; }
        Arrays.sort(list);
        List<File> dirs = new ArrayList<>();
        for (File f : list) {
            if (stop()) return;
            String name = f.getName();
            if (name.startsWith(".")) continue;
            try {
                boolean directory = f.isDirectory();
                if (!directory && !finder.wants(name)) continue;
                File c = f.getCanonicalFile();
                if (!c.toPath().startsWith(boundary)) continue;
                if (directory) {
                    if (depth == 0 && "Android".equals(name)) continue;
                    dirs.add(c);
                } else if (c.isFile()) {
                    file(f, name);
                }
            } catch (IOException | RuntimeException e) {
                unreadable++;
            }
        }
        for (File d : dirs) {
            if (stop()) return;
            walk(d, depth + 1);
        }
    }

    /** 이름은 링크 쪽(f)을 본다 — 압축 읽기가 이름 끝으로 zip · 7z 를 가른다. */
    private void file(File f, String name) throws IOException {
        long size = f.length();
        if (size <= 0) return;
        boolean needPocket = finder.ss2() == null;
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".zmp")) {
            if (size == MediaIdentity.MOTION_SIZE && !finder.includesPlus()) {
                try (InputStream in = new FileInputStream(f)) {
                    if (MediaIdentity.motion(in)) {
                        arcadeHit.found(MediaIdentity.MOTION, f);
                        finder.foundMotion();
                    }
                }
            }
            return;
        }
        if (Archives.isRomName(name)) {
            if (size != RomFinder.POCKET_SIZE || finder.pocketComplete()) return;   /* 원본 둘을 다 찾았으면 다른 롬은 읽지 않는다 */
            finder.offer(RomIdentity.read(f));
            if (needPocket && finder.ss2() != null && arcadeHit != null) arcadeHit.found(MediaIdentity.BASE, f);
            return;
        }
        if (RomFinder.neoName(name)) {                  /* 네오지오 롬 파일 — 부품 표에 있는 크기만 읽어 CRC32 로 */
            if (finder.neoSize(size) && !finder.neoDone()) finder.offerPart(RomIdentity.read(f));
            return;
        }
        if (size > MAX_ARCHIVE || !finder.needsArchive(name)) return;   /* 볼 것이 남지 않은 압축은 열지 않는다 */
        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
            int index = finder.inspectZip(f);
            if (needPocket && finder.ss2() != null && arcadeHit != null) arcadeHit.found(MediaIdentity.BASE, f);
            if (arcadeHit != null && index >= 0) {
                arcadeHit.found(index, f);
                finder.foundArcadeSet(index);
            }
            return;
        }
        if (!finder.offerArchive(f) && !RomFinder.holdsNoRom(f, name)) unreadable++;
        if (needPocket && finder.ss2() != null && arcadeHit != null) arcadeHit.found(MediaIdentity.BASE, f);   /* 롬 없는 멀쩡한 압축은 세지 않는다 */
    }
}
