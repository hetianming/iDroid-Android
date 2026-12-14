// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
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
 * In-app file browser for picking a decrypted IPA. iOS-look, no system file picker:
 * walks directories with the File API. Needs all-files access on Android 11+.
 */
public final class FileBrowserActivity extends Activity {
    public static final String EXTRA_PATH = "path";
    private static final int REQ_MANAGE = 2001, REQ_READ = 2002;
    private static final int BLUE = 0xFF007AFF, RED = 0xFFFF3B30;
    private static final int GRAY_BG = 0xFFF2F2F7, CARD = 0xFFFFFFFF;
    private static final int LABEL = 0xFF1C1C1E, SECONDARY = 0xFF8E8E93, SEPARATOR = 0xFFE5E5EA;

    private File current;
    private LinearLayout list;
    private TextView pathText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 23) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            getWindow().setStatusBarColor(CARD);
            getWindow().setNavigationBarColor(CARD);
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(GRAY_BG);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(CARD);
        nav.setPadding(dp(16), dp(14), dp(16), dp(14));
        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextColor(BLUE);
        back.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        back.setOnClickListener(v -> goUp());
        nav.addView(back, new LinearLayout.LayoutParams(-2, -2));
        pathText = new TextView(this);
        pathText.setTextColor(LABEL);
        pathText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        pathText.setGravity(Gravity.CENTER);
        pathText.setSingleLine(true);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -2, 1f);
        plp.leftMargin = dp(12); plp.rightMargin = dp(12);
        pathText.setLayoutParams(plp);
        nav.addView(pathText);
        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextColor(SECONDARY);
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        cancel.setOnClickListener(v -> finish());
        nav.addView(cancel, new LinearLayout.LayoutParams(-2, -2));
        root.addView(nav);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(GRAY_BG);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackgroundColor(GRAY_BG);
        scroll.addView(list, new LinearLayout.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1, 1f));

        TextView tip = new TextView(this);
        tip.setText("仅显示文件夹与 IPA 文件 · 点击 IPA 安装");
        tip.setTextColor(SECONDARY);
        tip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, dp(8), 0, dp(10));
        root.addView(tip, new LinearLayout.LayoutParams(-1, -2));

        setContentView(root);

        if (!hasStorage()) requestStorage();
        else browse(Environment.getExternalStorageDirectory());
    }

    private boolean hasStorage() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestStorage() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivityForResult(i, REQ_MANAGE);
            } catch (Exception e) {
                toast("请在系统设置中允许“所有文件访问”");
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_READ);
        } else browse(Environment.getExternalStorageDirectory());
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_MANAGE && hasStorage()) browse(Environment.getExternalStorageDirectory());
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == REQ_READ && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
            browse(Environment.getExternalStorageDirectory());
    }

    @Override
    public void onBackPressed() {
        if (current != null && current.getParentFile() != null) goUp();
        else finish();
    }

    private void goUp() {
        if (current == null || current.getParentFile() == null) { finish(); return; }
        browse(current.getParentFile());
    }

    private void browse(File dir) {
        current = dir;
        pathText.setText(dir.getAbsolutePath());
        list.removeAllViews();
        File[] all = dir.listFiles();
        if (all == null) {
            TextView t = new TextView(this);
            t.setText("无法读取此目录");
            t.setTextColor(SECONDARY);
            t.setPadding(dp(16), dp(16), dp(16), dp(16));
            list.addView(t);
            return;
        }
        List<File> dirs = new ArrayList<>(), files = new ArrayList<>();
        for (File f : all) {
            if (f.isDirectory()) dirs.add(f);
            else if (f.getName().toLowerCase(Locale.ROOT).endsWith(".ipa")) files.add(f);
        }
        Comparator<File> byName = Comparator.comparing(f -> f.getName().toLowerCase(Locale.ROOT));
        dirs.sort(byName); files.sort(byName);
        if (current.getParentFile() != null) addRow(null, true, true);
        for (File d : dirs) addRow(d, true, false);
        for (File f : files) addRow(f, false, false);
        if (dirs.isEmpty() && files.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("（空目录）");
            t.setTextColor(SECONDARY);
            t.setPadding(dp(16), dp(16), dp(16), dp(16));
            list.addView(t);
        }
    }

    private void addRow(File f, boolean isDir, boolean isUp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(CARD);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView badge = new TextView(this);
        badge.setText(isDir ? "▸" : "IPA");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, isDir ? 16 : 10);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(round(isDir ? BLUE : RED, dp(8)));
        int bs = dp(34);
        badge.setLayoutParams(new LinearLayout.LayoutParams(bs, bs));
        row.addView(badge);
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = dp(12);
        txt.setLayoutParams(tlp);
        TextView n = new TextView(this);
        n.setText(isUp ? "返回上级 ···" : f.getName());
        n.setTextColor(LABEL);
        n.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        n.setSingleLine(true);
        txt.addView(n);
        if (!isDir) {
            TextView s = new TextView(this);
            s.setText(Formatter.formatFileSize(this, f.length()));
            s.setTextColor(SECONDARY);
            s.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            txt.addView(s);
        }
        row.addView(txt);
        final File file = f;
        final boolean up = isUp, dir = isDir;
        row.setOnClickListener(v -> {
            if (dir) browse(up ? current.getParentFile() : file);
            else confirm(file);
        });
        list.addView(row);
        View sep = new View(this);
        sep.setBackgroundColor(SEPARATOR);
        list.addView(sep, new LinearLayout.LayoutParams(-1, 1));
    }

    private void confirm(File f) {
        new AlertDialog.Builder(this)
            .setTitle("安装 IPA")
            .setMessage("安装 " + f.getName() + " ？\n\nIPA 会先加入安装队列，启动 iDroid 后自动安装。")
            .setPositiveButton("安装", (d, w) -> {
                Intent r = new Intent();
                r.putExtra(EXTRA_PATH, f.getAbsolutePath());
                setResult(RESULT_OK, r);
                finish();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private GradientDrawable round(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(radius);
        g.setColor(color);
        return g;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
