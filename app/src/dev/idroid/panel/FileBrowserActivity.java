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
    /** [系统文件选择] ACTION_OPEN_DOCUMENT 的请求码。 */
    private static final int REQ_SYSTEM_FILE = 909;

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
    /** [延迟修复] 后台列目录的竞态令牌：快速连续切换目录时，丢弃过期结果。 */
    private int browseToken = 0;
    /** [root 提示] 最近一次列目录时 root 是否可用，用来区分“真空目录”和“没 root 读不到”。 */
    private volatile boolean rootOk = true;
    /** [无root修复] 最近一次列目录时是否持有“所有文件访问”权限（无root时靠它读 /sdcard）。 */
    private volatile boolean allFilesOk = false;
    /** [无root修复] 是否刚跳去设置页授权，返回后需自动重新列目录。 */
    private boolean pendingPermRefresh = false;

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

        // [系统文件选择] 无 root / scoped storage 下内建管理器读不到外部下载的文件，
        // 提供系统文件选择器入口（content Uri，无需权限，能选任意来源）。
        TextView systemPick = new TextView(this);
        systemPick.setText(getString(R.string.custom_open_system));
        systemPick.setTextColor(BLUE);
        systemPick.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        systemPick.setGravity(Gravity.CENTER);
        systemPick.setPadding(dp(12), dp(12), dp(12), dp(4));
        systemPick.setOnClickListener(v -> openSystemPicker());
        rootView.addView(systemPick, new LinearLayout.LayoutParams(-1, -2));

        TextView tip = new TextView(this);
        tip.setText(getString(R.string.custom_tip_files, filter.toUpperCase(Locale.ROOT)) + "\n"
                + getString(R.string.custom_open_system_hint));
        tip.setTextColor(SECONDARY);
        tip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(4), 0, dp(14));
        rootView.addView(tip, new LinearLayout.LayoutParams(-1, -2));

        setContentView(rootView);

        // [闪退修复] 绝不在这里改 MANAGE_EXTERNAL_STORAGE：Android 12+ 会因权限状态变化
        // 立即 SIGKILL 进程（logcat: signal 9 Killed，与首页秒退同一个根因）。iDroid 本就跑在
        // root 环境，直接用 root shell 列目录即可，无需任何运行时存储权限。
        browse(root);
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0); // [延迟修复] 返回首页去掉 ColorOS 关闭窗口动画
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 语言切换后语言变更后重建本界面，确保所有文案用新语言Resources。
        if (!isFinishing() && AppLanguage.needsRefresh(this)) {
            recreate();
            return;
        }
        // [无root修复] 从“所有文件访问”设置页返回后，若已授权则自动重新列目录。
        if (pendingPermRefresh) {
            pendingPermRefresh = false;
            browse(current == null ? root : current);
            return;
        }
        // 从系统设置页返回后直接进入目录（root 读取，不依赖存储权限状态）。
        if (current == null) browse(root);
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

    /** root 列目录得到的条目：路径 + 是否目录 + 字节数（都不经过 Java File API 的权限检查）。 */
    private static final class Entry {
        final File file;
        final boolean dir;
        final long size;
        Entry(File file, boolean dir, long size) { this.file = file; this.dir = dir; this.size = size; }
    }

    /**
     * [闪退修复] 用 root shell 列目录，完全绕开 scoped storage 与 MANAGE_EXTERNAL_STORAGE。
     * targetSdk 37 下普通 Java 的 File.listFiles()/isDirectory()/length() 读不到 /sdcard，
     * 且用 appops 改 MANAGE_EXTERNAL_STORAGE 会让 Android 12+ 立即强杀进程。iDroid 本就跑在
     * root 环境，这是唯一稳妥且不会触发权限变化的读取方式。
     *
     * 一次 shell 调用输出所有条目：每行 "类型<TAB>字节数<TAB>绝对路径"。类型 d=目录, f=文件。
     */
    private List<Entry> listViaRoot(File dir) {
        List<Entry> out = new ArrayList<>();
        // [延迟修复] 用一次 stat 批量拿到所有条目的类型/大小/路径。
        // 旧做法在 for 循环里对每个文件各跑一次 stat（N 次 fork/exec，/sdcard 根目录
        // 几十个条目就是几十次进程创建），这是列表要等约 2 秒才出现的真正原因。
        // 现在全部交给单次 stat，几十个条目一次调用完成，通常几十毫秒级。
        // 用 %A 权限串（如 drwxr-xr-x，首字符 d=目录）+ 空格分隔 + %n 路径放最后。
        // 不用 %F/\t：部分 toybox 的 stat 不解释 '\t' 转义，会输出字面量导致解析失败。
        // 路径作为剩余整段读取，文件名含空格也不受影响。
        String q = "'" + RootShell.shEscape(dir.getAbsolutePath()) + "'";
        String script = "stat -c '%A %s %n' " + q + "/* " + q + "/.[!.]* " + q + "/..?* 2>/dev/null";
        RootShell.ShellResult r = RootShell.exec(script, 8000);
        if (r.stdout != null) {
            for (String line : r.stdout.split("\n")) {
                if (line.isEmpty()) continue;
                int sp1 = line.indexOf(' ');
                if (sp1 < 1) continue;
                int sp2 = line.indexOf(' ', sp1 + 1);
                if (sp2 < 0) continue;
                String perm = line.substring(0, sp1);
                boolean dirEntry = perm.charAt(0) == 'd';
                long size;
                try { size = Long.parseLong(line.substring(sp1 + 1, sp2).trim()); }
                catch (NumberFormatException ignored) { size = 0; }
                String abs = line.substring(sp2 + 1).trim();
                if (abs.isEmpty()) continue;
                out.add(new Entry(new File(abs), dirEntry, size));
            }
        }
        // 兼容性兜底：若批量 stat 的输出格式与预期不符导致一条都没解析到，
        // 退回逐个 stat 的稳妥方式，宁可慢一点也绝不白屏。
        if (out.isEmpty()) {
            String path = RootShell.shEscape(dir.getAbsolutePath());
            String legacy = "for x in " + path + "/* " + path + "/.[!.]* " + path + "/..?*; do "
                    + "[ -e \"$x\" ] || continue; "
                    + "if [ -d \"$x\" ]; then t=d; else t=f; fi; "
                    + "s=$(stat -c %s \"$x\" 2>/dev/null || echo 0); "
                    + "printf '%s\\t%s\\t%s\\n' \"$t\" \"$s\" \"$x\"; done";
            RootShell.ShellResult lr = RootShell.exec(legacy, 8000);
            if (lr.stdout != null) {
                for (String line : lr.stdout.split("\n")) {
                    int p1 = line.indexOf('\t');
                    if (p1 < 0) continue;
                    int p2 = line.indexOf('\t', p1 + 1);
                    if (p2 < 0) continue;
                    boolean dirEntry = "d".equals(line.substring(0, p1));
                    long size;
                    try { size = Long.parseLong(line.substring(p1 + 1, p2).trim()); }
                    catch (NumberFormatException ignored) { size = 0; }
                    String abs = line.substring(p2 + 1).trim();
                    if (abs.isEmpty()) continue;
                    out.add(new Entry(new File(abs), dirEntry, size));
                }
            }
        }
        return out;
    }

    /**
     * [无 root 兜底] 用普通 Java File API 列目录：不申请权限、不碰 appops（避免 Android 12+
     * 因权限状态变化 SIGKILL），仅在系统已授予存储权限或目录本就可见时能读到。root 列目录
     * 失败时作为最后一次尝试，成功则用户无需 root 也能挑文件。
     */
    private List<Entry> listViaJava(File dir) {
        List<Entry> out = new ArrayList<>();
        File[] children = dir.listFiles();
        if (children == null) return out;
        for (File f : children) {
            out.add(new Entry(f, f.isDirectory(), f.isFile() ? f.length() : 0));
        }
        return out;
    }

    private void browse(File dir) {
        current = dir;
        pathText.setText(dir.getAbsolutePath());
        list.removeAllViews();
        final int token = ++browseToken;
        // [延迟修复] root shell 列目录（新建 su 进程 + 逐文件 stat）放到后台线程，
        // 不再阻塞主线程；否则每次进入/切换目录都会卡顿一下。
        new Thread(() -> {
            final boolean hasRoot = RootShell.available(3000);
            // [无root修复] 参考 Linux-Dsu：无 root 时若能拿到“所有文件访问”权限，
            // app 进程用 Java File API 就能直接读写 /sdcard（scoped storage 豁免）。
            final boolean grant = hasRoot || StoragePermission.has(this);
            List<Entry> all = hasRoot ? listViaRoot(dir) : new ArrayList<>();
            // root 不可用或没读出东西时，用普通 Java API 兜底（无副作用、不申请权限）。
            // 有“所有文件访问”权限时，Java API 这条路径才是无 root 设备的真正读取方式。
            if (all.isEmpty() && grant) all = listViaJava(dir);
            final List<Entry> dirs = new ArrayList<>(), files = new ArrayList<>();
            for (Entry e : all) {
                // [custom] 隐藏文件/文件夹（以 . 开头，如 .7934039a/.csj）一律不显示，
                // 避免缓存/配置目录干扰用户选择 IPSW/IPA。root 与 Java 两条读取路径统一在此过滤。
                String name = e.file.getName();
                if (name.startsWith(".")) continue;
                if (e.dir) dirs.add(e);
                else if (name.toLowerCase(Locale.ROOT).endsWith("." + filter)) files.add(e);
            }
            Comparator<Entry> byName = Comparator.comparing(e -> e.file.getName().toLowerCase(Locale.ROOT));
            dirs.sort(byName); files.sort(byName);
            runOnUiThread(() -> {
                if (isFinishing() || token != browseToken) return; // 过期/已销毁，丢弃
                rootOk = hasRoot;
                allFilesOk = grant;
                renderList(dir, dirs, files);
            });
        }, "file-browse").start();
    }

    /** 在主线程把分类好的目录项渲染成列表。 */
    private void renderList(File dir, List<Entry> dirs, List<Entry> files) {
        // 第一组：返回上级（非根目录时）+ 文件夹。
        if (!dirs.isEmpty() || !isRoot(dir)) {
            LinearLayout g = card();
            if (!isRoot(dir)) addRow(g, null, getString(R.string.custom_parent_dir), dir.getParentFile().getAbsolutePath(),
                    R.drawable.ic_folder, true, true);
            for (Entry d : dirs) addRow(g, d.file, d.file.getName(), null, R.drawable.ic_folder, true, false);
            list.addView(g);
        }
        // 第二组：匹配的文件。
        if (!files.isEmpty()) {
            LinearLayout g = card();
            for (Entry f : files) addRow(g, f.file, f.file.getName(),
                    Formatter.formatFileSize(this, f.size), R.drawable.ic_file, false, false);
            list.addView(g);
        }
        if (dirs.isEmpty() && files.isEmpty() && isRoot(dir)) {
            // [无root修复] 参考 Linux-Dsu：无 ROOT 又没有“所有文件访问”权限时，
            // 正确引导去系统设置页授权（授权后 Java File API 即可读 /sdcard），
            // 而不是误导用户去开 ROOT。有 root 或已授权时仍按“空目录”处理。
            if (!rootOk && !allFilesOk) {
                LinearLayout c = card();
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(16), dp(20), dp(16), dp(20));
                TextView a = new TextView(this);
                a.setText(getString(R.string.custom_grant_all_files));
                a.setTextColor(LABEL);
                a.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
                a.setTypeface(Typeface.DEFAULT_BOLD);
                box.addView(a);
                TextView b = new TextView(this);
                b.setText(getString(R.string.custom_grant_all_files_detail, filter.toUpperCase(Locale.ROOT)));
                b.setTextColor(SECONDARY);
                b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
                b.setPadding(0, dp(4), 0, 0);
                box.addView(b);
                c.addView(box);
                list.addView(c);
                // 去系统设置页开启“所有文件访问”，返回后自动重新列目录。
                LinearLayout action = card();
                TextView go = new TextView(this);
                go.setText(getString(R.string.custom_go_settings));
                go.setTextColor(BLUE);
                go.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
                go.setPadding(dp(16), dp(14), dp(16), dp(14));
                go.setOnClickListener(v -> {
                    pendingPermRefresh = true;
                    StoragePermission.openSettings(this);
                });
                action.addView(go);
                divider(action);
                TextView retry = new TextView(this);
                retry.setText(getString(R.string.retry));
                retry.setTextColor(BLUE);
                retry.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
                retry.setPadding(dp(16), dp(14), dp(16), dp(14));
                retry.setOnClickListener(v -> browse(root));
                action.addView(retry);
                list.addView(action);
            } else {
                list.addView(infoCard(getString(R.string.custom_no_items), getString(R.string.custom_put_files_hint,
                        filter.toUpperCase(Locale.ROOT))));
            }
        }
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

    /** [系统文件选择] 用系统文件选择器挑任意来源的 IPSW/IPA，绕开 scoped storage 限制。 */
    private void openSystemPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            // 尽量按扩展名过滤，但保留 */* 以便用户切换；MIME 类型因 ROM/来源而异，不强求。
            String[] mime = "ipsw".equals(filter)
                    ? new String[]{"application/zip", "application/octet-stream", "*/*"}
                    : new String[]{"application/zip", "application/octet-stream", "*/*"};
            intent.putExtra(Intent.EXTRA_MIME_TYPES, mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQ_SYSTEM_FILE);
        } catch (Exception e) {
            toast(getString(R.string.custom_cannot_read_dir));
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQ_SYSTEM_FILE || result != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        // 持久化读取权限，避免调用方（service / installer）拿不到Uri授权。
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
        Intent r = new Intent();
        r.setData(uri);
        r.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        setResult(RESULT_OK, r);  // 调用方按 data.getData() 处理（IPSW/IPA 均已支持 Uri）
        finish();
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
