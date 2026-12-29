// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * iOS-style "鸿蒙空间" entry, now backed by the built-in Droidmony v0.2.0 runtime
 * (https://github.com/NarYuki/Droidmony). The Droidmony APK ships inside AndmiOS
 * assets and is installed on first entry; HarmonyOS 7 firmware (7 GB phone / 12 GB
 * desktop) is then fetched by Droidmony itself from HUAWEI's servers or a local
 * official update package. NoNavBar v6.6 hides the host status/navigation bars
 * whenever moe.n4tsu.ash/.Main or /.Menu is in the foreground.
 */
public final class HarmonyActivity extends Activity {
    private static final String TAG = "AndmiOSHarmony";
    private static final String DROIDMONY_PKG = "moe.n4tsu.ash";
    private static final String DROIDMONY_ASSET = "droidmony.apk";
    private static final String DROIDMONY_TAG = "droidmony-0.2.0";
    private static final int REQ_INSTALL_DROIDMONY = 4322;
    private static final int REQ_RUNTIME_PERMS = 4422;

    // Semantic palette resolved from the user's light/dark preference (ThemePrefs).
    private boolean night;
    private int BLUE, LABEL, SECONDARY, CARD, CARD_STROKE, CIRCLE_BG, BAR_BG;
    private int PILL_PRIMARY, PILL_PRIMARY_PRESSED, PILL_SECONDARY, PILL_SECONDARY_PRESSED;
    private int PILL_SECONDARY_TEXT, DOC_BG, DOC_TEXT, SECTION_TEXT, ROW_BG, OK_COLOR;

    private void palette() {
        night = ThemePrefs.isDark(this);
        BLUE = night ? 0xFF2997FF : 0xFF007AFF;
        LABEL = night ? 0xFFFFFFFF : 0xFF1C1C1E;
        SECONDARY = night ? 0xC8FFFFFF : 0xFF6E6E73;
        CARD = night ? 0xD92C2C2E : 0xF8FFFFFF;
        CARD_STROKE = night ? 0x38FFFFFF : 0x1A000000;
        CIRCLE_BG = night ? 0x2BFFFFFF : 0x14000000;
        BAR_BG = night ? 0x33FFFFFF : 0x14000000;
        PILL_PRIMARY = night ? 0xFF2997FF : 0xFF007AFF;
        PILL_PRIMARY_PRESSED = night ? 0xFFD1D1D6 : 0xFF0062D8;
        PILL_SECONDARY = night ? 0x3DFFFFFF : 0xFFE8E8ED;
        PILL_SECONDARY_PRESSED = night ? 0x66FFFFFF : 0xFFD5D5DC;
        PILL_SECONDARY_TEXT = night ? 0xFFFFFFFF : 0xFF1C1C1E;
        DOC_BG = night ? 0x332C2C2E : 0xFFE9E9EE;
        DOC_TEXT = night ? 0xFF9ED8FF : 0xFF0062CC;
        SECTION_TEXT = night ? 0xC8FFFFFF : 0xFF3A3A3C;
        ROW_BG = night ? 0xE629292B : 0xFFFFFFFF;
        OK_COLOR = night ? 0xFF30D158 : 0xFF248A3D;
    }

    private TextView statusTitle, statusSub, actionBtn;
    private AlertDialog envDialog;
    private ScrollView envScroll;
    private LinearLayout envBody;
    private Runnable envNextAction;
    private boolean envShowAdb;
    private Boolean rootAvailable; // null = not checked yet
    private volatile boolean rootBusy, installing;
    private String rootLastLog = "";

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.wrap(base));
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        palette();
        getWindow().setBackgroundDrawable(new ColorDrawable(night ? 0xFF0D0B24 : 0xFFF2F2F7));
        if (Build.VERSION.SDK_INT >= 23) {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
            if (!night) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 28) {
                getWindow().getAttributes().layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;
            }
        }
        buildUi();
        ensureEnvironment(this::launchDroidmony);
    }

    @Override protected void onResume() {
        super.onResume();
        if (envDialog != null && envDialog.isShowing()) renderEnvironmentDialog();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (envDialog != null && envDialog.isShowing()) renderEnvironmentDialog();
    }

    @Override protected void onDestroy() {
        if (envDialog != null) { try { envDialog.dismiss(); } catch (Throwable ignored) {} }
        super.onDestroy();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_INSTALL_DROIDMONY) return;
        installing = false;
        if (isDroidmonyInstalled()) {
            launchDroidmony();
        } else {
            actionBtn.setEnabled(true);
            actionBtn.setText("完成安装后点此进入");
            statusTitle.setText("等待系统安装完成");
            statusSub.setText("请在系统安装器完成 Droidmony 安装后，回到这里再点一次「进入鸿蒙空间」。");
        }
    }

    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    private void ui(Runnable r) { runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) r.run(); }); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private boolean isDroidmonyInstalled() {
        try {
            getPackageManager().getPackageInfo(DROIDMONY_PKG, 0);
            return true;
        } catch (Throwable ignored) { return false; }
    }

    private void refreshState() {
        boolean ok = isDroidmonyInstalled();
        if (ok) {
            statusTitle.setText("Droidmony 已就绪");
            statusSub.setText("内置引擎已安装。进入后首次需在 Droidmony 中从华为服务器下载约 7GB 原版 HarmonyOS 7（或选择本地官方更新包）。");
            actionBtn.setText("进入鸿蒙空间");
        } else {
            statusTitle.setText("Droidmony 引擎已内置");
            statusSub.setText("点下方按钮把内置的 Droidmony v0.2.0 安装到手机，随后进入华为原版 HarmonyOS 7。");
            actionBtn.setText("进入鸿蒙空间");
        }
    }

    private void buildUi() {
        FrameLayout frame = new FrameLayout(this);
        frame.addView(new Backdrop(this, night), new FrameLayout.LayoutParams(-1, -1));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(16), dp(20), dp(24));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top;
            if (Build.VERSION.SDK_INT >= 30) {
                top = insets.getInsets(android.view.WindowInsets.Type.statusBars()).top;
                if (insets.getDisplayCutout() != null)
                    top = Math.max(top, insets.getDisplayCutout().getSafeInsetTop());
            } else top = insets.getSystemWindowInsetTop();
            root.setPadding(dp(20), top + dp(12), dp(20), dp(24));
            return insets;
        });
        frame.addView(root, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        TextView back = circleButton("‹");
        back.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28);
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText("鸿蒙空间");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        title.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        title.setTextColor(LABEL);
        title.setPadding(dp(14), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView help = circleButton("?");
        help.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        help.setOnClickListener(v -> showFirstTimeHelp());
        bar.addView(help);
        root.addView(bar);

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER);
        hero.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f));

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_harmony_logo);
        logo.setColorFilter(BLUE);
        int logoSize = dp(96);
        logo.setLayoutParams(new LinearLayout.LayoutParams(logoSize, logoSize));
        hero.addView(logo);

        TextView big = new TextView(this);
        big.setText("HarmonyOS");
        big.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 34);
        big.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        big.setTextColor(BLUE);
        if (night) big.setShadowLayer(dp(14), 0, 0, 0x442997FF);
        big.setPadding(0, dp(10), 0, 0);
        hero.addView(big);

        TextView sub = new TextView(this);
        sub.setText("Droidmony 7 · 华为原版鸿蒙，免 Root、免虚拟机");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        sub.setTextColor(night ? 0xCCFFFFFF : 0xFF6E6E73);
        sub.setPadding(0, dp(6), 0, 0);
        hero.addView(sub);
        root.addView(hero);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable surface = new GradientDrawable();
        surface.setShape(GradientDrawable.RECTANGLE);
        surface.setColor(CARD);
        surface.setCornerRadius(dp(24));
        surface.setStroke(dp(1), CARD_STROKE);
        card.setBackground(surface);
        card.setPadding(dp(22), dp(22), dp(22), dp(22));
        root.addView(card);

        statusTitle = new TextView(this);
        statusTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
        statusTitle.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        statusTitle.setTextColor(LABEL);
        card.addView(statusTitle);

        statusSub = new TextView(this);
        statusSub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        statusSub.setTextColor(SECONDARY);
        statusSub.setPadding(0, dp(6), 0, 0);
        card.addView(statusSub);

        actionBtn = pillButton("进入鸿蒙空间", true);
        actionBtn.setPadding(dp(12), dp(14), dp(12), dp(14));
        LinearLayout.LayoutParams abp = new LinearLayout.LayoutParams(-1, -2);
        abp.topMargin = dp(18);
        card.addView(actionBtn, abp);
        actionBtn.setOnClickListener(v -> ensureEnvironment(this::launchDroidmony));

        TextView envBtn = pillButton("环境准备 / 权限设置", false);
        envBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams ebp = new LinearLayout.LayoutParams(-1, -2);
        ebp.topMargin = dp(10);
        card.addView(envBtn, ebp);
        envBtn.setOnClickListener(v -> showEnvironmentDialog());

        TextView note = new TextView(this);
        note.setText("进入 HarmonyOS 系统画面后，导航隔离模块会自动隐藏宿主机状态栏与导航条；返回 Droidmony 或 AndmiOS 首页即自动恢复，锁屏大时钟保持正常。");
        note.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        note.setTextColor(SECONDARY);
        note.setPadding(dp(4), dp(14), dp(4), 0);
        card.addView(note);

        setContentView(frame);
        refreshState();
    }

    private static final class LinearLine extends LinearLayout {
        LinearLine(Context c) { super(c); setOrientation(VERTICAL); }
        void addSpace(int px) { View s = new View(getContext()); s.setLayoutParams(new LayoutParams(-1, px)); addView(s); }
    }

    private TextView circleButton(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(LABEL);
        t.setGravity(Gravity.CENTER);
        t.setBackground(rounded(CIRCLE_BG, dp(20)));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        return t;
    }

    private TextView pillButton(String text, boolean primary) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        t.setTypeface(Typeface.create(Typeface.DEFAULT, primary ? Typeface.BOLD : Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(12), dp(12), dp(12));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed},
                rounded(primary ? PILL_PRIMARY_PRESSED : PILL_SECONDARY_PRESSED, dp(22)));
        bg.addState(new int[]{}, rounded(primary ? PILL_PRIMARY : PILL_SECONDARY, dp(22)));
        t.setBackground(bg);
        t.setTextColor(primary ? 0xFFFFFFFF : PILL_SECONDARY_TEXT);
        return t;
    }

    private GradientDrawable rounded(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private GradientDrawable gradientPill(int c1, int c2) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{c1, c2});
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(6));
        return d;
    }

    private static final class Backdrop extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean night;
        Backdrop(Context c, boolean night) { super(c); this.night = night; }
        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (night) {
                c.drawColor(0xFF0D0B24);
                try {
                    p.setShader(new LinearGradient(0, 0, w * 0.4f, h,
                            new int[]{0xFF0D0B24, 0xFF1A1240, 0xFF2B1446, 0xFF120C2A},
                            new float[]{0f, 0.42f, 0.75f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                } catch (Throwable ignored) { }
                try {
                    p.setShader(new RadialGradient(w * 0.5f, h * 0.26f, w * 0.62f,
                            new int[]{0x663A9BFF, 0x222997FF, 0x00000000},
                            new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                } catch (Throwable ignored) { }
            } else {
                c.drawColor(0xFFF2F2F7);
                try {
                    p.setShader(new LinearGradient(0, 0, w * 0.4f, h,
                            new int[]{0xFFF2F2F7, 0xFFE8EEFB, 0xFFF0EAFA, 0xFFF5F5FA},
                            new float[]{0f, 0.42f, 0.75f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                } catch (Throwable ignored) { }
                try {
                    p.setShader(new RadialGradient(w * 0.5f, h * 0.26f, w * 0.62f,
                            new int[]{0x222997FF, 0x0C2997FF, 0x00000000},
                            new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, w, h, p);
                } catch (Throwable ignored) { }
            }
            try { p.setShader(null); } catch (Throwable ignored) { }
        }
    }

    // ---------- pre-boot host environment check (official MMSpace requirements) ----------

    private static String[] hostPermissions() {
        List<String> p = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            p.add(android.Manifest.permission.POST_NOTIFICATIONS);
            p.add(android.Manifest.permission.NEARBY_WIFI_DEVICES);
        }
        p.add(android.Manifest.permission.CAMERA);
        p.add(android.Manifest.permission.RECORD_AUDIO);
        p.add(android.Manifest.permission.ACCESS_FINE_LOCATION);
        p.add(android.Manifest.permission.ACCESS_COARSE_LOCATION);
        return p.toArray(new String[0]);
    }

    private int grantedHostPermissions() {
        int n = 0;
        for (String p : hostPermissions()) {
            if (checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED) n++;
        }
        return n;
    }

    private void requestHostPermissions() {
        try {
            List<String> need = new ArrayList<>();
            for (String p : hostPermissions()) {
                if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
            }
            if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_RUNTIME_PERMS);
        } catch (Throwable ignored) {}
    }

    // ---- optional Root assistance: silently apply everything the official README requires ----
    // Only used when the device is already rooted (Magisk/KernelSU). Without Root the manual
    // environment cards stay exactly as before; the app itself never requires Root.
    private static String runSu(String cmd, long timeoutMs) {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            final StringBuilder sb = new StringBuilder();
            final InputStream is = p.getInputStream();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(is))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line).append('\n');
                } catch (Throwable ignored) {}
            }, "su-reader");
            reader.setDaemon(true);
            reader.start();
            boolean done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!done) p.destroy();
            reader.join(1000);
            return "exit=" + (done ? p.exitValue() : "timeout") + "\n" + sb;
        } catch (Throwable e) {
            return "ERR " + e;
        } finally {
            if (p != null) try { p.destroy(); } catch (Throwable ignored) {}
        }
    }

    private static boolean checkRoot() {
        String out = runSu("id", 20000L);
        return out.contains("uid=0");
    }

    private static String rootSetupScript(Context c) {
        StringBuilder sb = new StringBuilder();
        String pkg = c.getPackageName();
        sb.append("settings put global development_settings_enabled 1\n");
        sb.append("settings put global settings_enable_monitor_phantom_procs false\n");
        sb.append("setprop persist.sys.fflag.override.settings_enable_monitor_phantom_procs false\n");
        sb.append("device_config set_sync_disabled_for_tests persistent\n");
        sb.append("device_config put activity_manager max_phantom_processes 2147483647\n");
        sb.append("cmd deviceidle whitelist +").append(pkg).append('\n');
        sb.append("dumpsys deviceidle whitelist +").append(pkg).append('\n');
        sb.append("cmd deviceidle whitelist +moe.n4tsu.ash\n");
        for (String p : hostPermissions()) {
            sb.append("pm grant ").append(pkg).append(' ').append(p).append('\n');
        }
        return sb.toString();
    }

    private void detectRootAsync() {
        if (rootAvailable != null) return;
        new Thread(() -> {
            boolean r = checkRoot();
            rootAvailable = r;
            runOnUiThread(() -> {
                if (envDialog != null && envDialog.isShowing()) renderEnvironmentDialog();
            });
        }, "detect-root").start();
    }

    private void rootApplyAsync() {
        if (rootBusy) return;
        rootBusy = true;
        renderEnvironmentDialog();
        final String script = rootSetupScript(this);
        new Thread(() -> {
            String out = runSu(script, 45000L);
            rootLastLog = out;
            rootBusy = false;
            runOnUiThread(() -> {
                if (envDialog != null && envDialog.isShowing()) renderEnvironmentDialog();
                if (environmentReady() && allHostPermissionsGranted()) {
                    toast("宿主机设置与权限已全部自动完成");
                } else {
                    toast("已执行 Root 一键配置，请查看下方状态；未生效项可手动补设");
                }
            });
        }, "root-apply").start();
    }

    private static Setup.Phantom phantomState(Context c) {
        try { return Setup.phantom(c); } catch (Throwable ignored) { return Setup.Phantom.NONE; }
    }

    private boolean environmentReady() {
        Setup.Phantom p = phantomState(this);
        return p == Setup.Phantom.NONE || p == Setup.Phantom.OFF || p == Setup.Phantom.ADB;
    }

    private boolean allHostPermissionsGranted() {
        return grantedHostPermissions() == hostPermissions().length;
    }

    private void ensureEnvironment(Runnable next) {
        envNextAction = next;
        // Never pop the system permission dialog in onCreate while the boot thread is
        // starting DisplayActivity: on some ROMs that overlaps with navigation overlay
        // switches and kills the freshly started guest display, bouncing back to Home.
        // Only the user-triggered "授予权限" button pops it, well before boot begins.
        if (environmentReady() && allHostPermissionsGranted()) {
            next.run();
            return;
        }
        showEnvironmentDialog();
    }

    private void proceedAfterEnvironment() {
        Runnable r = envNextAction;
        envNextAction = null;
        if (r != null) r.run();
    }

    private void showEnvironmentDialog() {
        if (envDialog != null && envDialog.isShowing()) { renderEnvironmentDialog(); return; }
        envScroll = new ScrollView(this);
        envScroll.setBackgroundColor(night ? 0xFF1C1C1E : 0xFFFFFFFF);
        envBody = new LinearLayout(this);
        envBody.setOrientation(LinearLayout.VERTICAL);
        envBody.setPadding(dp(16), dp(6), dp(16), dp(6));
        envScroll.addView(envBody, new ScrollView.LayoutParams(-1, -2));

        envDialog = new AlertDialog.Builder(this)
                .setTitle("启动鸿蒙前 · 环境准备")
                .setView(envScroll)
                .setPositiveButton("重新检测并继续", null)
                .setNegativeButton("仍要继续", null)
                .create();
        envDialog.setCanceledOnTouchOutside(false);
        envDialog.setOnShowListener(d -> {
            envDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (environmentReady()) {
                    envDialog.dismiss();
                    proceedAfterEnvironment();
                } else {
                    toast("子进程限制尚未确认解除：请先完成下面的设置，或点「仍要继续」");
                    renderEnvironmentDialog();
                }
            });
            envDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
                envDialog.dismiss();
                proceedAfterEnvironment();
            });
        });
        renderEnvironmentDialog();
        envDialog.show();
        detectRootAsync();
    }

    private void renderEnvironmentDialog() {
        if (envBody == null) return;
        envBody.removeAllViews();

        Setup.Phantom p = phantomState(this);
        boolean devOn;
        try { devOn = Setup.developerOptions(this); } catch (Throwable ignored) { devOn = false; }
        boolean phantomOk = p == Setup.Phantom.OFF || p == Setup.Phantom.ADB;
        boolean batteryOk;
        try { batteryOk = Setup.batteryUnrestricted(this); } catch (Throwable ignored) { batteryOk = true; }
        int totalPerms = hostPermissions().length;
        int grantedPerms = grantedHostPermissions();

        envSection(envBody, "启动鸿蒙前请先完成下列宿主机设置与权限（Droidmony 官方要求）。点各卡片里的按钮逐项设置，完成后点「重新检测并继续」进入。");

        if (rootAvailable == null) {
            envRow(envBody, "Root 一键辅助", "正在检测设备 Root 权限…", false, null, null);
        } else if (rootAvailable) {
            boolean allOk = environmentReady() && allHostPermissionsGranted()
                    && batteryOk && devOn;
            envRow(envBody, "★ Root 一键自动配置（已检测到 Root）",
                    "自动开启开发者选项、解除子进程限制、允许后台运行并授予全部权限，一次设置以后免手动",
                    allOk, rootBusy ? "配置中…" : (allOk ? "重新执行一键配置" : "一键完成全部设置"),
                    rootBusy ? null : this::rootApplyAsync);
        }

        String status1 = p == Setup.Phantom.NONE ? "此 Android 版本无需此设置"
                : phantomOk ? "已解除（停止限制子进程已生效）"
                : "未解除：鸿蒙后台子进程可能被系统终止";
        envRow(envBody, "1 · 开发者选项 + 停止限制子进程", status1, phantomOk,
                phantomOk ? null : "打开开发者选项",
                () -> openSystemSetting(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));

        if (!phantomOk) {
            PhantomGuide guide = PhantomGuide.of(true, devOn, Build.VERSION.SDK_INT);
            if (guide.showStep1()) {
                envSection(envBody, plain(getString(R.string.phantom_how_devoptions)));
                envRow(envBody, "第 1 步 · 显示开发者选项", devOn ? "开发者选项已可见" : "尚未开启",
                        devOn, "打开关于手机", () -> openSystemSetting(Settings.ACTION_DEVICE_INFO_SETTINGS));
            }
            envSection(envBody, guide.showStep2()
                    ? plain(getString(R.string.phantom_how_settings))
                    : plain(getString(R.string.phantom_how_adb)));
            envRow(envBody, "没有这个开关，或已用电脑 ADB 解除？",
                    "Android 12/13 部分机型需用电脑 ADB 解除子进程限制",
                    false, envShowAdb ? "收起 ADB 命令" : "查看 ADB 命令", () -> {
                        envShowAdb = !envShowAdb;
                        renderEnvironmentDialog();
                    });
            if (envShowAdb || guide == PhantomGuide.COMPUTER) {
                envCode(envBody, Setup.PHANTOM_ADB_COMMANDS);
                envRow(envBody, "复制 ADB 命令", "在电脑上开启 USB 调试并执行",
                        false, "复制命令", () -> {
                            try {
                                getSystemService(ClipboardManager.class)
                                        .setPrimaryClip(ClipData.newPlainText("adb", Setup.PHANTOM_ADB_COMMANDS));
                                toast("ADB 命令已复制");
                            } catch (Throwable ignored) {}
                        });
                envRow(envBody, "确认已用 ADB 解除", plain(getString(R.string.phantom_adb_note)),
                        false, "我已用 ADB 解除", () -> {
                            Setup.phantomLiftedWithAdb(this);
                            renderEnvironmentDialog();
                        });
            }
        }

        envRow(envBody, "2 · 允许后台运行（电池不受限制）",
                batteryOk ? "已允许后台运行" : "开启中：系统可能在后台结束鸿蒙服务",
                batteryOk, batteryOk ? null : "允许后台运行",
                () -> openSystemSetting(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));

        envRow(envBody, "3 · 应用权限（通知 / 附近设备 / 相机 / 麦克风 / 定位）",
                "已授予 " + grantedPerms + " / " + totalPerms
                        + "（相机、麦克风、定位在鸿蒙空间内按需使用；不授予也能启动）",
                grantedPerms == totalPerms,
                grantedPerms == totalPerms ? "管理权限" : "授予权限", this::requestHostPermissions);
        envSection(envBody, plain(getString(R.string.vendor_hint)));
    }

    private static String plain(String html) {
        return html == null ? "" : html.replace("<b>", "").replace("</b>", "");
    }

    private void envSection(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        t.setTextColor(SECTION_TEXT);
        t.setPadding(dp(4), dp(8), dp(4), dp(4));
        parent.addView(t);
    }

    private void envCode(LinearLayout parent, String code) {
        TextView t = new TextView(this);
        t.setText(code);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        t.setTextColor(DOC_TEXT);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        t.setBackground(rounded(DOC_BG, dp(10)));
        t.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(4);
        parent.addView(t, lp);
    }

    private void envRow(LinearLayout parent, String title, String status, boolean ok,
                        String btnText, Runnable action) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(ROW_BG, dp(14)));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        parent.addView(card, lp);

        TextView h = new TextView(this);
        h.setText((ok ? "✓ " : "• ") + title);
        h.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        h.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        h.setTextColor(ok ? OK_COLOR : LABEL);
        card.addView(h);

        TextView s = new TextView(this);
        s.setText(status);
        s.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        s.setTextColor(SECTION_TEXT);
        s.setPadding(0, dp(4), 0, 0);
        card.addView(s);

        if (btnText != null && action != null) {
            TextView b = pillButton(btnText, false);
            b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            b.setPadding(dp(10), dp(9), dp(10), dp(9));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.topMargin = dp(10);
            b.setOnClickListener(v -> action.run());
            card.addView(b, bp);
        }
    }

    private void openSystemSetting(String action) { openSystemSetting(action, null); }

    private void openSystemSetting(String action, Uri data) {
        try {
            Intent i = new Intent(action);
            if (data != null) i.setData(data);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable e) {
            toast("无法打开系统设置，请手动在手机设置中操作");
        }
    }

    private void showFirstTimeHelp() {
        new AlertDialog.Builder(this)
                .setTitle("首次启动鸿蒙须知")
                .setMessage("1. AndmiOS 已内置 Droidmony v0.2.0（NarYuki/Droidmony）运行引擎。首次点「进入鸿蒙空间」会把内置引擎安装到手机；随后在 Droidmony 中从华为服务器下载约 7GB 原版 HarmonyOS 7 固件（桌面版 12GB），也可选择已有的官方更新包。请预留至少 13GB 可用存储。\n\n"
                        + "2. Android 12 及以上：先开启「开发者选项」并打开「停止限制子进程」，同时允许后台运行并授予权限（HarmonyOS 会使用 100 多个进程）。点「环境准备 / 权限设置」可逐项设置；已 Root 的设备可一键自动完成。\n\n"
                        + "3. 进入 HarmonyOS 画面后，NoNavBar v6.6 会自动隐藏宿主机状态栏与导航条；通过三指菜单返回 Droidmony 或切回 AndmiOS 首页时自动恢复。\n\n"
                        + "4. Droidmony 仍在开发中，目前主要支持 Snapdragon 机型，部分 Mali / Immortalis GPU 为试验支持；这是华为原版 HarmonyOS 7，不是开源 OpenHarmony，AppGallery 下载与通话短信暂不支持。")
                .setPositiveButton("环境准备 / 去开发者选项", (d, w) -> {
                    if (!environmentReady()) showEnvironmentDialog();
                    else openSystemSetting(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
                })
                .setNegativeButton("知道了", null)
                .show();
    }

    // ---------- built-in Droidmony APK install & launch ----------

    private void launchDroidmony() {
        if (isDroidmonyInstalled()) {
            Intent i = getPackageManager().getLaunchIntentForPackage(DROIDMONY_PKG);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                finish();
                return;
            }
        }
        installBundledDroidmony();
    }

    private void installBundledDroidmony() {
        if (installing) return;
        installing = true;
        actionBtn.setEnabled(false);
        statusTitle.setText("正在安装 Droidmony…");
        statusSub.setText("正在把 AndmiOS 内置的 Droidmony v0.2.0 引擎安装到手机，请稍候。");
        new Thread(() -> {
            boolean root = Boolean.TRUE.equals(rootAvailable) || checkRoot();
            String err = null;
            String publicPath = null;
            try (PublicApkFile.Output out = PublicApkFile.open(this,
                    PublicApkFile.DROIDMONY_NAME, DROIDMONY_TAG, true)) {
                try (InputStream in = getAssets().open(DROIDMONY_ASSET)) {
                    FileChannel dst = out.openChannel();
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        ByteBuffer bb = ByteBuffer.wrap(buf, 0, n);
                        while (bb.hasRemaining()) dst.write(bb);
                    }
                    dst.close();
                }
                PublicApkFile.markPublished(this, PublicApkFile.DROIDMONY_NAME);
                publicPath = out.file != null ? out.file.getAbsolutePath()
                        : "/sdcard/Download/AndmiOS/" + PublicApkFile.DROIDMONY_NAME;
                if (root) {
                    String log = runSu("pm install -r '" + publicPath + "'", 180000L);
                    if (!log.contains("Success") && !isDroidmonyInstalled()) {
                        err = "Root 静默安装未成功：" + log.trim();
                    }
                }
            } catch (Throwable e) {
                err = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            final String error = err;
            final String path = publicPath;
            final boolean useRoot = root;
            ui(() -> {
                installing = false;
                if (isDroidmonyInstalled()) {
                    launchDroidmony();
                    return;
                }
                actionBtn.setEnabled(true);
                if (error != null) {
                    statusTitle.setText("安装遇到问题");
                    statusSub.setText(error + "\n可授予「安装未知应用」权限后重试，安装包已保存到 " + path);
                    toast("内置引擎安装失败，请用系统安装器完成");
                    actionBtn.setText("重试安装并进入");
                    actionBtn.setOnClickListener(v -> askSystemInstall());
                } else {
                    askSystemInstall();
                }
            });
        }, "install-droidmony").start();
    }

    private void askSystemInstall() {
        try {
            Intent i = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            Uri uri = ApkInstallProvider.uri(PublicApkFile.DROIDMONY_NAME);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.setClipData(ClipData.newRawUri("", uri));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivityForResult(i, REQ_INSTALL_DROIDMONY);
        } catch (Throwable e) {
            statusTitle.setText("请手动安装 Droidmony");
            statusSub.setText("无法调起系统安装器，请在 /sdcard/AndmiOS/ 或 /sdcard/Download/AndmiOS/ 中找到 "
                    + PublicApkFile.DROIDMONY_NAME + " 手动安装，完成后回来点「进入鸿蒙空间」。");
            toast("无法调起系统安装器，请手动安装内置引擎");
        }
    }
}
