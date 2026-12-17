// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * [本地定制] IPA 商店的多任务后台下载服务。
 *
 * <p>点安装后即可离开商店，通知栏汇总显示「几个在下载 + 总速度」，完成后交给
 * {@link Installer#installLocal} 装进客体 iOS。多任务并发、逐任务取消、状态广播给界面，
 * 最近任务写入 SharedPreferences，服务停止后「下载管理」仍可查看历史。</p>
 *
 * <p>国内直连 GitHub Releases 大文件很慢，自动轮换多个 gh 镜像。分段下载只有在探测明确
 * 206 且每段回包都严格是 206、Content-Range 起点匹配时才启用；否则一律单线程，避免镜像
 * 忽略 Range 回 200 导致文件写乱、IPA 损坏、安装失败。下载先落 .part，用 ZIP magic 校验
 * 通过才改名为 .ipa 交给安装器。</p>
 */
public final class StoreDownloadService extends Service {
    private static final String TAG = "StoreDownload";

    public static final String ACTION_START = "dev.idroid.panel.STORE_DL_START";
    public static final String ACTION_CANCEL = "dev.idroid.panel.STORE_DL_CANCEL";
    public static final String ACTION_CLEAR = "dev.idroid.panel.STORE_DL_CLEAR";
    public static final String ACTION_QUERY = "dev.idroid.panel.STORE_DL_QUERY";
    public static final String ACTION_STATE = "dev.idroid.panel.STORE_DL_STATE";
    public static final String EXTRA_ID = "id";
    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_VERSION = "version";

    public static final String PREFS = "store_dl";
    public static final String KEY_TASKS = "tasks_json";
    private static final int MAX_HISTORY = 30;

    private static final String CHANNEL = "idroid_store_download";
    private static final int NOTIF_ID = 20240603;

    /** 供界面展示的任务快照（从广播/历史的 JSON 解析而来）。 */
    public static final class TaskView {
        public final String id, name, url, version, phase, phaseMsg;
        public final int percent;
        public final long speed;

        public TaskView(String id, String name, String url, String version,
                        String phase, String phaseMsg, int percent, long speed) {
            this.id = id;
            this.name = name;
            this.url = url;
            this.version = version;
            this.phase = phase;
            this.phaseMsg = phaseMsg;
            this.percent = percent;
            this.speed = speed;
        }

        public boolean active() { return "downloading".equals(phase) || "installing".equals(phase); }
        public boolean failed() { return "failed".equals(phase); }
        public boolean done() { return "done".equals(phase); }
    }

    private static final class Task {
        final String id, name, url, version;
        volatile int percent = 0;
        volatile long speed = 0;
        volatile String phase = "downloading";   // downloading / installing / done / failed / canceled
        volatile String phaseMsg = "";
        final AtomicBoolean canceled = new AtomicBoolean(false);

        Task(String id, String name, String url, String version) {
            this.id = id;
            this.name = name;
            this.url = url;
            this.version = version;
        }
    }

    private final CopyOnWriteArrayList<Task> tasks = new CopyOnWriteArrayList<>();
    private volatile boolean foreground = false;
    private PowerManager.WakeLock wakeLock;
    private long lastPersist = 0;   // 下载中节流写入实时快照，供界面轮询

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_START.equals(action)) {
            String url = intent.getStringExtra(EXTRA_URL);
            if (url == null || url.isEmpty()) return START_NOT_STICKY;
            String name = intent.getStringExtra(EXTRA_NAME);
            if (name == null || name.isEmpty()) name = getString(R.string.custom_store_dl_notif_title);
            String id = intent.getStringExtra(EXTRA_ID);
            if (id == null || id.isEmpty()) id = System.currentTimeMillis() + "-" + (int) (Math.random() * 1000);
            String version = intent.getStringExtra(EXTRA_VERSION);
            for (Task t : tasks) {
                if (name.equals(t.name) && url.equals(t.url) && isActive(t)) {
                    broadcast();
                    return START_NOT_STICKY;
                }
            }
            Task t = new Task(id, name, url, version);
            t.phaseMsg = getString(R.string.custom_store_dl_starting);
            tasks.add(t);
            trim();
            if (!foreground) {
                foreground = true;
                acquireWakeLock();
                startForegroundCompat();
            }
            new Thread(() -> doDownload(t), "store-dl-" + id).start();
            broadcast();
            saveHistory();
        } else if (ACTION_CANCEL.equals(action)) {
            String id = intent.getStringExtra(EXTRA_ID);
            boolean any = false;
            for (Task t : tasks) {
                if ((id == null || id.isEmpty() || t.id.equals(id)) && isActive(t)) {
                    t.canceled.set(true);
                    any = true;
                }
            }
            if (any) { broadcast(); updateNotification(); }
        } else if (ACTION_CLEAR.equals(action)) {
            for (Task t : tasks) if (!isActive(t)) tasks.remove(t);
            saveHistory();
            broadcast();
            updateNotification();
            endIfIdle();
        } else if (ACTION_QUERY.equals(action)) {
            broadcast();
        }
        return START_NOT_STICKY;
    }

    private void trim() {
        while (tasks.size() > MAX_HISTORY) {
            Task oldest = null;
            for (Task t : tasks) if (!isActive(t)) { oldest = t; break; }
            if (oldest == null) break;
            tasks.remove(oldest);
        }
    }

    private static boolean isActive(Task t) {
        return "downloading".equals(t.phase) || "installing".equals(t.phase);
    }

    private int activeCount() {
        int n = 0;
        for (Task t : tasks) if (isActive(t)) n++;
        return n;
    }

    private void doDownload(Task t) {
        File part = new File(getCacheDir(), "store-" + safe(t.id) + ".part");
        File out = new File(getCacheDir(), "store-" + safe(t.id) + ".ipa");
        boolean ok = false;
        try {
            for (String u : candidates(t.url)) {
                if (t.canceled.get()) break;
                t.phaseMsg = getString(R.string.custom_store_dl_starting);
                t.percent = 0;
                broadcast();
                try {
                    if (download(t, u, part) && validIpa(part)) {
                        if (!part.renameTo(out)) {
                            copy(part, out);
                            //noinspection ResultOfMethodCallIgnored
                            part.delete();
                        }
                        if (out.length() > 0) { ok = true; break; }
                    }
                } catch (Exception e) {
                    Log.w(TAG, "下载尝试失败 " + u + ": " + e.getMessage());
                }
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
            if (t.canceled.get()) { finishTask(t, "canceled", getString(R.string.custom_download_canceled)); return; }
            if (!ok) { finishTask(t, "failed", getString(R.string.custom_store_dl_failed)); return; }

            t.percent = 100;
            t.phase = "installing";
            t.phaseMsg = getString(R.string.custom_installing);
            t.speed = 0;
            broadcast();
            updateNotification();

            Installer.installLocal(getApplicationContext(), out, success -> {
                //noinspection ResultOfMethodCallIgnored
                out.delete();
                if (t.canceled.get()) { finishTask(t, "canceled", getString(R.string.custom_download_canceled)); return; }
                if (success) finishTask(t, "done", getString(R.string.custom_install_done_toast));
                else finishTask(t, "failed", getString(R.string.custom_install_failed));
            });
        } catch (Exception e) {
            Log.w(TAG, "下载安装异常: " + e.getMessage(), e);
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            if (t.canceled.get()) { finishTask(t, "canceled", getString(R.string.custom_download_canceled)); return; }
            finishTask(t, "failed", getString(R.string.custom_download_failed,
                    e.getMessage() != null ? e.getMessage() : getString(R.string.custom_unknown_error)));
        }
    }

    private void finishTask(Task t, String phase, String msg) {
        t.phase = phase;
        t.phaseMsg = msg;
        t.speed = 0;
        if ("done".equals(phase)) t.percent = 100;
        broadcast();
        updateNotification();
        saveHistory();
        endIfIdle();
    }

    /** 下载单个 URL 到 part。仅表示字节写完整；IPA 有效性由 validIpa 另行校验。 */
    private boolean download(Task t, String u, File part) throws Exception {
        Probe pr = probe(u);
        if (!pr.usable) return false;
        final long size = pr.total;
        final boolean ranged = pr.ranged && size > 8L * 1024 * 1024 && size < 4L * 1024 * 1024 * 1024L;

        if (ranged) {
            final int threads = 6;
            final long chunk = size / threads;
            final long[] done = {0};
            final long t0 = System.currentTimeMillis();
            final long[] lastReport = {0};
            ExecutorService dp = Executors.newFixedThreadPool(threads);
            final CountDownLatch latch = new CountDownLatch(threads);
            final boolean[] failed = {false};
            try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) { raf.setLength(size); }
            for (int i = 0; i < threads; i++) {
                final long from = i * chunk;
                final long to = (i == threads - 1) ? size - 1 : (from + chunk - 1);
                dp.execute(() -> {
                    HttpURLConnection c = null;
                    try {
                        c = (HttpURLConnection) new URL(u).openConnection();
                        c.setConnectTimeout(10000);
                        c.setReadTimeout(20000);
                        c.setInstanceFollowRedirects(true);
                        c.setRequestProperty("Range", "bytes=" + from + "-" + to);
                        c.connect();
                        if (c.getResponseCode() != 206) { failed[0] = true; return; }
                        String cr = c.getHeaderField("Content-Range");
                        if (cr == null || !cr.toLowerCase(Locale.ROOT).startsWith("bytes " + from + "-")) {
                            failed[0] = true; return;
                        }
                        try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
                            raf.seek(from);
                            try (InputStream in = new BufferedInputStream(c.getInputStream())) {
                                byte[] buf = new byte[1 << 16];
                                int n;
                                while ((n = in.read(buf)) > 0) {
                                    if (t.canceled.get()) return;
                                    raf.write(buf, 0, n);
                                    synchronized (done) { done[0] += n; }
                                }
                            }
                        }
                    } catch (Exception e) {
                        failed[0] = true;
                    } finally {
                        if (c != null) c.disconnect();
                        latch.countDown();
                    }
                });
            }
            while (latch.getCount() > 0 && !t.canceled.get()) {
                final long d;
                synchronized (done) { d = done[0]; }
                long now = System.currentTimeMillis();
                if (now - lastReport[0] >= 250) { lastReport[0] = now; report(t, d, size, t0); }
                try { Thread.sleep(200); } catch (InterruptedException e) { break; }
            }
            latch.await(40, TimeUnit.SECONDS);
            dp.shutdownNow();
            if (t.canceled.get()) return false;
            return !failed[0] && part.length() == size;
        } else {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(25000);
            c.setInstanceFollowRedirects(true);
            c.connect();
            int rc = c.getResponseCode();
            if (rc != 200 && rc != 206) { c.disconnect(); return false; }
            long d = 0;
            final long t0 = System.currentTimeMillis();
            final long[] lastReport = {0};
            try (InputStream in = new BufferedInputStream(c.getInputStream());
                 FileOutputStream fo = new FileOutputStream(part)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (t.canceled.get()) { c.disconnect(); return false; }
                    fo.write(buf, 0, n);
                    d += n;
                    long now = System.currentTimeMillis();
                    if (now - lastReport[0] >= 250) {
                        lastReport[0] = now;
                        report(t, d, size > 0 ? size : d + 1, t0);
                    }
                }
            }
            c.disconnect();
            return part.length() > 0;
        }
    }

    private static final class Probe {
        boolean usable, ranged;
        long total = -1;
    }

    private static Probe probe(String u) throws Exception {
        Probe p = new Probe();
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(10000);
        c.setReadTimeout(12000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("Range", "bytes=0-0");
        try {
            c.connect();
            int code = c.getResponseCode();
            if (code != 200 && code != 206) return p;
            String ar = c.getHeaderField("Accept-Ranges");
            String cr = c.getHeaderField("Content-Range");
            long total = c.getContentLengthLong();
            if (code == 206 && cr != null && cr.contains("/")) {
                try { total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim()); }
                catch (Exception ignored) { }
                boolean startOK = cr.toLowerCase(Locale.ROOT).startsWith("bytes 0-0/");
                p.ranged = startOK && "bytes".equalsIgnoreCase(ar) && total > 0;
            }
            if (code == 206 && cr == null) p.ranged = false;
            p.total = total;
            p.usable = true;
        } finally {
            c.disconnect();
        }
        return p;
    }

    /** IPA 本质是 ZIP：头 4 字节必须是 PK\x03\x04 / PK\x05\x06 / PK\x07\x08。 */
    private static boolean validIpa(File f) {
        try (java.io.FileInputStream fi = new java.io.FileInputStream(f)) {
            byte[] h = new byte[4];
            if (fi.read(h) != 4) return false;
            return h[0] == 'P' && h[1] == 'K' && (h[2] == 3 || h[2] == 5 || h[2] == 7)
                    && (h[3] == 4 || h[3] == 6 || h[3] == 8);
        } catch (Exception e) { return false; }
    }

    private static void copy(File from, File to) throws Exception {
        try (InputStream in = new BufferedInputStream(new java.io.FileInputStream(from));
             FileOutputStream out = new FileOutputStream(to)) {
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        }
    }

    private static String safe(String s) {
        return s.replaceAll("[^A-Za-z0-9_-]", "_");
    }

    private void report(Task t, long doneBytes, long total, long t0) {
        long elapsed = System.currentTimeMillis() - t0;
        t.speed = elapsed > 0 ? doneBytes * 1000 / elapsed : 0;
        t.percent = total > 0 ? (int) Math.max(0, Math.min(100, doneBytes * 100 / total)) : 0;
        broadcast();
        updateNotification();
        // 广播可能被系统延迟/丢弃：节流写快照，界面轮询兜底，确保进度不卡在 0
        long now = System.currentTimeMillis();
        if (now - lastPersist >= 400) { lastPersist = now; saveHistory(); }
    }

    /** 按优先级轮换镜像；GitHub 系链接套多个加速，最后回退原始直连。 */
    private static List<String> candidates(String url) {
        List<String> l = new ArrayList<>();
        String low = url.toLowerCase(Locale.ROOT);
        boolean github = low.contains("github") || low.contains("objects.githubusercontent")
                || low.contains("githubusercontent") || low.contains("github.io");
        if (github) {
            l.addAll(Arrays.asList(
                    "https://ghfast.top/" + url,
                    "https://gh-proxy.com/" + url,
                    "https://ghproxy.net/" + url));
        }
        if (l.isEmpty() || !l.contains(url)) l.add(url);
        return l;
    }

    private void saveHistory() {
        try {
            JSONArray arr = new JSONArray();
            for (Task t : tasks) {
                JSONObject o = new JSONObject();
                o.put("id", t.id); o.put("name", t.name); o.put("url", t.url);
                o.put("version", t.version); o.put("phase", t.phase);
                o.put("phaseMsg", t.phaseMsg); o.put("percent", t.percent); o.put("speed", t.speed);
                arr.put(o);
            }
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_TASKS, arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void broadcast() {
        try {
            Intent it = new Intent(ACTION_STATE);
            JSONArray arr = new JSONArray();
            for (Task t : tasks) {
                JSONObject o = new JSONObject();
                o.put("id", t.id); o.put("name", t.name); o.put("url", t.url);
                o.put("version", t.version); o.put("phase", t.phase);
                o.put("phaseMsg", t.phaseMsg); o.put("percent", t.percent); o.put("speed", t.speed);
                arr.put(o);
            }
            it.putExtra("tasks", arr.toString());
            sendBroadcast(it);
        } catch (Exception ignored) { }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    getString(R.string.custom_store_dl_channel_name), NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(getString(R.string.custom_store_dl_channel_desc));
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private int piFlag() {
        return Build.VERSION.SDK_INT >= 31
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
    }

    private void startForegroundCompat() {
        Intent open = new Intent(this, DownloadsActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, piFlag());
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle(getString(R.string.custom_store_dl_notif_title))
                .setContentText(getString(R.string.custom_store_dl_starting))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .setWhen(System.currentTimeMillis());
        if (Build.VERSION.SDK_INT >= 26) {
            startForeground(NOTIF_ID, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, b.build());
        }
        updateNotification();
    }

    private void updateNotification() {
        try {
            if (!foreground) return;
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Intent open = new Intent(this, DownloadsActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 0, open, piFlag());
            Intent cancelIntent = new Intent(this, StoreDownloadService.class);
            cancelIntent.setAction(ACTION_CANCEL);
            PendingIntent cancelPi = PendingIntent.getService(this, 1, cancelIntent, piFlag());

            int active = activeCount();
            long totalSpeed = 0;
            int minPct = 100;
            boolean anyDownloading = false;
            for (Task t : tasks) if (isActive(t)) {
                totalSpeed += t.speed;
                if ("downloading".equals(t.phase)) { anyDownloading = true; minPct = Math.min(minPct, t.percent); }
            }
            String text;
            if (active == 0) text = getString(R.string.custom_store_dl_done);
            else if (totalSpeed > 0) text = getString(R.string.custom_store_dl_speed, formatSpeed(totalSpeed), active + "");
            else text = getString(R.string.custom_store_dl_count, active);

            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL);
            else b = new Notification.Builder(this);
            b.setSmallIcon(R.drawable.ic_stat_update)
                    .setContentTitle(getString(R.string.custom_store_dl_notif_title))
                    .setContentText(text)
                    .setOngoing(active > 0)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(pi)
                    .setWhen(System.currentTimeMillis());
            if (anyDownloading && active > 0) {
                b.setProgress(100, minPct, false);
                b.addAction(R.drawable.ic_stat_update, getString(R.string.custom_store_dl_cancel_all), cancelPi);
            }
            nm.notify(NOTIF_ID, b.build());
        } catch (Exception e) {
            Log.w(TAG, "通知更新失败: " + e.getMessage());
        }
    }

    private static String formatSpeed(long bps) {
        if (bps >= 1024 * 1024) return String.format(Locale.ROOT, "%.1f MB/s", bps / 1048576.0);
        return String.format(Locale.ROOT, "%d KB/s", bps / 1024);
    }

    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "idroid:store_download");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(30 * 60 * 1000L);
        }
    }

    private synchronized void endIfIdle() {
        if (activeCount() > 0) return;
        if (!foreground) return;
        foreground = false;
        try { stopForeground(Service.STOP_FOREGROUND_REMOVE); } catch (Exception ignored) { }
        try { if (wakeLock != null) wakeLock.release(); } catch (Exception ignored) { }
        wakeLock = null;
        stopSelf();
    }

    @Override
    public void onDestroy() {
        try { if (wakeLock != null) wakeLock.release(); } catch (Exception ignored) { }
        wakeLock = null;
        super.onDestroy();
    }
}
