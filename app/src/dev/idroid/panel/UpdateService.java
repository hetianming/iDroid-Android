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
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Downloads a GitHub update APK in the foreground (progress in the notification + broadcasts to
 * the UI) and then broadcasts "downloaded" with the ready APK path. Installation is done by the
 * UI through Android's system installer (ACTION_VIEW + FileProvider), no root required.
 */
public final class UpdateService extends Service {
    private static final String TAG = "UpdateService";

    public static final String ACTION_START = "dev.idroid.panel.custom1.update.START";
    public static final String ACTION_CANCEL = "dev.idroid.panel.custom1.update.CANCEL";
    public static final String ACTION_STATE = "dev.idroid.panel.custom1.update.STATE";
    /** [custom4] 用户从"安装未知应用"设置页授权返回后，首页用它触发续装。 */
    public static final String ACTION_RESUME_INSTALL = "dev.idroid.panel.custom1.update.RESUME_INSTALL";
    public static final String EXTRA_TAG = "tag";
    public static final String EXTRA_VERSION = "version";
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_SIZE = "size";
    private static final String CHANNEL_ID = "idroid_app_update";
    private static final int NOTIF_ID = 20240602;

    static volatile boolean running = false;
    static volatile String phase = "";
    static volatile String phaseMsg = "";
    static volatile int percent = 0;
    static volatile long speedBps = 0;
    static volatile String version = "";
    static volatile String apkPath = "";
    static final AtomicBoolean cancelled = new AtomicBoolean(false);
    /** [custom4] 已下载好但缺"安装未知应用"权限，等用户从设置页授权返回后续装。 */
    static volatile boolean awaitingPermission = false;

