/* SPDX-License-Identifier: GPL-2.0-or-later. Android permission flow and UI adapted from the published 1.6 release. */
package com.ngpss2plus.extract;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    private static final int REQ_TREE=1, REQ_ACCESS=3, REQ_READ=4, REQ_REVOKE=5;
    private static final String PREFS="extract", ACCESS_PENDING="access-pending", SCAN_TITLE="ROM 스캔";
    private static final int BG = 0xFF15130F, CARD = 0xFF221F19, FG = 0xFFF4F0E6, MUTED = 0xFFA9A294,
            GOLD = 0xFFD2B477, OK = 0xFF9CCB8C, NO = 0xFF8A8478, BTN = 0xFF2E2A23, OFF_BG = 0xFF1E1B16, OFF_FG = 0xFF6E685E;

    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final AtomicBoolean CANCEL=new AtomicBoolean();
    private static MainActivity current;
    private static volatile boolean busy;
    private static String status="";
    private final TextView[] sources=new TextView[PrivateLibrary.FILES.length];
    private Button scanButton,pickButton,revokeButton,cancelButton;
    private TextView statusView;
    private ProgressBar progress;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        current=this;
        setContentView(buildUi());
        render();
    }
    @Override protected void onResume() {
        super.onResume();
        current = this;
        render();
        afterAccess();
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
        col.addView(text("본롬과 선택 자료를 확인해 잔심에서 쓸 수 있게 준비합니다.", 15, MUTED, false),lp(8));
        scanButton = button(SCAN_TITLE, true);
        scanButton.setOnClickListener(v -> phoneScan());
        col.addView(scanButton, lp(20));

        pickButton = button("롬 폴더 고르기", false);
        pickButton.setOnClickListener(v -> pick());
        col.addView(pickButton, lp(8));

        LinearLayout roms=card(col,"잔심 원본");
        sources[MediaIdentity.BASE]=row(roms,ArcadeSources.LABELS[MediaIdentity.BASE]);
        for(int i=0;i<MediaIdentity.BASE;i++)sources[i]=row(roms,ArcadeSources.LABELS[i]);
        sources[MediaIdentity.MOTION]=row(roms,ArcadeSources.LABELS[MediaIdentity.MOTION]);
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

        revokeButton=button("권한 해제",false);
        revokeButton.setOnClickListener(v->revokeAccess());
        col.addView(revokeButton,lp(12));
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
        if(sources[0]==null) return;
        for(int i=0;i<sources.length;i++) {
            boolean ready=PrivateLibrary.available(this,i);
            mark(sources[i],ready?"준비됨":"—",ready);
        }
        scanButton.setEnabled(!busy);
        pickButton.setEnabled(!busy);
        cancelButton.setVisibility(busy?View.VISIBLE:View.GONE);
        cancelButton.setEnabled(busy && !CANCEL.get());
        boolean granted=phoneReadable(this) || !getContentResolver().getPersistedUriPermissions().isEmpty();
        revokeButton.setVisibility(granted?View.VISIBLE:View.GONE);
        revokeButton.setEnabled(!busy && granted);
        progress.setVisibility(busy?View.VISIBLE:View.GONE);
        statusView.setText(status);
        statusView.setVisibility(status.isEmpty()?View.GONE:View.VISIBLE);
    }
    private static void mark(TextView v, String s, boolean good) {
        v.setText(s);
        v.setTextColor(good ? OK : NO);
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

    private void pick() {
        if (busy) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(i, REQ_TREE); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, "폴더 선택기를 열 수 없습니다", Toast.LENGTH_LONG).show(); }
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==REQ_REVOKE){
            status=phoneReadable(this)?"저장소 읽기 권한이 켜져 있습니다.":"저장소 읽기 권한을 해제했습니다. 준비한 자료는 계속 쓸 수 있습니다.";
            render();
            return;
        }
        if(request==REQ_ACCESS){afterAccess();return;}
        if(request==REQ_TREE && result==RESULT_OK && data!=null && data.getData()!=null) startScan(data.getData());
    }
    private void runPhoneScan(){startScan(null);}
    private void startScan(Uri tree){
        if(busy) return;
        busy=true; CANCEL.set(false); status="찾는 중…"; render();
        Context app=getApplicationContext();
        new Thread(()->{
            SourceScan scan=null;
            String result;
            try {
                File[] old=app.getCacheDir().listFiles((d,n)->n.startsWith("scan-") && n.endsWith(".part"));
                if(old!=null)for(File f:old)f.delete();
                long[] last={0};
                scan=new SourceScan(app,CANCEL,(folders,mask)->{
                    long now=SystemClock.uptimeMillis();
                    if(now-last[0]<250)return;
                    last[0]=now;
                    MAIN.post(()->{
                        status="찾는 중… 폴더 "+folders+"개 · 확인 "+Integer.bitCount(mask)+"개";
                        if(current!=null)current.render();
                    });
                });
                if(tree==null)scan.handset(Environment.getExternalStorageDirectory());
                else scan.tree(tree);
                scan.session.finish();
                result=scan.mask==0?"이 위치에서 잔심 원본을 찾지 못했습니다.":"준비 완료 · 새로 저장 "+scan.session.copied+"개 · 기존 자료 재사용 "+scan.session.reused+"개";
                if(scan.limited)result+="\n찾기 범위에 닿았습니다. 원본이 있는 폴더를 골라 주세요.";
                if(scan.errors>0)result+="\n읽을 수 없거나 검증을 통과하지 못한 항목이 있습니다.";
            } catch(CancellationException cancelled){
                result="스캔을 취소했습니다. 이전에 준비한 자료는 그대로입니다.";
            } catch(IOException|RuntimeException e){
                result="자료를 준비하지 못했습니다. "+(e.getMessage()==null?"저장 공간과 읽기 권한을 확인하세요.":e.getMessage());
            } finally {
                if(scan!=null)scan.session.discard();
            }
            final String message=result;
            MAIN.post(()->{busy=false;status=message;if(current!=null)current.render();});
        },"extract-scan").start();
    }
    private void revokeAccess() {
        if(busy)return;
        setAccessPending(false);
        for(UriPermission grant:getContentResolver().getPersistedUriPermissions()) {
            int flags=(grant.isReadPermission()?Intent.FLAG_GRANT_READ_URI_PERMISSION:0)
                    |(grant.isWritePermission()?Intent.FLAG_GRANT_WRITE_URI_PERMISSION:0);
            try{getContentResolver().releasePersistableUriPermission(grant.getUri(),flags);}catch(SecurityException ignored){}
        }
        if(!phoneReadable(this)){
            status="폴더 읽기 권한을 해제했습니다. 준비한 자료는 계속 쓸 수 있습니다.";
            render();
            return;
        }
        Intent i=new Intent(Build.VERSION.SDK_INT>=30?Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION
                :Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()));
        try {startActivityForResult(i,REQ_REVOKE);}
        catch(ActivityNotFoundException e){
            try {startActivityForResult(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())),REQ_REVOKE);}
            catch(ActivityNotFoundException unavailable){status="설정의 잔심 추출기 권한에서 저장소 읽기를 꺼 주세요.";render();}
        }
    }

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

}
