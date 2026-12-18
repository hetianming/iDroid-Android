// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * [本地定制] 模拟机型信息。
 *
 * ikernel 的 identity 模块（kernel/identity.cpp）在客体每个进程启动时读取一次
 * <root>/System/Library/Caches/idroid/identity，形如 key=value 的多行文本，其中
 *   machine=    -> sysctl hw.machine / hw.product（App 读取的“机型标识符”，如 iPhone16,2）
 *   board=      -> sysctl hw.model / hw.target
 *   target_type=-> sysctl hw.targettype
 * iDroid 自身就是用这个文件让 Watch/iPad/Mac 客体上报各自机型的。手机客体默认没有该文件，
 * 于是 ikernel 回落到内建默认 iPhone14,7。我们在每次启动、launchd 之前写入 machine= 即可把
 * 客体机型伪装成 iPhone 15 及以上的任意机型；同时清掉 MobileGestalt 磁盘缓存，让 ProductType
 * / “关于本机”按新的 hw.machine 重新生成。
 *
 * 仅对手机客体生效；取消伪装时删掉我们写的文件，客体恢复默认 iPhone14,7。
 */
final class DeviceModelSpoof {
    private static final String TAG = "iDroid";
    static final String PREFS = "device-model-spoof";
    static final String KEY_MODEL = "model";
    // 机型标识符：字母开头 + 数字 + ,数字，如 iPhone16,2 / iPhone15,4。必须以 iPhone 开头，
    // 否则 identity::phone() 会变成 false，进而改变面板/动作/传感器行为，破坏手机客体。
    static final Pattern VALID = Pattern.compile("iPhone\\d+,\\d+");
    private static final int MAX_LEN = 31;  // identity.cpp: char machine[32]

    /** 预设机型：显示名 + 写入 hw.machine 的标识符（Apple 公开的机型标识符）。 */
    static final String[][] PRESETS = {
            {"iPhone 15", "iPhone15,4"},
            {"iPhone 15 Plus", "iPhone15,5"},
            {"iPhone 15 Pro", "iPhone15,2"},
            {"iPhone 15 Pro Max", "iPhone15,3"},
            {"iPhone 16", "iPhone17,3"},
            {"iPhone 16 Plus", "iPhone17,4"},
            {"iPhone 16 Pro", "iPhone17,1"},
            {"iPhone 16 Pro Max", "iPhone17,2"},
            {"iPhone 16e", "iPhone17,5"},
            {"iPhone 17", "iPhone18,3"},
            {"iPhone 17 Pro", "iPhone18,1"},
            {"iPhone 17 Pro Max", "iPhone18,2"},
            {"iPhone Air", "iPhone18,4"},
    };

    private DeviceModelSpoof() { }

    /** 当前用户配置的机型标识符，未配置/已关闭返回 null。 */
    static String get(Context c) {
        String v = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODEL, "");
        return v == null || v.isEmpty() ? null : v;
    }

    /** 用户展示用：找到预设的显示名，否则直接返回标识符。 */
    static String label(String model) {
        if (model == null) return null;
        for (String[] p : PRESETS) if (p[1].equals(model)) return p[0] + " (" + model + ")";
        return model;
    }

    static boolean valid(String model) {
        return model != null && model.length() <= MAX_LEN && VALID.matcher(model).matches();
    }

    static void set(Context c, String model) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODEL,
                model == null ? "" : model).apply();
    }

    private static File identityFile(File root) {
        return new File(root, "System/Library/Caches/idroid/identity");
    }

    /**
     * 启动时在 launchd 之前调用：按当前配置写入/删除 identity 文件。仅在手机客体生效。
     * 机型发生变化时清掉 MobileGestalt 缓存，让 ProductType/关于本机按新的 hw.machine 重算。
     */
    static void apply(Context c, File root, Device device) {
        if (device != Device.PHONE) return;  // 其它设备由 fwprep 按固件写自己的 identity
        String model = get(c);
        File f = identityFile(root);
        if (model == null) {
            if (f.exists() && !f.delete()) Log.w(TAG, "cannot remove spoofed identity file");
            return;
        }
        if (!valid(model)) {
            Log.w(TAG, "invalid spoof model " + model + ", ignoring");
            return;
        }
        String content = "machine=" + model + "\n";
        try {
            String existing = f.isFile()
                    ? new String(readAll(f), StandardCharsets.UTF_8) : null;
            if (!content.equals(existing)) {
                File parent = f.getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("no " + parent);
                File tmp = new File(f.getPath() + ".new");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(content.getBytes(StandardCharsets.UTF_8));
                }
                if (!tmp.renameTo(f)) throw new IOException("cannot put identity in place");
                f.setReadable(true, false);
                Kernel.clearMobileGestaltCache(root);
                Log.i(TAG, "device model spoofed to " + model);
            }
        } catch (IOException e) {
            Log.w(TAG, "cannot write spoofed identity: " + e);
        }
    }

    private static byte[] readAll(File f) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
