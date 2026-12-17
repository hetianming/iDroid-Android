// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * The iOS-style home screen shown on launch. From here the user starts iDroid (the iPhone
 * desktop) or installs an IPA into iOS. Modelled on the app-centric launcher of IpaBox
 * (wkbin/IpaBox), which is itself built on iDroid's own installer.
 */
public final class HomeActivity extends Activity {
    private static final int PICK_IPA = 1001;

    // iOS 语义色：按当前 uiMode 从资源取，跟随系统浅色/深色自动切换。
    private int BLUE, FILL_BLUE, GREEN, ORANGE, GRAY_BG, CARD, LABEL, SECONDARY, SEPARATOR;
    private int PRESSED, CHEVRON, LOG_BG, WARN_FG, WARN_BG, WARN_BORDER, BTN_PRESSED;
    private boolean night;

    /** 读取当前 UI 模式下的语义色（values / values-night 两套资源）。 */
    private void palette() {
        BLUE = getColor(R.color.home_blue);
        FILL_BLUE = getColor(R.color.home_fill_blue);
        GREEN = getColor(R.color.home_green);
        ORANGE = getColor(R.color.home_orange);
        GRAY_BG = getColor(R.color.bg);
        CARD = getColor(R.color.card);
        LABEL = getColor(R.color.home_label);
        SECONDARY = getColor(R.color.home_secondary);
        SEPARATOR = getColor(R.color.home_separator);
        PRESSED = getColor(R.color.home_pressed);
        CHEVRON = getColor(R.color.home_chevron);
        LOG_BG = getColor(R.color.home_log_bg);
        WARN_FG = getColor(R.color.home_warn_fg);
        WARN_BG = getColor(R.color.home_warn_bg);
        WARN_BORDER = getColor(R.color.home_warn_border);
        BTN_PRESSED = getColor(R.color.home_btn_pressed);
        night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    // Refreshed in onResume: firmware version row + main button label.
    private Button startButton;
    private TextView firmwareValue;   // 「iOS固件版本」行右侧：版本号 / 系统未安装
    private TextView updateHint;      // 「检查更新」行右侧：有新版本

    // IPA download/install progress dialog (created on demand from installFromUrl).
    private AlertDialog progressDialog;
    private ProgressBar progressBar;
    private TextView progressTitle, progressPercent, progressDetail;
    private volatile boolean downloadCanceled;

    // GitHub app self-update: one auto-check per app start + progress dialog following the service.
    private static boolean updateCheckedThisProcess;
    private AlertDialog updateProgressDialog;
    private TextView updatePct, updateDetail;
    private ProgressBar updateBar;
    private Button updateCancel;
    private Runnable updatePoll;   // 轮询兜底：广播丢失时也能从服务静态状态刷新进度卡
    private boolean updateReceiverRegistered;
    private final BroadcastReceiver updateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent == null || isFinishing() || isDestroyed()) return;
            if (updateProgressDialog == null || !updateProgressDialog.isShowing()) return;
            onUpdateState(intent);
        }
    };

    @Override
    protected void attachBaseContext(android.content.Context base) {
        HomeTrace.write(base, "1 attachBaseContext enter");
        super.attachBaseContext(AppLanguage.wrap(base));
        HomeTrace.write(base, "2 attachBaseContext done");
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        HomeTrace.write(this, "3 onCreate enter");
        super.onCreate(savedInstanceState);
        HomeTrace.write(this, "4 super.onCreate done");
        palette();
        HomeTrace.write(this, "5 palette done");
        if (Build.VERSION.SDK_INT >= 23) {
            // 毛玻璃延伸到状态栏下方；浅色模式用深色图标，深色模式用浅色图标。
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            if (!night) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(GRAY_BG);
        }

        HomeTrace.write(this, "6 before blurredBackdrop");
        // 高模糊毛玻璃背景：柔和的多色光晕，整页铺满。
        Drawable backdrop = blurredBackdrop();
        HomeTrace.write(this, "7 after blurredBackdrop");

        // 一屏布局：不使用 ScrollView，所有内容在一屏内完整显示。
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(backdrop);
        int pad = dp(20);
        root.setPadding(pad, dp(58), pad, dp(24));

        // 顶部品牌区：Apple Logo / iDroid / 版本（参考图风格：无卡片，直接叠在毛玻璃上）
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_apple_logo);
        // LOGO 跟随主题文字色：日间深灰、夜间白色，避免深色背景上看不清。
        icon.setColorFilter(LABEL);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(58), dp(58));
        iconLp.gravity = Gravity.CENTER_HORIZONTAL;
        iconLp.bottomMargin = dp(4);
        icon.setLayoutParams(iconLp);
        header.addView(icon);

        TextView title = new TextView(this);
        title.setText("iDroid");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 34);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(LABEL);
        title.setGravity(Gravity.CENTER);
        header.addView(title);

        TextView sub = new TextView(this);
        // Every build's APK is the same size, so the on-home version badge is the reliable way
        // to tell the latest from a stale build.
        sub.setText(getString(R.string.custom_version, versionName()));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        sub.setTextColor(SECONDARY);
        sub.setTypeface(Typeface.DEFAULT_BOLD);
        sub.setGravity(Gravity.CENTER);
        sub.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        header.addView(sub);
        root.addView(header);
        spacer(root, dp(28));

        // 第一组卡片：手势引导 / 检查更新 / iOS固件版本
        LinearLayout card1 = card();
        addRow(card1, R.drawable.ic_gesture_help, 0xFF32ADE6, Color.WHITE,
                getString(R.string.custom_gesture_guide), null, true, v -> showGestureHelp());
        divider(card1);
        updateHint = addRow(card1, R.drawable.ic_row_refresh, BLUE, Color.WHITE,
                getString(R.string.custom_check_update), null, true, v -> {
                    AppUpdater.clearSkip(this);
                    checkForUpdate(true);
                });
        divider(card1);
        firmwareValue = addRow(card1, R.drawable.ic_row_firmware, GREEN, Color.WHITE,
                getString(R.string.custom_ios_firmware_version), getString(R.string.custom_system_not_installed), false, null);
        root.addView(card1);

        // 第二组卡片：安装软件（本地 IPA） / 从链接安装 IPA / IPA 软件商店 / 设置
        LinearLayout card2 = card();
        addRow(card2, R.drawable.ic_row_install, GREEN, Color.WHITE,
                getString(R.string.custom_install_local_ipa), null, true, v -> pickIpa());
        divider(card2);
        addRow(card2, R.drawable.ic_row_link, BLUE, Color.WHITE,
                getString(R.string.custom_install_from_link), null, true, v -> installFromUrl());
        divider(card2);
        addRow(card2, R.drawable.ic_row_store, ORANGE, Color.WHITE,
                getString(R.string.custom_store_title), null, true, v -> {
                    startActivity(new Intent(this, StoreActivity.class));
                    overridePendingTransition(0, 0); // [延迟修复] 去掉 ColorOS 转场动画卡顿
                });
        divider(card2);
        addRow(card2, R.drawable.ic_row_settings, 0xFF8E8E93, Color.WHITE,
                getString(R.string.custom_idroid_settings), null, true, v -> {
                    startActivity(new Intent(this, SettingsActivity.class));
                    overridePendingTransition(0, 0);
                });
        root.addView(card2);

        // 弹性空白：把主按钮压到屏幕底部，与上方卡片之间自适应留白。
        View flex = new View(this);
        flex.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(flex);

        // 底部主按钮（安装 / 启动 iOS 固件）
        startButton = iosButton(getString(R.string.custom_install_ios_firmware), FILL_BLUE, true);
        startButton.setOnClickListener(v -> enterIos());
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(-1, dp(52));
        startButton.setLayoutParams(startLp);
        root.addView(startButton);

        HomeTrace.write(this, "8 before setContentView");
        setContentView(root);
        HomeTrace.write(this, "9 after setContentView");

        // [214 修复] 不要在首页启动时用 root 改 MANAGE_EXTERNAL_STORAGE。
        // Android 12+ 该权限状态一变化，系统会立即杀掉进程；而 appops 设置的包名与
        // isExternalStorageManager() 读取不一致时会造成「改了又变回」的死循环，
        // 表现为首页一打开就秒退并被无限重启（logcat: Killing ... MANAGE_EXTERNAL_STORAGE changed）。
        // 文件访问改为一律走 root shell（FileBrowserActivity.listViaRoot），彻底不碰
        // MANAGE_EXTERNAL_STORAGE：否则 Android 12+ 权限状态变化会立即 SIGKILL 进程。
        HomeTrace.write(this, "10 skip ensureSilent (fixed crash loop)");

        // Auto-check once per app start (silent unless a newer build exists).
        if (!updateCheckedThisProcess) {
            updateCheckedThisProcess = true;
            root.postDelayed(() -> checkForUpdate(false), 1200L);
        }
    }

    /** iOS 设置风格的一行：彩色圆角图标 + 标题 + 右侧值 + 可选箭头；返回值文本以便动态更新。 */
    private TextView addRow(LinearLayout card, int iconRes, int iconBg, int iconTint,
                            String label, String value, boolean arrow, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // 行背景默认透明，避免白色方块盖住分组卡片的圆角；按下时显示浅灰高亮。
        StateListDrawable rowBg = new StateListDrawable();
        rowBg.addState(new int[]{android.R.attr.state_pressed}, round(PRESSED, 0, 0, 0));
        rowBg.addState(new int[]{}, round(Color.TRANSPARENT, 0, 0, 0));
        row.setBackground(rowBg);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(48)));
        if (click != null) row.setOnClickListener(click);

        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(iconTint);
        iv.setPadding(dp(5), dp(5), dp(5), dp(5));
        iv.setBackground(round(iconBg, dp(7), 0, 0));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
        row.addView(iv);

        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        t.setTextColor(LABEL);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, -2, 1f);
        tLp.leftMargin = dp(12);
        t.setLayoutParams(tLp);
        row.addView(t);

        TextView v = new TextView(this);
        v.setText(value == null ? "" : value);
        v.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        v.setTextColor(SECONDARY);
        v.setSingleLine(true);
        v.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        row.addView(v);

        if (arrow) {
            TextView a = new TextView(this);
            a.setText("›");
            a.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24);
            a.setTextColor(CHEVRON);
            a.setPadding(dp(8), 0, 0, 0);
            a.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
            row.addView(a);
        }
        card.addView(row);
        return v;
    }

    /** 白色圆角分组卡片。 */
    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, dp(14), SEPARATOR, dp(1)));
        // 不设内边距：行铺满卡片，避免在圆角边缘露出白色细条。
        c.setPadding(0, 0, 0, 0);
        // 把子视图（尤其是方形按压高亮）裁进卡片的圆角轮廓，避免灰色方块盖住 R 角。
        if (Build.VERSION.SDK_INT >= 21) {
            c.setClipToOutline(true);
            c.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    /** 列表行之间的分割线（左侧留白对齐文字）。 */
    private void divider(LinearLayout card) {
        View d = new View(this);
        d.setBackgroundColor(SEPARATOR);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 1);
        lp.leftMargin = dp(54);
        d.setLayoutParams(lp);
        card.addView(d);
    }

    /** 右上角入口：弹出 iOS 分组列表风格的手势说明（彩色语义图标 + 顶部起手提示）。 */
    private void showGestureHelp() {
        int CYAN = getColor(R.color.home_cyan);
        int PURPLE = getColor(R.color.home_purple);
        int ICON_GRAY = getColor(R.color.home_icon_gray);

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(4));

        // 顶部起手提示条：强调顶部手势要从状态栏下方起手，贴边会拉下安卓通知栏。
        LinearLayout note = new LinearLayout(this);
        note.setOrientation(LinearLayout.HORIZONTAL);
        note.setBackground(round(WARN_BG, dp(10), WARN_BORDER, dp(1)));
        note.setPadding(dp(10), dp(9), dp(10), dp(9));
        TextView noteIcon = new TextView(this);
        noteIcon.setText("⚠");
        noteIcon.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        noteIcon.setTextColor(WARN_FG);
        noteIcon.setPadding(0, 0, dp(8), 0);
        note.addView(noteIcon);
        TextView noteText = new TextView(this);
        noteText.setText(getString(R.string.custom_g_tip));
        noteText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        noteText.setTextColor(WARN_FG);
        noteText.setLineSpacing(0, 1.45f);
        noteText.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        note.addView(noteText);
        box.addView(note);

        // 每个分组：标题 + 圆角卡片卡片内若干行（彩色图标 / 标题 / 说明）。
        // 行数据：{图标字符, 图标色, 标题, 说明}
        String[][][] groups = {
                {
                        {"↙", String.valueOf(BLUE),
                                getString(R.string.custom_g_top_left_down), getString(R.string.custom_g_top_left_down_detail)},
                        {"↘", String.valueOf(ORANGE),
                                getString(R.string.custom_g_top_right_down), getString(R.string.custom_g_top_right_down_detail)},
                },
                {
                        {"↓", String.valueOf(GREEN),
                                getString(R.string.custom_g_edge_down), getString(R.string.custom_g_edge_down_detail)},
                        {"↑", String.valueOf(CYAN),
                                getString(R.string.custom_g_edge_up), getString(R.string.custom_g_edge_up_detail)},
                },
                {
                        {"◇", String.valueOf(PURPLE),
                                getString(R.string.custom_g_edge_double), getString(R.string.custom_g_edge_double_detail)},
                        {"⌾", String.valueOf(ICON_GRAY),
                                getString(R.string.custom_g_edge_long), getString(R.string.custom_g_edge_long_detail)},
                },
        };
        String[] groupCaps = {
                getString(R.string.custom_g_group_top),
                getString(R.string.custom_g_group_bottom),
                getString(R.string.custom_g_group_other),
        };
        for (int g = 0; g < groups.length; ++g) {
            TextView cap = new TextView(this);
            cap.setText(groupCaps[g]);
            cap.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            cap.setTextColor(SECONDARY);
            cap.setPadding(dp(4), dp(14), dp(4), dp(6));
            box.addView(cap);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(round(GRAY_BG, dp(11), 0, 0));
            String[][] rows = groups[g];
            for (int i = 0; i < rows.length; ++i) {
                String[] r = rows[i];
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(round(CARD, dp(11), 0, 0));
                row.setPadding(dp(11), dp(10), dp(11), dp(10));

                TextView ico = new TextView(this);
                ico.setText(r[0]);
                ico.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
                ico.setTextColor(Color.WHITE);
                ico.setGravity(Gravity.CENTER);
                ico.setBackground(round(Integer.parseInt(r[1]), dp(9), 0, 0));
                ico.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
                row.addView(ico);

                LinearLayout txt = new LinearLayout(this);
                txt.setOrientation(LinearLayout.VERTICAL);
                txt.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
                txt.setPadding(dp(11), 0, dp(4), 0);
                TextView title = new TextView(this);
                title.setText(r[2]);
                title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
                title.setTextColor(LABEL);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                txt.addView(title);
                TextView detail = new TextView(this);
                detail.setText(r[3]);
                detail.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
                detail.setTextColor(SECONDARY);
                detail.setLineSpacing(0, 1.35f);
                detail.setPadding(0, dp(2), 0, 0);
                txt.addView(detail);
                row.addView(txt);

                TextView chev = new TextView(this);
                chev.setText("›");
                chev.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
                chev.setTextColor(CHEVRON);
                chev.setPadding(dp(6), 0, 0, 0);
                row.addView(chev);

                card.addView(row);
                if (i < rows.length - 1) {
                    View sep = new View(this);
                    sep.setBackgroundColor(SEPARATOR);
                    sep.setLayoutParams(new LinearLayout.LayoutParams(-1, 1));
                    card.addView(sep);
                }
            }
            box.addView(card);
        }
        scroll.addView(box);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.custom_gesture_title))
                .setView(scroll)
                .setPositiveButton(getString(R.string.custom_got_it), (d, w) -> d.dismiss())
                .show();
        // 「知道了」按钮：iOS 描边风格，压扁默认高按钮。
        Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (ok != null) {
            ok.setBackground(round(CARD, dp(8), LABEL, dp(1)));
            ok.setTextColor(BLUE);
            ok.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            if (Build.VERSION.SDK_INT >= 21) ok.setStateListAnimator(null);
            ok.setMinHeight(0);
            ok.setMinWidth(0);
            ok.setPadding(dp(18), dp(6), dp(18), dp(6));
            ok.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(36)));
            View bar = (View) ok.getParent();
            if (bar instanceof ViewGroup) {
                ((ViewGroup) bar).setPadding(
                        ((ViewGroup) bar).getPaddingLeft(), dp(4),
                        ((ViewGroup) bar).getPaddingRight(), dp(10));
            }
        }
    }

    /** Bring the guest to the front, or run the first-time guide. MainActivity's Kernel.boot
     *  already detects a system left running in the background and reconnects to it, so there
     *  is no need to probe here (and a probe on this UI thread would be a network-on-main). */
    private void enterIos() {
        if (Setup.needed(this)) { startActivity(new Intent(this, SetupActivity.class)); return; }
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(i);
        // 立即进入 iOS，不等系统默认的 Activity 切换动画。
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onResume() {
        HomeTrace.write(this, "11 onResume enter");
        super.onResume();
        HomeTrace.write(this, "12 after super.onResume");
        // 语言切换后本界面可能被复用（REORDER_TO_FRONT），View 里的文字在
        // onCreate 时已固定，Resources 变了也不会刷新：需要重建整个界面。
        if (!isFinishing() && AppLanguage.needsRefresh(this)) {
            HomeTrace.write(this, "12b needsRefresh=true -> recreate");
            recreate();
            return;
        }
        HomeTrace.write(this, "13 before refresh");
        refresh();
        HomeTrace.write(this, "14 after refresh");
        registerUpdateReceiver();
        HomeTrace.write(this, "15 after registerUpdateReceiver (HOME OK)");
        // 首页完整显示过一次：清除打点，避免下次误报。
        HomeTrace.clear(this);
    }

    @Override
    protected void onPause() {
        super.onPause();
        unregisterUpdateReceiver();
    }

    private void registerUpdateReceiver() {
        if (updateReceiverRegistered) return;
        try {
            registerReceiver(updateReceiver, new IntentFilter(UpdateService.ACTION_STATE));
            updateReceiverRegistered = true;
        } catch (Exception ignored) {
        }
    }

    private void unregisterUpdateReceiver() {
        if (!updateReceiverRegistered) return;
        try {
            unregisterReceiver(updateReceiver);
        } catch (Exception ignored) {
        }
        updateReceiverRegistered = false;
    }

    /** 每次回到首页时刷新「iOS固件版本」行与主按钮文案。 */
    private void refresh() {
        if (startButton == null || firmwareValue == null) return;
        boolean fw = Kernel.hasFirmware(this);
        Device d = Device.current(this);
        if (fw) {
            // 已安装固件：右侧显示系统名 + 版本（例如 iOS 27.2.1）。
            firmwareValue.setText(d.system + " " + d.version);
            firmwareValue.setTextColor(SECONDARY);
        } else {
            firmwareValue.setText(getString(R.string.custom_system_not_installed));
            firmwareValue.setTextColor(ORANGE);
        }
        if (!fw) {
            startButton.setText(getString(R.string.custom_install_ios_firmware));
            return;
        }
        // Kernel.running() 走 socket 探测，不能在主线程做，放到线程里再回 UI 更新。
        new Thread(() -> {
            final boolean running = Kernel.isRunning(getApplicationContext());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || startButton == null) return;
                boolean isPhone = Device.current(getApplicationContext()) == Device.PHONE;
                startButton.setText(running
                        ? (isPhone ? getString(R.string.custom_enter_ios_desktop) : getString(R.string.custom_enter_desktop))
                        : (isPhone ? getString(R.string.custom_launch_ios_system) : getString(R.string.custom_launch_system)));
            });
        }, "home-probe").start();
    }

    private void pickIpa() {
        if (Setup.needed(this)) { toast(getString(R.string.custom_setup_first)); return; }
        if (Device.current(this) != Device.PHONE) { toast(getString(R.string.custom_switch_iphone)); return; }
        // 应用内文件管理器，不调用系统文件选择器。
        startActivityForResult(new Intent(this, FileBrowserActivity.class), PICK_IPA);
        overridePendingTransition(0, 0); // [延迟修复] 去掉 ColorOS 转场动画卡顿
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK_IPA || res != RESULT_OK || data == null) return;
        String path = data.getStringExtra(FileBrowserActivity.EXTRA_PATH);
        if (path != null) {
            Installer.installLocal(this, new File(path));
        } else if (data.getData() != null) {
            // [系统文件选择] content Uri（无需 ROOT，任意来源）
            Installer.installLocal(this, data.getData());
        } else return;
        toast(getString(R.string.custom_queued_install));
    }

    private void installFromUrl() {
        if (Setup.needed(this)) { toast(getString(R.string.custom_setup_first)); return; }
        if (Device.current(this) != Device.PHONE) { toast(getString(R.string.custom_switch_iphone)); return; }
        final EditText input = new EditText(this);
        input.setHint("https://example.com/App.ipa");
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this)
            .setTitle(getString(R.string.custom_install_ipa_title))
            .setMessage(getString(R.string.custom_input_ipa_url))
            .setView(input)
            .setPositiveButton(getString(R.string.custom_download_and_install), (d, w) -> {
                String url = input.getText().toString().trim();
                if (!url.startsWith("http://") && !url.startsWith("https://")) { toast(getString(R.string.custom_invalid_url)); return; }
                showDownloadDialog(url);
            })
            .setNegativeButton(getString(R.string.custom_cancel), null)
            .show();
    }

    /** Builds the progress dialog, then downloads off the UI thread, reporting progress. */
    private void showDownloadDialog(String url) {
        downloadCanceled = false;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(22);
        box.setPadding(pad, dp(14), pad, dp(6));

        progressTitle = new TextView(this);
        progressTitle.setText(getString(R.string.custom_connecting));
        progressTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        progressTitle.setTypeface(Typeface.DEFAULT_BOLD);
        progressTitle.setTextColor(LABEL);
        box.addView(progressTitle);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setProgress(0);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(-1, dp(8));
        barLp.topMargin = dp(16);
        progressBar.setLayoutParams(barLp);
        box.addView(progressBar);

        progressPercent = new TextView(this);
        progressPercent.setText("0%");
        progressPercent.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        progressPercent.setTextColor(BLUE);
        LinearLayout.LayoutParams pctLp = new LinearLayout.LayoutParams(-1, -2);
        pctLp.topMargin = dp(8);
        progressPercent.setLayoutParams(pctLp);
        box.addView(progressPercent);

        progressDetail = new TextView(this);
        progressDetail.setText(getString(R.string.custom_preparing_download));
        progressDetail.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        progressDetail.setTextColor(SECONDARY);
        LinearLayout.LayoutParams detLp = new LinearLayout.LayoutParams(-1, -2);
        detLp.topMargin = dp(4);
        progressDetail.setLayoutParams(detLp);
        box.addView(progressDetail);

        progressDialog = new AlertDialog.Builder(this)
            .setTitle(getString(R.string.custom_install_ipa_title))
            .setView(box)
            .setCancelable(false)
            .setNegativeButton(getString(R.string.custom_cancel), (d, w) -> {
                downloadCanceled = true;
                toast(getString(R.string.custom_download_canceled));
            })
            .show();
        new Thread(() -> download(url), "ipa-download").start();
    }

    private void download(String url) {
        File out = new File(getCacheDir(), "ipa-" + System.currentTimeMillis() + ".ipa");
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            conn.connect();
            int code = conn.getResponseCode();
            if (code != 200) { finishDownload(getString(R.string.custom_download_failed_http, code), false); return; }

            final long total = conn.getContentLengthLong();  // -1 if the server sends no length
            progress(getString(R.string.custom_downloading), 0, total, 0);
            long done = 0, t0 = System.currentTimeMillis();
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream fo = new FileOutputStream(out)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (downloadCanceled) { fo.close(); out.delete(); finishDownload(getString(R.string.custom_download_canceled), false); return; }
                    fo.write(buf, 0, n);
                    done += n;
                    long elapsed = System.currentTimeMillis() - t0;
                    long speed = elapsed > 0 ? done * 1000 / elapsed : 0;
                    progress(getString(R.string.custom_downloading), done, total, speed);
                }
            }
            if (downloadCanceled) { out.delete(); finishDownload(getString(R.string.custom_download_canceled), false); return; }

            // Downloaded: switch the same dialog to the install phase.
            progress(getString(R.string.custom_installing), total > 0 ? total : done, total, -1);
            Installer.installLocal(this, out, ok -> {
                // This callback runs on the Installer worker thread, so the socket probe here
                // is safe (a probe on the UI thread would throw NetworkOnMainThreadException).
                final boolean running = ok && Kernel.isRunning(getApplicationContext());
                runOnUiThread(() -> {
                    out.delete();
                    if (progressDialog != null && progressDialog.isShowing()) progressDialog.dismiss();
                    progressDialog = null;
                    if (isFinishing() || isDestroyed()) return;
                    if (ok) {
                        toast(getString(R.string.custom_install_done_toast));
                        if (running) {
                            new AlertDialog.Builder(this)
                                .setTitle(getString(R.string.custom_install_done_title))
                                .setMessage(getString(R.string.custom_install_done_msg))
                                .setPositiveButton(getString(R.string.custom_enter_ios_desktop), (d, w) -> enterIos())
                                .setNegativeButton(getString(R.string.custom_later), null)
                                .show();
                        }
                    }
                    // On failure Installer already showed the specific reason via toast.
                });
            });
        } catch (Exception e) {
            out.delete();
            String m = e.getMessage() == null ? e.toString() : e.getMessage();
            finishDownload(getString(R.string.custom_download_failed, m), false);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Updates the progress dialog from the download thread; safe on any thread. */
    private void progress(final String title, final long done, final long total, final long speedBps) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || progressDialog == null) return;
            if (title != null && progressTitle != null) progressTitle.setText(title);
            if (progressBar != null) {
                if (total > 0 && speedBps >= 0) {
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress((int) Math.min(1000, done * 1000 / total));
                } else {
                    progressBar.setIndeterminate(true);  // unknown length, or the install phase
                }
            }
            if (progressPercent != null) {
                if (total > 0 && speedBps >= 0)
                    progressPercent.setText(Math.min(100, (int) (done * 100 / total)) + "%");
                else if (speedBps < 0)
                    progressPercent.setText(getString(R.string.custom_processing));
                else
                    progressPercent.setText("");
            }
            if (progressDetail != null) {
                String size = total > 0
                    ? Setup.bytes(done) + " / " + Setup.bytes(total)
                    : Setup.bytes(done);
                if (speedBps > 0) size += "  ·  " + Setup.bytes(speedBps) + "/s";
                progressDetail.setText(size);
            }
        });
    }

    /** Dismisses the dialog with a result toast (called off-thread). */
    private void finishDownload(String msg, boolean unused) {
        runOnUiThread(() -> {
            if (progressDialog != null && progressDialog.isShowing()) progressDialog.dismiss();
            progressDialog = null;
            toast(msg);
        });
    }

    // ==================== GitHub 自更新 ====================

    /** 检测更新；有新版本弹卡片，无更新/失败时仅手动检查给提示。 */
    private void checkForUpdate(final boolean manual) {
        AppUpdater.check(this, (state, info, message) -> {
            if (isFinishing() || isDestroyed()) return;
            if (updateHint != null) {
                if (state == AppUpdater.STATE_AVAILABLE) updateHint.setText(getString(R.string.custom_new_version_short));
                else if (state == AppUpdater.STATE_NO_UPDATE) updateHint.setText("");
            }
            if (state == AppUpdater.STATE_AVAILABLE && info != null) {
                showUpdateDialog(info);
            } else if (manual) {
                if (state == AppUpdater.STATE_NO_UPDATE) toast(getString(R.string.custom_up_to_date));
                else toast(getString(R.string.custom_check_failed, message != null ? message : getString(R.string.custom_network_error)));
            }
        });
    }

    /** 发现新版本时的玻璃风格卡片：顶部提示需 ROOT 静默安装 + 版本/日志/大小 + 三按钮。 */
    private void showUpdateDialog(final AppUpdater.UpdateInfo info) {
        final AlertDialog[] dlg = new AlertDialog[1];

        // iOS 原生弹窗风格：标题/版本居中，按钮纵向堆叠带分隔线（文字按钮，无大色块）。
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        inner.setPadding(p, dp(18), p, 0);

        TextView title = new TextView(this);
        title.setText(getString(R.string.custom_new_version, info.tag));
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        title.setTextColor(LABEL);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        inner.addView(title);

        String sizeText = info.size > 0
                ? String.format(Locale.getDefault(), "%.1f MB", info.size / 1024f / 1024f) : "";
        TextView meta = new TextView(this);
        meta.setText(getString(R.string.custom_current_version, versionName(), info.versionName)
                + (sizeText.isEmpty() ? "" : "  ·  " + sizeText));
        meta.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        meta.setTextColor(SECONDARY);
        meta.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(-1, -2);
        metaLp.topMargin = dp(4);
        meta.setLayoutParams(metaLp);
        inner.addView(meta);

        // ROOT 提示缩为小字脚注。
        TextView rootNote = new TextView(this);
        rootNote.setText(getString(R.string.custom_root_note));
        rootNote.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10);
        rootNote.setTextColor(WARN_FG);
        rootNote.setBackground(round(WARN_BG, dp(6), WARN_BORDER, dp(1)));
        rootNote.setPadding(dp(8), dp(6), dp(8), dp(6));
        rootNote.setLineSpacing(0, 1.3f);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
        noteLp.topMargin = dp(12);
        rootNote.setLayoutParams(noteLp);
        inner.addView(rootNote);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(round(LOG_BG, dp(8), SEPARATOR, dp(1)));
        scroll.setPadding(dp(9), dp(7), dp(9), dp(7));
        TextView log = new TextView(this);
        String body = info.body == null ? "" : info.body.trim();
        log.setText(body.isEmpty() ? getString(R.string.custom_update_no_notes) : body);
        log.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        log.setTextColor(LABEL);
        log.setLineSpacing(0, 1.4f);
        scroll.addView(log, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, dp(100));
        scrollLp.topMargin = dp(10);
        inner.addView(scroll, scrollLp);
        box.addView(inner);

        // 三个按钮纵向堆叠：每个按钮上方一条 1px 分隔线，蓝色文字。
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams actsLp = new LinearLayout.LayoutParams(-1, -2);
        actsLp.topMargin = dp(14);
        actions.setLayoutParams(actsLp);

        String[] labels = {
            getString(R.string.custom_update_now),
            getString(R.string.custom_skip_version),
            getString(R.string.custom_later)
        };
        View.OnClickListener[] clicks = new View.OnClickListener[]{
            v -> {
                if (dlg[0] != null) dlg[0].dismiss();
                showUpdateProgressDialog(info);
                UpdateService.start(this, info);
            },
            v -> {
                AppUpdater.skipThisVersion(this, info.tag);
                if (dlg[0] != null) dlg[0].dismiss();
                toast(getString(R.string.custom_skipped, info.tag));
            },
            v -> { if (dlg[0] != null) dlg[0].dismiss(); }
        };
        for (int i = 0; i < labels.length; ++i) {
            View sep = new View(this);
            sep.setBackgroundColor(SEPARATOR);
            actions.addView(sep, new LinearLayout.LayoutParams(-1, 1));
            TextView b = new TextView(this);
            b.setText(labels[i]);
            b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            b.setTextColor(BLUE);
            b.setTypeface(i == 0 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            b.setGravity(Gravity.CENTER);
            b.setClickable(true);
            b.setOnClickListener(clicks[i]);
            actions.addView(b, new LinearLayout.LayoutParams(-1, dp(38)));
        }
        box.addView(actions);

        dlg[0] = new AlertDialog.Builder(this, R.style.Home_Dialog)
                .setView(box)
                .setCancelable(true)
                .create();
        dlg[0].show();
        // 弹窗宽度收窄到 300dp（iOS Alert 风格）。
        android.view.Window w = dlg[0].getWindow();
        if (w != null) w.setLayout(dp(300), -2);
    }

    private Button actionButton(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        b.setBackground(round(primary ? BLUE : CARD, dp(8), primary ? BLUE : SEPARATOR, dp(1)));
        b.setTextColor(primary ? Color.WHITE : BLUE);
        if (Build.VERSION.SDK_INT >= 21) b.setStateListAnimator(null);
        b.setMinHeight(0);
        b.setMinWidth(0);
        return b;
    }

    /** 更新进度卡片：跟随 UpdateService 广播显示下载% / 安装状态，完成后重启应用。 */
    private void showUpdateProgressDialog(AppUpdater.UpdateInfo info) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(glassCard());
        int p = dp(22);
        box.setPadding(p, p, p, dp(18));

        TextView title = new TextView(this);
        title.setText(getString(R.string.custom_updating_to, info.tag));
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        title.setTextColor(LABEL);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(title);

        updatePct = new TextView(this);
        updatePct.setText(getString(R.string.custom_update_ready));
        updatePct.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28);
        updatePct.setTextColor(BLUE);
        updatePct.setTypeface(Typeface.DEFAULT_BOLD);
        updatePct.setGravity(Gravity.CENTER);
        updatePct.setPadding(0, dp(18), 0, dp(6));
        box.addView(updatePct, new LinearLayout.LayoutParams(-1, -2));

        updateBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        updateBar.setMax(100);
        box.addView(updateBar, new LinearLayout.LayoutParams(-1, dp(10)));

        updateDetail = new TextView(this);
        updateDetail.setText(getString(R.string.custom_update_connecting));
        updateDetail.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        updateDetail.setTextColor(SECONDARY);
        updateDetail.setGravity(Gravity.CENTER);
        updateDetail.setPadding(0, dp(10), 0, 0);
        box.addView(updateDetail, new LinearLayout.LayoutParams(-1, -2));

        updateCancel = actionButton(getString(R.string.custom_cancel_update), false);
        updateCancel.setOnClickListener(v -> {
            UpdateService.cancel(this);
            if (updateProgressDialog != null) updateProgressDialog.dismiss();
        });
        box.addView(updateCancel, new LinearLayout.LayoutParams(-1, dp(44)));

        updateProgressDialog = new AlertDialog.Builder(this, R.style.Home_Dialog)
                .setView(box)
                .setCancelable(false)
                .create();
        updateProgressDialog.show();
        startUpdatePoll();
    }

    /**
     * 兜底轮询：直接读 UpdateService 的静态状态刷新进度卡。广播是进程内广播，某些机型/后台
     * 状态下可能丢失，导致弹窗一直停在「准备中」。轮询每 400ms 一次，服务停止或弹窗关闭即止。
     */
    private void startUpdatePoll() {
        stopUpdatePoll();
        updatePoll = new Runnable() {
            @Override
            public void run() {
                if (updateProgressDialog == null || !updateProgressDialog.isShowing()) return;
                if (UpdateService.running && UpdateService.phase != null && !UpdateService.phase.isEmpty()) {
                    renderUpdateState(UpdateService.phase, UpdateService.percent,
                            UpdateService.phaseMsg, UpdateService.speedBps);
                }
                updateBar.postDelayed(this, 400);
            }
        };
        updateBar.postDelayed(updatePoll, 400);
    }

    private void stopUpdatePoll() {
        if (updatePoll != null && updateBar != null) updateBar.removeCallbacks(updatePoll);
        updatePoll = null;
    }

    private void onUpdateState(Intent intent) {
        String phase = intent.getStringExtra("phase");
        if (phase == null) return;
        int percent = intent.getIntExtra("percent", 0);
        long speed = intent.getLongExtra("speed", 0L);
        String msg = intent.getStringExtra("phaseMsg");
        if (msg == null) msg = "";
        renderUpdateState(phase, percent, msg, speed);
    }

    /** Renders progress from either an intent or the service's static state (polling fallback). */
    private void renderUpdateState(String phase, int percent, String msg, long speedBps) {
        if (updatePct == null) return;
        switch (phase) {
            case "downloading":
                updatePct.setText(percent + "%");
                updateBar.setProgress(percent);
                String detail = msg.isEmpty() ? getString(R.string.custom_update_downloading) : msg;
                // 显示实时速度，让「在慢慢下」和「卡死」一眼可辨。
                if (speedBps > 0) detail = detail + "  ·  " + Setup.bytes(speedBps) + "/s";
                updateDetail.setText(detail);
                break;
            case "installing":
                updatePct.setText(getString(R.string.custom_installing_short));
                updateBar.setProgress(100);
                updateDetail.setText(msg.isEmpty() ? getString(R.string.custom_update_installing_detail) : msg);
                if (updateCancel != null) updateCancel.setEnabled(false);
                break;
            case "downloaded":
                updatePct.setText(getString(R.string.custom_done));
                updateBar.setProgress(100);
                updateDetail.setText(getString(R.string.custom_update_downloaded_detail));
                break;
            case "system_installer":
                // Root silent install unavailable — the system installer screen is taking over.
                // Stop polling (install result is no longer ours to track) but keep the dialog
                // with a clear instruction so the user knows what is happening.
                updatePct.setText(getString(R.string.custom_done));
                updateBar.setProgress(100);
                updateDetail.setText(msg.isEmpty() ? getString(R.string.custom_us_system_installer) : msg);
                if (updateCancel != null) updateCancel.setEnabled(false);
                stopUpdatePoll();
                break;
            case "done":
                updatePct.setText(getString(R.string.custom_done));
                updateBar.setProgress(100);
                updateDetail.setText(getString(R.string.custom_update_restarting));
                stopUpdatePoll();
                if (updateProgressDialog != null) updateProgressDialog.dismiss();
                restartApp();
                break;
            case "cancelled":
                stopUpdatePoll();
                if (updateProgressDialog != null) updateProgressDialog.dismiss();
                toast(getString(R.string.custom_update_canceled));
                break;
            case "failed":
                stopUpdatePoll();
                if (updateProgressDialog != null) updateProgressDialog.dismiss();
                toast(getString(R.string.custom_update_failed, msg.isEmpty() ? getString(R.string.custom_unknown_error) : msg));
                break;
            default:
                break;
        }
    }

    private void restartApp() {
        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }
        finish();
    }

    private String versionName() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "0.8-beta-custom1"; }
    }

    private Button iosButton(String text, int color, boolean filled) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        // Material's default Button has an elevation stateListAnimator whose outline is a
        // rectangle; once we give it a rounded background the square shadow pokes out at the
        // corners as little spikes. Kill it so the rounded drawable is the only thing drawn.
        if (Build.VERSION.SDK_INT >= 21) b.setStateListAnimator(null);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setPadding(b.getPaddingLeft(), 0, b.getPaddingRight(), 0);
        float r = dp(14);
        int strokeW = dp(1);
        GradientDrawable n = round(filled ? color : CARD, r, filled ? color : SEPARATOR, filled ? 0 : strokeW);
        int dark = darken(color);
        GradientDrawable p = round(filled ? dark : BTN_PRESSED, r, filled ? dark : SEPARATOR, filled ? 0 : strokeW);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, p);
        sld.addState(new int[]{}, n);
        b.setBackground(sld);
        b.setTextColor(filled ? Color.WHITE : BLUE);
        b.setGravity(Gravity.CENTER);
        b.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(52)));
        return b;
    }

    private static int darken(int c) {
        return Color.argb(255, Color.red(c) * 85 / 100, Color.green(c) * 85 / 100, Color.blue(c) * 85 / 100);
    }

    private GradientDrawable round(int color, float radius, int stroke, int w) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(radius);
        g.setColor(color);
        if (w > 0) g.setStroke(w, stroke);
        return g;
    }

    /** 高模糊毛玻璃背景：浅灰底上叠加多团柔和的彩色光晕，用径向渐变模拟重度高斯模糊，
     *  避免 RenderEffect 的 API 限制。字号大、颜色淡，保证文字卡片仍清晰可读。 */
    private Drawable blurredBackdrop() {
        return Backdrop.make(this, GRAY_BG);
    }

    /** 半透明玻璃卡片：浅色用半透明白，深色用半透明深灰，透出背后的模糊光晕。 */
    private Drawable glassCard() {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(18));
        g.setColor(night ? 0xB31C1C1E : 0xB3FFFFFF);   // 70% 卡片色，透出背景
        g.setStroke(dp(1), night ? 0x66FFFFFF : 0x66FFFFFF);
        return g;
    }

    private void spacer(LinearLayout p, int h) { p.addView(new View(this), new LinearLayout.LayoutParams(-1, h)); }

    private void toast(String s) { runOnUiThread(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show()); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
