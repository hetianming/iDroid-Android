// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

/** Shows an uncaught-exception stack trace so it can be screenshotted and reported. */
public final class CrashReportActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String stack = getIntent() != null ? getIntent().getStringExtra("stack") : null;
        if (stack == null) stack = "(no stack)";

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.rgb(24, 24, 24));
        TextView tv = new TextView(this);
        tv.setTextColor(Color.rgb(255, 190, 190));
        tv.setTextSize(11f);
        tv.setPadding(16, 16, 16, 16);
        tv.setText("iDroid 崩溃报告（请截图发回）：\n\n" + stack);
        sv.addView(tv, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(sv);
    }
}
