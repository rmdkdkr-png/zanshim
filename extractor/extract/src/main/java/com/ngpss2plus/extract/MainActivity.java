package com.ngpss2plus.extract;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ClipData;
import android.os.ParcelFileDescriptor;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.ngpss2plus.pocketcore.Archives;
import com.ngpss2plus.pocketcore.RomIdentity;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * NGP SS2 Plus 추출 — 화면 하나.
 * «ROM 스캔»(폰 저장소를 File 로 걷기, PhoneScan) 또는 «롬 폴더 고르기»(문서 선택기, 고른 폴더만 읽기)
 * → 원본 두 가지를 md5 로, 네오지오 세트(사무라이 쇼다운 · 2 · 4 · 3)의 롬 파일을 크기·CRC32 로 찾음(RomFinder)
 * → «만들기»(만들 수 있는 팩을 다 만듦 — 신캐 EX · 무대 사쇼1·2 · 소리 사쇼2·4 · 곡 사쇼1·2·3·4) → 팩 zip(앱 캐시)
 * → «NGP SS2 Plus 로 보내기»(명시적 인텐트 + 읽기 허락) 또는 «파일로 저장»(문서 만들기).
 * 권한은 «ROM 스캔»의 저장소 읽기만 쓴다(안드로이드 11 이상 = 모든 파일 접근, 10 이하 = 파일 읽기). 단추를 누를 때만 묻고,
 * 거부하면 «롬 폴더 고르기»로 안내한다. 네트워크는 쓰지 않는다. 롬은 이 폰 안에서만 읽는다.
 */
public final class MainActivity extends Activity {
    private static final int REQ_TREE = 1, REQ_SAVE = 2, REQ_ACCESS = 3, REQ_READ = 4;
    private static final String TARGET_PACKAGE = "com.ngpss2plus";
    private static final String TARGET_ACTIVITY = "com.ngpss2plus.pocketcore.PackImportActivity";
    private static final String ACTION_IMPORT = "com.ngpss2plus.action.IMPORT_PACK";
    private static final int MAX_DEPTH = PhoneScan.MAX_DEPTH, MAX_ITEMS = 4000;
    private static final long MAX_ARCHIVE = PhoneScan.MAX_ARCHIVE;
    /** 찾기가 압축을 캐시에 옮겨 둔 사본 이름 앞 — 찾기를 새로 할 때 남은 것을 지운다 */
    private static final String SCAN_PREFIX = "scan-";
    /** 모든 파일 접근 설정 화면에서 돌아오기를 기다리는 중(화면이 새로 만들어져도 알게 저장해 둔다) */
    private static final String PREFS = "extract", ACCESS_PENDING = "access-pending";
    private static final String SCAN_TITLE = "ROM 스캔";

    private static final int BG = 0xFF15130F, CARD = 0xFF221F19, FG = 0xFFF4F0E6, MUTED = 0xFFA9A294,
            GOLD = 0xFFD2B477, OK = 0xFF9CCB8C, NO = 0xFF8A8478, BTN = 0xFF2E2A23, OFF_BG = 0xFF1E1B16, OFF_FG = 0xFF6E685E;

    /* 화면이 다시 만들어져도 남는 상태(프로세스 안) */
    private static RomFinder FINDER = new RomFinder(false);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean busy;
    private static String status = "";
    private static MainActivity current;
    /** «ROM 스캔»이 도는 중 · «만들기»가 도는 중 · 취소 눌림(둘이 함께 쓴다 — 시작할 때 끈다) */
    private static volatile boolean phoneScanning, making;
    private static final AtomicBoolean CANCEL = new AtomicBoolean();
    /** 곡 팩 임시 폴더 이름(팩 zip 과 같은 캐시 폴더 아래) · 로그 이름 */
    private static final String SONG_TMP = "songs", TAG = "NgpSs2PlusExtract";

    /** «롬» 카드의 네오지오 세트 줄(RomFinder.NEO_SETS 차례) · «팩» 카드의 무대·소리·곡 줄(RomFinder.NEO_PACKS 차례) · 신캐 EX 줄 */
    private static final String[] SET_LABELS = {"사무라이 쇼다운 (네오지오)", "사무라이 쇼다운 2 (네오지오)", "사무라이 쇼다운 4 (네오지오)",
            "사무라이 쇼다운 3 (네오지오)"};
    private static final String[] PACK_LABELS = {"무대 사쇼1 (21~33)", "무대 사쇼2 (34~50)", "소리 사쇼2 (음성·효과음)", "소리 사쇼4 (음성)",
            "곡 사쇼1", "곡 사쇼2", "곡 사쇼3", "곡 사쇼4"};
    private static final String EX_LABEL = "신캐 EX (칼한조·잔쿠로)";

