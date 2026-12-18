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
 * [本地定制] 完整模拟机型信息：让“设置-关于本机”的“名称”“型号名称”“型号”三栏都随机型变化。
 *
 * 三栏各自的数据源不同，必须分别改：
 *  1) 型号名称（如 iPhone 15 Pro Max）：IOKit product-name，由 IpaBox 定制内核的
 *     --device-model 参数在内核层覆写（见 Kernel.java）。这一栏 custom18 已生效。
 *  2) 型号（如 MPUX3CH/A）：<root>/System/Library/Caches/idroid/registry.bin 里
 *     model-number(MPUX3, 5 字节) + region-info(CH/A) 两个 vData 拼成。
 *     registry.bin 是 OSSerializeBinary（fwprep/registry.go 的 ser）：每个值 = uint32 tag|len
 *     + 4 字节对齐的明文载荷，字符串无 NUL、无压缩。把 MPUX3 等长替换成目标 SKU 前 5 位即可，
 *     长度字段不变、二进制结构完全合法。这就是 custom17 只替换 iPhone14,7 却“没作用”的原因——
 *     型号栏读的是 model-number，不是机型标识符。
 *  3) 名称（默认 iPhone）：identity 的 hostname 字段 -> sysctl kern.hostname（identity.cpp:
 *     {kern.hostname} -> identity::get().hostname，默认 "iPhone"）。在 identity 文件写
 *     hostname=<机型显示名> 即可改。IpaBox --device-model 不覆写 hostname，二者不冲突。
 *
 * 时序：Kernel.boot -> GuestFiles.install 里 fwprep registry 重新生成 registry.bin，
 * 之后、launchd 之前调用 apply()：改 registry.bin + identity，再删 MobileGestalt 缓存让
 * ProductType/ModelPartNumber 重算。首次伪装前备份原始 registry.bin；切换机型时从备份重新
 * 生成；取消伪装时还原——可反复切换、可恢复默认。仅对手机客体生效。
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
    /** registry.bin 里默认的机型标识符明文（10 字节，等长替换）。 */
    private static final byte[] DEFAULT_MODEL = DEFAULT_MODEL_ID.getBytes(StandardCharsets.US_ASCII);
    /** registry.bin 里默认的型号 SKU（vData "MPUX3\0"，前 5 字节等长替换）。 */
    private static final byte[] DEFAULT_SKU = "MPUX3".getBytes(StandardCharsets.US_ASCII);

    /**
     * 预设机型：{显示名, 机型标识符, 国行型号SKU前5位}。
     * 标识符 -> 显示名映射对照 IpaBox(wkbin/IpaBox) v0.20.0 内核的机型表（Apple 标识符与营销名
     * 并非同一数字，如 iPhone16,2 其实是 iPhone 15 Pro Max）。SKU 为国行常见容量/配色的真实
     * 销售型号前 5 位（如 MTQ43 = iPhone 15 Pro 128G 黑钛），与默认 MPUX3 同为 5 字节，保证
     * registry.bin 明文等长替换安全。SKU 因容量/颜色而异，这里取每款的一个代表值。
     */
    static final String[][] PRESETS = {
            {"iPhone 15 Pro", "iPhone16,1", "MTQ43"},
            {"iPhone 15 Pro Max", "iPhone16,2", "MU2P3"},
            {"iPhone 16 Pro", "iPhone17,1", "MYLR3"},
            {"iPhone 16 Pro Max", "iPhone17,2", "MYTQ3"},
            {"iPhone 17 Pro Max", "iPhone18,2", "MG8T4"},
            // [custom20] 新增 iPhone 18 系列。IpaBox v0.20 内核机型表只到 iPhone 17，
            // 这里复用内核里已被改名的显示名槽位（见 build.sh 对 libikernel-ipabox.so 的 patch）：
            //   iPhone15,2 -> "iPhone 18 Pro"、iPhone15,3 -> "iPhone 18 Pro Max"、
            //   iPhone15,4 -> "iPhone 18"。标识符仍走内核成熟 case，三栏数据链路与既有预设一致。
            {"iPhone 18", "iPhone15,4", "MC8T4"},
            {"iPhone 18 Pro", "iPhone15,2", "MFQT4"},
            {"iPhone 18 Pro Max", "iPhone15,3", "MFG04"},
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

    /** 找到标识符对应的型号 SKU；自定义机型无 SKU 时返回 null（型号栏保持默认）。 */
    private static String skuFor(String model) {
        if (model == null) return null;
        for (String[] p : PRESETS) if (p[1].equals(model)) return p[2];
        return null;
    }

    /** 找到标识符对应的显示名（用于“名称”栏 hostname）；自定义机型回退为标识符本身。 */
    private static String hostnameFor(String model) {
        for (String[] p : PRESETS) if (p[1].equals(model)) return p[0];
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
     * 启动时在 launchd 之前调用：把客体的三栏机型信息都伪装成目标机型。仅在手机客体生效。
     * 改 registry.bin（型号 + IOKit model）、identity（名称 hostname + sysctl machine），按需清缓存。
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
                // 恢复默认：还原原始 registry.bin、删掉 identity（hostname 随之回到 iPhone）。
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
            // 1) registry.bin：首次先备份原始文件，之后总是从备份替换，保证可反复切换。
            if (registry.isFile()) {
                if (!backup.isFile()) copy(registry, backup);
                byte[] patched = readAll(backup);
                // 型号栏：model-number 的 SKU 等长替换（MPUX3 -> 目标 SKU）。
                String sku = skuFor(model);
                if (sku != null && sku.length() == DEFAULT_SKU.length) {
                    patched = replaceAll(patched, DEFAULT_SKU, sku.getBytes(StandardCharsets.US_ASCII));
                }
                // IOKit model / compatible：机型标识符等长替换（iPhone14,7 -> 目标标识符）。
                patched = replaceAll(patched, DEFAULT_MODEL, model.getBytes(StandardCharsets.US_ASCII));
                if (!java.util.Arrays.equals(patched, readAll(registry))) {
                    writeAtomic(registry, patched);
                    changed = true;
                }
            } else {
                Log.w(TAG, "registry.bin absent; only identity model will change");
            }

            // 2) identity：machine= -> sysctl hw.machine（内核层 product-name 由 --device-model 负责）；
            //    hostname= -> kern.hostname（设置-关于本机的“名称”栏）。
            String content = "machine=" + model + "\n"
                    + "hostname=" + hostnameFor(model) + "\n";
            String existing = identity.isFile()
                    ? new String(readAll(identity), StandardCharsets.UTF_8) : null;
            if (!content.equals(existing)) {
                writeAtomic(identity, content.getBytes(StandardCharsets.UTF_8));
                changed = true;
            }

            if (changed) {
                Kernel.clearMobileGestaltCache(root);
                Log.i(TAG, "device model fully spoofed to " + model + " (hostname="
                        + hostnameFor(model) + ", sku=" + skuFor(model) + ")");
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
        if (hits == 0) Log.w(TAG, "default string not found in registry.bin: "
                + new String(from, StandardCharsets.US_ASCII));
        else Log.i(TAG, "patched " + hits + " occurrence(s) of "
                + new String(from, StandardCharsets.US_ASCII) + " in registry.bin");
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
