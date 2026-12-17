// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * [v14.1 定制] 内置 NoNavBar LSPosed 模块的自动安装器。
 *
 * 模块 APK（assets/NoNavBar.apk）随软件一起打包：
 * - 软件启动（首页打开）时检查，未装或版本旧 → root 静默安装（pm install -r）；
 * - 软件自更新安装成功后同样自动安装一遍，保证模块始终跟软件配套。
 *
 * 无 root 时静默跳过（没有 root 就没有 LSPosed，模块本来也用不了），
 * 手动安装/激活步骤写在手势引导里：LSPosed 启用模块 → 勾选「系统界面」作用域 → 重启。
 */
final class HookModuleInstaller {
    private static final String TAG = "NoNavBarInstaller";

    /** 模块安装 ID（NoNavBar AndroidManifest 的 package） */
    static final String MODULE_PKG = "com.idroid.nonavbar";
    /** 内置模块 APK 的 versionCode（NoNavBar AndroidManifest android:versionCode） */
    static final int MODULE_VERSION = 1;
    /** assets 里的文件名 */
    private static final String ASSET_NAME = "NoNavBar.apk";

    private HookModuleInstaller() {}

    /** 已安装的模块 versionCode；未安装返回 -1 */
    static int installedVersion(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(MODULE_PKG, 0).versionCode;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 确保模块已安装且不低于内置版本。后台线程调用（涉及 su 和 pm install）。
     * @return true 已安装且版本足够（或本次安装成功）
     */
    static boolean ensureInstalled(Context ctx) {
        try {
            int cur = installedVersion(ctx);
            if (cur >= MODULE_VERSION) return true;
            Log.i(TAG, "NoNavBar 模块未安装(cur=" + cur + ")，开始自动安装内置 v" + MODULE_VERSION);

            File apk = extractAsset(ctx);
            if (apk == null) return false;

            RootShell.ShellResult r = RootShell.exec(
                    "pm install -r '" + apk.getAbsolutePath() + "'", 180000);
            String detail = r.stderr != null ? r.stderr.trim() : "";
            if (detail.isEmpty()) detail = r.stdout != null ? r.stdout.trim() : "";
            Log.i(TAG, "pm install 结果: code=" + r.code + (detail.isEmpty() ? "" : " | " + detail));

            boolean ok = r.success() && installedVersion(ctx) >= 0;
            Log.i(TAG, ok ? "★ NoNavBar 模块自动安装成功 ★"
                          : "NoNavBar 模块自动安装失败（无 root 或 pm 拒绝），可在手势引导里看手动步骤");
            // 清理临时文件
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "NoNavBar 自动安装异常: " + t.getMessage());
            return false;
        }
    }

    /** 把 assets 里的模块 APK 拷到 cacheDir，供 pm install 读取 */
    private static File extractAsset(Context ctx) {
        try {
            File out = new File(ctx.getCacheDir(), "nonavbar_module.apk");
            InputStream in = ctx.getAssets().open(ASSET_NAME);
            OutputStream outStream = new FileOutputStream(out);
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) outStream.write(buf, 0, n);
            in.close();
            outStream.close();
            Log.i(TAG, "模块 APK 已就绪: " + out.getAbsolutePath() + " (" + out.length() + " bytes)");
            return out;
        } catch (Throwable t) {
            Log.w(TAG, "读取内置模块 APK 失败: " + t.getMessage());
            return null;
        }
    }
}
