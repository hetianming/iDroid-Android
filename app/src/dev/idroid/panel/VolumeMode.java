// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * [本地定制] 「应用音量单独调节」开关：iOS 音量是否独立于宿主机的媒体音量。
 *
 * on（默认）：iOS 音量作为 App 内部软件增益，不改写宿主机媒体音量条，
 *            可被宿主机的「应用音量单独调节」当成一个独立 App 管理。
 * off：恢复官方行为，iOS 音量通过 setStreamVolume 写宿主机媒体音量。
 *
 * 状态存在私有 SharedPreferences，进程内用静态字段缓存，改动即时可见。
 */
final class VolumeMode {
    private static final String PREFS = "volume";
    private static final String KEY = "independent";
    private static volatile Boolean cached;

    private VolumeMode() { }

    static boolean get(Context c) {
        Boolean v = cached;
        if (v != null) return v;
        boolean on = prefs(c).getBoolean(KEY, true);  // default: independent
        cached = on;
        return on;
    }

    static void set(Context c, boolean on) {
        cached = on;
        prefs(c).edit().putBoolean(KEY, on).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