    public static void start(Context ctx, AppUpdater.UpdateInfo info) {
        Intent i = new Intent(ctx, UpdateService.class);
        i.setAction(ACTION_START);
        i.putExtra(EXTRA_TAG, info.tag);
        i.putExtra(EXTRA_VERSION, info.versionName);
        i.putExtra(EXTRA_URL, info.url);
        i.putExtra(EXTRA_SIZE, info.size);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void cancel(Context ctx) {
        Intent i = new Intent(ctx, UpdateService.class);
        i.setAction(ACTION_CANCEL);
        ctx.startService(i);
    }

    /** [custom4] 授权设置页返回后由首页调用，触发续装（仅在确实挂起时才启动服务）。 */
    public static void resumeInstallIfPending(Context ctx) {
        if (!awaitingPermission) return;
        Intent i = new Intent(ctx, UpdateService.class);
        i.setAction(ACTION_RESUME_INSTALL);
        ctx.startService(i);
    }

    private PowerManager.WakeLock wakeLock;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppLanguage.wrap(base));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_CANCEL.equals(action)) {
            cancelled.set(true);
            awaitingPermission = false;
            phase = "cancelled";
            phaseMsg = getString(R.string.custom_us_canceling);
            broadcast();
            updateNotification();
        } else if (ACTION_RESUME_INSTALL.equals(action)) {
            // [custom4] 从设置页授权返回：Service 已被 stopSelf，这里重新启动只处理续装。
            startForegroundCompat();
            resumeInstallAfterPermission();
        } else if (ACTION_START.equals(action)) {
            if (running) return START_NOT_STICKY;
            String url = intent.getStringExtra(EXTRA_URL);
            if (url == null) return START_NOT_STICKY;
            String tag = intent.getStringExtra(EXTRA_TAG);
            if (tag == null) tag = "update";
            version = intent.getStringExtra(EXTRA_VERSION) != null ? intent.getStringExtra(EXTRA_VERSION) : tag;
            long size = intent.getLongExtra(EXTRA_SIZE, 0L);
            apkPath = "";
            cancelled.set(false);
            phase = "downloading";
            phaseMsg = getString(R.string.custom_update_downloading);
            percent = 0;
            speedBps = 0L;
            running = true;
            acquireWakeLock();
            startForegroundCompat();
            final String fTag = tag, fUrl = url;
            final long fSize = size;
            Thread t = new Thread(() -> doUpdate(fTag, fUrl, fSize), "app-update");
            t.setDaemon(false);
            t.start();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        try {
            if (wakeLock != null) wakeLock.release();
        } catch (Exception ignored) {
        }
        wakeLock = null;
        super.onDestroy();
    }

    private void doUpdate(String tag, String url, long size) {
        try {
            broadcast();
            updateNotification();
            AppUpdater.UpdateInfo info = new AppUpdater.UpdateInfo(
                    tag, version, "", url, "", size);
            String safe = tag.replaceAll("[^A-Za-z0-9._-]", "_");
            File target = new File(getCacheDir(), "update_" + safe + ".apk");
            File apk = AppUpdater.download(getApplicationContext(), info, target, cancelled,
                    new AppUpdater.Progress() {
                        @Override
                        public void onProgress(long done, long total) {
                            percent = total > 0 ? (int) Math.max(0, Math.min(100, done * 100 / total)) : 0;
                            broadcast();
                            updateNotification();
                        }

                        @Override
                        public void onState(String message) {
                            phaseMsg = message;
                            broadcast();
                            updateNotification();
                        }

                        @Override
                        public void onSpeed(long bytesPerSec) {
                            speedBps = bytesPerSec;
                            broadcast();
                            updateNotification();
                        }
                    });

            if (cancelled.get()) {
                finishCancelled();
                return;
            }
            if (apk == null) {
                phase = "failed";
                phaseMsg = getString(R.string.custom_us_download_fail_retry);
                broadcast();
                updateNotification();
                finishCommon();
                return;
            }

            // Move to the stable path exposed by UpdateFileProvider.
            File ready = new File(getCacheDir(), UpdateFileProvider.APK_NAME);
            //noinspection ResultOfMethodCallIgnored
            ready.delete();
            if (!apk.renameTo(ready)) {
                java.io.InputStream in = new java.io.FileInputStream(apk);
                java.io.OutputStream out = new java.io.FileOutputStream(ready);
                byte[] buf = new byte[128 * 1024];
                int r;
                while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                in.close();
                out.close();
                //noinspection ResultOfMethodCallIgnored
                apk.delete();
            }

            percent = 100;
            apkPath = ready.getAbsolutePath();

            // Root silent overlay install (no hook of SystemUI / lockscreen).
            phase = "installing";
            phaseMsg = getString(R.string.custom_us_installing_root);
            broadcast();
            updateNotification();
            Log.i(TAG, "开始静默安装: " + apkPath + " (" + ready.length() + " bytes)");
            RootShell.ShellResult r = AppUpdater.install(ready);
            if (cancelled.get()) {
                finishCancelled();
                return;
            }
            if (AppUpdater.installSucceeded(r)) {
                phase = "done";
                phaseMsg = getString(R.string.custom_update_restarting);
                Log.i(TAG, "更新安装成功: " + version);
                // [v14.1 定制] 自更新成功后，顺手把内置 NoNavBar LSPosed 模块也静默装上
                //（root 已可用才会走到这里；失败不影响更新结果）。
                try {
                    if (HookModuleInstaller.ensureInstalled(this)) {
                        Log.i(TAG, "NoNavBar 模块已随更新自动安装");
                    }
                } catch (Throwable ignored) {
                }
            } else {
                // Root silent install unavailable (no ROOT / pm install refused):
                // fall back to Android's own installer, handing over the verified APK.
                String detail = r != null && r.stderr != null ? r.stderr.trim() : "";
                if (detail.isEmpty() && r != null && r.stdout != null) detail = r.stdout.trim();
                Log.w(TAG, "静默安装未成功，回退系统安装器: " + detail);
                if (!canInstallUnknownApps()) {
                    // [custom4] Android 8+：没有"安装未知应用"权限时系统安装器会直接拒绝
                    // （弹"XX没有权限安装"）。先去设置页引导用户授权，回来后再自动续装。
                    awaitingPermission = true;
                    phase = "need_permission";
                    phaseMsg = getString(R.string.custom_us_need_permission);
                    Log.w(TAG, "缺少安装未知应用权限，引导去设置页授权");
                    try {
                        Intent setting = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                        setting.setData(android.net.Uri.parse("package:" + getPackageName()));
                        setting.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(setting);
                        Log.i(TAG, "已打开安装未知应用权限设置页");
                    } catch (Exception se) {
                        Log.w(TAG, "打开安装权限设置页失败: " + se.getMessage());
                    }
                } else if (openSystemInstaller()) {
                    phase = "system_installer";
                    phaseMsg = getString(R.string.custom_us_system_installer);
                } else {
                    phase = "failed";
                    if (detail.length() > 160) detail = detail.substring(0, 160);
                    phaseMsg = getString(R.string.custom_us_install_fail_detail,
                            detail.isEmpty() ? getString(R.string.custom_us_grant_root) : detail);
                }
            }
            broadcast();
            updateNotification();
        } catch (Exception e) {
            Log.w(TAG, "更新异常: " + e.getMessage(), e);
            if (cancelled.get()) {
                finishCancelled();
                return;
            }
            phase = "failed";
            phaseMsg = getString(R.string.custom_us_failed_prefix,
                    e.getMessage() != null ? e.getMessage() : getString(R.string.custom_unknown_error));
            broadcast();
            updateNotification();
        }
        finishCommon();
    }

    private void finishCancelled() {
        File[] files = getCacheDir().listFiles((d, n) -> n.startsWith("update_") && n.endsWith(".apk"));
        if (files != null) for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        phase = "cancelled";
        phaseMsg = getString(R.string.custom_update_canceled);
        broadcast();
        updateNotification();
        finishCommon();
    }

    private void finishCommon() {
        running = false;
        try {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm == null) return;
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "idroid:app_update");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire(10 * 60 * 1000L);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, getString(R.string.custom_us_channel_name), NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(getString(R.string.custom_us_channel_desc));
        nm.createNotificationChannel(ch);
    }

    /** [custom4] Android 8+ 是否已授予本 App「安装未知来源应用」权限。 */
    private boolean canInstallUnknownApps() {
        if (Build.VERSION.SDK_INT < 26) return true;
        try {
            return getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * [custom4] 首页从系统设置页授权返回后调用：若之前因缺权限而挂起，现在已授权，
     * 就把下载好的 APK 交给系统安装器继续安装。清掉挂起标志，避免重复拉起。
     * @return true 表示已拉起安装器
     */
    boolean resumeInstallAfterPermission() {
        if (!awaitingPermission) return false;
        if (!canInstallUnknownApps()) return false;
        awaitingPermission = false;
        Log.i(TAG, "已获得安装未知应用权限，恢复安装");
        if (openSystemInstaller()) {
            phase = "system_installer";
            phaseMsg = getString(R.string.custom_us_system_installer);
            broadcast();
            updateNotification();
            return true;
        }
        phase = "failed";
        phaseMsg = getString(R.string.custom_us_install_fail_detail,
                getString(R.string.custom_us_grant_root));
        broadcast();
        updateNotification();
        return false;
    }

    /**
     * Hand the verified update APK to Android's own installer (no root needed).
     * The APK was already moved to UpdateFileProvider's stable path, exposed via a
     * content:// URI with a short-lived read grant; the user just confirms on the
     * system install screen. Returns false if no installer can handle the request.
     */
    private boolean openSystemInstaller() {
        android.net.Uri uri = UpdateFileProvider.apkUri();
        // ACTION_INSTALL_PACKAGE 在 Android 11+(targetSdk 30+) 属受限 intent，
        // 且 resolveActivity() 受 package visibility 限制常返回 null 导致误判失败——
        // 这正是"下载完卡在无法安装"的根因。改用官方推荐的 ACTION_VIEW + mime。
        Intent install = new Intent(Intent.ACTION_VIEW);
        install.setDataAndType(uri, "application/vnd.android.package-archive");
        install.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);

        // 尽力给解析到的安装器显式授权（ColorOS/部分 ROM 需要）。解析不到也照样发起，
        // 不再因为 resolveActivity()==null 就判失败——FLAG_GRANT_READ_URI_PERMISSION 已够用。
        try {
            android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(install, 0);
            if (ri != null && ri.activityInfo != null && ri.activityInfo.packageName != null) {
                grantUriPermission(ri.activityInfo.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Log.i(TAG, "系统安装器包: " + ri.activityInfo.packageName);
            } else {
                Log.i(TAG, "resolveActivity 未解析到安装器（package visibility），仍尝试 ACTION_VIEW");
            }
        } catch (Throwable ignored) {
        }
        try {
            startActivity(install);
            Log.i(TAG, "已拉起系统安装器: " + uri);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "ACTION_VIEW 拉起失败: " + e.getMessage());
            return false;
        }
    }

    private int piFlag() {
        return Build.VERSION.SDK_INT >= 31
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
    }

    private void startForegroundCompat() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private Notification buildNotification() {
        PendingIntent pi;
        if ("system_installer".equals(phase)) {
            // Tapping the notification re-opens the system installer for confirmation.
            android.net.Uri uri = UpdateFileProvider.apkUri();
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            pi = PendingIntent.getActivity(this, 0, install, piFlag());
        } else if ("need_permission".equals(phase)) {
            // [custom4] 点击通知直达"安装未知应用"授权设置页。
            Intent setting = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
            setting.setData(android.net.Uri.parse("package:" + getPackageName()));
            pi = PendingIntent.getActivity(this, 0, setting, piFlag());
        } else {
            Intent open = new Intent(this, HomeActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            pi = PendingIntent.getActivity(this, 0, open, piFlag());
        }
        Intent cancelIntent = new Intent(this, UpdateService.class);
        cancelIntent.setAction(ACTION_CANCEL);
        PendingIntent cancelPi = PendingIntent.getService(this, 1, cancelIntent, piFlag());

        String text;
        if ("installing".equals(phase)) text = getString(R.string.custom_us_notif_installing);
        else if ("system_installer".equals(phase)) text = getString(R.string.custom_us_notif_system_installer);
        else if ("need_permission".equals(phase)) text = getString(R.string.custom_us_need_permission);
        else if ("downloaded".equals(phase)) text = getString(R.string.custom_us_notif_downloaded);
        else if ("failed".equals(phase)) text = getString(R.string.custom_us_notif_failed);
        else if ("cancelled".equals(phase)) text = getString(R.string.custom_update_canceled);
        else text = getString(R.string.custom_us_notif_percent, percent);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CHANNEL_ID);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle(getString(R.string.custom_us_notif_title, version))
                .setContentText(text)
                .setOngoing("downloading".equals(phase))
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .setWhen(System.currentTimeMillis());
        if ("downloading".equals(phase)) b.setProgress(100, percent, false);
        if ("downloading".equals(phase)) b.addAction(R.drawable.ic_stat_update, getString(R.string.custom_cancel), cancelPi);
        return b.build();
    }

    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification());
        } catch (Exception e) {
            Log.w(TAG, "更新通知失败: " + e.getMessage());
        }
    }

    private void broadcast() {
        Intent i = new Intent(ACTION_STATE).setPackage(getPackageName());
        i.putExtra("phase", phase);
        i.putExtra("phaseMsg", phaseMsg);
        i.putExtra("percent", percent);
        i.putExtra("speed", speedBps);
        i.putExtra("version", version);
        i.putExtra("apkPath", apkPath);
        sendBroadcast(i);
    }
}
