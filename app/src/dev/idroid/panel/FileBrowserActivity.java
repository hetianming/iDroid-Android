// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 应用内建文件管理器（不再用系统文件选择器）：从 /sdcard 起浏览目录，挑选解密 IPA 或
 * 本地 IPSW。iOS 设置列表风格，与首页/设置页共用配色和毛玻璃背景。Android 11+ 需要
 * “所有文件访问”权限。
 */
public final class FileBrowserActivity extends Activity {
    /** 选中的文件绝对路径（与首页 pickIpa 的约定保持一致）。 */
    public static final String EXTRA_PATH = "path";
    /** 要过滤的扩展名，不带点，默认 "ipa"；传 "ipsw" 选固件。 */
    public static final String EXTRA_FILTER = "filter";
    /** 顶部标题，默认按 filter 生成。 */
    public static final String EXTRA_TITLE = "title";

    // 图标色（文件夹/压缩包）两种模式都保持彩色。
    private static final int PURPLE = 0xFFAF52DE;
    // 语义色：按 uiMode 取，跟随系统浅色/深色。
    private int BLUE, GREEN, ORANGE, GRAY_BG, CARD, LABEL, SECONDARY, SEPARATOR, PRESSED, CHEVRON;

    /** 读取当前 UI 模式下的语义色（values / values-night）。 */
    private void palette() {
        BLUE = getColor(R.color.home_blue);
        GREEN = getColor(R.color.home_green);
        ORANGE = getColor(R.color.home_orange);
        GRAY_BG = getColor(R.color.bg);
        CARD = getColor(R.color.card);
        LABEL = getColor(R.color.home_label);
        SECONDARY = getColor(R.color.home_secondary);
        SEPARATOR = getColor(R.color.home_separator);
        PRESSED = getColor(R.color.home_pressed);
        CHEVRON = getColor(R.color.home_chevron);
    }

    private File current, root;
    private String filter, title;
    private LinearLayout list;
    private TextView pathText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        palette();
        // 与主界面一致的沉浸式状态栏：透明 + 毛玻璃延伸到状态栏底下；图标随夜间模式切换。
        if (Build.VERSION.SDK_INT >= 23) {
            boolean night = (getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            if (!night) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(GRAY_BG);
        }

        filter = getIntent().getStringExtra(EXTRA_FILTER);
        if (filter == null || filter.trim().isEmpty()) filter = "ipa";
        filter = filter.toLowerCase(Locale.ROOT);
        title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title == null || title.trim().isEmpty())
            title = "ipsw".equals(filter) ? "选择本地 IPSW" : "选择本地 IPA";

        // 根目录固定为 /sdcard；个别机型没有该路径时回退到外部存储目录。
        root = new File("/sdcard");
        if (!root.isDirectory()) root = Environment.getExternalStorageDirectory();

