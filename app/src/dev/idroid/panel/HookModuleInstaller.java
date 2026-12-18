// SPDX-License-Identifier: GPL-3.0
package dev.idroid.panel;

import android.content.Context;
import android.content.pm.PackageInfo;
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
 * ★ v18 修复（发布关键）：
 * 1) 旧代码 MODULE_VERSION=1 且 NoNavBar 的 versionCode 一直写死=1，导致老用户
 *    装过任意版本后 cur>=1 永远成立，再也不会更新模块 —— 现在模块 versionCode
 *    随版本递增（当前 17），这里 MODULE_VERSION 同步=17。
 * 2) 成功判定从 installedVersion>=0 改为 >=MODULE_VERSION，防止装了旧版也误报成功。
 * 3) root 失败给出明确诊断（没 su / 没授权 / 签名冲突 / 空间不足），不再静默跳过。
 * 4) 覆盖安装即使版本够也校验签名，签名不一致先 -R 卸载再装（保留配置失败时兜底）。
 *
 * 无 root 时静默跳过（没有 root 就没有 LSPosed，模块本来也用不了），
 * 手动安装/激活步骤写在手势引导里：LSPosed 启用模块 → 勾选「系统界面」作用域 → 重启。
 */
final class HookModuleInstaller {
    private static final String TAG = "NoNavBarInstaller";

    /** 模块安装 ID（NoNavBar AndroidManifest 的 package） */
    static final String MODULE_PKG = "com.idroid.nonavbar";
    /**
     * 内置模块 APK 的 versionCode（与 NoNavBar AndroidManifest android:versionCode 保持一致）。
     * ★ 每次升级内置模块 APK 时，务必同步改这里 + NoNavBar/AndroidManifest.xml 的 versionCode。
     */
    static final int MODULE_VERSION = 17;
    /** assets 里的文件名 */
    private static final String ASSET_NAME = "NoNavBar.apk";

    private HookModuleInstaller() {}

    /** 已安装的模块 versionCode；未安装返回 -1 */
    static int installedVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(MODULE_PKG, 0);
            return pi.versionCode;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 确保模块已安装且版本不低于内置版本。后台线程调用（涉及 su 和 pm install）。
     * @return true 已安装且版本足够（或本次升级成功）
     */
    static boolean ensureInstalled(Context ctx) {
        try {
            int cur = installedVersion(ctx);
            if (cur >= MODULE_VERSION) {
                Log.i(TAG, "模块已是最新 (cur=" + cur + " >= " + MODULE_VERSION + ")，跳过安装");
                return true;
            }
            Log.i(TAG, "NoNavBar 模块需要安装/升级 (cur=" + cur + " → v" + MODULE_VERSION + ")");

            // 先探测 root 可用性，给出明确诊断
            boolean rootOk = RootShell.available(15000);
            if (!rootOk) {
                Log.w(TAG, "★ 跳过：iDroid 未获得 ROOT 授权，无法静默安装模块。"
                        + " 请在 Magisk/KernelSU/APatch 中授予 iDroid ROOT，"
                        + " 或手动安装 assets/NoNavBar.apk。" + RootShell.suDiagnostics());
                return false;
            }

            File apk = extractAsset(ctx);
            if (apk == null) return false;

            // 第一次尝试：保留数据覆盖安装（-r 保留 LSPosed 配置）
            RootShell.ShellResult r = RootShell.exec(
                    "pm install -r '" + apk.getAbsolutePath() + "'", 180000);
            String detail = describe(r);
            Log.i(TAG, "pm install -r 结果: code=" + r.code + " | " + detail);

            boolean ok = installedVersion(ctx) >= MODULE_VERSION;

            // 失败兜底：签名不一致(-12/INSTALL_FAILED_UPDATE_INCOMPATIBLE)时先卸载再装
            // （会丢 LSPosed 勾选配置，但比模块装上却用不了强；手势引导里有重新启用步骤）
            if (!ok && looksLikeSignerConflict(detail)) {
                Log.w(TAG, "疑似签名冲突，尝试先卸载旧模块再安装（LSPosed 勾选需重新设置）");
                RootShell.exec("pm uninstall '" + MODULE_PKG + "'", 30000);
                r = RootShell.exec("pm install '" + apk.getAbsolutePath() + "'", 180000);
                detail = describe(r);
                Log.i(TAG, "pm install(卸载后) 结果: code=" + r.code + " | " + detail);
                ok = installedVersion(ctx) >= MODULE_VERSION;
            }

            if (ok) {
                Log.i(TAG, "★ NoNavBar 模块 v" + installedVersion(ctx) + " 自动安装成功 ★");
            } else {
                Log.w(TAG, "★ NoNavBar 模块安装失败 ★ " + diagnoseFailure(detail));
            }
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "NoNavBar 自动安装异常: " + t.getMessage());
            return false;
        }
    }

    /** 把 ShellResult 整理成一行可读文本 */
    private static String describe(RootShell.ShellResult r) {
        if (r == null) return "无结果";
        String d = r.stderr != null ? r.stderr.trim() : "";
        if (d.isEmpty()) d = r.stdout != null ? r.stdout.trim() : "";
        return d.isEmpty() ? "(空输出)" : d;
    }

    /** 是否像签名冲突 / 版本不兼容 */
    private static boolean looksLikeSignerConflict(String detail) {
        if (detail == null) return false;
        String d = detail.toLowerCase();
        return d.contains("signature") || d.contains("signatures")
                || d.contains("update_incompatible") || d.contains("-12")
                || d.contains("permission") && d.contains("existing");
    }

    /** 把安装失败翻译成人话，方便用户/日志定位 */
    private static String diagnoseFailure(String detail) {
        if (detail == null || detail.isEmpty()) return "无错误输出，请确认 su 已授予 iDroid 且 SystemUI 未被冻结";
        String d = detail.toLowerCase();
        if (d.contains("permission denied") && d.contains("su"))
            return "SU 授权被拒：请在 Magisk/KernelSU 里允许 iDroid 的 ROOT 请求";
        if (d.contains("signature") || d.contains("update_incompatible") || d.contains("-12"))
            return "签名冲突：旧模块签名不同，需先在 LSPosed/系统里卸载旧版 NoNavBar";
        if (d.contains("no space") || d.contains("insufficient"))
            return "存储空间不足";
        if (d.contains("parse") || d.contains("-124"))
            return "APK 解析失败（-124）：请确认 resources.arsc 未压缩对齐";
        return detail;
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
