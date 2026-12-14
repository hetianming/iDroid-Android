// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * Minimal root shell helper for the app's self-update (pm install -r). Adapted from the
 * open-source RootShell of hetianming/gunyah-AndunxVM (GPL-3.0). This only runs install
 * commands; it does NOT hook SystemUI or touch the lockscreen.
 */
final class RootShell {
    static final class ShellResult {
        final int code;
        final String stdout, stderr;

        ShellResult(int code, String stdout, String stderr) {
            this.code = code;
            this.stdout = stdout;
            this.stderr = stderr;
        }

        boolean success() {
            return code == 0;
        }
    }

    private static String[] suCmd;
    private static boolean probed;

    private static final String[] SU_PATHS = {
            "/system/bin/su", "/system/xbin/su", "/system/sbin/su", "/sbin/su",
            "/vendor/bin/su", "/vendor/xbin/su", "/su/bin/su", "/magisk/.core/bin/su",
            "/magisk/bin/su", "/data/adb/ap/bin/su", "/data/adb/ksu/bin/su",
            "/data/local/tmp/su", "/data/su/su"
    };
    private static final String[] SU_APPLETS = {
            "/data/adb/ksu/bin/ksu", "/data/adb/magisk/magisk"
    };

    private RootShell() {}

    private static String[] resolveSu() {
        if (probed) return suCmd;
        for (String p : SU_PATHS) {
            if (new File(p).exists()) {
                suCmd = new String[]{p};
                probed = true;
                return suCmd;
            }
        }
        for (String p : SU_APPLETS) {
            if (new File(p).exists()) {
                suCmd = new String[]{p, "su"};
                probed = true;
                return suCmd;
            }
        }
        probed = true;
        suCmd = new String[]{"su"};
        return suCmd;
    }

    static String suDiagnostics() {
        String[] c = resolveSu();
        if (c == null) return "未找到 su：请确认已装 Magisk / KernelSU / APatch 并授予本应用 ROOT";
        if ("su".equals(c[0])) return "su 走系统 PATH（可能找不到）";
        StringBuilder sb = new StringBuilder();
        for (String s : c) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(s);
        }
        return "su = " + sb;
    }

    static boolean available(long timeoutMs) {
        ShellResult r = exec("id -u", timeoutMs);
        return r.success() && r.stdout.trim().endsWith("0");
    }

    static ShellResult exec(String script, long timeoutMs) {
        String[] cmd = resolveSu();
        if (cmd == null) return new ShellResult(-1, "", suDiagnostics());
        try {
            Process process = new ProcessBuilder(cmd).start();
            java.io.OutputStream os = process.getOutputStream();
            os.write((script.trim() + "\n").getBytes("UTF-8"));
            os.write("echo __RC_$?__\n".getBytes("UTF-8"));
            os.write("exit\n".getBytes("UTF-8"));
            os.flush();
            os.close();

            final StringBuilder stdout = new StringBuilder();
            final StringBuilder stderr = new StringBuilder();
            Thread t1 = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        synchronized (stdout) { stdout.append(line).append('\n'); }
                    }
                } catch (Exception ignored) {
                }
            });
            Thread t2 = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(process.getErrorStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        synchronized (stderr) { stderr.append(line).append('\n'); }
                    }
                } catch (Exception ignored) {
                }
            });
            t1.start();
            t2.start();
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return new ShellResult(-1, stdout.toString(), "timeout after " + timeoutMs + "ms");
            }
            t1.join(3000);
            t2.join(3000);
            String out, err;
            synchronized (stdout) { out = stdout.toString(); }
            synchronized (stderr) { err = stderr.toString(); }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("__RC_(\\d+)__").matcher(out);
            int code;
            if (m.find()) {
                try { code = Integer.parseInt(m.group(1)); }
                catch (NumberFormatException e) { code = -1; }
            } else {
                code = process.exitValue() == 0 ? -1 : process.exitValue();
            }
            String clean = out.replaceAll("__RC_\\d+__\\n?", "");
            return new ShellResult(code, clean, err);
        } catch (Exception e) {
            String base = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return new ShellResult(-1, "", base + "；" + suDiagnostics());
        }
    }

    static String shEscape(String s) {
        return s.replace("'", "'\\''");
    }
}
