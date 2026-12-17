// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

/**
 * 文件访问权限（/sdcard）。iDroid 本来就在 root 环境运行，所以优先用 root 静默授予，
 * 用户无感；root 不可用时回退到系统“所有文件访问”设置页，并且只在首次引导一次。
 *
 * Android 11+ 用 MANAGE_EXTERNAL_STORAGE（AppOps: MANAGE_EXTERNAL_STORAGE），
 * 更低版本用运行时的 READ/WRITE_EXTERNAL_STORAGE。
 */
final class StoragePermission {
    private static final String PREF = "idroid_storage_perm";
    private static final String KEY_ASKED = "asked";

    private StoragePermission() {}

    static boolean has(Context c) {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * 首次启动调用：已有权限直接返回；否则后台用 root 静默授予。root 不可用时不在这里
     * 打断首页，只在用户真正要选文件（FileBrowserActivity）时再弹窗引导。
     */
    static void ensureSilent(Context c) {
        if (has(c)) return;
        new Thread(() -> grantByRoot(c.getApplicationContext()), "storage-grant").start();
    }

    /** 用户要浏览文件但仍无权限时调用：先尝试 root，仍失败则弹窗引导去设置页。 */
    static void ensure(Activity a, Runnable onGranted) {
        if (has(a)) { if (onGranted != null) onGranted.run(); return; }
        new Thread(() -> {
            boolean ok = grantByRoot(a.getApplicationContext());
            a.runOnUiThread(() -> {
                if (has(a)) { if (onGranted != null) onGranted.run(); }
                else askUser(a, onGranted);
            });
        }, "storage-grant").start();
    }

    /**
     * [custom34] 安装本地 IPSW/IPA 前同步确保 app 进程能直接读 /sdcard。
     * 内建文件管理器返回绝对路径（file://），需要 app 进程持有存储权限；manifest 未声明时
     * root 授予无效。现已在 manifest 声明 READ/MANAGE_EXTERNAL_STORAGE，这里同步补一次授予，
     * 避免用户从「所有文件访问」未开的状态直接选固件导致 EACCES。不触碰首页启动流程。
     */
    static void ensureForLocalFile(Context c) {
        if (has(c)) return;
        grantByRoot(c.getApplicationContext());
    }

    /** 用 root 授予文件权限；返回是否成功拿到权限。 */
    private static boolean grantByRoot(Context c) {
        if (!RootShell.available(4000)) return false;
        String pkg = c.getPackageName();
        if (Build.VERSION.SDK_INT >= 30) {
            // [214 修复] 绝不能无条件 appops set MANAGE_EXTERNAL_STORAGE：
            // Android 12+ 该权限状态每次变化都会立即杀进程；若 appops 读到的与
            // isExternalStorageManager() 不一致，会造成「设了又变」的无限重启。
            // 先读当前 appops 状态，只有不是 allow 时才设置一次，避免反复翻转。
            RootShell.ShellResult cur = RootShell.exec(
                    "appops get " + pkg + " MANAGE_EXTERNAL_STORAGE", 4000);
            String out = cur.stdout == null ? "" : cur.stdout;
            if (!out.contains("allow")) {
                RootShell.exec("appops set " + pkg + " MANAGE_EXTERNAL_STORAGE allow", 8000);
            }
            RootShell.exec("pm grant " + pkg + " android.permission.READ_EXTERNAL_STORAGE", 8000);
            RootShell.exec("pm grant " + pkg + " android.permission.WRITE_EXTERNAL_STORAGE", 8000);
        } else {
            RootShell.exec("pm grant " + pkg + " android.permission.READ_EXTERNAL_STORAGE", 8000);
            RootShell.exec("pm grant " + pkg + " android.permission.WRITE_EXTERNAL_STORAGE", 8000);
        }
        return has(c);
    }

    /** 引导到系统设置页；只在首次弹一次说明，之后直接跳转，不再打扰。 */
    private static void askUser(Activity a, Runnable onGranted) {
        SharedPreferences sp = a.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        boolean asked = sp.getBoolean(KEY_ASKED, false);
        if (!asked) {
            sp.edit().putBoolean(KEY_ASKED, true).apply();
            new AlertDialog.Builder(a, R.style.Idroid_Dialog)
                .setTitle("需要文件访问权限")
                .setMessage("为了在应用内选择本地 IPA / IPSW，需要允许“所有文件访问”。\n\n"
                        + "若设置页里的开关是灰色，请确认已安装 iDroid 且未被系统限制；"
                        + "也可在 Magisk / KernelSU 中授予本应用 ROOT，应用会自动完成授权。")
                .setPositiveButton("去设置", (d, w) -> openSettings(a))
                .setNegativeButton("取消", null)
                .show();
        } else {
            openSettings(a);
        }
    }

    /** 打开“所有文件访问”设置页（声明权限后开关即可点）；低版本走应用详情页。 */
    static void openSettings(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                i.setData(Uri.parse("package:" + c.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            } else {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(Uri.parse("package:" + c.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            }
        } catch (Exception ignored) {
        }
    }
}
