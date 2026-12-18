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
 * “关于本机”的机型由两处提供，缺一不可（这是第一版只改 sysctl 无效的根因）：
 *  1) IOKit registry（<root>/System/Library/Caches/idroid/registry.bin）：设置-关于本机的
 *     “型号名称”来自平台专家节点的 model 属性，“型号”来自 model-number/region-info。
 *     registry.bin 是 OSSerializeBinary（fwprep/registry.go 的 ser）：每个值 = uint32 tag|len
 *     + 4 字节对齐的明文载荷，字符串没有 NUL、也没有压缩。默认机型 iPhone14,7 以明文出现
 *     多次（model 的 vStr，以及 compatible 的 vData "D27AP\0iPhone14,7\0AppleARM\0"）。
 *     Apple 机型标识符都是 10 字节（iPhone15,4 / iPhone17,1 / iPhone18,2 …），与默认的
 *     iPhone14,7 等长，因此可以逐字节等长替换，长度字段不变、二进制结构完全合法。
 *  2) sysctl：ikernel 的 identity 模块（kernel/identity.cpp）读取
 *     <root>/System/Library/Caches/idroid/identity 的 key=value 文本，machine= -> hw.machine /
 *     hw.product。手机客体默认没有该文件，回落到内建 iPhone14,7。
 *
 * 我们在 fwprep registry 之后、launchd 之前：把 registry.bin 里的 iPhone14,7 等长替换成目标机型，
 * 并写 identity 的 machine=，再清 MobileGestalt 磁盘缓存让 ProductType 重算。首次伪装前备份原始
 * registry.bin；切换机型时从备份重新生成；取消伪装时从备份还原——因此可反复切换、可恢复默认。
 *
 * 仅对手机客体生效，不动固件功能，只是把上报的机型名称换成 iPhone 15 及以上。
 */
final class DeviceModelSpoof {
    private static final String TAG = "iDroid";
    static final String PREFS = "device-model-spoof";
    static final String KEY_MODEL = "model";
    // 机型标识符：字母开头 + 数字 + ,数字，如 iPhone16,2 / iPhone15,4。必须以 iPhone 开头，
    // 否则 identity::phone() 会变成 false，进而改变面板/动作/传感器行为，破坏手机客体。
    static final Pattern VALID = Pattern.compile("iPhone\\d+,\\d+");
    private static final int MAX_LEN = 31;  // identity.cpp: char machine[32]
    /** 默认机型标识符（客体不伪装时的 hw.machine）。Kernel 用它判断是否需要传 --device-model。 */
    static final String DEFAULT_MODEL_ID = "iPhone14,7";
    // registry.bin 里默认机型的明文形式；目标机型必须与之等长才能原地替换而不破坏 OSSerializeBinary。
    private static final byte[] DEFAULT_MODEL = DEFAULT_MODEL_ID.getBytes(StandardCharsets.US_ASCII);

    /**
     * 预设机型：显示名 + 机型标识符。映射对照 IpaBox(wkbin/IpaBox) v0.20.0 的
     * ContainerSettings.deviceModelDisplayName——Apple 的型号标识符与营销名并非同一数字
     * （如 iPhone16,2 其实是 iPhone 15 Pro Max，不是 iPhone 16）。全部为 10 字节，
     * 与默认 iPhone14,7 等长，保证 registry.bin 明文等长替换安全。
     */
    static final String[][] PRESETS = {
            {"iPhone 14 Pro", "iPhone15,2"},
            {"iPhone 14 Pro Max", "iPhone15,3"},
            {"iPhone 15 Pro", "iPhone16,1"},
            {"iPhone 15 Pro Max", "iPhone16,2"},
            {"iPhone 16 Pro", "iPhone17,1"},
            {"iPhone 16 Pro Max", "iPhone17,2"},
            {"iPhone 17 Pro Max", "iPhone18,2"},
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
        // 必须等于默认机型长度：registry.bin 的明文等长替换依赖这一点（见类注释）。
        return model != null && model.length() == DEFAULT_MODEL.length
                && model.length() <= MAX_LEN && VALID.matcher(model).matches();
    }

