// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.os.Environment;

import java.io.File;

/**
 * [诊断] 自动抓取 native 层崩溃日志，用 root 写到 /sdcard/iDroidCrashLog.txt
 * （绕开 targetSdk 37 的 scoped storage 限制，普通 Java 写 /sdcard 根目录会失败）。
 *
 * 关键改进：冷启动时启动一个常驻的 `logcat -f /sdcard/iDroidLiveLog.txt`，实时把日志
 * 落盘。首页闪退那一刻的 native 崩溃行会被写进这个文件，不会被下次冷启动冲掉
 * （用户上次发来的日志里只有 MainActivity 启动流程，就是因为 logcat 环形缓冲被冲掉了）。
 */
final class NativeCrashLog {
    private static final String OUT = "iDroidCrashLog.txt";
    private static final String LIVE = "iDroidLiveLog.txt";

    private NativeCrashLog() {}

    /** 冷启动时调用。全程用 root，任何失败都被吞掉，不影响 app。 */
    static void capture() {
        try {
            // 0) 常驻 logcat 抓盘：闪退瞬间的 native 崩溃日志实时落盘，不会被冲掉。
            String livePath = new File(Environment.getExternalStorageDirectory(), LIVE).getAbsolutePath();
            RootShell.exec("pgrep -f 'logcat -f " + livePath + "' >/dev/null 2>&1 || "
                    + "nohup logcat -f " + RootShell.shEscape(livePath)
                    + " -v threadtime >/dev/null 2>&1 &", 4000);

            StringBuilder sb = new StringBuilder();
            sb.append("=== iDroid native crash log (auto) ===\n");
            sb.append("time=").append(System.currentTimeMillis()).append("\n\n");

            // 1) 常驻实时日志里的崩溃行（最可能捕获到上次闪退那一刻）
            sb.append("----- live log crash lines -----\n");
            RootShell.ShellResult live = RootShell.exec(
                    "grep -iE 'signal [0-9]|SIGSEGV|SIGABRT|backtrace|tombstone|FATAL EXCEPTION|"
                    + "iDroidCrash|Abort message|fault addr|HomeActivity' "
                    + RootShell.shEscape(livePath) + " 2>/dev/null | tail -n 200", 8000);
            sb.append(!live.stdout.isEmpty() ? live.stdout : "(no live-log match)\n");

            // 2) logcat 环形缓冲里的崩溃行 + HomeActivity 相关行
            sb.append("\n----- logcat buffer crash lines -----\n");
            RootShell.ShellResult log = RootShell.exec(
                    "logcat -d -v threadtime 2>/dev/null | grep -iE "
                    + "'signal [0-9]|SIGSEGV|SIGABRT|backtrace|tombstone|FATAL EXCEPTION|"
                    + "iDroidCrash|HomeActivity|Abort message|fault addr' | tail -n 200", 8000);
            sb.append(!log.stdout.isEmpty() ? log.stdout : "(no logcat match)\n");

            // 3) 最近 5 个 tombstone 的时间/进程/signal，确认是否有本 app 的崩溃
            sb.append("\n----- tombstones latest 5 -----\n");
            RootShell.ShellResult tl = RootShell.exec(
                    "for f in $(ls -t /data/tombstones/tombstone_* 2>/dev/null | head -n 5); do "
                    + "echo \"== $f ==\"; grep -m1 'Timestamp:' \"$f\"; "
                    + "grep -m1 'Cmdline:' \"$f\"; grep -m1 'signal ' \"$f\"; done", 8000);
            sb.append(!tl.stdout.isEmpty() ? tl.stdout : "(no tombstone)\n");

            // 4) 含量 dev.idroid.panel 的最近 tombstone 头部
            sb.append("\n----- newest app-related tombstone (head 90) -----\n");
            RootShell.ShellResult ts = RootShell.exec(
                    "f=$(grep -l 'dev.idroid.panel' /data/tombstones/tombstone_* 2>/dev/null | head -n 1); "
                    + "if [ -n \"$f\" ]; then echo FILE=$f; head -n 90 \"$f\"; "
                    + "else echo '(no app-related tombstone)'; fi", 8000);
            sb.append(!ts.stdout.isEmpty() ? ts.stdout : "(tombstone read failed)\n");

            write(OUT, sb.toString());
        } catch (Throwable ignored) {
        }
    }

    private static void write(String name, String text) {
        if (text == null) return;
        String path = new File(Environment.getExternalStorageDirectory(), name).getAbsolutePath();
        String cmd = "cat > " + RootShell.shEscape(path) + " <<'__IDROID_LOG_EOF__'\n"
                + text + "\n__IDROID_LOG_EOF__\n";
        RootShell.exec(cmd, 8000);
        RootShell.ShellResult check = RootShell.exec(
                "test -s " + RootShell.shEscape(path) + " && echo OK || echo NO", 4000);
        if (check.stdout == null || !check.stdout.contains("OK")) {
            String fallback = "/sdcard/iDroid/" + name;
            RootShell.exec("mkdir -p /sdcard/iDroid; cat > " + fallback
                    + " <<'__IDROID_LOG_EOF2__'\n" + text + "\n__IDROID_LOG_EOF2__\n", 8000);
        }
    }
}
