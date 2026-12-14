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
import java.util.concurrent.atomic.AtomicBoolean;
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
            msg[0] = "未能获取更新信息（网络异常），请稍后重试";
            return;
        }
        UpdateInfo info;
        try {
            info = parseRelease(raw);
        } catch (Exception e) {
            info = null;
        }
        if (info == null || info.tag == null || info.tag.trim().isEmpty()) {
            state[0] = STATE_FAILED;
            msg[0] = "暂无可用更新";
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
    static File download(UpdateInfo info, File target, AtomicBoolean cancelled, Progress cb) {
        if (target.getParentFile() != null) target.getParentFile().mkdirs();
        long total = info.size > 0 ? info.size : probeLength(info.url);
        if (total <= 0) {
            cb.onState("无法获取更新包大小，请检查网络后重试");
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
        cb.onState("正在下载更新包…");
        for (String base : urls) {
            if (cancelled.get()) return null;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(base).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", UA);
                conn.setRequestProperty("Accept-Encoding", "identity");
                if (from > 0) conn.setRequestProperty("Range", "bytes=" + from + "-");
                int code = conn.getResponseCode();
                if (code < 200 || code > 299) {
                    lastErr = "HTTP " + code;
                    continue;
                }
                long start = (code == 206) ? from : 0L;
                // Write from the connection stream into the file at 'start'.
                RandomAccessFile f = new RandomAccessFile(target, "rw");
                try (java.io.InputStream ins = conn.getInputStream()) {
                    if (start == 0L) f.setLength(0L);  // server ignored Range: start fresh, drop stale tail
                    f.seek(start);
                    byte[] buf = new byte[128 * 1024];
                    long done = start;
                    int r;
                    while (!cancelled.get() && (r = ins.read(buf)) >= 0) {
                        f.write(buf, 0, r);
                        done += r;
                        cb.onProgress(done, total);
                    }
                } finally {
                    f.close();
                }
                if (cancelled.get()) return null;
                if (verify(target, total)) {
                    cb.onProgress(total, total);
                    return target;
                }
                lastErr = "更新包校验失败";
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                from = 0L;
            } catch (Exception e) {
                lastErr = e.getMessage() != null && e.getMessage().length() > 100
                        ? e.getMessage().substring(0, 100) : (e.getMessage() != null ? e.getMessage() : "网络错误");
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        cb.onState("下载失败：" + (lastErr.isEmpty() ? "未知错误" : lastErr));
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

    private static List<String> apiUrls() {
        String path = "repos/" + OWNER_REPO + "/releases/latest";
        List<String> urls = new ArrayList<>();
        urls.add("https://api.github.com/" + path);
        urls.add("https://gh-proxy.com/https://api.github.com/" + path);
        urls.add("https://ghfast.top/https://api.github.com/" + path);
        urls.add("https://ghproxy.net/https://api.github.com/" + path);
        return urls;
    }

    private static List<String> candidateUrls(String raw) {
        List<String> urls = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return urls;
        urls.add(raw);
        urls.add("https://gh-proxy.com/" + raw);
        urls.add("https://ghfast.top/" + raw);
        urls.add("https://ghproxy.net/" + raw);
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

    private static long probeLength(String url) {
        for (String u : candidateUrls(url)) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(u).openConnection();
                conn.setRequestMethod("HEAD");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("User-Agent", UA);
                long len = conn.getHeaderFieldLong("Content-Length", -1L);
                conn.disconnect();
                if (len > 0) return len;
            } catch (Exception e) {
                if (conn != null) conn.disconnect();
            }
        }
        return -1L;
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

    /** Turn "0.8-beta1" into a comparable integer: 0*1e10 + 8*1e5 + 1. */
    private static long versionValue(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(s == null ? "" : s);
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
        return v;
    }
}