        LinearLayout rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);
        rootView.setBackground(Backdrop.make(this, GRAY_BG));
        rootView.setPadding(0, dp(44), 0, 0); // 顶部含状态栏高度

        // 顶部导航：大标题 + 当前路径（面包屑）。
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(6), dp(16), dp(12));

        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextColor(BLUE);
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        cancel.setOnClickListener(v -> finish());
        header.addView(cancel, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = dp(10); tlp.rightMargin = dp(10);
        titles.setLayoutParams(tlp);
        TextView h = new TextView(this);
        h.setText(title);
        h.setTextColor(LABEL);
        h.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setGravity(Gravity.CENTER);
        titles.addView(h);
        pathText = new TextView(this);
        pathText.setTextColor(SECONDARY);
        pathText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        pathText.setGravity(Gravity.CENTER);
        pathText.setSingleLine(true);
        pathText.setEllipsize(android.text.TextUtils.TruncateAt.START);
        titles.addView(pathText);
        header.addView(titles);

        // 右侧占位，让标题真正居中。
        TextView spacer = new TextView(this);
        spacer.setText("取消");
        spacer.setTextColor(Color.TRANSPARENT);
        spacer.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        header.addView(spacer, new LinearLayout.LayoutParams(-2, -2));
        rootView.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.TRANSPARENT);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), 0, dp(16), dp(16));
        scroll.addView(list, new LinearLayout.LayoutParams(-1, -2));
        rootView.addView(scroll, new LinearLayout.LayoutParams(-1, -1, 1f));

        TextView tip = new TextView(this);
        tip.setText("仅显示文件夹与 " + filter.toUpperCase(Locale.ROOT)
                + " 文件 · 点击文件即可选择");
        tip.setTextColor(SECONDARY);
        tip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(6), 0, dp(14));
        rootView.addView(tip, new LinearLayout.LayoutParams(-1, -2));

        setContentView(rootView);

        // 优先尝试 root 静默授权；失败则首次弹窗引导去设置页。
        StoragePermission.ensure(this, () -> browse(root));
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从系统设置页返回后，若已授权则直接进入目录。
        if (current == null && StoragePermission.has(this)) browse(root);
    }

    @Override
    public void onBackPressed() {
        if (current != null && !isRoot(current)) browse(current.getParentFile());
        else finish();
    }

    private boolean isRoot(File dir) {
        return dir == null || root.getAbsolutePath().equals(dir.getAbsolutePath());
    }

    private void goUp() {
        if (isRoot(current)) { finish(); return; }
        browse(current.getParentFile());
    }

    private void browse(File dir) {
        current = dir;
        pathText.setText(dir.getAbsolutePath());
        list.removeAllViews();
        File[] all = dir.listFiles();
        if (all == null) {
            list.addView(infoCard("无法读取此目录", "请确认已授予“所有文件访问”权限"));
            return;
        }
        List<File> dirs = new ArrayList<>(), files = new ArrayList<>();
        for (File f : all) {
            if (f.isDirectory()) dirs.add(f);
            else if (f.getName().toLowerCase(Locale.ROOT).endsWith("." + filter)) files.add(f);
        }
        Comparator<File> byName = Comparator.comparing(f -> f.getName().toLowerCase(Locale.ROOT));
        dirs.sort(byName); files.sort(byName);

        // 第一组：返回上级（非根目录时）+ 文件夹。
        if (!dirs.isEmpty() || !isRoot(dir)) {
            LinearLayout g = card();
            if (!isRoot(dir)) addRow(g, null, 0, "返回上级", dir.getParentFile().getAbsolutePath(), BLUE, "↩", true, true);
            for (File d : dirs) addRow(g, d, 0, d.getName(), null, BLUE, "▸", true, false);
            list.addView(g);
        }
        // 第二组：匹配的文件。
        if (!files.isEmpty()) {
            LinearLayout g = card();
            int icon = "ipsw".equals(filter) ? PURPLE : GREEN;
            String mark = "ipsw".equals(filter) ? "I" : "A";
            for (File f : files) addRow(g, f, 0, f.getName(),
                    Formatter.formatFileSize(this, f.length()), icon, mark, false, false);
            list.addView(g);
        }
        if (dirs.isEmpty() && files.isEmpty() && isRoot(dir))
            list.addView(infoCard("此目录没有可选项", "把 " + filter.toUpperCase(Locale.ROOT)
                    + " 文件放到 /sdcard 后再来"));
    }

    /** 白色圆角分组卡片。 */
    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, dp(14), SEPARATOR, dp(1)));
        c.setPadding(0, 0, 0, 0);
        if (Build.VERSION.SDK_INT >= 21) {
            c.setClipToOutline(true);
            c.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(14);
        c.setLayoutParams(lp);
        return c;
    }

    /** 一组里第一行之前的分隔线计数，用来给 addRow 判断是否画线。 */
    private void addRow(LinearLayout card, File f, int unused, String name, String sub,
                        int iconBg, String mark, boolean isDir, boolean isUp) {
        if (card.getChildCount() > 0) divider(card);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        StateListDrawable rowBg = new StateListDrawable();
        rowBg.addState(new int[]{android.R.attr.state_pressed}, round(PRESSED, 0, 0, 0));
        rowBg.addState(new int[]{}, round(Color.TRANSPARENT, 0, 0, 0));
        row.setBackground(rowBg);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(54)));

        TextView badge = new TextView(this);
        badge.setText(mark);
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, "↩".equals(mark) ? 18 : ("▸".equals(mark) ? 16 : 15));
        badge.setTypeface(Typeface.DEFAULT_BOLD, Typeface.ITALIC);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(round(iconBg, dp(7), 0, 0));
        badge.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
        row.addView(badge);

        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = dp(12);
        txt.setLayoutParams(tlp);
        TextView n = new TextView(this);
        n.setText(name);
        n.setTextColor(LABEL);
        n.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        n.setTypeface(Typeface.DEFAULT_BOLD);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        txt.addView(n);
        if (sub != null) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextColor(SECONDARY);
            s.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            s.setSingleLine(true);
            txt.addView(s);
        }
        row.addView(txt);

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24);
        arrow.setTextColor(CHEVRON);
        arrow.setPadding(dp(8), 0, 0, 0);
        row.addView(arrow);

        final File target = f;
        final boolean up = isUp, dir = isDir;
        row.setOnClickListener(v -> {
            if (dir) browse(up ? current.getParentFile() : target);
            else confirm(target);
        });
        card.addView(row);
    }

    private void divider(LinearLayout card) {
        View d = new View(this);
        d.setBackgroundColor(SEPARATOR);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 1);
        lp.leftMargin = dp(54);
        d.setLayoutParams(lp);
        card.addView(d);
    }

    private LinearLayout infoCard(String title, String sub) {
        LinearLayout c = card();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(20), dp(16), dp(20));
        TextView a = new TextView(this);
        a.setText(title);
        a.setTextColor(LABEL);
        a.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        a.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(a);
        TextView b = new TextView(this);
        b.setText(sub);
        b.setTextColor(SECONDARY);
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        b.setPadding(0, dp(4), 0, 0);
        box.addView(b);
        c.addView(box);
        return c;
    }

    private void confirm(File f) {
        boolean ipsw = "ipsw".equals(filter);
        new AlertDialog.Builder(this, R.style.Idroid_Dialog)
            .setTitle(ipsw ? "安装固件" : "安装 IPA")
            .setMessage(ipsw
                    ? "使用 " + f.getName() + " 安装 iOS 固件？\n\n固件将从本地读取并安装到设备。"
                    : "安装 " + f.getName() + " ？\n\nIPA 会先加入安装队列，启动 iDroid 后自动安装。")
            .setPositiveButton(ipsw ? "选择" : "安装", (d, w) -> {
                Intent r = new Intent();
                r.putExtra(EXTRA_PATH, f.getAbsolutePath());
                setResult(RESULT_OK, r);
                finish();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private GradientDrawable round(int color, float radius, int stroke, int w) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(radius);
        g.setColor(color);
        if (w > 0) g.setStroke(w, stroke);
        return g;
    }

    private GradientDrawable round(int color, float radius) {
        return round(color, radius, 0, 0);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }
}