    static void set(Context c, String model) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODEL,
                model == null ? "" : model).apply();
    }

    private static File cacheDir(File root) {
        return new File(root, "System/Library/Caches/idroid");
    }

    private static File identityFile(File root) {
        return new File(cacheDir(root), "identity");
    }

    private static File registryFile(File root) {
        return new File(cacheDir(root), "registry.bin");
    }

    /** 原始（未伪装）registry.bin 的备份，用于切换机型与恢复默认。 */
    private static File registryBackup(File root) {
        return new File(cacheDir(root), "registry.bin.spooforig");
    }

    /**
     * 启动时在 launchd 之前调用：把客体的机型名称伪装成目标机型。仅在手机客体生效。
     * 同时改 registry.bin（关于本机的型号名称/型号）和 identity（sysctl），并按需清缓存。
     */
    static void apply(Context c, File root, Device device) {
        if (device != Device.PHONE) return;  // 其它设备由 fwprep 按固件写自己的 identity
        String model = get(c);
        File identity = identityFile(root);
        File registry = registryFile(root);
        File backup = registryBackup(root);

        try {
            if (model == null || !valid(model)) {
                if (model != null) Log.w(TAG, "invalid spoof model " + model + ", ignoring");
                // 恢复默认：还原原始 registry.bin、删掉 identity。
                boolean changed = false;
                if (backup.isFile()) {
                    byte[] orig = readAll(backup);
                    if (!java.util.Arrays.equals(orig, readAll(registry))) {
                        writeAtomic(registry, orig);
                        changed = true;
                    }
                    if (!backup.delete()) Log.w(TAG, "cannot remove registry backup");
                }
                if (identity.isFile() && identity.delete()) changed = true;
                if (changed) Kernel.clearMobileGestaltCache(root);
                return;
            }

            boolean changed = false;
            // 1) registry.bin：首次先备份原始文件，之后总是从备份重新等长替换，保证可反复切换。
            if (registry.isFile()) {
                if (!backup.isFile()) copy(registry, backup);
                byte[] patched = replaceAll(readAll(backup), DEFAULT_MODEL,
                        model.getBytes(StandardCharsets.US_ASCII));
                if (!java.util.Arrays.equals(patched, readAll(registry))) {
                    writeAtomic(registry, patched);
                    changed = true;
                }
            } else {
                Log.w(TAG, "registry.bin absent; only sysctl model will change");
            }

            // 2) identity：machine= -> sysctl hw.machine / hw.product。
            String content = "machine=" + model + "\n";
            String existing = identity.isFile()
                    ? new String(readAll(identity), StandardCharsets.UTF_8) : null;
            if (!content.equals(existing)) {
                writeAtomic(identity, content.getBytes(StandardCharsets.UTF_8));
                changed = true;
            }

            if (changed) {
                Kernel.clearMobileGestaltCache(root);
                Log.i(TAG, "device model spoofed to " + model);
            }
        } catch (IOException e) {
            Log.w(TAG, "cannot spoof device model: " + e);
        }
    }

    /** 等长替换 from -> to（两者长度必须一致）；返回新数组，未命中则原样返回。 */
    private static byte[] replaceAll(byte[] src, byte[] from, byte[] to) {
        if (from.length != to.length || from.length == 0) return src;
        byte[] out = src.clone();
        int hits = 0;
        outer:
        for (int i = 0; i + from.length <= out.length; i++) {
            for (int j = 0; j < from.length; j++) {
                if (out[i + j] != from[j]) continue outer;
            }
            System.arraycopy(to, 0, out, i, to.length);
            i += to.length - 1;
            hits++;
        }
        if (hits == 0) Log.w(TAG, "default model string not found in registry.bin");
        else Log.i(TAG, "patched " + hits + " model occurrence(s) in registry.bin");
        return out;
    }

    private static void copy(File from, File to) throws IOException {
        writeAtomic(to, readAll(from));
    }

    private static void writeAtomic(File f, byte[] data) throws IOException {
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("no " + parent);
        }
        File tmp = new File(f.getPath() + ".new");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        }
        if (!tmp.renameTo(f)) throw new IOException("cannot put " + f.getName() + " in place");
        f.setReadable(true, false);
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
