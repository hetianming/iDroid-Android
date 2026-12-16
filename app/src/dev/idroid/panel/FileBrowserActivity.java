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
import android.widget.ImageView;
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

    // 语义色：按 uiMode 取，跟随系统浅色/深色。
    private int BLUE, GRAY_BG, CARD, LABEL, SECONDARY, SEPARATOR, PRESSED, CHEVRON;

    /** 读取当前 UI 模式下的语义色（values / values-night）。 */
    private void palette() {
        BLUE = getColor(R.color.home_blue);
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
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppLanguage.wrap(base));
    }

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
            title = getString("ipsw".equals(filter) ? R.string.custom_pick_ipsw : R.string.custom_pick_ipa);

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
        cancel.setText(getString(R.string.custom_cancel));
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
        spacer.setText(getString(R.string.custom_cancel));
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
        tip.setText(getString(R.string.custom_tip_files, filter.toUpperCase(Locale.ROOT)));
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
        // 语言切换后语言变更后重建本界面，确保所有文案用新语言Resources。
        if (!isFinishing() && AppLanguage.needsRefresh(this)) {
            recreate();
            return;
        }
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
            list.addView(infoCard(getString(R.string.custom_cannot_read_dir), getString(R.string.custom_grant_all_files)));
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
            if (!isRoot(dir)) addRow(g, null, getString(R.string.custom_parent_dir), dir.getParentFile().getAbsolutePath(),
                    R.drawable.ic_folder, true, true);
            for (File d : dirs) addRow(g, d, d.getName(), null, R.drawable.ic_folder, true, false);
            list.addView(g);
        }
        // 第二组：匹配的文件。
        if (!files.isEmpty()) {
            LinearLayout g = card();
            for (File f : files) addRow(g, f, f.getName(),
                    Formatter.formatFileSize(this, f.length()), R.drawable.ic_file, false, false);
            list.addView(g);
        }
        if (dirs.isEmpty() && files.isEmpty() && isRoot(dir))
            list.addView(infoCard(getString(R.string.custom_no_items), getString(R.string.custom_put_files_hint,
                    filter.toUpperCase(Locale.ROOT))));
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
    private void addRow(LinearLayout card, File f, String name, String sub,
                        int iconRes, boolean isDir, boolean isUp) {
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

        // 文件夹/文件图标：Material 风格真实图标，不再用彩色方块 + 文字符号。
        ImageView badge = new ImageView(this);
        badge.setImageResource(iconRes);
        badge.setLayoutParams(new LinearLayout.LayoutParams(dp(28), dp(28)));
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
            .setTitle(getString(ipsw ? R.string.custom_install_firmware : R.string.custom_install_ipa_simple))
            .setMessage(ipsw
                    ? getString(R.string.custom_firmware_confirm, f.getName())
                    : getString(R.string.custom_ipa_confirm, f.getName()))
            .setPositiveButton(getString(ipsw ? R.string.custom_select : R.string.custom_install), (d, w) -> {
                Intent r = new Intent();
                r.putExtra(EXTRA_PATH, f.getAbsolutePath());
                setResult(RESULT_OK, r);
                finish();
            })
            .setNegativeButton(getString(R.string.custom_cancel), null)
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
