// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Application;
import android.content.Context;
import android.content.res.Resources;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Gives the application context the language chosen in Settings (AppLanguage). The resources
 * are looked up on each call so a new choice applies without restarting the process.
 */
public final class IdroidApp extends Application {
    private volatile String localizedTag = "";
    private volatile Context localized;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        // [诊断] 尽可能早地安装崩溃捕获：打印到 logcat + 写到 /sdcard/iDroidCrash.txt，
        // 然后启动报错页；延迟退出，给报错页留出显示时间。
        try {
            Thread.setDefaultUncaughtExceptionHandler((thread, err) -> {
                String stack;
                try {
                    StringWriter sw = new StringWriter();
                    PrintWriter pw = new PrintWriter(sw);
                    pw.println("Thread: " + thread.getName());
                    err.printStackTrace(pw);
                    pw.flush();
                    stack = sw.toString();
                } catch (Throwable t) {
                    stack = String.valueOf(err);
                }
                Log.e("iDroidCrash", stack);
                try {
                    File f = new File(android.os.Environment.getExternalStorageDirectory(), "iDroidCrash.txt");
                    FileWriter fw = new FileWriter(f, false);
                    fw.write(stack);
                    fw.close();
                } catch (Throwable ignored) {
                }
                try {
                    android.content.Intent i = new android.content.Intent(this, CrashReportActivity.class);
                    i.putExtra("stack", stack);
                    i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Throwable ignored) {
                }
                // Do NOT delegate to the system handler (it kills the process immediately,
                // before the report page can render). Give it a moment, then exit.
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    android.os.Process.killProcess(android.os.Process.myPid());
                    System.exit(2);
                }, 4000L);
            });
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // [诊断] 冷启动时抓取上次可能发生的 native 崩溃日志（tombstone + logcat），
        // 用 root 写到 /sdcard/iDroidCrashLog.txt，供用户发回定位首页秒退根因。
        // 放到后台线程，避免拖慢启动。
        try {
            new Thread(() -> NativeCrashLog.capture(), "native-crash-log").start();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public Resources getResources() {
        String tag = AppLanguage.saved(this);
        if (tag.isEmpty()) return super.getResources();
        Context c = localized;
        if (c == null || !tag.equals(localizedTag)) {
            synchronized (this) {
                if (localized == null || !tag.equals(localizedTag)) {
                    localized = AppLanguage.wrap(getBaseContext(), tag);
                    localizedTag = tag;
                }
                c = localized;
            }
        }
        return c.getResources();
    }
}
