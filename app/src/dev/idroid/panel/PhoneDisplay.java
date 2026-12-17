// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

/** The phone's logical size and the pixels drawn per point, fixed for one boot. */
final class PhoneDisplay {
    static final String PREFS = "phone-display", WIDTH = "points", SCALE = "scale";
    static final String CUSTOM_W = "custom_width", CUSTOM_H = "custom_height";
    static final String CUSTOM_POINTS = "custom_points";  // 自定义逻辑点数（界面大小），与物理分辨率解耦
    static final String PIXEL_PERFECT = "pixel-perfect";
    static final int AUTO = -1;
    static final int CUSTOM = -2;  // 自定义分辨率：宽高直接取自首选项
    static final int[] WIDTHS = {320, 346, 360, 390, 406, 460, 520};
    private final int shortSide, longSide;
    final int points, quality, scale, width, height;
    /** [黑边修复] 客体逻辑屏高度：CUSTOM 模式用标准 19.5:9，让第三方 IPA 满屏、去掉上下黑边。
     *  0 表示与 height 相同（非 CUSTOM 模式）。物理分辨率（--mode/设置显示）仍用 height。 */
    final int guestHeight;

    PhoneDisplay(int requested, int quality) {
        this(requested, quality, false);
    }

    PhoneDisplay(int requested, int quality, boolean saving) {
        this(requested, quality, saving, 0, 0);
    }

    /** 自定义分辨率构造：直接指定物理宽高，scale 按宽度自动取 2×/3×，points 可单独自定义。 */
    static PhoneDisplay custom(android.content.Context c, int w, int h) {
        return new PhoneDisplay(c, w, h);
    }

    private PhoneDisplay(android.content.Context c, int w, int h) {
        this.shortSide = 0;
        this.longSide = 0;
        width = w > 0 ? w : 720;
        height = h > 0 ? h : 1584;
        scale = width >= 1000 ? 3 : 2;  // 内部默认倍率（整数），仅作未自定义点数时的回退
        int cp = c.getSharedPreferences(PREFS, 0).getInt(CUSTOM_POINTS, 0);
        // 逻辑点数可自定义；未设置时按整数倍率推导（720→360点@2×，1440→480点@3×）。
        points = cp > 0 ? cp : width / scale;
        quality = CUSTOM;
        // [黑边修复] 客体逻辑屏高度按标准 iPhone 19.5:9（390x844），第三方 IPA 才会满屏渲染，
        // 不再上下留黑边。--mode（GPU buffer）与设置显示仍用 height（用户设定的物理分辨率）。
        // 宿主 fillScreen 会把标准比例画面铺满物理屏，纵向拉伸约 1.5%，肉眼几乎不可见。
        guestHeight = 2 * Math.round(width * (844f / 390f) / 2);
    }

    PhoneDisplay(int requested, int quality, boolean saving, int shortSide, int longSide) {
        this.shortSide = shortSide;
        this.longSide = longSide;
        this.guestHeight = 0;
        int valid = 390;
        for (int w : WIDTHS) if (w == requested) valid = w;
        points = valid;
        this.quality = quality == AUTO || quality == 2 ? quality : 3;
        scale = this.quality == AUTO ? (saving ? 2 : 3) : this.quality;
        width = points * scale;
        // Round in points first so both backing scales have the same layout and even pixels.
        // 官方0.10: 长屏最高扩展到21:9，平板/折叠屏/超长屏保持标准19.5:9。
        float ratio = shortSide > 0 ? (float) longSide / shortSide : 0;
        if (ratio < 844f / 390 || ratio > 21f / 9) ratio = 844f / 390;
        height = 2 * Math.round(points * ratio / 2) * scale;
    }

    /**
     * 传给客体的 --phone-display spec：WxH@scale。
     * 自定义分辨率下 scale = 物理宽 / 逻辑点数，让客体按自定义点数布局，
     * 而物理分辨率（--mode）保持不变。整数倍率给整数，否则保留小数。
     *
     * [黑边修复] CUSTOM 模式逻辑屏高度用 guestHeight（标准 19.5:9），使第三方 IPA 满屏；
     * mode() 仍返回用户设定的物理分辨率（720x1584 等），只用于 --mode 与设置显示。
     */
    String spec() {
        if (quality == CUSTOM && points > 0) {
            float s = (float) width / points;
            String guest = width + "x" + guestHeight;
            if (Math.abs(s - Math.round(s)) < 0.0005f) return guest + "@" + Math.round(s);
            return guest + "@" + String.format(java.util.Locale.US, "%.4f", s);
        }
        return mode() + "@" + scale;
    }

    /** Snap an initial contact at the host rim to the corresponding edge of a 1:1 frame. */
    static float snapToHostRim(float y, int hostHeight, float top, float bottom, float band) {
        if (y >= hostHeight - band) return bottom;
        if (y <= band) return top;
        return y;
    }

    PhoneDisplay effective(java.util.List<String> args) {
        int i = args.lastIndexOf("--phone-display");
        if (i < 0 && args.contains("--panel")) return null;
        if (i < 0) return standard() ? null : this;
        if (i + 1 < args.size()) {
            String spec = args.get(i + 1);
            // 自定义分辨率：接受自己生成的 spec（含小数倍率），以及横屏交换宽高的回报，
            // 避免客体在旋转时上报 1584x720@... 触发 Invalid --phone-display。
            // [黑边修复] 逻辑屏用 guestHeight；同时兼容旧回报（height）避免升级后客体缓存冲突。
            if (quality == CUSTOM) {
                if (spec.equals(spec())) return this;
                if (spec.startsWith(width + "x" + guestHeight + "@")
                        || spec.startsWith(guestHeight + "x" + width + "@")
                        || spec.startsWith(mode() + "@")
                        || spec.startsWith(height + "x" + width + "@")) return this;
            }
            for (int w : WIDTHS) for (int s = 2; s <= 3; s++) {
                PhoneDisplay candidate = new PhoneDisplay(w, s);
                if (candidate.spec().equals(spec)) return candidate;
                candidate = new PhoneDisplay(w, s, false, shortSide, longSide);
                if (candidate.spec().equals(spec)) return candidate;
            }
        }
        throw new IllegalArgumentException("Invalid --phone-display");
    }

    // MobileGestalt saves the scale from /chosen across boots, even when the panel
    // has changed. Drop just its generated cache before launchd starts any clients.
    static boolean refreshScale(java.io.File root, int previous, int scale) {
        if (previous == scale) return true;
        java.io.File cache = new java.io.File(root, "private/var/containers/Shared/SystemGroup/"
                + "systemgroup.com.apple.mobilegestaltcache/Library/Caches/com.apple.MobileGestalt.plist");
        return cache.delete() || !cache.exists();
    }

    /** Whether the iPhone's resolution is the host panel's, in portrait (the view may still scale it). */
    boolean nativeFit() { return shortSide > 0 && width == shortSide && height == longSide; }

    boolean standard() { return width == 1170 && height == 2532; }
    String mode() { return width + "x" + height; }
}
