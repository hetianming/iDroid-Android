// SPDX-License-Identifier: GPL-3.0
package dev.idroid.panel;

import android.content.Context;
import android.content.SharedPreferences;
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
 * ★ custom24 修复：原先用 getPackageInfo(模块包) 读版本判断是否安装，但 LSPosed 开启
 *   「隐藏模块」后该 API 返回 -1，导致每次打开首页都重装、LSPosed 每次弹"模块已更新"。
 *   改为以本 App versionCode 为锚点：同一版本只成功装一次，升级后才重装；成功判定改用 pm 返回码。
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

    /**
     * [custom24 修复] 记住"已成功安装模块的 iDroid 自身 versionCode"。
     * 背景：ensureInstalled 原来靠 getPackageInfo(MODULE_PKG) 读模块版本判断是否要装，
     * 但 LSPosed 开启「隐藏模块」后该 API 抛 NameNotFoundException → 返回 -1，
     * 于是每次打开首页都判定"未安装"→ 反复 pm install → LSPosed 每次弹"模块已更新"。
     * 改为：以本 App 版本为锚点——同一 App 版本只成功装一次模块，之后直接跳过；
     * 只有软件升级（versionCode 变）才重新装一遍内置模块，保证模块随软件配套更新。
     */
    private static final String PREFS = "panel";
    private static final String KEY_MODULE_DONE_APP_VERSION = "nonavbar_module_done_app_version";

    private HookModuleInstaller() {}

    /** 本 App 自身的 versionCode（用于判断软件是否升级）；读不到返回 -1 */
    private static int appVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionCode;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 上次已成功安装模块时本 App 的 versionCode；没记录返回 -1 */
    private static int doneAppVersion(Context ctx) {
        try {
            return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getInt(KEY_MODULE_DONE_APP_VERSION, -1);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void markModuleDone(Context ctx, int appVersion) {
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putInt(KEY_MODULE_DONE_APP_VERSION, appVersion).apply();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 已安装的模块 versionCode；未安装/读不到返回 -1。
     * [custom24] 双通道：先走 PackageManager（快、免 root），但 LSPosed「隐藏模块」会让它
     * 抛 NameNotFoundException 返回 -1 —— 此时用 root shell 的 `pm listing/dumpsys` 兜底读取，
     * 绕过包可见性限制，确保"模块确实已装 v17"能被正确识别，不再误判成未安装而反复重装。
     */
    static int installedVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(MODULE_PKG, 0);
            if (pi.versionCode > 0) return pi.versionCode;
        } catch (Throwable t) {
            // 被隐藏或没装，落到 root shell 兜底
        }
        return installedVersionViaRoot();
    }

    /** root shell 读取模块 versionCode（兼容「隐藏模块」导致的包不可见）；读不到返回 -1 */
    private static int installedVersionViaRoot() {
        try {
            // dumpsys 输出形如：  versionCode=17 minSdk=... targetSdk=...
            RootShell.ShellResult r = RootShell.exec(
                    "dumpsys package " + MODULE_PKG + " | grep -m1 versionCode", 15000);
            if (r == null || r.stdout == null) return -1;
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("versionCode\\s*=\\s*(\\d+)").matcher(r.stdout);
            if (m.find()) {
                try { return Integer.parseInt(m.group(1)); }
                catch (NumberFormatException ignored) { }
            }
            return -1;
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
            int appVer = appVersionCode(ctx);
            int doneVer = doneAppVersion(ctx);

            // [custom24] 第一优先：直接检测模块是否已安装且版本不低于内置(MODULE_VERSION=17)。
            // installedVersion() 现在带 root shell 兜底，LSPosed 隐藏模块也能正确读到 v17，
            // 读到就跳过 —— 这正是"模块已存在且是内置17就不触发重装"。
            int cur = installedVersion(ctx);
            if (cur >= MODULE_VERSION) {
                Log.i(TAG, "模块已安装且为内置版本 (cur=" + cur + " >= " + MODULE_VERSION
                        + ")，跳过安装（不触发 LSPosed 模块更新提示）");
                if (appVer > 0 && doneVer != appVer) markModuleDone(ctx, appVer);
                return true;
            }

            // 第二保险：本 App 版本已记录成功装过、但上面没读到版本（例如瞬间读失败），
            // 也跳过重装，避免反复 pm install。
            if (appVer > 0 && doneVer == appVer) {
                Log.i(TAG, "模块已随本 App 版本(v" + appVer + ")成功安装过，跳过（避免重复安装）");
                return true;
            }
            Log.i(TAG, "模块未安装或版本旧 (cur=" + cur + " → " + MODULE_VERSION
                    + "，本 App v" + appVer + "/记录=" + doneVer + ")，执行安装");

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

            // 成功判定改用 pm 返回码（getPackageInfo 在 LSPosed 隐藏模块时读到 -1，不可靠）；
            // 仍保留版本读取作为兜底：返回码非0但已装到足够新版本也算成功。
            boolean ok = r.success() || installedVersion(ctx) >= MODULE_VERSION;

            // 失败兜底：签名不一致(-12/INSTALL_FAILED_UPDATE_INCOMPATIBLE)时先卸载再装
            // （会丢 LSPosed 勾选配置，但比模块装上却用不了强；手势引导里有重新启用步骤）
            if (!ok && looksLikeSignerConflict(detail)) {
                Log.w(TAG, "疑似签名冲突，尝试先卸载旧模块再安装（LSPosed 勾选需重新设置）");
                RootShell.exec("pm uninstall '" + MODULE_PKG + "'", 30000);
                r = RootShell.exec("pm install '" + apk.getAbsolutePath() + "'", 180000);
                detail = describe(r);
                Log.i(TAG, "pm install(卸载后) 结果: code=" + r.code + " | " + detail);
                ok = r.success() || installedVersion(ctx) >= MODULE_VERSION;
            }

            if (ok) {
                // 只有确认成功后才记锚点；失败则不记，下次打开还会重试
                if (appVer > 0) markModuleDone(ctx, appVer);
                Log.i(TAG, "★ NoNavBar 模块自动安装成功，已记本 App 版本 v" + appVer + " ★");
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
