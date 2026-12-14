// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

/**
 * iOS 风格首页的毛玻璃背景：浅色底上叠加多团柔和的彩色光晕，用径向渐变模拟重度高斯模糊，
 * 避免 RenderEffect 的 API 限制。首页、设置页、引导页共用，保证整屏风格一致。
 */
final class Backdrop {
    static Drawable make(Context c, int baseColor) {
        int w = 900, h = 1600;
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bm);
        cv.drawColor(baseColor);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // 深色底（夜间）用更暗、更收敛的光晕，避免黑色背景上光斑过亮刺眼；
        // 浅色底保持原来的淡彩光晕。按底色亮度自动选择，无需调用方关心。
        float lum = 0.299f * Color.red(baseColor) + 0.587f * Color.green(baseColor) + 0.114f * Color.blue(baseColor);
        if (lum < 90) {
            blob(cv, p, w * 0.15f, h * 0.10f, w * 0.55f, 0x2A2E56A8);   // 蓝
            blob(cv, p, w * 0.90f, h * 0.22f, w * 0.50f, 0x1E4A3C98);   // 青绿
            blob(cv, p, w * 0.80f, h * 0.62f, w * 0.55f, 0x1C40389A);   // 薄荷
            blob(cv, p, w * 0.18f, h * 0.58f, w * 0.50f, 0x1A335AA0);   // 天蓝
            blob(cv, p, w * 0.50f, h * 0.92f, w * 0.60f, 0x1B274CA8);   // 底部蓝
        } else {
            blob(cv, p, w * 0.15f, h * 0.10f, w * 0.55f, 0x6E7FD4FF);   // 蓝
            blob(cv, p, w * 0.90f, h * 0.22f, w * 0.50f, 0x5AC7A0FF);   // 青绿
            blob(cv, p, w * 0.80f, h * 0.62f, w * 0.55f, 0x5AB39DFF);   // 薄荷
            blob(cv, p, w * 0.18f, h * 0.58f, w * 0.50f, 0x4A9FD8FF);   // 天蓝
            blob(cv, p, w * 0.50f, h * 0.92f, w * 0.60f, 0x4663B7FF);   // 底部蓝
        }
        BitmapDrawable d = new BitmapDrawable(c.getResources(), bm);
        d.setTileModeX(Shader.TileMode.CLAMP);
        d.setTileModeY(Shader.TileMode.CLAMP);
        return d;
    }

    private static void blob(Canvas cv, Paint p, float x, float y, float r, int argb) {
        RadialGradient g = new RadialGradient(x, y, r,
                new int[]{argb, argb & 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        p.setShader(g);
        cv.drawPaint(p);
    }

    private Backdrop() {}
}
