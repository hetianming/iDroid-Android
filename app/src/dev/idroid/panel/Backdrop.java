// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

/**
 * iOS 风格首页的渐变背景。早期版本用手写 Bitmap + 多层 RadialGradient + Canvas.drawPaint
 * 模拟毛玻璃光晕；在 0.9-214 基底上，新注入的图形 hook so 会让这条手写绘制路径在 native
 * 层崩溃（Java 异常处理器捕获不到，表现为首页一打开就秒退回桌面且无任何报错页）。
 *
 * 现在改为纯 GradientDrawable 线性渐变：同样是系统 Skia 绘制，但不分配大 Bitmap、不用
 * RadialGradient、不手动 drawPaint，避开 214 的 native 图形 hook，观感仍是 iOS 淡彩渐变。
 * 首页、设置页、引导页共用，保证整屏风格一致。
 */
final class Backdrop {
    static Drawable make(Context c, int baseColor) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        g.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);

        float lum = 0.299f * Color.red(baseColor)
                + 0.587f * Color.green(baseColor)
                + 0.114f * Color.blue(baseColor);
        int[] colors = lum < 90
                ? new int[]{ mix(baseColor, 0xFF2E56A8, 0.28f), baseColor,
                             mix(baseColor, 0xFF274CA8, 0.30f) }
                : new int[]{ mix(baseColor, 0xFF7FD4FF, 0.30f), baseColor,
                             mix(baseColor, 0xFF63B7FF, 0.28f) };
        g.setColors(colors);
        return g;
    }

    /** 把两个颜色按比例混合，amount=0 返回 c0，amount=1 返回 c1。 */
    private static int mix(int c0, int c1, float amount) {
        int a = Math.round(Color.alpha(c0) + (Color.alpha(c1) - Color.alpha(c0)) * amount);
        int r = Math.round(Color.red(c0) + (Color.red(c1) - Color.red(c0)) * amount);
        int g = Math.round(Color.green(c0) + (Color.green(c1) - Color.green(c0)) * amount);
        int b = Math.round(Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * amount);
        return Color.argb(a, r, g, b);
    }

    private Backdrop() {}
}
