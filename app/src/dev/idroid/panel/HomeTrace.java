// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileWriter;

/**
 * [诊断] 记录 HomeActivity 启动到哪一步。同时写两份：
 *  - 公共存储 /sdcard/iDroidHomeTrace.txt（用户可直接用文件管理器查看/发回）；
 *  - 应用私有目录 home_trace.txt（MainActivity 冷启动时读取弹窗）。
 * 首页崩溃后标记残留；下次冷启动 MainActivity 读出来弹窗显示，便于定位崩溃点。
 */
final class HomeTrace {
    private static final String PRIVATE_FILE = "home_trace.txt";
    private static final String PUBLIC_FILE = "iDroidHomeTrace.txt";

    private HomeTrace() {}

    private static File pub() {
        try { return new File(Environment.getExternalStorageDirectory(), PUBLIC_FILE); }
        catch (Throwable t) { return null; }
    }

    static void clear(Context c) {
        try { new File(c.getFilesDir(), PRIVATE_FILE).delete(); } catch (Throwable ignored) {}
        File p = pub();
        if (p != null) { try { p.delete(); } catch (Throwable ignored) {} }
    }

    /** 追加一个打点（覆盖式：只保留最新一次启动的轨迹）。 */
    static void write(Context c, String step) {
        String text = step + "\n" + "time=" + System.currentTimeMillis() + "\n";
        try {
            File f = new File(c.getFilesDir(), PRIVATE_FILE);
            FileWriter fw = new FileWriter(f, false);
            fw.write(text);
            fw.close();
        } catch (Throwable ignored) {}
        // [延迟修复] 不再每次打点都起一个 root shell 进程写 /sdcard。
        // 之前每次 write() 都 dumpToSdcard()→RootShell.exec()（新建 su 进程），
        // 首页 onResume 有 5 个打点，返回首页时连续 5 次 su = 约 2 秒延迟。
        // 诊断已保留在应用私有目录（毫秒级 Java 写），需要时可用 take() 读取。
    }

    /** 读取并清空私有轨迹，同时用 root 落盘到公共目录；返回 null 表示没有残留轨迹。 */
    static String take(Context c) {
        String text = null;
        try {
            File f = new File(c.getFilesDir(), PRIVATE_FILE);
            if (f.exists()) {
                byte[] b = new byte[(int) f.length()];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                int n = in.read(b);
                in.close();
                f.delete();
                text = new String(b, 0, Math.max(0, n), "UTF-8");
            }
        } catch (Throwable e) {
            return null;
        }
        if (text != null) {
            dumpToSdcard("iDroidHomeTrace.txt", text);
        }
        return text;
    }

    /** 用 root 写公共目录（普通 Java 写 /sdcard 根目录会被 scoped storage 拒绝）。 */
    static void dumpToSdcard(String name, String text) {
        try {
            String path = new File(Environment.getExternalStorageDirectory(), name).getAbsolutePath();
            RootShell.exec("cat > " + RootShell.shEscape(path) + " <<'__IDROID_DUMP_EOF__'\n"
                    + text + "\n__IDROID_DUMP_EOF__\n", 6000);
        } catch (Throwable ignored) {
        }
    }
}