    private TextView ss2Value, ss1Value, exValue, statusView;
    private final TextView[] setValues = new TextView[SET_LABELS.length], packValues = new TextView[PACK_LABELS.length];
    private Button scanButton, pickButton, makeButton, sendButton, saveButton, cancelButton;
    private ProgressBar progress;
    private LinearLayout plusSection;
    private Button plusButton;
    private final TextView[] sources = new TextView[ArcadeSources.FILES.length];
    private static volatile int scanMatches;
    private static final int REQ_REGISTER = 35;
    private static ArrayList<Uri> pendingRegistration;
    private boolean resumed;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        current = this;
        File old = PackProvider.file(this);
        if (!busy && saved == null) FINDER.setIncludePlus(false);
        if (!busy) clear(songDir(this));                                     /* 죽은 만들기가 남긴 곡 임시 파일 */
        if (!busy) tmpZip(old).delete();                                     /* 죽은 만들기가 남긴 zip 임시 파일(곡 팩 자리 검사가 그만큼 적게 보지 않게) */
        setContentView(buildUi());
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        current = this;
        render();
        resumed = true;
        afterAccess();
        registerWhenReady();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (current == this) current = null;
        super.onDestroy();
    }

    /* ── 화면 ─────────────────────────────────────────────────── */

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private LinearLayout.LayoutParams lp(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(top);
        return p;
    }

    private Button button(String label, boolean primary) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setMinHeight(dp(54));
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        b.setBackgroundTintList(new ColorStateList(states, new int[]{OFF_BG, primary ? GOLD : BTN}));
        b.setTextColor(new ColorStateList(states, new int[]{OFF_FG, primary ? BG : FG}));
        return b;
    }

    private TextView row(LinearLayout card, String label) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(14), dp(16), dp(14));
        TextView l = text(label, 16, FG, false);
        r.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = text("", 16, NO, true);
        v.setGravity(Gravity.END);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vp.leftMargin = dp(12);
        r.addView(v, vp);
        card.addView(r);
        return v;
    }

    private LinearLayout card(LinearLayout parent, String header) {
        TextView h = text(header, 14, MUTED, true);
        parent.addView(h, lp(24));
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(12));
        c.setBackground(bg);
        parent.addView(c, lp(8));
        return c;
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(28), dp(20), dp(20));
        scroll.addView(col, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        col.addView(text(getString(R.string.app_name), 26, FG, true));
        col.addView(text("원본을 한 번 찾으면 잔심이 같은 파일에서 무대와 배경음악을 읽습니다.", 15, MUTED, false), lp(8));

        scanButton = button(SCAN_TITLE, true);
        scanButton.setOnClickListener(v -> phoneScan());
        col.addView(scanButton, lp(20));

        pickButton = button("롬 폴더 고르기", false);
        pickButton.setOnClickListener(v -> pick());
        col.addView(pickButton, lp(8));

        LinearLayout sourceCard = card(col, "잔심 원본");
        sources[MediaIdentity.BASE] = row(sourceCard, ArcadeSources.LABELS[MediaIdentity.BASE]);
        for (int i = 0; i < MediaIdentity.BASE; i++) sources[i] = row(sourceCard, ArcadeSources.LABELS[i]);
        sources[MediaIdentity.MOTION] = row(sourceCard, ArcadeSources.LABELS[MediaIdentity.MOTION]);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(GOLD));
        col.addView(progress, lp(12));

        statusView = text("", 15, FG, false);
        col.addView(statusView, lp(8));

        cancelButton = button("취소", false);
        cancelButton.setOnClickListener(v -> {
            CANCEL.set(true);
            render();
        });
        col.addView(cancelButton, lp(8));

        plusButton = button("NGP SS2 Plus 전체팩", false);
        plusButton.setOnClickListener(v -> {
            FINDER.setIncludePlus(!FINDER.includesPlus());
            render();
        });
        col.addView(plusButton, lp(20));
        plusSection = new LinearLayout(this);
        plusSection.setOrientation(LinearLayout.VERTICAL);
        col.addView(plusSection, lp(0));
        plusSection.addView(text("전체팩을 새로 만들려면 이 항목을 연 채로 롬을 스캔하세요.", 14, MUTED, false), lp(8));
        LinearLayout roms = card(plusSection, "롬");
        ss2Value = row(roms, "사무라이 쇼다운! 2 (NGPC 원본)");
        ss1Value = row(roms, "사무라이 쇼다운! (흑백 NGP 원본)");
        for (int i = 0; i < SET_LABELS.length; i++) setValues[i] = row(roms, SET_LABELS[i]);

        LinearLayout packs = card(plusSection, "팩");
        exValue = row(packs, EX_LABEL);
        for (int i = 0; i < PACK_LABELS.length; i++) packValues[i] = row(packs, PACK_LABELS[i]);

        makeButton = button("만들기", true);
        makeButton.setOnClickListener(v -> make());
        plusSection.addView(makeButton, lp(16));

        sendButton = button("NGP SS2 Plus 로 보내기", false);
        sendButton.setOnClickListener(v -> send());
        plusSection.addView(sendButton, lp(16));

        saveButton = button("파일로 저장", false);
        saveButton.setOnClickListener(v -> save());
        plusSection.addView(saveButton, lp(8));

        View spring = new View(this);
        col.addView(spring, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView foot = text("SNK 와 무관한 팬 제작 · GPL-2.0-or-later", 12, MUTED, false);
        foot.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(foot, lp(28));
        TextView lic = text("라이선스", 13, GOLD, false);
        lic.setGravity(Gravity.CENTER_HORIZONTAL);
        lic.setPadding(0, dp(10), 0, dp(10));
        lic.setOnClickListener(v -> showLicenses());
        col.addView(lic, lp(0));
        return scroll;
    }

    private void render() {
        if (ss2Value == null) return;
        plusButton.setEnabled(!busy);
        plusSection.setVisibility(FINDER.includesPlus() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < sources.length; i++) {
            boolean known = ArcadeSources.selected(this, i);
            mark(sources[i], known ? "찾음" : "—", known);
        }
        boolean have2 = FINDER.ss2() != null, have1 = FINDER.ss1() != null;
        File packFile = PackProvider.file(this);
        boolean made = packFile.isFile();
        Set<String> inside = made ? PackFile.contents(packFile) : new HashSet<>();   /* 만든 팩 zip 에 든 팩 */
        mark(ss2Value, have2 ? "있음" : "없음", have2);
        mark(ss1Value, have1 ? "있음" : "없음", have1);
        for (int i = 0; i < setValues.length; i++) {
            int st = FINDER.setState(i);
            mark(setValues[i], st == 2 ? "있음" : st == 1 ? "일부" : "없음", st == 2);
        }
        packMark(exValue, inside.contains(PackFile.EX), FINDER.done());
        for (int i = 0; i < packValues.length; i++) {
            String id = RomFinder.NEO_PACKS[i];
            packMark(packValues[i], inside.contains(id), FINDER.ready(id));
        }
        scanButton.setEnabled(!busy);   /* 찾을 롬을 다 찾았으면 더 찾을 것이 없다(권한을 묻지 않게) */
        pickButton.setEnabled(!busy);
        cancelButton.setVisibility(phoneScanning || making ? View.VISIBLE : View.GONE);
        cancelButton.setEnabled((phoneScanning || making) && !CANCEL.get());
        if (making) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);   /* 몇 분 걸리는 곡 만들기 — 화면이 꺼지지 않게 */
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        makeButton.setEnabled(!busy && FINDER.anyReady());
        sendButton.setEnabled(!busy && made);
        saveButton.setEnabled(!busy && made);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        statusView.setText(status);
        statusView.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static void mark(TextView v, String s, boolean good) {
        v.setText(s);
        v.setTextColor(good ? OK : NO);
    }

    /** 팩 줄 값 — 만든 zip 에 들었으면 «만들었음», 아니면 재료를 다 찾았는지 */
    private static void packMark(TextView v, boolean made, boolean ready) {
        if (made) mark(v, "만들었음", true);
        else mark(v, ready ? "만들 수 있음" : "만들 수 없음", ready);
    }

    /** 찾기가 끝났을 때 글 — 다 찾음 · 만들 수 있는 팩만 있음 · 그 밖(null = 부르는 쪽 글) */
    private static String foundMessage() {
        if (!FINDER.includesPlus()) return scanMatches == 0 ? "잔심 원본을 찾지 못했습니다." : "원본 " + Integer.bitCount(scanMatches) + "개를 확인했습니다.";
        if (FINDER.allFound()) return "원본을 모두 찾았습니다.";
        if (FINDER.anyReady()) return "찾은 롬으로 만들 수 있는 팩이 있습니다. 더 찾으려면 롬이 있는 폴더를 골라 주세요.";
        return null;
    }

    /** 다른 스레드에서: 상태 글을 바꾸고 화면을 다시 그린다. */
    private static void post(final String message, final boolean done) {
        MAIN.post(() -> {
            status = message;
            if (done) busy = false;
            if (current != null) current.render();
        });
    }

    private void alert(String message) {
        new AlertDialog.Builder(this).setMessage(message).setPositiveButton("확인", null).show();
    }

    private void showLicenses() {
        StringBuilder sb = new StringBuilder();
        for (String name : new String[]{"licenses/NOTICES.txt", "licenses/GPL-2.0.txt"}) {
            try (InputStream in = getAssets().open(name)) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[16384];
                for (int n; (n = in.read(b)) > 0;) o.write(b, 0, n);
                if (sb.length() > 0) sb.append("\n\n");
                sb.append(new String(o.toByteArray(), StandardCharsets.UTF_8));
            } catch (IOException ignored) { }
        }
        ScrollView sv = new ScrollView(this);
        TextView t = text(sb.toString(), 12, FG, false);
        t.setPadding(dp(20), dp(12), dp(20), dp(12));
        t.setTextIsSelectable(true);
        sv.addView(t);
        new AlertDialog.Builder(this).setTitle("라이선스").setView(sv).setPositiveButton("닫기", null).show();
    }

    /* ── 롬 폴더 고르기 → 찾기 ─────────────────────────────────── */

    private static void beginScan() {
        if (!FINDER.includesPlus()) FINDER = new RomFinder(false);
        scanMatches = 0;
        busy = true;
        phoneScanning = true;
        CANCEL.set(false);
    }

    private static void finishScan(Context context, String message, boolean canShare) {
        final boolean cancelled = CANCEL.get();
        final ArrayList<Uri> found = canShare && !cancelled && !FINDER.includesPlus()
                ? ArcadeSources.readable(context, scanMatches) : new ArrayList<>();
        MAIN.post(() -> {
            phoneScanning = false;
            busy = false;
            status = cancelled ? "ROM 스캔을 취소했습니다." : message;
            if (!found.isEmpty()) pendingRegistration = found;
            if (current != null) {
                current.render();
                current.registerWhenReady();
            }
        });
    }

    private void registerWhenReady() {
        if (!resumed || pendingRegistration == null || isFinishing() || isDestroyed()) return;
        ArrayList<Uri> found = pendingRegistration;
        pendingRegistration = null;
        Intent share = new Intent(Intent.ACTION_SEND_MULTIPLE);
        share.setComponent(new ComponentName("com.dudu.zanview.naive", "com.dudu.pocketcore.NaiveOpenActivity"));
        share.setType("*/*");
        share.putExtra("com.dudu.zanview.naive.AUTO_REGISTER", true);
        share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, found);
        ClipData clip = ClipData.newRawUri("잔심 원본", found.get(0));
        for (int i = 1; i < found.size(); i++) clip.addItem(new ClipData.Item(found.get(i)));
        share.setClipData(clip);
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(share, REQ_REGISTER); }
        catch (ActivityNotFoundException | SecurityException e) {
            status = "잔심에 원본을 등록하지 못했습니다. 본앱 설치와 저장소 읽기 권한을 확인하세요.";
            render();
        }
    }

    private void pick() {
        if (busy) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(i, REQ_TREE); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "폴더 선택기를 열 수 없습니다", Toast.LENGTH_LONG).show(); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQ_ACCESS) { afterAccess(); return; }   /* 설정 화면은 허용해도 RESULT_OK 를 주지 않는다 */
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (request == REQ_TREE) {
            boolean canShareSources = true;
            try {
                getContentResolver().takePersistableUriPermission(data.getData(), Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException unavailable) {
                canShareSources = false;
            }
            scan(data.getData(), canShareSources);
        }
        else if (request == REQ_SAVE) saveTo(data.getData());
    }

    private void scan(final Uri tree, final boolean canShareSources) {
        if (busy) return;
        beginScan();
        status = "찾는 중…";
        render();
        final Context app = getApplicationContext();
        File[] old = app.getCacheDir().listFiles((d, n) -> n.startsWith(SCAN_PREFIX));   /* 지난 찾기가 죽으며 남긴 압축 사본 */
        if (old != null) for (File f : old) f.delete();
        new Thread(() -> {
            Scan sc = new Scan(app, tree, canShareSources);
            String msg = "폴더를 읽지 못했습니다.";
            try {
                try { sc.directory(DocumentsContract.getTreeDocumentId(tree), 0); }
                catch (Exception e) { sc.unreadable++; }
                String found = foundMessage();
                if (FINDER.allFound()) msg = found;
                else {
                    msg = found != null ? found
                            : sc.limited ? "찾는 범위(8단계 · 4000개)에 닿았습니다. 롬이 있는 폴더를 골라 주세요."
                            : "찾지 못한 원본이 있습니다. 롬이 있는 폴더를 골라 주세요.";
                    if (sc.unreadable > 0) msg += "\n일부 폴더나 압축 파일은 읽지 못했습니다.";
                }
            } catch (Throwable e) {
                // 메모리 부족 등 — 화면이 찾는 중 상태에 멈추지 않게 아래에서 늘 풀어 준다
            } finally {
                if (!canShareSources)
                    msg += "\n이 폴더는 이번에만 읽을 수 있습니다. 잔심에 원본 위치를 등록하려면 기기 저장소에서 폴더를 골라 주세요.";
                finishScan(app, msg, canShareSources);
            }
        }, "extract-scan").start();
    }

    /** 고른 폴더 아래 8단계 · 4000개까지 .ngp .ngc .npc .zip .7z 와 네오지오 롬 파일 이름 꼴을 본다. 찾을 롬을 다 찾으면 멈춘다. */
    private static final class Scan {
        final Context context;
        final ContentResolver resolver;
        final Uri tree;
        final boolean canShareSources;
        final Set<String> visited = new HashSet<>();
        int examined, unreadable;
        boolean limited;
        long shown;

        Scan(Context context, Uri tree, boolean canShareSources) {
            this.context = context;
            this.resolver = context.getContentResolver();
            this.tree = tree;
            this.canShareSources = canShareSources;
        }

        void directory(String id, int depth) throws IOException {
            if (CANCEL.get() || FINDER.allFound() || !visited.add(id)) return;
            if (depth > MAX_DEPTH || examined >= MAX_ITEMS) { limited = true; return; }
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
            String[] projection = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE};
            List<String> dirs = new ArrayList<>();
            List<Object[]> files = new ArrayList<>();
            try (Cursor c = resolver.query(children, projection, null, null, null)) {
                if (c == null) throw new IOException("folder unavailable");
                while (c.moveToNext()) {
                    if (++examined > MAX_ITEMS) { limited = true; break; }
                    String child = c.getString(0), name = c.getString(1), mime = c.getString(2);
                    if (child == null || name == null) continue;
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) dirs.add(child);
                    else if (FINDER.wants(name)) files.add(new Object[]{child, name, c.isNull(3) ? -1L : c.getLong(3)});
                }
            } catch (RuntimeException e) {
                throw new IOException("folder unreadable", e);
            }
            progress();
            for (Object[] f : files) {
                if (CANCEL.get() || FINDER.allFound()) return;
                try { file((String) f[0], (String) f[1], (Long) f[2]); }
                catch (Exception e) { unreadable++; }
            }
            for (String d : dirs) {
                if (CANCEL.get() || FINDER.allFound()) return;
                try { directory(d, depth + 1); }
                catch (Exception e) { unreadable++; }
            }
        }

        void progress() {
            long now = SystemClock.uptimeMillis();
            if (now - shown < 250) return;
            shown = now;
            post("찾는 중… " + examined + "개 살펴봄", false);
        }

        void file(String id, String name, long size) throws IOException {
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
            boolean needPocket = FINDER.ss2() == null;
            if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".zmp")) {
                if (size == MediaIdentity.MOTION_SIZE || size < 0) {
                    try (InputStream in = resolver.openInputStream(doc)) {
                        if (MediaIdentity.motion(in)) {
                            remember(MediaIdentity.MOTION, doc, name);
                            FINDER.foundMotion();
                        }
                    }
                }
                return;
            }
            if (Archives.isRomName(name)) {
                if ((size >= 0 && size != RomFinder.POCKET_SIZE) || FINDER.pocketComplete()) return;   /* 원본 둘을 다 찾았으면 다른 롬은 읽지 않는다 */
                try (InputStream in = resolver.openInputStream(doc)) { FINDER.offer(RomIdentity.read(in)); }
                if (needPocket && FINDER.ss2() != null) remember(MediaIdentity.BASE, doc, name);
                return;
            }
            if (RomFinder.neoName(name)) {              /* 네오지오 롬 파일 — 부품 표에 있는 크기만 읽어 CRC32 로(크기를 모르면 읽어 봄) */
                if ((size >= 0 && !FINDER.neoSize(size)) || FINDER.neoDone()) return;
                try (InputStream in = resolver.openInputStream(doc)) { FINDER.offerPart(RomIdentity.read(in)); }
                return;
            }
            if (size > MAX_ARCHIVE || !FINDER.needsArchive(name)) return;   /* 볼 것이 남지 않은 압축은 옮기지도 열지도 않는다 */
            String ext = name.toLowerCase(java.util.Locale.ROOT).endsWith(".7z") ? ".7z" : ".zip";
            {
                try (ParcelFileDescriptor fd = resolver.openFileDescriptor(doc, "r")) {
                    if (fd != null && fd.getStatSize() > 0 && fd.getStatSize() <= MAX_ARCHIVE) {
                        File archive = new File("/proc/self/fd/" + fd.getFd());
                        if (".zip".equals(ext)) acceptZip(archive, doc, name);
                        else {
                            FINDER.offerArchive(archive, name);
                            if (needPocket && FINDER.ss2() != null) remember(MediaIdentity.BASE, doc, name);
                        }
                        return;
                    }
                } catch (IOException unsupported) { /* Stream-only providers use the bounded temporary file below. */ }
            }
            File tmp = File.createTempFile(SCAN_PREFIX, ext, context.getCacheDir());
            try {
                try (InputStream in = resolver.openInputStream(doc); OutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) throw new IOException("archive unavailable");
                    byte[] buf = new byte[65536];
                    long total = 0;
                    for (int n; (n = in.read(buf)) != -1;) {
                        if (CANCEL.get()) throw new IOException("cancelled");
                        if (n == 0 || (total += n) > MAX_ARCHIVE) throw new IOException("archive too large");
                        out.write(buf, 0, n);
                    }
                }
                if (".zip".equals(ext)) acceptZip(tmp, doc, name);
                else {
                    if (!FINDER.offerArchive(tmp, name) && !RomFinder.holdsNoRom(tmp, name)) unreadable++;
                    if (needPocket && FINDER.ss2() != null) remember(MediaIdentity.BASE, doc, name);
                }
            } finally {
                tmp.delete();
            }
        }

        void remember(int index, Uri doc, String name) throws IOException {
            if (!canShareSources) return;
            ArcadeSources.rememberDocument(context, index, doc, name);
            scanMatches |= 1 << index;
        }

        void acceptZip(File archive, Uri document, String name) throws IOException {
            boolean needPocket = FINDER.ss2() == null;
            int index = FINDER.inspectZip(archive);
            if (needPocket && FINDER.ss2() != null) remember(MediaIdentity.BASE, document, name);
            if (index >= 0) {
                remember(index, document, name);
                FINDER.foundArcadeSet(index);
            }
        }
    }

    /* ── ROM 스캔(폰 저장소 걷기) ─────────────────────────────── */

    private static boolean phoneReadable(Context c) {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void phoneScan() {
        if (busy) return;
        if (phoneReadable(this)) { runPhoneScan(); return; }
        if (Build.VERSION.SDK_INT >= 30) {
            new AlertDialog.Builder(this).setTitle(SCAN_TITLE)
                    .setMessage("폰에 있는 롬 파일을 찾으려면 시스템의 모든 파일에 대한 접근 허용이 필요합니다.")
                    .setPositiveButton("허용하고 스캔", (d, w) -> requestAllFiles())
                    .setNegativeButton("폴더 고르기", (d, w) -> pick())
                    .show();
        } else {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_READ);
        }
    }

    private void setAccessPending(boolean on) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(ACCESS_PENDING, on).apply();
    }

    /** 안드로이드 11 이상: 이 앱의 모든 파일 접근 설정 → 안 되면 전체 목록 → 그것도 안 되면 폴더 고르기 안내. */
    private void requestAllFiles() {
        if (Build.VERSION.SDK_INT < 30) return;
        setAccessPending(true);
        try {
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())), REQ_ACCESS);
        } catch (RuntimeException noAppPage) {
            try { startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), REQ_ACCESS); }
            catch (RuntimeException unavailable) {
                setAccessPending(false);
                denied();
            }
        }
    }

    /** 설정 화면에서 돌아옴(onActivityResult 또는 화면이 새로 만들어진 뒤 onResume) — 한 번만 처리한다. */
    private void afterAccess() {
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(ACCESS_PENDING, false)) return;
        setAccessPending(false);
        if (phoneReadable(this)) runPhoneScan();
        else denied();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != REQ_READ) return;
        if (phoneReadable(this)) runPhoneScan();
        else denied();
    }

    private void denied() {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this).setTitle(SCAN_TITLE)
                .setMessage("권한이 허용되지 않았습니다. «롬 폴더 고르기»로 롬이 있는 폴더를 골라 주세요.")
                .setPositiveButton("폴더 고르기", (d, w) -> pick())
                .setNegativeButton("닫기", null)
                .show();
    }

    @SuppressWarnings("deprecation")   /* 폰 저장소 맨 위 — 모든 파일 접근(11 이상)·파일 읽기(10 이하)로 File 로 읽는다 */
    private void runPhoneScan() {
        if (busy) return;
        beginScan();
        status = "찾는 중…";
        render();
        final File root = Environment.getExternalStorageDirectory();
        new Thread(() -> {
            String msg = "폰 저장소를 읽지 못했습니다.";
            try {
                final long[] shown = {0};
                PhoneScan sc = new PhoneScan(FINDER, CANCEL, n -> {
                    long now = SystemClock.uptimeMillis();
                    if (now - shown[0] < 250) return;
                    shown[0] = now;
                    post("찾는 중… 폴더 " + n + "개 살펴봄", false);
                }, (index, file) -> {
                    ArcadeSources.rememberFile(getApplicationContext(), index, file);
                    scanMatches |= 1 << index;
                });
                sc.run(root);
                String found = foundMessage();
                if (FINDER.allFound()) msg = found;
                else if (CANCEL.get()) msg = "ROM 스캔을 취소했습니다.";
                else {
                    msg = found != null ? found
                            : sc.limited ? "찾는 범위(8단계 · 폴더 4000개)에 닿았습니다. 롬이 있는 폴더를 골라 주세요."
                            : "찾지 못한 원본이 있습니다. 롬이 있는 폴더를 골라 주세요.";
                    if (sc.unreadable > 0) msg += "\n일부 폴더나 압축 파일은 읽지 못했습니다.";
                }
            } catch (Throwable e) {
                // 메모리 부족 등 — 화면이 찾는 중 상태에 멈추지 않게 아래에서 늘 풀어 준다
            } finally {
                finishScan(getApplicationContext(), msg, true);
            }
        }, "extract-phone-scan").start();
    }

    /* ── 만들기 ────────────────────────────────────────────────── */

    /** 팩 줄 이름(진행 글) */
    private static String label(String pack) {
        for (int i = 0; i < RomFinder.NEO_PACKS.length; i++) if (RomFinder.NEO_PACKS[i].equals(pack)) return PACK_LABELS[i];
        return EX_LABEL;
    }

    /** 곡 팩 임시 폴더(팩 zip 과 같은 캐시 폴더 아래 — 만들기 시작 · 끝 · 다음 시작 때 지운다) */
    private static File songDir(Context c) {
        return new File(PackProvider.file(c).getParentFile(), SONG_TMP);
    }

    /** 팩 zip 을 쓰는 동안의 임시 파일(다 쓰면 팩 zip 으로 이름을 바꾼다) */
    private static File tmpZip(File packFile) {
        return new File(packFile.getParentFile(), PackFile.NAME + ".tmp");
    }

    /** 폴더 안 파일과 폴더를 지운다(곡 임시 폴더는 한 단계뿐) */
    private static void clear(File dir) {
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) f.delete();
        dir.delete();
    }

    /** 만들 수 있는 팩을 다 만들어 zip 하나로(팩마다 따로 — 하나가 안 돼도 나머지는 넣는다. 안 된 팩 줄은 «만들 수 있음»으로 남는다).
     *  «취소»를 누르면 zip 을 쓰지 않고 전에 만든 zip 은 그대로 둔다. */
    private void make() {
        if (busy || !FINDER.anyReady()) return;
        busy = true;
        making = true;
        CANCEL.set(false);                        /* «ROM 스캔» 취소가 남긴 값을 쓰지 않게 */
        status = "만드는 중…";
        render();
        final File dst = PackProvider.file(this);
        final File songs = songDir(this);
        new Thread(() -> {
            File tmp = tmpZip(dst);
            PackFile.Made m = null;
            String msg;
            try {
                File dir = dst.getParentFile();
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cache");
                clear(songs);
                if (!tmp.delete()) { /* 없으면 그만 — 있던 것(죽은 만들기의 찌꺼기)은 곡 팩 자리 검사 전에 지운다 */ }
                m = PackFile.make(FINDER, (pack, done, total) ->
                        post("만드는 중… " + label(pack) + (total > 0 ? " (" + done + "/" + total + ")" : ""), false),
                        songs, CANCEL::get);
                for (String line : m.log) Log.i(TAG, line);
                if (CANCEL.get()) throw new CancellationException();
                if (m.items.isEmpty()) {
                    msg = m.badInput ? "원본 롬이 아닙니다. 롬 폴더를 다시 골라 주세요." : "만들지 못했습니다.";
                } else {
                    PackFile.writeFile(tmp, m);   /* 곡 파일을 못 읽거나 자리가 모자라면 곡 팩을 빼고 한 번 더(m.noSpace) */
                    if (CANCEL.get()) throw new CancellationException();
                    if (!tmp.renameTo(dst)) throw new IOException("rename");
                    msg = "만들었습니다.";
                }
            } catch (CancellationException e) {
                msg = "만들기를 취소했습니다.";
                m = null;
            } catch (Throwable e) {
                msg = "만들지 못했습니다.";
            } finally {
                tmp.delete();
                clear(songs);
                making = false;
            }
            if (m != null) msg += songNote(m);
            post(msg, true);
        }, "extract-make").start();
    }

    /** 안 된 곡 팩(결과 글 둘째 줄부터) — 저장 공간 탓이면 «…»,
     *  그 밖의 까닭(메모리 부족 · 결과가 표와 다름 등)이면 다른 팩을 만들었을 때 «…»
     *  (안 된 곡 팩 줄은 «만들 수 있음»으로 남으므로 글로 알린다) */
    private static String songNote(PackFile.Made m) {
        List<String> room = PackFile.songsNotMade(m, true), other = PackFile.songsNotMade(m, false);
        String s = "";
        if (!room.isEmpty()) s += "\n저장 공간이 모자라 " + labels(room) + " 팩은 만들지 못했습니다.";
        if (!other.isEmpty() && !m.items.isEmpty()) s += "\n" + labels(other) + " 팩은 만들지 못했습니다.";
        return s;
    }

    private static String labels(List<String> packs) {
        StringBuilder sb = new StringBuilder();
        for (String p : packs) sb.append(sb.length() > 0 ? ", " : "").append(label(p));
        return sb.toString();
    }

    /* ── 넘겨주기 ──────────────────────────────────────────────── */

    private void send() {
        if (busy || !PackProvider.file(this).isFile()) return;
        try {
            getPackageManager().getPackageInfo(TARGET_PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException e) {
            alert("NGP SS2 Plus 가 깔려 있지 않습니다");
            return;
        }
        Intent i = new Intent(ACTION_IMPORT);
        i.setComponent(new ComponentName(TARGET_PACKAGE, TARGET_ACTIVITY));
        i.setDataAndType(PackProvider.uri(), PackFile.MIME);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(i); }
        catch (ActivityNotFoundException | SecurityException e) { alert("이 NGP SS2 Plus 는 팩을 받지 못합니다. 새 판으로 바꿔 주세요."); }
    }

    private void save() {
        if (busy || !PackProvider.file(this).isFile()) return;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(PackFile.MIME);
        i.putExtra(Intent.EXTRA_TITLE, PackFile.NAME);
        try { startActivityForResult(i, REQ_SAVE); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "파일 저장 화면을 열 수 없습니다", Toast.LENGTH_LONG).show(); }
    }

    private void saveTo(final Uri target) {
        if (busy) return;
        busy = true;
        status = "저장하는 중…";
        render();
        final File src = PackProvider.file(this);
        final ContentResolver resolver = getContentResolver();
        new Thread(() -> {
            String msg;
            try (InputStream in = new FileInputStream(src); OutputStream out = open(resolver, target)) {
                if (out == null) throw new IOException("target");
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0;) out.write(buf, 0, n);
                msg = "저장했습니다.";
            } catch (Throwable e) {
                msg = "저장하지 못했습니다.";
            }
            post(msg, true);
        }, "extract-save").start();
    }

    private static OutputStream open(ContentResolver resolver, Uri uri) throws IOException {
        try { return resolver.openOutputStream(uri, "wt"); }
        catch (IllegalArgumentException | SecurityException | IOException e) { return resolver.openOutputStream(uri, "w"); }
    }
}
