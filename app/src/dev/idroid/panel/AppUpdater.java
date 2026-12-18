// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipFile;

/**
 * App self-update core. On demand (and once at launch) checks the latest GitHub Release of this
 * custom build, compares its version with the installed one, downloads the APK with resumable
 * range requests and validates it (size + ZIP integrity) before handing it to the system
 * installer. No root is used: installation is confirmed by Android's own install screen.
 *
 * Adapted from the open-source updater of hetianming/gunyah-AndunxVM (GPL-3.0), translated to
 * Java and pointed at this project's repository.
 */
final class AppUpdater {
    private static final String OWNER_REPO = "hetianming/iDroid-Android";
    private static final String UA = "iDroid-Updater/1.0 (Linux; Android)";
    private static final String SP = "idroid_update";
    // 并发探测后记下的最快镜像节点（完整 URL），下载时优先使用；为 null 时按 candidateUrls 顺序。
    private static volatile String lastFastUrl = null;
    private static final String K_SKIPPED = "skipped_tag";

    static final int STATE_NO_UPDATE = 0;
    static final int STATE_AVAILABLE = 1;
    static final int STATE_FAILED = 2;

    static final class UpdateInfo {
        final String tag, versionName, body, url, page;
        final long size;

        UpdateInfo(String tag, String versionName, String body, String url, String page, long size) {
            this.tag = tag;
            this.versionName = versionName;
            this.body = body;
            this.url = url;
            this.page = page;
            this.size = size;
        }
    }

    interface Result {
        void done(int state, UpdateInfo info, String message);
    }

    interface Progress {
        void onProgress(long done, long total);

        void onState(String message);

        /** 每秒上报一次实时下载速度，0 表示尚未测得。默认空实现以兼容旧调用方。 */
        default void onSpeed(long bytesPerSec) { }
    }

    private AppUpdater() {}

    /** Check on a background thread; the result comes back on the main thread. */
    static void check(Context context, final Result cb) {
        final Context app = context.getApplicationContext();
        Thread t = new Thread(() -> {
            final int[] state = new int[1];
            final UpdateInfo[] info = new UpdateInfo[1];
            final String[] msg = new String[1];
            doCheck(app, state, info, msg);
            new Handler(Looper.getMainLooper()).post(() -> cb.done(state[0], info[0], msg[0]));
        }, "update-check");
        t.setDaemon(true);
        t.start();
    }

    private static void doCheck(Context c, int[] state, UpdateInfo[] out, String[] msg) {
        String raw = httpGetFirst(apiUrls());
        if (raw == null || raw.trim().isEmpty()) {
            state[0] = STATE_FAILED;
            msg[0] = c.getString(R.string.custom_up_no_info);
            return;
        }
        UpdateInfo info;
        try {
            info = parseRelease(raw);
        } catch (Exception e) {
            info = null;
        }
        if (info == null || info.tag == null || info.tag.trim().isEmpty()) {
            // [本地定制] 拿到的 release 没有可解析的更新数据（例如刚发布、APK 尚未挂上，
            // 或返回内容异常）——这不是"检查失败"，只是暂时没有可用更新。
            // 真正的网络异常在上面 raw == null 分支已是 STATE_FAILED，保留失败提示。
            state[0] = STATE_NO_UPDATE;
            return;
        }
        long local = versionValue(currentVersion(c));
        long remote = versionValue(info.versionName);
        if (remote <= local) {
            state[0] = STATE_NO_UPDATE;
            return;
        }
        SharedPreferences p = prefs(c);
        if (info.tag.equals(p.getString(K_SKIPPED, ""))) {
            state[0] = STATE_NO_UPDATE;
            return;
        }
        state[0] = STATE_AVAILABLE;
        out[0] = info;
    }

    static void skipThisVersion(Context c, String tag) {
        prefs(c).edit().putString(K_SKIPPED, tag).apply();
    }

    static void clearSkip(Context c) {
        prefs(c).edit().remove(K_SKIPPED).apply();
    }

