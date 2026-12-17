// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.graphics.Bitmap;

/**
 * [本地定制] 检测第三方 IPA 在客体帧里自己留下的上下纯黑边，供宿主绘制时裁掉。
 *
 * 系统 App 做了全面屏适配会画满整个客体画布；第三方 IPA 常按标准 iPhone 比例渲染，
 * 在自定义分辨率（如 720x1584，2.2:1）下会在画布上下留黑条。宿主把整帧拉伸铺满时
 * 黑条也跟着显示。这里在绘制前检测并裁掉这些黑条，让有效内容铺满，视觉上去掉黑边。
 *
 * 性能：不逐帧全量扫描。按帧计数节流（每 CHECK_EVERY 帧检测一次）；检测时只采样
 * 宽度上若干列的像素，从上下两端向内找连续近黑行。结果缓存，未变化时复用。
 */
final class BlackBarCropper {
    private static final int CHECK_EVERY = 12;        // 每 12 帧检测一次
    private static final int SAMPLE_COLS = 7;         // 横向采样列数
    private static final int MAX_SAMPLE_ROWS = 160;   // 单端最多向内采样行数
    private static final int BLACK = 16;              // 近黑阈值（0-255）
    private static final float MAX_CROP = 0.22f;      // 单端最多裁掉的比例，防止误裁深色内容

    private int frameCount;
    private int cachedTop, cachedBottom;              // 缓存的裁剪像素
    private int cachedW = -1, cachedH = -1;

    /** 返回需要裁掉的上下像素；无黑边时返回 0。 */
    int[] crop(Bitmap frame) {
        if (frame == null) return ZERO;
        int w = frame.getWidth(), h = frame.getHeight();
        if (w != cachedW || h != cachedH) {           // 尺寸变化：重置
            cachedW = w; cachedH = h; cachedTop = cachedBottom = 0; frameCount = 0;
        }
        if (++frameCount % CHECK_EVERY != 0) return cached();
        int top = measure(frame, w, h, true);
        int bottom = measure(frame, w, h, false);
        cachedTop = top; cachedBottom = bottom;
        return cached();
    }

    private int[] cached() {
        if (cachedTop == 0 && cachedBottom == 0) return ZERO;
        return new int[]{cachedTop, cachedBottom};
    }

    /** 从一端向内找第一行“非通黑”的采样行，即黑边高度。 */
    private int measure(Bitmap frame, int w, int h, boolean fromTop) {
        int rows = Math.min(MAX_SAMPLE_ROWS, h / 2);
        int[] cols = new int[SAMPLE_COLS];
        for (int i = 0; i < SAMPLE_COLS; i++) cols[i] = Math.min(w - 1, (w - 1) * i / (SAMPLE_COLS - 1));
        int limit = (int) (h * MAX_CROP);
        int blackRows = 0;
        // [修复] getPixels 一次读一行全部列，再按 cols[] 取样；原来从 x=0 连读 SAMPLE_COLS
        // 个像素，采样点全挤在左边缘，右边的内容/黑边判断都会失真。
        int[] row = new int[w];
        for (int r = 0; r < rows; r++) {
            int y = fromTop ? r : h - 1 - r;
            frame.getPixels(row, 0, w, 0, y, w, 1);
            boolean allDark = true;
            for (int c : cols) {
                int v = row[c];
                int rr = (v >> 16) & 0xFF, gg = (v >> 8) & 0xFF, bb = v & 0xFF;
                if (rr > BLACK || gg > BLACK || bb > BLACK) { allDark = false; break; }
            }
            if (!allDark) break;
            blackRows = r + 1;
            if (blackRows >= limit) break;
        }
        return blackRows;
    }

    private static final int[] ZERO = new int[]{0, 0};
}
