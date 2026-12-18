// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * [本地定制] 第三方 IPA 软件商店（方案A：应用商店卡片布局）。
 *
 * <p>4 个内置源 + 自定义源并行拉取、去重后合并成一个应用列表，按本地关键词启发式分类
 * （游戏/工具/社交/影音/系统/其他），支持搜索、分类标签、底部导航。应用行采用
 * 「大图标 + 名称 + ★评分 + 大小 + 简介 + 安装按钮」卡片式布局。IPA 由源站签名，
 * 下载后交给 {@link Installer#installLocal} 装进客体 iOS，无需用户自己的 Apple ID。</p>
 */
public final class StoreActivity extends Activity {
    private static final String TAG = "StoreActivity";

    private static final String[][] BUILTIN_SOURCES = {
            {"AltStore 官方源", "https://apps.altstore.io"},
            {"SideStore 社区源", "https://community-apps.sidestore.io/sidecommunity.json"},
            {"AltGallery", "https://raw.githubusercontent.com/bebound/AltGallery/refs/heads/master/all-apps.json"},
            {"OwO Repo（微信/抖音/B站）", "https://repo.owo.network/"},
            {"nabzclan Repo（常用App）", "https://apps.nabzclan.vip/repos/altstore.php"},
            {"CyPwn IPA Library", "https://ipa.cypwn.xyz/cypwn.json"},
            {"Omni Repository", "https://raw.githubusercontent.com/Omni-Development/The-Omni-Repository/refs/heads/main/app-repo.json"},
            {"wuxu Complete+", "https://wuxu1.github.io/wuxu-complete-plus.json"},
            {"Yakult00 iOS 源", "https://raw.githubusercontent.com/Yakult00/ios-source/main/apps.json"},
            {"GodKerwin SideStore 源", "https://raw.githubusercontent.com/GodKerwin/sidestore-source/main/source.json"},
            {"Bakaflamemaster iOS 源", "https://raw.githubusercontent.com/Bakaflamemaster/ios-source/main/apps.json"},
            {"laincat AltStore 源", "https://github.com/laincat/AltStore/releases/download/latest/apps.json"},
            {"AIO Repo", "https://aio.yippee.rip/repo.json"},
    };
    private static final String PREF = "store";
    private static final String KEY_CUSTOM = "custom_urls";

    // 分类 id（与本地关键词表对应）
    private static final String[] CATS = {"all", "game", "tool", "social", "media", "system", "other"};
    private static final int[] CAT_LABEL = {
            R.string.custom_store_cat_all, R.string.custom_store_cat_game, R.string.custom_store_cat_tool,
            R.string.custom_store_cat_social, R.string.custom_store_cat_media,
            R.string.custom_store_cat_system, R.string.custom_store_cat_other
    };

    private final ExecutorService pool = Executors.newFixedThreadPool(6);
    private final Handler ui = new Handler(Looper.getMainLooper());

    private int BLUE, GRAY_BG, CARD, LABEL, SECONDARY, CHEVRON, PRESSED, GREEN, ORANGE;
    private int INSTALL_BG, INSTALL_FG;
    private boolean night;

    private final List<App> all = new ArrayList<>();
    private final List<App> shown = new ArrayList<>();
    private AppAdapter adapter;
    private TextView status, sectionTitle, sectionSub;
    private EditText search;
    private ProgressBar spinner;
    private final List<TextView> catViews = new ArrayList<>();
    private final TextView[] navViews = new TextView[5];
    private volatile int loadToken = 0;

    private String currentCat = "all";
    private int currentTab = 0;
    private boolean rankMode = false, featuredMode = true;

    // ---------------- 下载管理入口 ----------------
    private TextView dlEntryBadge, dlEntrySpeed;
    private final List<StoreDownloadService.TaskView> dlTasks = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final BroadcastReceiver dlReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!StoreDownloadService.ACTION_STATE.equals(intent.getAction())) return;
            parseTasks(intent.getStringExtra("tasks"));
            refreshDlEntry();
        }
    };
    private boolean dlReceiverRegistered = false;

    private final LruCache<String, Bitmap> iconCache = new LruCache<>(200);

    private static final class App {
        String name, bundle, version, size, desc, icon, url, cat;
        boolean cn;   // 国内常用应用（首页置顶）
    }

    /** 已知国内常用应用的包名前缀 → 分类，修正启发式分类把它们从「其他」拉回正确分区。 */
    private static final String[][] KNOWN_CN = {
            {"com.tencent.xin", "social"},          // 微信
            {"com.tencent.mqq", "social"},          // QQ
            {"com.tencent.mobileqq", "social"},
            {"com.ss.iphone.ugc.aweme", "media"},   // 抖音
            {"com.bilibili", "media"},              // 哔哩哔哩
            {"com.taobao.fleamarket", "tool"},      // 闲鱼
            {"com.autonavi.amap", "tool"},          // 高德地图
            {"com.autonavi", "tool"},
            {"com.baidu.map", "tool"},              // 百度地图
            {"com.alipay", "tool"},                 // 支付宝
            {"com.taobao.taobao", "tool"},          // 淘宝
            {"com.jd", "tool"},                     // 京东
            {"com.xiaohongshu", "social"},          // 小红书
            {"com.kuaishou", "media"},              // 快手
    };

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(AppLanguage.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        palette();
        if (Build.VERSION.SDK_INT >= 23) {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            if (!night) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            getWindow().getDecorView().setSystemUiVisibility(flags);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(GRAY_BG);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Backdrop.make(this, GRAY_BG));

        // 顶栏：返回 + 大标题 + 右上角小图标（源管理）
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(44), dp(16), dp(2));
        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 34);
        back.setTextColor(BLUE);
        back.setPadding(0, 0, dp(10), 0);
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText(getString(R.string.custom_store_title));
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 24);
        title.setTextColor(LABEL);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        bar.addView(title);
        // 下载管理入口：iOS 风格胶囊按钮（图标 + 数量角标 + 实时速度），点进全屏下载管理页
        LinearLayout dlEntry = new LinearLayout(this);
        dlEntry.setOrientation(LinearLayout.HORIZONTAL);
        dlEntry.setGravity(Gravity.CENTER);
        dlEntry.setBackground(round(INSTALL_BG, dp(18), 0, 0));
        dlEntry.setPadding(dp(12), dp(7), dp(12), dp(7));
        TextView dlGlyph = new TextView(this);
        dlGlyph.setText("⇩");
        dlGlyph.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 17);
        dlGlyph.setTextColor(INSTALL_FG);
        dlGlyph.setGravity(Gravity.CENTER);
        dlGlyph.setIncludeFontPadding(false);
        dlEntry.addView(dlGlyph);
        dlEntryBadge = new TextView(this);
        dlEntryBadge.setText("");
        dlEntryBadge.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13);
        dlEntryBadge.setTextColor(INSTALL_FG);
        dlEntryBadge.setTypeface(Typeface.DEFAULT_BOLD);
        dlEntryBadge.setGravity(Gravity.CENTER);
        dlEntryBadge.setIncludeFontPadding(false);
        dlEntryBadge.setPadding(dp(5), 0, dp(2), 0);
        dlEntry.addView(dlEntryBadge);
        dlEntrySpeed = new TextView(this);
        dlEntrySpeed.setText("");
        dlEntrySpeed.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12);
        dlEntrySpeed.setTextColor(SECONDARY);
        dlEntrySpeed.setGravity(Gravity.CENTER);
        dlEntrySpeed.setIncludeFontPadding(false);
        dlEntry.addView(dlEntrySpeed);
        dlEntry.setOnClickListener(v -> openDownloads());
        bar.addView(dlEntry);
        root.addView(bar);

        // 搜索框
        search = new EditText(this);
        search.setHint(getString(R.string.custom_store_search));
        search.setSingleLine(true);
        search.setBackground(round(CARD, dp(11), 0, 0));
        search.setTextColor(LABEL);
        search.setHintTextColor(SECONDARY);
        search.setPadding(dp(14), dp(11), dp(14), dp(11));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(-1, -2);
        sLp.topMargin = dp(10);
        sLp.leftMargin = dp(16);
        sLp.rightMargin = dp(16);
        search.setLayoutParams(sLp);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { applyFilter(); }
            public void afterTextChanged(Editable s) { }
        });
        root.addView(search);

        // 分类标签（横向滚动）
        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout catRow = new LinearLayout(this);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        catRow.setPadding(dp(12), dp(8), dp(12), dp(4));
        for (int i = 0; i < CATS.length; i++) {
            final String cat = CATS[i];
            TextView t = new TextView(this);
            t.setText(getString(CAT_LABEL[i]));
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14);
            t.setPadding(dp(14), dp(6), dp(14), dp(8));
            t.setOnClickListener(v -> { currentCat = cat; rankMode = false; featuredMode = false; updateTags(); updateSection(); applyFilter(); });
            catRow.addView(t);
            catViews.add(t);
        }
        catScroll.addView(catRow);
        root.addView(catScroll);

        // 合并来源提示
        status = new TextView(this);
        status.setText(getString(R.string.custom_store_loading));
        status.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12);
        status.setTextColor(SECONDARY);
        status.setPadding(dp(18), dp(2), dp(18), dp(4));
        root.addView(status);

        spinner = new ProgressBar(this);
        spinner.setIndeterminate(true);
        spinner.setVisibility(View.GONE);  // 默认隐藏：有缓存时秒显列表，绝不空转圈圈
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        pLp.gravity = Gravity.CENTER_HORIZONTAL;
        spinner.setLayoutParams(pLp);
        root.addView(spinner);

        // 分区标题（编辑精选 / 热门榜单）
        sectionTitle = new TextView(this);
        sectionTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 18);
        sectionTitle.setTextColor(LABEL);
        sectionTitle.setTypeface(Typeface.DEFAULT_BOLD);
        sectionTitle.setPadding(dp(18), dp(8), dp(18), 0);
        root.addView(sectionTitle);
        sectionSub = new TextView(this);
        sectionSub.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12);
        sectionSub.setTextColor(SECONDARY);
        sectionSub.setPadding(dp(18), dp(2), dp(18), dp(6));
        root.addView(sectionSub);

        ListView list = new ListView(this);
        list.setDividerHeight(0);
        list.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f));
        adapter = new AppAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, v, pos, id) -> showApp(shown.get(pos)));
        root.addView(list);

        // 底部导航
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackground(round(CARD, 0, 0, 0));
        int[] navLabel = {
                R.string.custom_store_tab_home, R.string.custom_store_tab_game, R.string.custom_store_tab_app,
                R.string.custom_store_tab_rank, R.string.custom_store_tab_mine
        };
        final String[] navGlyph = {"⌂", "◈", "▦", "☆", "☺"};
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setLayoutParams(new LinearLayout.LayoutParams(0, dp(58), 1f));
            TextView g = new TextView(this);
            g.setText(navGlyph[i]);
            g.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20);
            g.setGravity(Gravity.CENTER);
            TextView lb = new TextView(this);
            lb.setText(getString(navLabel[i]));
            lb.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 11);
            lb.setGravity(Gravity.CENTER);
            cell.addView(g);
            cell.addView(lb);
            navViews[i] = g;
            navViews[i].setTag(lb);
            cell.setOnClickListener(v -> selectTab(idx));
            nav.addView(cell);
        }
        root.addView(nav);

        setContentView(root);
        updateTags();
        updateSection();
        updateNav();
        registerDlReceiver();
        restoreDlHistory();
        refreshDlEntry();
        load();
        // 从通知栏点击进入下载管理
        if (getIntent() != null && getIntent().getBooleanExtra("open_downloads", false)) {
            ui.post(this::openDownloads);
        }
    }

    private void registerDlReceiver() {
        if (dlReceiverRegistered) return;
        try {
            registerReceiver(dlReceiver, new android.content.IntentFilter(StoreDownloadService.ACTION_STATE));
            dlReceiverRegistered = true;
        } catch (Exception ignored) { }
        // 主动请求一次当前下载状态
        try {
            android.content.Intent q = new android.content.Intent(this, StoreDownloadService.class);
            q.setAction(StoreDownloadService.ACTION_QUERY);
            startService(q);
        } catch (Exception ignored) { }
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0); // [延迟修复] 返回首页去掉 ColorOS 关闭窗口动画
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
        CHEVRON = getColor(R.color.home_chevron);
        ORANGE = Color.parseColor("#FF9F0A");
        PRESSED = night ? 0x22FFFFFF : 0x11000000;
        INSTALL_BG = night ? 0xFF1B3A26 : 0xFFE7F6EC;
        INSTALL_FG = night ? 0xFF30D058 : 0xFF1AAD4B;
    }

    private void selectTab(int i) {
        if (i == 4) { showSourceManager(); return; }
        currentTab = i;
        if (i == 0) { currentCat = "all"; rankMode = false; featuredMode = true; }
        else if (i == 1) { currentCat = "game"; rankMode = false; featuredMode = false; }
        else if (i == 2) { currentCat = "all"; rankMode = false; featuredMode = false; }
        else if (i == 3) { currentCat = "all"; rankMode = true; featuredMode = false; }
        updateTags(); updateSection(); updateNav(); applyFilter();
    }

    private void updateTags() {
        for (int i = 0; i < catViews.size(); i++) {
            boolean on = CATS[i].equals(currentCat);
            catViews.get(i).setTextColor(on ? BLUE : SECONDARY);
            catViews.get(i).setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private void updateNav() {
        for (int i = 0; i < navViews.length; i++) {
            int c = (i == currentTab) ? BLUE : SECONDARY;
            navViews[i].setTextColor(c);
            Object tag = navViews[i].getTag();
            if (tag instanceof TextView) ((TextView) tag).setTextColor(c);
        }
    }

    private void updateSection() {
        if (featuredMode) {
            sectionTitle.setText(getString(R.string.custom_store_featured));
            sectionSub.setText(getString(R.string.custom_store_featured_sub));
            sectionTitle.setVisibility(View.VISIBLE);
            sectionSub.setVisibility(View.VISIBLE);
        } else if (rankMode) {
            sectionTitle.setText(getString(R.string.custom_store_rank_title));
            sectionSub.setText("");
            sectionTitle.setVisibility(View.VISIBLE);
            sectionSub.setVisibility(View.VISIBLE);
        } else {
            sectionTitle.setVisibility(View.GONE);
            sectionSub.setVisibility(View.GONE);
        }
    }

    private List<String> currentUrls() {
        List<String> l = new ArrayList<>();
        for (String[] s : BUILTIN_SOURCES) l.add(s[1]);
        String custom = getSharedPreferences(PREF, MODE_PRIVATE).getString(KEY_CUSTOM, "");
        for (String c : custom.split("\\n")) if (!c.trim().isEmpty() && !l.contains(c.trim())) l.add(c.trim());
        return l;
    }

    private void showSourceManager() {
        final List<String> urls = currentUrls();
        final int n = urls.size();
        String[] labels = new String[n + 2];
        for (int i = 0; i < n; i++) {
            String u = urls.get(i);
            String name = null;
            for (String[] s : BUILTIN_SOURCES) if (s[1].equals(u)) name = s[0];
            labels[i] = (name != null ? name : "Custom") + "\n" + u;
        }
        labels[n] = "＋ " + getString(R.string.custom_store_add_source);
        labels[n + 1] = "↻ " + getString(R.string.custom_store_refresh);
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.custom_store_manage_sources))
                .setItems(labels, (d, which) -> {
                    if (which == n) { promptCustomSource(); return; }
                    if (which == n + 1) { load(true); toast(getString(R.string.custom_store_refreshing)); return; }
                    String u = urls.get(which);
                    boolean builtin = false;
                    for (String[] s : BUILTIN_SOURCES) if (s[1].equals(u)) builtin = true;
                    if (builtin) { toast(getString(R.string.custom_store_builtin_tip)); return; }
                    new AlertDialog.Builder(this)
                            .setMessage(getString(R.string.custom_store_remove_source))
                            .setPositiveButton(getString(R.string.custom_ok), (dd, ww) -> {
                                SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
                                String custom = sp.getString(KEY_CUSTOM, "");
                                String remain = custom.replace(u, "").replace("\n\n", "\n").trim();
                                sp.edit().putString(KEY_CUSTOM, remain).apply();
                                load(true);
                            })
                            .setNegativeButton(getString(R.string.custom_cancel), null).show();
                })
                .setNegativeButton(getString(R.string.custom_cancel), null)
                .show();
    }

    private void promptCustomSource() {
        final EditText input = new EditText(this);
        input.setHint("https://.../apps.json");
        input.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.custom_store_add_source))
                .setMessage(getString(R.string.custom_store_source_hint))
                .setView(input)
                .setPositiveButton(getString(R.string.custom_store_add_and_use), (d, w) -> {
                    String url = input.getText().toString().trim();
                    if (!url.startsWith("http://") && !url.startsWith("https://")) {
                        toast(getString(R.string.custom_invalid_url)); return;
                    }
                    SharedPreferences sp = getSharedPreferences(PREF, MODE_PRIVATE);
                    String custom = sp.getString(KEY_CUSTOM, "");
                    if (!custom.contains(url)) custom = custom.isEmpty() ? url : custom + "\n" + url;
                    sp.edit().putString(KEY_CUSTOM, custom).apply();
                    load(true);
                })
                .setNegativeButton(getString(R.string.custom_cancel), null)
                .show();
    }

    // ---------------- 多源合并加载（缓存优先 + 后台刷新） ----------------
    private static final String CACHE_FILE = "store_apps_cache.json";
    private static final String CACHE_TIME_KEY = "store_apps_cache_time";

    private void load() { load(false); }

    private void load(final boolean forceRefresh) {
        final int token = ++loadToken;
        final List<String> urls = currentUrls();

        // 1) 先秒显本地缓存
        List<App> cached = readCache();
        boolean hasCache = cached != null && !cached.isEmpty();
        if (!forceRefresh && hasCache) {
            all.clear();
            all.addAll(dedupAndRank(cached));
            applyFilter();
            // 有缓存时保持安静：不弹「正在刷新」误导用户，也不转圈
            status.setText(getString(R.string.custom_store_merged, currentUrls().size(), all.size()));
        }

        // 无论走哪条路径，都不留一个空转的圈圈。
        spinner.setVisibility(View.GONE);

        // 2) 缓存足够新且非强制刷新：直接用缓存，不再联网等待
        if (!forceRefresh && cachedFresh() && hasCache) return;

        // 3) 后台刷新各源：有缓存就静默刷新（不转圈）；无缓存才显示加载态
        if (!hasCache) {
            spinner.setVisibility(View.VISIBLE);
            status.setText(getString(R.string.custom_store_loading));
        }
        pool.execute(() -> {
            ExecutorService fp = Executors.newFixedThreadPool(Math.max(2, urls.size()));
            final CountDownLatch latch = new CountDownLatch(urls.size());
            final List<App> merged = Collections.synchronizedList(new ArrayList<>());
            final int[] ok = {0};
            for (String u : urls) {
                fp.execute(() -> {
                    try {
                        List<App> got = fetchSource(u);
                        if (!got.isEmpty()) { synchronized (ok) { ok[0]++; } }
                        merged.addAll(got);
                    } catch (Exception ignored) {
                    } finally { latch.countDown(); }
                });
            }
            // 最多等 20 秒：网络不友好时也不让用户干等，超时立即用已拿到的结果渲染。
            try { latch.await(20, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            fp.shutdownNow();

            final List<App> result = dedupAndRank(merged);
            final int okCount = ok[0];
            if (!result.isEmpty()) writeCache(merged);

            ui.post(() -> {
                if (token != loadToken) return;
                spinner.setVisibility(View.GONE);
                if (result.isEmpty()) {
                    // 拉取失败但已有缓存：保留现有列表，不误报失败
                    if (all.isEmpty()) status.setText(getString(R.string.custom_store_load_fail,
                            getString(R.string.custom_store_all_failed)));
                    return;
                }
                all.clear();
                all.addAll(result);
                applyFilter();
                status.setText(getString(R.string.custom_store_merged, okCount, all.size()));
            });
        });
    }

    private boolean cachedFresh() {
        long t = getSharedPreferences(PREF, MODE_PRIVATE).getLong(CACHE_TIME_KEY, 0L);
        return System.currentTimeMillis() - t < 6 * 60 * 60 * 1000L;
    }

    /** 按 bundle 聚合：同一应用只保留版本号最高的一条，国内常用置顶由排序处理。 */
    private static List<App> dedupAndRank(List<App> merged) {
        java.util.Map<String, App> best = new java.util.LinkedHashMap<>();
        for (App a : merged) {
            String k = a.bundle != null && !a.bundle.isEmpty()
                    ? a.bundle.toLowerCase(Locale.ROOT)
                    : (a.name + "|" + a.version).toLowerCase(Locale.ROOT);
            App prev = best.get(k);
            if (prev == null || versionCompare(a.version, prev.version) > 0) best.put(k, a);
        }
        return new ArrayList<>(best.values());
    }

    private List<App> readCache() {
        try {
            java.io.File f = new java.io.File(getCacheDir(), CACHE_FILE);
            if (!f.exists()) return null;
            byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
            org.json.JSONArray arr = new org.json.JSONArray(new String(b, "UTF-8"));
            List<App> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.getJSONObject(i);
                App a = new App();
                a.name = o.optString("name", null);
                a.bundle = o.optString("bundle", null);
                a.version = o.optString("version", null);
                a.size = o.optString("size", null);
                a.desc = o.optString("desc", null);
                a.icon = o.optString("icon", null);
                a.url = o.optString("url", null);
                a.cat = o.optString("cat", "other");
                a.cn = o.optBoolean("cn", false);
                if (a.name != null && a.url != null) list.add(a);
            }
            return list;
        } catch (Exception e) { return null; }
    }

    private void writeCache(List<App> list) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (App a : list) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("name", a.name); o.put("bundle", a.bundle); o.put("version", a.version);
                o.put("size", a.size); o.put("desc", a.desc); o.put("icon", a.icon);
                o.put("url", a.url); o.put("cat", a.cat); o.put("cn", a.cn);
                arr.put(o);
            }
            java.io.File f = new java.io.File(getCacheDir(), CACHE_FILE);
            java.nio.file.Files.write(f.toPath(), arr.toString().getBytes("UTF-8"));
            getSharedPreferences(PREF, MODE_PRIVATE).edit()
                    .putLong(CACHE_TIME_KEY, System.currentTimeMillis()).apply();
        } catch (Exception ignored) { }
    }

    /** 拉取源 JSON：GitHub/raw/github.io 类轮换多个加速镜像，超时缩短，最后回退直连。 */
    private static String fetchJsonAccelerated(String url) {
        List<String> candidates = new ArrayList<>();
        String low = url.toLowerCase(Locale.ROOT);
        if (low.contains("github") || low.contains("githubusercontent") || low.contains("github.io")) {
            candidates.add("https://ghfast.top/" + url);
            candidates.add("https://gh-proxy.com/" + url);
        }
        candidates.add(url);
        Exception last = null;
        for (String u : candidates) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(u).openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(8000);
                conn.setInstanceFollowRedirects(true);
                conn.connect();
                if (conn.getResponseCode() != 200) continue;
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                try (InputStream in = new BufferedInputStream(conn.getInputStream())) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                }
                return bos.toString("UTF-8");
            } catch (Exception e) {
                last = e;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        if (last != null) throw new RuntimeException(last);
        return null;
    }

    private List<App> fetchSource(String url) throws Exception {
        List<App> apps = new ArrayList<>();
        String json = fetchJsonAccelerated(url);
        if (json == null) return apps;
        // 容错：BOM + 尾随逗号（如 },] ），标准解析器会报错，先剥掉。
        json = json.trim();
        if (json.startsWith("\uFEFF")) json = json.substring(1).trim();
        json = json.replaceAll(",\\s*([}\\]])", "$1");
        JSONObject root = new JSONObject(json);
        JSONArray arr = root.optJSONArray("apps");
        if (arr == null) arr = root.optJSONArray("packages");
        if (arr == null) arr = root.optJSONArray("data");
        if (arr == null) return apps;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            // AltStore/SideStore 的 lock 应用不可下载，跳过。
            if (isLocked(o)) continue;
            String name = firstString(o, "name", "title", "appName");
            if (name == null || name.isEmpty()) continue;

            // 关键优化：多数 AltStore/SideStore 源把版本与下载地址放在 versions[] 里，
            // 只认顶层 downloadURL 会解析出 0 个应用。这里取版本号最高的一个版本。
            JSONObject v = newestVersion(o);
            String dl = firstString(v, "downloadURL", "downloadUrl", "download", "down", "url", "ipa");
            if (dl == null || dl.isEmpty()) dl = firstString(o, "downloadURL", "downloadUrl", "download", "down", "url", "ipa");
            if (dl == null || dl.isEmpty()) continue;
            if (!isHttpUrl(dl)) continue;

            App a = new App();
            a.name = name;
            a.bundle = firstString(o, "bundleIdentifier", "bundleID", "bundleId", "identifier");
            a.version = firstString(v, "version", "ver", "buildVersion");
            if (a.version == null || a.version.isEmpty()) a.version = firstString(o, "version", "ver");
            String size = firstString(v, "size", "fileSize");
            if (size == null || size.isEmpty()) size = firstString(o, "size", "fileSize");
            a.size = normalizeSize(size);
            a.desc = firstString(v, "localizedDescription", "changelog", "description", "versionDescription");
            if (a.desc == null || a.desc.isEmpty())
                a.desc = firstString(o, "localizedDescription", "description", "subtitle", "versionDescription");
            a.icon = firstString(o, "iconURL", "iconUrl", "icon", "img");
            a.url = dl;
            if (a.name == null) a.name = a.bundle;
            if (a.name == null) continue;
            a.cat = classify(a);
            a.cn = isKnownCn(a);
            apps.add(a);
        }
        return apps;
    }

    /** 取 versions[] 中版本号最高的一条（无 versions 时返回 app 节点自身）。 */
    private static JSONObject newestVersion(JSONObject app) {
        JSONArray vers = app.optJSONArray("versions");
        if (vers == null || vers.length() == 0) return app;
        JSONObject best = null;
        String bestVer = null;
        for (int i = 0; i < vers.length(); i++) {
            JSONObject v = vers.optJSONObject(i);
            if (v == null) continue;
            String ver = firstString(v, "version", "ver", "buildVersion");
            if (best == null || versionCompare(ver != null ? ver : "", bestVer != null ? bestVer : "") > 0) {
                best = v; bestVer = ver;
            }
        }
        return best != null ? best : app;
    }

    /** lock 字段为 true/1 的应用不可下载，跳过。 */
    private static boolean isLocked(JSONObject o) {
        if (o == null || o.isNull("lock")) return false;
        Object v = o.opt("lock");
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() != 0;
        String s = String.valueOf(v).trim();
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    private static boolean isHttpUrl(String s) {
        if (s == null) return false;
        String l = s.toLowerCase(Locale.ROOT);
        return l.startsWith("http://") || l.startsWith("https://");
    }

    /** 把 "18.5 MB" / "2.1G" 等字符串大小归一化为字节数字符串（humanSize 可再格式化）。 */
    private static String normalizeSize(String s) {
        if (s == null || s.isEmpty()) return s;
        String t = s.trim().toUpperCase(Locale.ROOT);
        try {
            long mult = 1L;
            if (t.endsWith("GB") || t.endsWith("G")) { mult = 1073741824L; t = t.replaceAll("(GB|G)$", "").trim(); }
            else if (t.endsWith("MB") || t.endsWith("M")) { mult = 1048576L; t = t.replaceAll("(MB|M)$", "").trim(); }
            else if (t.endsWith("KB") || t.endsWith("K")) { mult = 1024L; t = t.replaceAll("(KB|K)$", "").trim(); }
            else if (t.endsWith("B")) { t = t.replaceAll("B$", "").trim(); }
            double d = Double.parseDouble(t);
            return String.valueOf(Math.round(d * mult));
        } catch (Exception e) {
            return s;
        }
    }

    private static String firstString(JSONObject o, String... keys) {
        if (o == null) return null;
        for (String k : keys) {
            String v = o.optString(k, null);
            if (v != null && !v.isEmpty()) return v;
        }
        return null;
    }

    /** 宽松版本号比较：逐段比较数字段，"8.0.62" > "8.0.57"；无法解析时按字符串。 */
    private static int versionCompare(String a, String b) {
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        String[] xa = a.split("[.\\-_]"), xb = b.split("[.\\-_]");
        int n = Math.max(xa.length, xb.length);
        for (int i = 0; i < n; i++) {
            int va = i < xa.length ? parseLeadingInt(xa[i]) : 0;
            int vb = i < xb.length ? parseLeadingInt(xb[i]) : 0;
            if (va != vb) return va < vb ? -1 : 1;
        }
        return 0;
    }

    private static int parseLeadingInt(String s) {
        int i = 0;
        while (i < s.length() && !Character.isDigit(s.charAt(i))) i++;
        int j = i;
        while (j < s.length() && Character.isDigit(s.charAt(j))) j++;
        if (j == i) return 0;
        try { return Integer.parseInt(s.substring(i, j)); }
        catch (Exception e) { return 0; }
    }

    // ---------------- 本地关键词启发式分类 ----------------
    private static String classify(App a) {
        // 已知国内 App / 常见 App 精确匹配，优先于关键词，避免被判成「其他」
        String cat = knownCat(a);
        if (cat != null) return cat;
        String s = ((a.name != null ? a.name : "") + " " + (a.bundle != null ? a.bundle : "")).toLowerCase(Locale.ROOT);
        if (hit(s, new String[]{"game", "racing", "puzzle", "fps", "rpg", "simulator", "zombie", "battle", "war ", "craft", "mini ", "jump", "runner", "chess", "poker", "slot", "游戏", "赛车", "射击", "策略", "休闲"})) return "game";
        if (hit(s, new String[]{"chat", "message", "wechat", "whatsapp", "telegram", "messenger", "social", "dating", " 聊天", "微信", "通讯"})) return "social";
        if (hit(s, new String[]{"music", "video", "player", "spotify", "youtube", "netflix", "stream", "tv ", "radio", "camera", "photo", "音乐", "视频", "影视", "直播", "相机"})) return "media";
        if (hit(s, new String[]{"tool", "utility", "clean", "manager", "browser", "scanner", "launcher", "vpn", "wifi", "file", "pdf", "translator", "battery", "optimizer", "工具", "清理", "管理", "浏览器", "翻译"})) return "tool";
        if (hit(s, new String[]{"system", "boot", "root", "kernel", "theme", "widget", "launcher", "systemui", "系统", "主题", "桌面", "插件"})) return "system";
        return "other";
    }

    /** 包名前缀命中已知 App 表时返回其分类，否则 null。 */
    private static String knownCat(App a) {
        if (a.bundle == null) return null;
        String b = a.bundle.toLowerCase(Locale.ROOT);
        for (String[] k : KNOWN_CN) if (b.startsWith(k[0].toLowerCase(Locale.ROOT))) return k[1];
        return null;
    }

    /** 是否为国内常用 App（用于首页置顶）。 */
    private static boolean isKnownCn(App a) {
        if (a.bundle == null) return false;
        String b = a.bundle.toLowerCase(Locale.ROOT);
        for (String[] k : KNOWN_CN) if (b.startsWith(k[0].toLowerCase(Locale.ROOT))) return true;
        return false;
    }

    private static boolean hit(String s, String[] kws) {
        for (String k : kws) if (s.contains(k)) return true;
        return false;
    }

    /** 稳定展示评分：源 JSON 通常不含评分字段，用包名 hash 生成 2.5~4.9 的稳定值，仅供展示/排序。 */
    private static float rating(App a) {
        String k = (a.bundle != null ? a.bundle : a.name);
        if (k == null) k = "";
        return 2.5f + Math.abs(k.hashCode() % 25) / 10f;
    }

    private void applyFilter() {
        shown.clear();
        String needle = search == null ? "" : search.getText().toString().trim().toLowerCase(Locale.ROOT);
        for (App a : all) {
            if (!"all".equals(currentCat) && !currentCat.equals(a.cat)) continue;
            if (!needle.isEmpty()
                    && !((a.name != null && a.name.toLowerCase(Locale.ROOT).contains(needle))
                    || (a.bundle != null && a.bundle.toLowerCase(Locale.ROOT).contains(needle)))) continue;
            shown.add(a);
        }
        if (rankMode) {
            Collections.sort(shown, (x, y) -> Float.compare(rating(y), rating(x)));
        } else {
            Collections.sort(shown, (x, y) -> {
                // 非榜单列表：国内常用应用置顶，方便第一时间找到
                if (!rankMode && x.cn != y.cn) return x.cn ? -1 : 1;
                String xn = x.name == null ? "" : x.name, yn = y.name == null ? "" : y.name;
                return xn.compareToIgnoreCase(yn);
            });
        }
        adapter.notifyDataSetChanged();
    }

    private void showApp(App a) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(20);
        box.setPadding(p, dp(8), p, dp(4));

        TextView rn = new TextView(this);
        rn.setText(a.name);
        rn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 18);
        rn.setTextColor(LABEL);
        rn.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(rn);

        TextView rm = new TextView(this);
        String catName = getString(CAT_LABEL[catIndex(a.cat)]);
        String meta = "★ " + String.format(Locale.ROOT, "%.1f", rating(a)) + "   ·   " + catName
                + (a.size != null ? "   ·   " + humanSize(a.size) : "");
        rm.setText(meta);
        rm.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13);
        rm.setTextColor(ORANGE);
        rm.setPadding(0, dp(4), 0, 0);
        box.addView(rm);

        if (a.bundle != null) {
            TextView b = new TextView(this);
            b.setText(a.bundle);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 11);
            b.setTextColor(SECONDARY);
            box.addView(b);
        }
        if (a.desc != null && !a.desc.isEmpty()) {
            TextView d = new TextView(this);
            String desc = a.desc.replaceAll("<[^>]+>", "").trim();
            d.setText(desc.length() > 400 ? desc.substring(0, 400) + "…" : desc);
            d.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13);
            d.setTextColor(SECONDARY);
            d.setPadding(0, dp(10), 0, 0);
            box.addView(d);
        }

        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.custom_store_detail))
                .setView(box)
                .setPositiveButton(getString(R.string.custom_download_and_install), (dd, w) -> install(a))
                .setNegativeButton(getString(R.string.custom_cancel), null)
                .show();
    }

    private static int catIndex(String cat) {
        for (int i = 0; i < CATS.length; i++) if (CATS[i].equals(cat)) return i;
        return CATS.length - 1;
    }

    private static String humanSize(String s) {
        try {
            long v = Long.parseLong(s.trim());
            if (v > 1_000_000) return String.format(Locale.ROOT, "%.1f MB", v / 1048576.0);
            if (v > 1000) return String.format(Locale.ROOT, "%.1f KB", v / 1024.0);
            return v + " B";
        } catch (Exception e) {
            return s;
        }
    }

    // ---------------- 后台下载安装（委托 StoreDownloadService） ----------------
    private void install(final App a) {
        if (Setup.needed(this)) { toast(getString(R.string.custom_setup_first)); return; }
        if (Device.current(this) != Device.PHONE) { toast(getString(R.string.custom_switch_iphone)); return; }
        android.content.Intent it = new android.content.Intent(this, StoreDownloadService.class);
        it.setAction(StoreDownloadService.ACTION_START);
        it.putExtra(StoreDownloadService.EXTRA_ID,
                Long.toString(System.currentTimeMillis()) + "-" + (int) (Math.random() * 1000));
        it.putExtra(StoreDownloadService.EXTRA_NAME, a.name);
        it.putExtra(StoreDownloadService.EXTRA_URL, a.url);
        it.putExtra(StoreDownloadService.EXTRA_VERSION, a.version);
        startService(it);
        toast(getString(R.string.custom_store_bg_started, a.name));
    }

    // ---------------- 下载管理界面 ----------------
    private void parseTasks(String json) {
        if (json == null) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(json);
            dlTasks.clear();
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.getJSONObject(i);
                dlTasks.add(new StoreDownloadService.TaskView(
                        o.optString("id", ""), o.optString("name", ""),
                        o.optString("url", ""), o.optString("version", ""),
                        o.optString("phase", ""), o.optString("phaseMsg", ""),
                        o.optInt("percent", 0), o.optLong("speed", 0)));
            }
        } catch (Exception ignored) { }
    }

    private void restoreDlHistory() {
        try {
            String json = getSharedPreferences(StoreDownloadService.PREFS, MODE_PRIVATE)
                    .getString(StoreDownloadService.KEY_TASKS, "");
            parseTasks(json);
        } catch (Exception ignored) { }
    }

    private void refreshDlEntry() {
        if (dlEntryBadge == null) return;
        int active = 0;
        long speed = 0;
        for (StoreDownloadService.TaskView t : dlTasks) {
            if (t.active()) { active++; speed += t.speed; }
        }
        dlEntryBadge.setText(active > 0 ? active + "" : "");
        dlEntryBadge.setVisibility(active > 0 ? View.VISIBLE : View.GONE);
        dlEntrySpeed.setText(active > 0 && speed > 0 ? formatSpeed(speed) : "");
        dlEntrySpeed.setVisibility(active > 0 && speed > 0 ? View.VISIBLE : View.GONE);
    }

    private static String formatSpeed(long bps) {
        if (bps >= 1024 * 1024) return String.format(Locale.ROOT, "%.1fM/s", bps / 1048576.0);
        return String.format(Locale.ROOT, "%dK/s", bps / 1024);
    }

    private void openDownloads() {
        startActivity(new android.content.Intent(this, DownloadsActivity.class));
    }

    // ---------------- 卡片列表适配器 ----------------
    private final class AppAdapter extends BaseAdapter {
        public int getCount() { return shown.size(); }
        public Object getItem(int p) { return shown.get(p); }
        public long getItemId(int p) { return p; }

        public View getView(int p, View conv, ViewGroup parent) {
            LinearLayout row = (LinearLayout) conv;
            if (row == null) {
                row = new LinearLayout(StoreActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                StateListDrawable bg = new StateListDrawable();
                bg.addState(new int[]{android.R.attr.state_pressed}, round(PRESSED, dp(12), 0, 0));
                bg.addState(new int[]{}, round(Color.TRANSPARENT, dp(12), 0, 0));
                row.setBackground(bg);
                row.setPadding(dp(12), dp(10), dp(12), dp(10));

                ImageView icon = new ImageView(StoreActivity.this);
                icon.setId(R.id.store_icon);
                icon.setLayoutParams(new LinearLayout.LayoutParams(dp(54), dp(54)));
                icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                icon.setBackground(round(night ? 0x22FFFFFF : 0x11000000, dp(13), 0, 0));
                row.addView(icon);

                LinearLayout txt = new LinearLayout(StoreActivity.this);
                txt.setOrientation(LinearLayout.VERTICAL);
                txt.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
                txt.setPadding(dp(12), 0, dp(8), 0);
                TextView n = new TextView(StoreActivity.this);
                n.setId(R.id.store_name);
                n.setTextColor(LABEL);
                n.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 15);
                n.setTypeface(Typeface.DEFAULT_BOLD);
                n.setSingleLine(true);
                txt.addView(n);
                TextView rate = new TextView(StoreActivity.this);
                rate.setId(R.id.store_rating);
                rate.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12);
                rate.setPadding(0, dp(3), 0, 0);
                txt.addView(rate);
                TextView sub = new TextView(StoreActivity.this);
                sub.setId(R.id.store_sub);
                sub.setTextColor(SECONDARY);
                sub.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12);
                sub.setSingleLine(true);
                sub.setPadding(0, dp(2), 0, 0);
                txt.addView(sub);
                row.addView(txt);

                TextView install = new TextView(StoreActivity.this);
                install.setId(R.id.store_install);
                install.setText(getString(R.string.custom_store_install));
                install.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 13);
                install.setTextColor(INSTALL_FG);
                install.setTypeface(Typeface.DEFAULT_BOLD);
                install.setBackground(round(INSTALL_BG, dp(15), 0, 0));
                install.setPadding(dp(16), dp(8), dp(16), dp(8));
                row.addView(install);
            }
            App a = shown.get(p);
            ((TextView) row.findViewById(R.id.store_name)).setText(a.name);
            TextView rate = row.findViewById(R.id.store_rating);
            rate.setText("★ " + String.format(Locale.ROOT, "%.1f", rating(a))
                    + "   ·   " + getString(CAT_LABEL[catIndex(a.cat)]));
            rate.setTextColor(rating(a) >= 4.0f ? ORANGE : SECONDARY);
            String sub = a.size != null ? humanSize(a.size) : (a.version != null ? a.version : "");
            ((TextView) row.findViewById(R.id.store_sub)).setText(sub);
            TextView install = row.findViewById(R.id.store_install);
            install.setOnClickListener(v -> install(a));
            loadIcon(a.icon, a.name, (ImageView) row.findViewById(R.id.store_icon));
            return row;
        }
    }

    /** 应用图标：内存→磁盘→网络三级缓存，GitHub 图标走加速镜像，失败显示字母占位。 */
    private void loadIcon(String url, String name, final ImageView iv) {
        iv.setTag(url);
        if (url == null || url.isEmpty()) { iv.setImageDrawable(placeholder(name)); return; }
        Bitmap cached = iconCache.get(url);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setImageDrawable(placeholder(name));
        final String finalUrl = url, finalName = name;
        pool.execute(() -> {
            Bitmap bm = readIconDisk(url);
            if (bm == null) {
                for (String u : iconCandidates(url)) {
                    try {
                        HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
                        conn.setConnectTimeout(6000);
                        conn.setReadTimeout(9000);
                        conn.setInstanceFollowRedirects(true);
                        if (conn.getResponseCode() == 200) {
                            try (InputStream in = new BufferedInputStream(conn.getInputStream())) {
                                Bitmap raw = BitmapFactory.decodeStream(in);
                                if (raw != null) { bm = raw; break; }
                            }
                        }
                    } catch (Exception ignored) { }
                }
            }
            final Bitmap b = bm == null ? null : roundIcon(bm);
            if (b != null) {
                iconCache.put(url, b);
                writeIconDisk(url, b);
            }
            ui.post(() -> {
                // 复用校验：视图已被别的应用占用时不要覆盖它的图标（修复图标错位）
                if (!finalUrl.equals(iv.getTag())) return;
                if (b != null) iv.setImageBitmap(b);
                else iv.setImageDrawable(placeholder(finalName));
            });
        });
    }

    /** 图标 URL 候选：GitHub/raw/github.io 图标套加速镜像，最后回退原图。 */
    private static java.util.List<String> iconCandidates(String url) {
        java.util.List<String> l = new java.util.ArrayList<>();
        String low = url.toLowerCase(Locale.ROOT);
        if (low.contains("github") || low.contains("githubusercontent") || low.contains("github.io")) {
            l.add("https://ghfast.top/" + url);
            l.add("https://gh-proxy.com/" + url);
        }
        l.add(url);
        return l;
    }

    private static String iconKey(String url) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("MD5").digest(url.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : d) sb.append(String.format(Locale.ROOT, "%02x", x & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(url.hashCode());
        }
    }

    private Bitmap readIconDisk(String url) {
        try {
            java.io.File f = new java.io.File(getCacheDir(), "icons/" + iconKey(url) + ".png");
            if (!f.exists()) return null;
            return BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Exception e) { return null; }
    }

    private void writeIconDisk(String url, Bitmap b) {
        try {
            java.io.File dir = new java.io.File(getCacheDir(), "icons");
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, iconKey(url) + ".png");
            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(f)) {
                b.compress(Bitmap.CompressFormat.PNG, 100, fo);
            }
        } catch (Exception ignored) { }
    }

    /** 加载失败/加载中的字母占位图：取应用名首字母，按名称哈希分配柔和底色。 */
    private android.graphics.drawable.Drawable placeholder(String name) {
        String ch = (name == null || name.isEmpty()) ? "?" : name.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        int h = (name == null ? 0 : name.hashCode()) & 0x7fffffff;
        int hue = h % 360;
        int color = android.graphics.Color.HSVToColor(new float[]{hue, 0.32f, night ? 0.34f : 0.86f});
        return new LetterDrawable(ch, color, night, dp(13), dp(54));
    }

    /** 圆角底 + 居中首字母的轻量 Drawable。 */
    private static final class LetterDrawable extends android.graphics.drawable.Drawable {
        private final String ch;
        private final int color, fg;
        private final float radius;
        private final int size;
        private final android.text.TextPaint paint = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        LetterDrawable(String ch, int color, boolean night, float radius, int size) {
            this.ch = ch; this.color = color; this.radius = radius; this.size = size;
            this.fg = night ? 0xFFFFFFFF : 0xFF3C3C43;
            paint.setColor(fg);
            paint.setTextAlign(android.graphics.Paint.Align.CENTER);
            paint.setTextSize(size * 0.46f);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
        }

        @Override public void draw(android.graphics.Canvas c) {
            android.graphics.Rect b = getBounds();
            paint.setColor(color);
            c.drawRoundRect(new android.graphics.RectF(b), radius, radius, paint);
            android.graphics.Paint.FontMetrics fm = paint.getFontMetrics();
            paint.setColor(fg);
            float y = b.centerY() - (fm.ascent + fm.descent) / 2f;
            c.drawText(ch, b.centerX(), y, paint);
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
    }

    /** 把下载的应用图标裁成圆角（iOS 图标风格），避免显示成直角方块。 */
    private Bitmap roundIcon(Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setShader(new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            float r = Math.min(w, h) * 0.22f;
            c.drawRoundRect(new RectF(0, 0, w, h), r, r, p);
            return out;
        } catch (Throwable t) {
            return src;
        }
    }

    // ---------------- 小工具 ----------------
    private GradientDrawable round(int color, float radius, int stroke, int w) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        if (stroke > 0) d.setStroke(w, stroke);
        return d;
    }

    private void toast(String s) {
        ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show());
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        loadToken++;
        pool.shutdownNow();
        if (dlReceiverRegistered) {
            try { unregisterReceiver(dlReceiver); } catch (Exception ignored) { }
            dlReceiverRegistered = false;
        }
        super.onDestroy();
    }
}