    static String currentVersion(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "0.0";
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    /** Download the APK (resumable, multi-host fallback). Returns a validated file or null. */
    static File download(Context c, UpdateInfo info, File target, AtomicBoolean cancelled, Progress cb) {
        if (target.getParentFile() != null) target.getParentFile().mkdirs();
        long total = info.size > 0 ? info.size : probeLength(info.url);
        if (total <= 0) {
            cb.onState(c.getString(R.string.custom_up_no_size));
            return null;
        }
        if (target.exists() && target.length() == total && verify(target, total)) {
            cb.onProgress(total, total);
            return target;
        }
        long from = target.exists() ? target.length() : 0L;
        if (from >= total) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            from = 0L;
        }
        List<String> urls = candidateUrls(info.url);
        String lastErr = "";
        cb.onState(c.getString(R.string.custom_up_downloading_nodes));
        for (String base : urls) {
            if (cancelled.get()) return null;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(base).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                // 关键修复1：读超时 20s→9s。节点断流后最多卡 9 秒就判定并切换，
                // 不再出现「进度条停在 88% 二十秒纹丝不动」的假死。
                conn.setReadTimeout(9000);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Accept-Encoding", "identity");
                if (from > 0) conn.setRequestProperty("Range", "bytes=" + from + "-");
                int code = conn.getResponseCode();
                if (code < 200 || code > 299) {
                    lastErr = "HTTP " + code;
                    continue;
                }
                // 已有进度但节点不认 Range（返回 200）：若从头写会丢弃已下载字节，
                // 直接跳过该节点，找支持断点续传的镜像，绝不把进度打回 0。
                if (from > 0 && code != 206) {
                    lastErr = "node ignores Range";
                    continue;
                }
                long start = (code == 206) ? from : 0L;
                RandomAccessFile f = new RandomAccessFile(target, "rw");
                try (java.io.InputStream ins = conn.getInputStream()) {
                    if (start == 0L) f.setLength(0L);  // 从头开始，丢弃残留尾巴
                    f.seek(start);
                    byte[] buf = new byte[128 * 1024];
                    long done = start;
                    long nodeStartMs = System.currentTimeMillis();
                    long windowStart = nodeStartMs;
                    long windowBytes = 0L;
                    long speedStart = nodeStartMs;
                    long speedBytes = 0L;
                    boolean abandon = false;
                    int r;
                    while (!cancelled.get() && (r = ins.read(buf)) >= 0) {
                        f.write(buf, 0, r);
                        done += r;
                        windowBytes += r;
                        speedBytes += r;
                        cb.onProgress(done, total);
                        long now = System.currentTimeMillis();
                        // 每秒上报速度，UI 据此区分「在慢慢下」和「卡死」。
                        if (now - speedStart >= 1000L) {
                            cb.onSpeed(speedBytes * 1000L / (now - speedStart));
                            speedStart = now;
                            speedBytes = 0L;
                        }
                        // 龟速保护：6 秒窗口低于 200KB（约 33KB/s）即切换，比原来 15KB/s 更灵敏。
                        long span = now - windowStart;
                        if (span >= 6000L) {
                            if (windowBytes < 200L * 1024L) { abandon = true; break; }
                            windowStart = now;
                            windowBytes = 0L;
                        }
                        // 关键修复3：单节点总时长上限 75 秒，杜绝一个节点以「够快不触发龟速、
                        // 但又下不完」的速度长期磨，把整体进度钉在某个百分比。
                        if (now - nodeStartMs > 75000L) { abandon = true; break; }
                    }
                } finally {
                    f.close();
                }
                if (cancelled.get()) return null;
                // 关键修复2：无论正常读完、龟速切换还是超时，一律用已落盘长度更新续传点。
                long len = target.length();
                if (len > from) from = len;
                if (from >= total) {
                    // 已下满才校验；下满却校验失败说明文件损坏，删掉从头来。
                    if (verify(target, total)) {
                        cb.onProgress(total, total);
                        cb.onSpeed(0L);
                        return target;
                    }
                    lastErr = c.getString(R.string.custom_up_verify_fail);
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                    from = 0L;
                    continue;
                }
                // 未下满（节点提前断流 / 龟速 / 超时）：保留已下载字节，换下一节点续传，
                // 绝不删除、绝不从头。这是「88%→从头→又 88%」死循环的根源。
                lastErr = c.getString(R.string.custom_up_slow_node);
                continue;
            } catch (Exception e) {
                lastErr = e.getMessage() != null && e.getMessage().length() > 100
                        ? e.getMessage().substring(0, 100) : (e.getMessage() != null ? e.getMessage() : c.getString(R.string.custom_up_network_error));
                // 关键修复2：异常（超时 / 连接重置）同样从已落盘处续传，不能丢进度。
                if (target.exists()) {
                    long len = target.length();
                    if (len > from) from = len;
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        cb.onState(c.getString(R.string.custom_download_failed, lastErr.isEmpty() ? c.getString(R.string.custom_unknown_error) : lastErr));
        cb.onSpeed(0L);
        return null;
    }

    /** Root silent overlay install. Caller must ensure the signature matches the installed app. */
    static RootShell.ShellResult install(File apk) {
        String p = RootShell.shEscape(apk.getAbsolutePath());
        RootShell.exec("chmod 0644 '" + p + "'", 10000);
        return RootShell.exec("pm install -r '" + p + "'", 180000);
    }

    static boolean installSucceeded(RootShell.ShellResult r) {
        if (r == null || !r.success()) return false;
        String s = (r.stdout == null ? "" : r.stdout) + (r.stderr == null ? "" : r.stderr);
        return s.toLowerCase(Locale.US).contains("success");
    }

    private static boolean verify(File file, long expected) {
        if (!file.exists() || file.length() != expected) return false;
        try (ZipFile z = new ZipFile(file)) {
            return z.getEntry("AndroidManifest.xml") != null && z.getEntry("classes.dex") != null;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 国内 GitHub 加速：镜像节点优先、官方直连垫底。节点可用性会随时间变化，这里放多个
     * 当前可用的镜像，下载前再用 probeLength 并发探测挑最快的一个，避免单一节点失效拖死全程。
     */
    private static final String[] MIRRORS = {
            "https://gh-proxy.com/",
            "https://ghfast.top/",
            "https://gh.monlor.com/",
            "https://ghproxy.net/"
    };

    private static List<String> apiUrls() {
        String path = "repos/" + OWNER_REPO + "/releases/latest";
        List<String> urls = new ArrayList<>();
        for (String m : MIRRORS) urls.add(m + "https://api.github.com/" + path);
        urls.add("https://api.github.com/" + path);  // 官方直连兜底
        return urls;
    }

    private static List<String> candidateUrls(String raw) {
        List<String> urls = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return urls;
        // 最快节点（若探测到）插到最前
        if (lastFastUrl != null && !lastFastUrl.equals(raw)) urls.add(lastFastUrl);
        for (String m : MIRRORS) {
            String u = m + raw;
            if (!urls.contains(u)) urls.add(u);
        }
        urls.add(raw);  // 官方直连兜底
        return urls;
    }

    private static String httpGetFirst(List<String> urls) {
        for (String u : urls) {
            try {
                String s = httpGet(u, 12000);
                if (s != null && !s.trim().isEmpty() && s.contains("tag_name")) return s;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String httpGet(String url, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            int code = conn.getResponseCode();
            if (code < 200 || code > 299) return null;
            java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * 并发探测所有候选节点：谁最快返回一个有效 Content-Length 就用谁，并记下该节点供下载
     * 优先使用。原来的串行探测会被第一个卡死的节点（官方直连）拖住十几秒，这是"卡在准备中"
     * 的主要原因。这里全部并行、统一限时，任一节点成功即可立即继续。
     */
    private static long probeLength(String url) {
        final List<String> urls = candidateUrls(url);
        final CountDownLatch latch = new CountDownLatch(urls.size());
        final AtomicLong bestLen = new AtomicLong(-1L);
        final AtomicLong bestMs = new AtomicLong(Long.MAX_VALUE);
        final AtomicReference<String> bestUrl = new AtomicReference<>(null);
        for (final String u : urls) {
            new Thread(() -> {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(u).openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setRequestProperty("User-Agent", UA);
                    conn.setRequestProperty("Accept-Encoding", "identity");
                    conn.setRequestProperty("Range", "bytes=0-0");  // 只取 1 字节，镜像普遍支持而 HEAD 常被拒
                    long t0 = System.currentTimeMillis();
                    int code = conn.getResponseCode();
                    long len = -1L;
                    String cr = conn.getHeaderField("Content-Range");
                    if (code == 206 && cr != null && cr.contains("/")) {
                        // Content-Range 形如 bytes 0-0/12345，取斜杠后的总长
                        try { len = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1)); }
                        catch (NumberFormatException ignored) { }
                    }
                    if (len < 0) len = conn.getHeaderFieldLong("Content-Length", -1L);
                    // 读掉这一字节并关闭，避免连接挂着不放
                    java.io.InputStream probeIn = conn.getInputStream();
                    try { probeIn.read(); } catch (Exception ignored) { }
                    probeIn.close();
                    if (code >= 200 && code < 400 && len > 0) {
                        long ms = System.currentTimeMillis() - t0;
                        if (ms < bestMs.get()) {
                            bestMs.set(ms);
                            bestLen.set(len);
                            bestUrl.set(u);
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                    latch.countDown();
                }
            }, "probe-" + urls.indexOf(u)).start();
        }
        try {
            latch.await(9, TimeUnit.SECONDS);  // 所有节点统一硬上限，不让任何一个拖死
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        long len = bestLen.get();
        if (len > 0 && bestUrl.get() != null) lastFastUrl = bestUrl.get();
        return len;
    }

    private static UpdateInfo parseRelease(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        String tag = o.optString("tag_name", "");
        if (tag.trim().isEmpty()) return null;
        String url = "", page = o.optString("html_url", "");
        long size = 0L;
        JSONArray assets = o.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                String name = a.optString("name", "");
                if (name.toLowerCase(Locale.US).endsWith(".apk")) {
                    url = a.optString("browser_download_url", "");
                    size = a.optLong("size", 0L);
                    break;
                }
            }
        }
        if (url.isEmpty()) return null;
        String version = tag.replaceFirst("^[vV]", "");
        return new UpdateInfo(tag, version, o.optString("body", ""), url, page, size);
    }

    /**
     * Turn "0.9-34-bt-custom6" into a comparable integer. The first three numeric
     * groups form the major value (kept identical to the legacy comparison so an
     * old client still sees the bump); the customN suffix is the low-order digit so
     * successive custom builds of the same upstream version compare correctly.
     */
    private static long versionValue(String s) {
        String str = s == null ? "" : s;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(str);
        List<Long> nums = new ArrayList<>();
        while (m.find() && nums.size() < 3) {
            try {
                nums.add(Long.parseLong(m.group()));
            } catch (NumberFormatException e) {
                nums.add(0L);
            }
        }
        long v = 0;
        for (int i = 0; i < 3; i++) {
            v = v * 100000L + Math.min(99999L, nums.size() > i ? nums.get(i) : 0L);
        }
        // customN as the low-order segment: only the explicit "custom" tag counts,
        // so a git hash such as "g59a40f9" is never mistaken for a build number.
        v *= 100000L;
        java.util.regex.Matcher cm = java.util.regex.Pattern.compile("[cC]ustom(\\d+)").matcher(str);
        if (cm.find()) {
            try {
                v += Math.min(99999L, Long.parseLong(cm.group(1)));
            } catch (NumberFormatException ignored) {
            }
        }
        return v;
    }
}
