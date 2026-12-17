// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * [本地定制] IPA 商店的下载管理页：iOS 分组列表风格，替换原先的系统 AlertDialog。
 * 顶部实时汇总「正在下载数 + 总速度」，下面按「进行中 / 已完成」分组，
 * 每行可取消、失败可重试，底部清除已完成。数据来自下载服务的广播 + 本地历史。
 */
public final class DownloadsActivity extends Activity {
    private int BLUE, GRAY_BG, CARD, LABEL, SECONDARY, GREEN, RED, CHIP_BG;
    private boolean night;

    private final List<StoreDownloadService.TaskView> tasks = new ArrayList<>();
    private LinearLayout listBox, emptyBox;
    private TextView statCount, statSpeed;
    private boolean registered = false;
    private final android.os.Handler poll = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            // 广播兜底：直接读服务写入的实时快照，确保进度/速度持续刷新
            try {
                String json = getSharedPreferences(StoreDownloadService.PREFS, MODE_PRIVATE)
                        .getString(StoreDownloadService.KEY_TASKS, "");
                parse(json);
                render();
            } catch (Exception ignored) { }
            poll.postDelayed(this, 600);
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!StoreDownloadService.ACTION_STATE.equals(i.getAction())) return;
            parse(i.getStringExtra("tasks"));
            render();
        }
    };

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.wrap(base));
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0); // [延迟修复] 返回去掉 ColorOS 关闭窗口动画
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        palette();
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            if (!night) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(GRAY_BG);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Backdrop.make(this, GRAY_BG));

        // 顶栏
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(44), dp(16), dp(6));
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 34);
        back.setTextColor(BLUE);
        back.setPadding(0, 0, dp(10), 0);
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText(getString(R.string.custom_store_dl_manager));
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 22);
        title.setTextColor(LABEL);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        bar.addView(title);
        root.addView(bar);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(10), dp(16), dp(24));

        // 统计卡片
        LinearLayout stat = new LinearLayout(this);
        stat.setOrientation(LinearLayout.HORIZONTAL);
        stat.setGravity(Gravity.CENTER_VERTICAL);
        stat.setBackground(round(CARD, dp(16), 0, 0));
        stat.setPadding(dp(18), dp(18), dp(18), dp(18));
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        statCount = new TextView(this);
        statCount.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 30);
        statCount.setTextColor(BLUE);
        statCount.setTypeface(Typeface.DEFAULT_BOLD);
        TextView cap = new TextView(this);
        cap.setText(getString(R.string.custom_store_dl_stat_sub));
        cap.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12);
        cap.setTextColor(SECONDARY);
        left.addView(statCount);
        left.addView(cap);
        stat.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));
        statSpeed = new TextView(this);
        statSpeed.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20);
        statSpeed.setTextColor(LABEL);
        statSpeed.setTypeface(Typeface.DEFAULT_BOLD);
        statSpeed.setGravity(Gravity.END);
        stat.addView(statSpeed);
        content.addView(stat, new LinearLayout.LayoutParams(-1, -2, 0));

        // 列表容器 + 空状态
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(listBox, new LinearLayout.LayoutParams(-1, -2, 0));

        emptyBox = new LinearLayout(this);
        emptyBox.setOrientation(LinearLayout.VERTICAL);
        emptyBox.setGravity(Gravity.CENTER);
        emptyBox.setPadding(dp(16), dp(56), dp(16), dp(56));
        TextView eg = new TextView(this);
        eg.setText("⇩");
        eg.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 46);
        eg.setTextColor(CHIP_BG);
        eg.setGravity(Gravity.CENTER);
        TextView et = new TextView(this);
        et.setText(getString(R.string.custom_store_dl_empty));
        et.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 15);
        et.setTextColor(SECONDARY);
        et.setGravity(Gravity.CENTER);
        et.setPadding(0, dp(10), 0, dp(20));
        TextView go = new TextView(this);
        go.setText(getString(R.string.custom_store_dl_go_store));
        go.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14);
        go.setTextColor(Color.WHITE);
        go.setTypeface(Typeface.DEFAULT_BOLD);
        go.setBackground(round(BLUE, dp(20), 0, 0));
        go.setPadding(dp(24), dp(10), dp(24), dp(10));
        go.setOnClickListener(v -> finish());
        emptyBox.addView(eg);
        emptyBox.addView(et);
        emptyBox.addView(go);
        content.addView(emptyBox, new LinearLayout.LayoutParams(-1, -2, 0));

        // 底部操作
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(18), 0, 0);
        TextView clear = new TextView(this);
        clear.setText(getString(R.string.custom_store_dl_clear));
        clear.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14);
        clear.setTextColor(SECONDARY);
        clear.setGravity(Gravity.CENTER);
        clear.setBackground(round(CHIP_BG, dp(12), 0, 0));
        clear.setPadding(dp(12), dp(12), dp(12), dp(12));
        clear.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        clear.setOnClickListener(v -> {
            Intent c = new Intent(this, StoreDownloadService.class);
            c.setAction(StoreDownloadService.ACTION_CLEAR);
            startService(c);
            new android.os.Handler().postDelayed(this::query, 300);
        });
        actions.addView(clear);
        content.addView(actions);

        sv.addView(content, new ScrollView.LayoutParams(-1, -1));
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        setContentView(root);

        restore();
        query();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!registered) {
            try {
                registerReceiver(receiver, new IntentFilter(StoreDownloadService.ACTION_STATE));
                registered = true;
            } catch (Exception ignored) { }
        }
        query();
        poll.removeCallbacks(pollTask);
        poll.post(pollTask);
    }

    @Override
    protected void onStop() {
        poll.removeCallbacks(pollTask);
        if (registered) {
            try { unregisterReceiver(receiver); } catch (Exception ignored) { }
            registered = false;
        }
        super.onStop();
    }

    private void query() {
        try {
            Intent q = new Intent(this, StoreDownloadService.class);
            q.setAction(StoreDownloadService.ACTION_QUERY);
            startService(q);
        } catch (Exception ignored) { }
    }

    private void restore() {
        try {
            String json = getSharedPreferences(StoreDownloadService.PREFS, MODE_PRIVATE)
                    .getString(StoreDownloadService.KEY_TASKS, "");
            parse(json);
            render();
        } catch (Exception ignored) { }
    }

    private void parse(String json) {
        if (json == null) return;
        try {
            JSONArray arr = new JSONArray(json);
            tasks.clear();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                tasks.add(new StoreDownloadService.TaskView(
                        o.optString("id", ""), o.optString("name", ""),
                        o.optString("url", ""), o.optString("version", ""),
                        o.optString("phase", ""), o.optString("phaseMsg", ""),
                        o.optInt("percent", 0), o.optLong("speed", 0)));
            }
        } catch (Exception ignored) { }
    }

    private void render() {
        // 统计
        int active = 0;
        long speed = 0;
        for (StoreDownloadService.TaskView t : tasks) if (t.active()) { active++; speed += t.speed; }
        statCount.setText(active + "");
        statSpeed.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20);
        if (active > 0) {
            statSpeed.setTextColor(LABEL);
            statSpeed.setText(speed > 0 ? formatSpeed(speed) : getString(R.string.custom_store_dl_starting));
        } else {
            statSpeed.setTextColor(SECONDARY);
            statSpeed.setText("—");
        }

        listBox.removeAllViews();
        boolean any = !tasks.isEmpty();
        emptyBox.setVisibility(any ? View.GONE : View.VISIBLE);
        listBox.setVisibility(any ? View.VISIBLE : View.GONE);

        // 进行中
        List<StoreDownloadService.TaskView> act = new ArrayList<>(), fin = new ArrayList<>();
        for (StoreDownloadService.TaskView t : tasks) (t.active() ? act : fin).add(t);
        if (!act.isEmpty()) {
            listBox.addView(section(getString(R.string.custom_store_dl_section_active)));
            for (StoreDownloadService.TaskView t : act) listBox.addView(row(t));
        }
        if (!fin.isEmpty()) {
            listBox.addView(section(getString(R.string.custom_store_dl_section_done)));
            for (StoreDownloadService.TaskView t : fin) listBox.addView(row(t));
        }
    }

    private View section(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13);
        tv.setTextColor(SECONDARY);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(4), dp(16), dp(4), dp(8));
        return tv;
    }

    private View row(StoreDownloadService.TaskView t) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(round(CARD, dp(14), 0, 0));
        card.setPadding(dp(14), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        // 状态图标
        TextView ico = new TextView(this);
        String glyph;
        int ic;
        if (t.done()) { glyph = "✓"; ic = GREEN; }
        else if (t.failed()) { glyph = "!"; ic = RED; }
        else if ("canceled".equals(t.phase)) { glyph = "×"; ic = SECONDARY; }
        else { glyph = "⇩"; ic = BLUE; }
        ico.setText(glyph);
        ico.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 18);
        ico.setTextColor(Color.WHITE);
        ico.setTypeface(Typeface.DEFAULT_BOLD);
        ico.setGravity(Gravity.CENTER);
        ico.setBackground(round(ic, dp(18), 0, 0));
        ico.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        card.addView(ico);

        // 中间文字
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        mid.setPadding(dp(12), 0, dp(8), 0);
        TextView name = new TextView(this);
        name.setText(t.name);
        name.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 15);
        name.setTextColor(LABEL);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        mid.addView(name);

        String sub;
        if (t.active()) {
            sub = t.percent + "%" + (t.speed > 0 ? "  ·  " + formatSpeed(t.speed) : "");
        } else sub = t.phaseMsg;
        TextView subv = new TextView(this);
        subv.setText(sub);
        subv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12);
        subv.setTextColor(SECONDARY);
        subv.setSingleLine(true);
        mid.addView(subv);
        if (t.active()) {
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgress(t.percent);
            pb.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(5)));
            pb.setPadding(0, dp(4), 0, 0);
            mid.addView(pb);
        }
        card.addView(mid);

        // 操作按钮
        TextView act = new TextView(this);
        if (t.active()) {
            act.setText(getString(R.string.custom_store_dl_cancel));
            act.setTextColor(RED);
            act.setBackground(round(CHIP_BG, dp(14), 0, 0));
            act.setOnClickListener(v -> {
                Intent c = new Intent(this, StoreDownloadService.class);
                c.setAction(StoreDownloadService.ACTION_CANCEL);
                c.putExtra(StoreDownloadService.EXTRA_ID, t.id);
                startService(c);
                new android.os.Handler().postDelayed(this::query, 300);
            });
        } else if (t.failed() && t.url != null && !t.url.isEmpty()) {
            act.setText(getString(R.string.custom_store_dl_retry));
            act.setTextColor(BLUE);
            act.setBackground(round(CHIP_BG, dp(14), 0, 0));
            act.setOnClickListener(v -> {
                Intent c = new Intent(this, StoreDownloadService.class);
                c.setAction(StoreDownloadService.ACTION_START);
                c.putExtra(StoreDownloadService.EXTRA_NAME, t.name);
                c.putExtra(StoreDownloadService.EXTRA_URL, t.url);
                c.putExtra(StoreDownloadService.EXTRA_VERSION, t.version);
                startService(c);
                new android.os.Handler().postDelayed(this::query, 300);
            });
        } else {
            act.setText("");
        }
        act.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12);
        act.setTypeface(Typeface.DEFAULT_BOLD);
        act.setGravity(Gravity.CENTER);
        act.setPadding(dp(12), dp(8), dp(12), dp(8));
        card.addView(act);
        return card;
    }

    private static String formatSpeed(long bps) {
        if (bps >= 1024 * 1024) return String.format(Locale.ROOT, "%.1fM/s", bps / 1048576.0);
        return String.format(Locale.ROOT, "%dK/s", bps / 1024);
    }

    private void palette() {
        night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        BLUE = getColor(R.color.home_blue);
        GREEN = getColor(R.color.home_green);
        GRAY_BG = getColor(R.color.bg);
        CARD = getColor(R.color.card);
        LABEL = getColor(R.color.home_label);
        SECONDARY = getColor(R.color.home_secondary);
        RED = Color.parseColor("#FF453A");
        CHIP_BG = night ? 0x22FFFFFF : 0x12000000;
    }

    private GradientDrawable round(int color, float radius, int stroke, int w) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        if (stroke > 0) d.setStroke(w, stroke);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
