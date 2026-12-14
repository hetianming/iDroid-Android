// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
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

    // iOS system colors
    private static final int BLUE = 0xFF007AFF, GREEN = 0xFF34C759, ORANGE = 0xFFFF9F0A;
    private static final int GRAY_BG = 0xFFF2F2F7, CARD = 0xFFFFFFFF;
    private static final int LABEL = 0xFF1C1C1E, SECONDARY = 0xFF8E8E93, SEPARATOR = 0xFFE5E5EA;

    // Refreshed in onResume: a system left running in the background changes both the card and
    // the main button ("进入 iOS桌面" instead of "启动 iOS系统").
    private Button startButton;
    private View startSpacer;  // the gap right under the start button, hidden with it
    private TextView statusTitle, statusDetail;
    private LinearLayout statusBody;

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
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 23) {
            // 让毛玻璃背景延伸到状态栏下方，状态栏保持深色图标。
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(GRAY_BG);
        }

        // 高模糊毛玻璃背景：柔和的多色光晕，整页铺满。
        Drawable backdrop = blurredBackdrop();
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(backdrop);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(22);
        root.setPadding(pad, dp(58), pad, dp(36));

        // 红框区域：logo / 标题 / 版本号包进一张半透明玻璃卡片。
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackground(glassCard());
        int hp = dp(18);
        header.setPadding(hp, dp(22), hp, dp(20));
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(-1, -2);
        headerLp.bottomMargin = dp(18);
        header.setLayoutParams(headerLp);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_apple_logo);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(72), dp(72));
        iconLp.gravity = Gravity.CENTER_HORIZONTAL;
        iconLp.bottomMargin = dp(12);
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
        // Make the build unmistakable at a glance: every version's APK is the same size,
        // so the on-home version badge is the reliable way to tell latest from a stale build.
        sub.setText("版本 " + versionName());
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        sub.setTextColor(BLUE);
        sub.setTypeface(Typeface.DEFAULT_BOLD);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        sub.setLayoutParams(subLp);
        header.addView(sub);
        root.addView(header);

        root.addView(statusCard());
        spacer(root, dp(12));

        // 「手势引导」入口：右对齐的浅绿小胶囊，放在启动按钮上方，点击弹出手势说明。
        // 淡薄荷绿底 + 深绿字 + 淡绿描边，跟安装按钮的绿色和背景的青绿光晕呼应。
        TextView help = new TextView(this);
        help.setText("手势引导  ›");
        help.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        help.setTextColor(0xFF1E7B45);
        help.setTypeface(Typeface.DEFAULT_BOLD);
        help.setGravity(Gravity.CENTER);
        int hpad = dp(14), vpad = dp(7);
        help.setPadding(hpad, vpad, hpad, vpad);
        help.setBackground(round(0xFFE4F5EA, dp(10), 0xFFB6E2C6, dp(1)));
        help.setOnClickListener(v -> showGestureHelp());
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(-2, -2);
        helpLp.gravity = Gravity.RIGHT;
        helpLp.bottomMargin = dp(10);
        help.setLayoutParams(helpLp);
        root.addView(help);

        // Custom: "检查更新" entry — light-blue pill, mirrors the gesture help chip. Tapping it
        // clears any skip flag and checks GitHub for a newer custom build (toast if up to date).
        TextView checkUpdate = new TextView(this);
        checkUpdate.setText("检查更新  ›");
        checkUpdate.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        checkUpdate.setTextColor(BLUE);
        checkUpdate.setTypeface(Typeface.DEFAULT_BOLD);
        checkUpdate.setGravity(Gravity.CENTER);
        checkUpdate.setPadding(hpad, vpad, hpad, vpad);
        checkUpdate.setBackground(round(0xFFE5F0FF, dp(10), 0xFFB6D4FF, dp(1)));
        checkUpdate.setOnClickListener(v -> {
            AppUpdater.clearSkip(this);
            checkForUpdate(true);
        });
        LinearLayout.LayoutParams cuLp = new LinearLayout.LayoutParams(-2, -2);
        cuLp.gravity = Gravity.RIGHT;
        cuLp.bottomMargin = dp(10);
        checkUpdate.setLayoutParams(cuLp);
        root.addView(checkUpdate);

        startButton = iosButton("启动 iOS系统", BLUE, true);
        startButton.setOnClickListener(v -> enterIos());
        root.addView(startButton);
        startSpacer = new View(this);
        startSpacer.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(12)));
        root.addView(startSpacer);

        Button install = iosButton("安装软件（本地 IPA）", GREEN, true);
        install.setOnClickListener(v -> pickIpa());
        root.addView(install);
        spacer(root, dp(12));

        Button url = iosButton("从链接安装 IPA", CARD, false);
        url.setOnClickListener(v -> installFromUrl());
        root.addView(url);
        spacer(root, dp(12));

        Button settings = iosButton("设置", CARD, false);
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        root.addView(settings);

        TextView hint = new TextView(this);
        hint.setText("IPA 会先加入安装队列，启动 iOS系统后自动安装。\n仅支持解密后的 IPA（App Store 加密包无法运行）。");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        hint.setTextColor(SECONDARY);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(-1, -2);
        hintLp.topMargin = dp(22);
        hint.setLayoutParams(hintLp);
        root.addView(hint);

        scroll.addView(root);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(backdrop);
        frame.addView(scroll);
        setContentView(frame);

        // Auto-check once per app start (silent unless a newer build exists).
        if (!updateCheckedThisProcess) {
            updateCheckedThisProcess = true;
            scroll.postDelayed(() -> checkForUpdate(false), 1200L);
        }
    }

    /** 右上角入口：弹出当前版本的手势说明小窗。 */
    private void showGestureHelp() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(20);
        box.setPadding(p, dp(14), p, dp(6));
        String[][] rows = {
                {"边缘下滑", "返回本软件主界面，iOS 留在后台继续运行（返回后可直接装 IPA）"},
                {"边缘上滑", "回到 iOS 主屏（Home 键）"},
                {"边缘双击", "打开后台任务栏（双击 Home 键）"},
                {"左边缘长按 1.5 秒", "上锁 / 解锁（锁定后底部防误触）"},
        };
        for (int i = 0; i < rows.length; ++i) {
            String[] row = rows[i];
            TextView line = new TextView(this);
            SpannableStringBuilder sb = new SpannableStringBuilder();
            int start = sb.length();
            sb.append(row[0]);
            sb.setSpan(new StyleSpan(Typeface.BOLD), start, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(BLUE), start, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append("   ·   ");
            sb.append(row[1]);
            line.setText(sb);
            line.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            line.setTextColor(LABEL);
            line.setLineSpacing(0, 1.15f);
            line.setPadding(0, dp(12), 0, dp(12));
            line.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
            box.addView(line);
            // 每行之间加分隔线（最后一行之后不加）。加深颜色、加左右留白，让它更明显。
            if (i < rows.length - 1) {
                View sep = new View(this);
                sep.setBackgroundColor(0xFFC7C7CC);
                LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(-1, 1);
                sepLp.leftMargin = dp(2);
                sepLp.rightMargin = dp(2);
                sep.setLayoutParams(sepLp);
                box.addView(sep);
            }
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("手势使用说明")
                .setView(box)
                .setPositiveButton("知道了", (d, w) -> d.dismiss())
                .show();
        // 给「知道了」按钮加描边边框，和首页其他按钮的 iOS 风格一致；压扁默认的高按钮。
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
            // 收紧按钮栏上下的多余留白。
            View bar = (View) ok.getParent();
            if (bar instanceof ViewGroup) {
                ((ViewGroup) bar).setPadding(
                        ((ViewGroup) bar).getPaddingLeft(), dp(4),
                        ((ViewGroup) bar).getPaddingRight(), dp(12));
            }
        }
    }

    private View statusCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(CARD, dp(14), SEPARATOR, dp(1)));
        int p = dp(16);
        card.setPadding(p, p, p, p);
        statusTitle = new TextView(this);
        statusTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        statusTitle.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(statusTitle);
        statusDetail = new TextView(this);
        statusDetail.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        statusDetail.setTextColor(SECONDARY);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6);
        statusDetail.setLayoutParams(lp);
        card.addView(statusDetail);

        // 未安装系统时的安装入口：直接在引导里下载 / 安装固件。
        statusBody = new LinearLayout(this);
        statusBody.setOrientation(LinearLayout.VERTICAL);
        card.addView(statusBody);
        return card;
    }

    /** Bring the guest to the front, or run the first-time guide. MainActivity's Kernel.boot
     *  already detects a system left running in the background and reconnects to it, so there
     *  is no need to probe here (and a probe on this UI thread would be a network-on-main). */
    private void enterIos() {
        if (Setup.needed(this)) { startActivity(new Intent(this, SetupActivity.class)); return; }
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(i);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        registerUpdateReceiver();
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

    /** A short label for whichever guest is currently selected, used in the status card. */
    private String deviceLabel() {
        Device d = Device.current(this);
        if (d == Device.PAD) return "iPad mini · iPadOS 27.2.1";
        if (d == Device.MAC) return "MacBook Air · macOS 27.2.1";
        if (d == Device.WATCH) return "Apple Watch · watchOS 27.2";
        return "iPhone 14 · iOS 27.2.1";
    }

    /** Reflect whether iOS is up (perhaps in the background) each time the home screen shows. */
    private void refresh() {
        if (startButton == null || statusTitle == null) return;
        boolean fw = Kernel.hasFirmware(this);
        showInstallOsButton(!fw);
        // No firmware yet: only the install entry makes sense - hide the start button (and its
        // gap). Once installed, it shows again, as "进入 iOS桌面" if a guest is already up.
        int startVis = fw ? View.VISIBLE : View.GONE;
        startButton.setVisibility(startVis);
        if (startSpacer != null) startSpacer.setVisibility(startVis);
        if (!fw) {
            statusTitle.setText("尚未安装系统");
            statusTitle.setTextColor(ORANGE);
            statusDetail.setText("还没有安装 iOS 系统，点下方按钮下载固件并完成安装。");
            startButton.setText("启动 iOS系统");
            return;
        }
        // Kernel.running() probes the panel over a Socket. That must never run on the UI thread:
        // ColorOS's StrictMode (developer option) throws NetworkOnMainThreadException and the
        // app crashes on launch. Probe off-thread, then touch the views back on the UI thread.
        new Thread(() -> {
            final boolean running = Kernel.running(getApplicationContext());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || statusTitle == null) return;
                boolean isPhone = Device.current(getApplicationContext()) == Device.PHONE;
                if (running) {
                    statusTitle.setText(isPhone ? "iOS 正在后台运行" : "系统正在后台运行");
                    statusTitle.setTextColor(BLUE);
                    statusDetail.setText(deviceLabel() + (isPhone
                            ? "\n点“进入 iOS桌面”回到刚才的界面" : "\n点“进入桌面”回到刚才的界面"));
                    startButton.setText(isPhone ? "进入 iOS桌面" : "进入桌面");
                } else {
                    statusTitle.setText(isPhone ? "iOS 已就绪" : "系统已就绪");
                    statusTitle.setTextColor(GREEN);
                    statusDetail.setText(deviceLabel() + (isPhone
                            ? "\n点击“启动 iOS系统”进入桌面" : "\n点击“启动系统”进入桌面"));
                    startButton.setText(isPhone ? "启动 iOS系统" : "启动系统");
                }
            });
        }, "home-probe").start();
    }

    private void showInstallOsButton(boolean show) {
        if (statusBody == null) return;
        int want = show ? 1 : 0;
        if (statusBody.getChildCount() == want) return;
        statusBody.removeAllViews();
        if (!show) return;
        Button installOs = iosButton("安装 iOS 系统", ORANGE, true);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(46));
        blp.topMargin = dp(14);
        installOs.setLayoutParams(blp);
        installOs.setOnClickListener(v -> startActivity(new Intent(this, SetupActivity.class)));
        statusBody.addView(installOs);
    }

    private void pickIpa() {
        if (Setup.needed(this)) { toast("请先启动 iOS系统完成初始设置"); return; }
        if (Device.current(this) != Device.PHONE) { toast("请先切换到 iPhone"); return; }
        // 应用内文件管理器，不调用系统文件选择器。
        startActivityForResult(new Intent(this, FileBrowserActivity.class), PICK_IPA);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK_IPA || res != RESULT_OK || data == null) return;
        String path = data.getStringExtra(FileBrowserActivity.EXTRA_PATH);
        if (path == null) return;
        Installer.installLocal(this, new File(path));
        toast("已加入安装队列，启动 iDroid 后自动安装");
    }

    private void installFromUrl() {
        if (Setup.needed(this)) { toast("请先启动 iOS系统完成初始设置"); return; }
        if (Device.current(this) != Device.PHONE) { toast("请先切换到 iPhone"); return; }
        final EditText input = new EditText(this);
        input.setHint("https://example.com/App.ipa");
        input.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this)
            .setTitle("从链接安装 IPA")
            .setMessage("输入解密 IPA 的直接下载链接")
            .setView(input)
            .setPositiveButton("下载并安装", (d, w) -> {
                String url = input.getText().toString().trim();
                if (!url.startsWith("http://") && !url.startsWith("https://")) { toast("链接无效"); return; }
                showDownloadDialog(url);
            })
            .setNegativeButton("取消", null)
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
        progressTitle.setText("正在连接服务器…");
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
        progressDetail.setText("准备下载…");
        progressDetail.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        progressDetail.setTextColor(SECONDARY);
        LinearLayout.LayoutParams detLp = new LinearLayout.LayoutParams(-1, -2);
        detLp.topMargin = dp(4);
        progressDetail.setLayoutParams(detLp);
        box.addView(progressDetail);

        progressDialog = new AlertDialog.Builder(this)
            .setTitle("从链接安装 IPA")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("取消", (d, w) -> {
                downloadCanceled = true;
                toast("已取消下载");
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
            if (code != 200) { finishDownload("下载失败: HTTP " + code, false); return; }

            final long total = conn.getContentLengthLong();  // -1 if the server sends no length
            progress("正在下载…", 0, total, 0);
            long done = 0, t0 = System.currentTimeMillis();
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream fo = new FileOutputStream(out)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (downloadCanceled) { fo.close(); out.delete(); finishDownload("已取消下载", false); return; }
                    fo.write(buf, 0, n);
                    done += n;
                    long elapsed = System.currentTimeMillis() - t0;
                    long speed = elapsed > 0 ? done * 1000 / elapsed : 0;
                    progress("正在下载…", done, total, speed);
                }
            }
            if (downloadCanceled) { out.delete(); finishDownload("已取消下载", false); return; }

            // Downloaded: switch the same dialog to the install phase.
            progress("正在安装…", total > 0 ? total : done, total, -1);
            Installer.installLocal(this, out, ok -> {
                // This callback runs on the Installer worker thread, so the socket probe here
                // is safe (a probe on the UI thread would throw NetworkOnMainThreadException).
                final boolean running = ok && Kernel.running(getApplicationContext());
                runOnUiThread(() -> {
                    out.delete();
                    if (progressDialog != null && progressDialog.isShowing()) progressDialog.dismiss();
                    progressDialog = null;
                    if (isFinishing() || isDestroyed()) return;
                    if (ok) {
                        toast("安装完成，进入 iOS 桌面后自动出现在主屏幕");
                        if (running) {
                            new AlertDialog.Builder(this)
                                .setTitle("安装完成")
                                .setMessage("IPA 已加入安装队列。iOS 正在运行，是否现在进入桌面查看？")
                                .setPositiveButton("进入 iOS桌面", (d, w) -> enterIos())
                                .setNegativeButton("稍后", null)
                                .show();
                        }
                    }
                    // On failure Installer already showed the specific reason via toast.
                });
            });
        } catch (Exception e) {
            out.delete();
            String m = e.getMessage() == null ? e.toString() : e.getMessage();
            finishDownload("下载失败: " + m, false);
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
                    progressPercent.setText("处理中…");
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
            if (state == AppUpdater.STATE_AVAILABLE && info != null) {
                showUpdateDialog(info);
            } else if (manual) {
                if (state == AppUpdater.STATE_NO_UPDATE) toast("已是最新版本");
                else toast("检查失败：" + (message != null ? message : "网络异常"));
            }
        });
    }

    /** 发现新版本时的玻璃风格卡片：顶部提示需 ROOT 静默安装 + 版本/日志/大小 + 三按钮。 */
    private void showUpdateDialog(final AppUpdater.UpdateInfo info) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(glassCard());
        int p = dp(20);
        box.setPadding(p, p, p, dp(12));

        // 顶部提示：root 静默安装说明（本更新用 ROOT 执行 pm install，不触碰系统界面/锁屏）。
        TextView rootNote = new TextView(this);
        rootNote.setText("⚠ 安装新版本需要 ROOT 权限（静默安装，不修改系统界面/锁屏）。\n请确保已授予本应用 ROOT，否则安装会失败。");
        rootNote.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        rootNote.setTextColor(0xFFB45309);
        rootNote.setBackground(round(0xFFFFF3E0, dp(8), 0xFFFFCC80, dp(1)));
        rootNote.setPadding(dp(10), dp(8), dp(10), dp(8));
        rootNote.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        box.addView(rootNote);

        TextView title = new TextView(this);
        title.setText("发现新版本 " + info.tag);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        title.setTextColor(LABEL);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(14), 0, 0);
        box.addView(title);

        String sizeText = info.size > 0
                ? String.format(Locale.getDefault(), "%.1f MB", info.size / 1024f / 1024f) : "";
        TextView meta = new TextView(this);
        meta.setText("当前 " + versionName() + " → " + info.versionName
                + (sizeText.isEmpty() ? "" : "  ·  " + sizeText));
        meta.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        meta.setTextColor(BLUE);
        meta.setPadding(0, dp(4), 0, 0);
        box.addView(meta);

        TextView logTitle = new TextView(this);
        logTitle.setText("更新内容");
        logTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        logTitle.setTextColor(LABEL);
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        logTitle.setPadding(0, dp(12), 0, dp(4));
        box.addView(logTitle);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(round(0xFFF2F2F7, dp(8), 0xFFE5E5EA, dp(1)));
        scroll.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView log = new TextView(this);
        String body = info.body == null ? "" : info.body.trim();
        log.setText(body.isEmpty() ? "· 修复若干问题，提升稳定性" : body);
        log.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        log.setTextColor(LABEL);
        log.setLineSpacing(0, 1.15f);
        scroll.addView(log, new FrameLayout.LayoutParams(-1, -2));
        box.addView(scroll, new LinearLayout.LayoutParams(-1, dp(180)));

        final AlertDialog[] dlg = new AlertDialog[1];

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(16), 0, 0);
        Button install = actionButton("立即更新", true);
        Button skip = actionButton("跳过此版本", false);
        install.setOnClickListener(v -> {
            if (dlg[0] != null) dlg[0].dismiss();
            showUpdateProgressDialog(info);
            UpdateService.start(this, info);
        });
        skip.setOnClickListener(v -> {
            AppUpdater.skipThisVersion(this, info.tag);
            if (dlg[0] != null) dlg[0].dismiss();
            toast("已跳过 " + info.tag + "，下次有新版本会再提示");
        });
        actions.addView(install, new LinearLayout.LayoutParams(0, dp(44), 1f));
        actions.addView(skip, new LinearLayout.LayoutParams(0, dp(44), 1f));
        box.addView(actions, new LinearLayout.LayoutParams(-1, -2));

        Button later = actionButton("稍后", false);
        later.setOnClickListener(v -> { if (dlg[0] != null) dlg[0].dismiss(); });
        box.addView(later, new LinearLayout.LayoutParams(-1, dp(42)));

        dlg[0] = new AlertDialog.Builder(this, R.style.Home_Dialog)
                .setView(box)
                .setCancelable(true)
                .create();
        dlg[0].show();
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
        title.setText("正在更新到 " + info.tag);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        title.setTextColor(LABEL);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(title);

        updatePct = new TextView(this);
        updatePct.setText("准备中…");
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
        updateDetail.setText("正在连接更新服务器…");
        updateDetail.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        updateDetail.setTextColor(SECONDARY);
        updateDetail.setGravity(Gravity.CENTER);
        updateDetail.setPadding(0, dp(10), 0, 0);
        box.addView(updateDetail, new LinearLayout.LayoutParams(-1, -2));

        updateCancel = actionButton("取消更新", false);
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
    }

    private void onUpdateState(Intent intent) {
        String phase = intent.getStringExtra("phase");
        if (phase == null || updatePct == null) return;
        int percent = intent.getIntExtra("percent", 0);
        String msg = intent.getStringExtra("phaseMsg");
        if (msg == null) msg = "";
        switch (phase) {
            case "downloading":
                updatePct.setText(percent + "%");
                updateBar.setProgress(percent);
                updateDetail.setText(msg.isEmpty() ? "正在下载更新包…" : msg);
                break;
            case "installing":
                updatePct.setText("安装中");
                updateBar.setProgress(100);
                updateDetail.setText(msg.isEmpty() ? "正在安装新版本，请勿退出…" : msg);
                if (updateCancel != null) updateCancel.setEnabled(false);
                break;
            case "downloaded":
                updatePct.setText("完成");
                updateBar.setProgress(100);
                updateDetail.setText("下载完成，准备安装…");
                break;
            case "done":
                updatePct.setText("完成");
                updateBar.setProgress(100);
                updateDetail.setText("安装完成，正在重启应用…");
                if (updateProgressDialog != null) updateProgressDialog.dismiss();
                restartApp();
                break;
            case "cancelled":
                if (updateProgressDialog != null) updateProgressDialog.dismiss();
                toast("已取消更新");
                break;
            case "failed":
                if (updateProgressDialog != null) updateProgressDialog.dismiss();
                String err = intent.getStringExtra("phaseMsg");
                toast("更新失败：" + (err != null ? err : "未知错误"));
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
        GradientDrawable p = round(filled ? dark : 0xFFE9E9EB, r, filled ? dark : SEPARATOR, filled ? 0 : strokeW);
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
        int w = 900, h = 1600;
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        cv.drawColor(GRAY_BG);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        blob(cv, p, w * 0.15f, h * 0.10f, w * 0.55f, 0x6E7FD4FF);   // 蓝
        blob(cv, p, w * 0.90f, h * 0.22f, w * 0.50f, 0x5AC7A0FF);   // 青绿
        blob(cv, p, w * 0.80f, h * 0.62f, w * 0.55f, 0x5AB39DFF);   // 薄荷
        blob(cv, p, w * 0.18f, h * 0.58f, w * 0.50f, 0x4A9FD8FF);   // 天蓝
        blob(cv, p, w * 0.50f, h * 0.92f, w * 0.60f, 0x4663B7FF);   // 底部蓝
        BitmapDrawable d = new BitmapDrawable(getResources(), bm);
        d.setTileModeX(Shader.TileMode.CLAMP);
        d.setTileModeY(Shader.TileMode.CLAMP);
        return d;
    }

    private void blob(Canvas cv, Paint p, float x, float y, float r, int argb) {
        RadialGradient g = new RadialGradient(x, y, r,
                new int[]{argb, argb & 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        p.setShader(g);
        cv.drawPaint(p);
    }

    /** 半透明玻璃卡片：白底 + 细描边 + 大圆角，透出背后的模糊光晕。 */
    private Drawable glassCard() {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(18));
        g.setColor(0xB3FFFFFF);                 // 70% 白，透出背景
        g.setStroke(dp(1), 0x66FFFFFF);         // 半透明白描边
        return g;
    }

    private void spacer(LinearLayout p, int h) { p.addView(new View(this), new LinearLayout.LayoutParams(-1, h)); }

    private void toast(String s) { runOnUiThread(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show()); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
