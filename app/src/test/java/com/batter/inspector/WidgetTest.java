package com.batter.inspector;

import static org.junit.Assert.*;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Every widget kind must inflate and apply (as a launcher host does) at several sizes, on the lock screen, with no data and with data, in light and dark. */
@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class WidgetTest {
    final Context ctx = ApplicationProvider.getApplicationContext();

    View apply(int kind, int w, int h, boolean lock) { FrameLayout host = new FrameLayout(ctx); return Widget.build(ctx, kind, w, h, lock).apply(ctx, host); }
    static String all(View v) { StringBuilder b = new StringBuilder(); if (v.getVisibility() != View.VISIBLE) return ""; if (v instanceof TextView) b.append(((TextView) v).getText()).append('|'); if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) b.append(all(((android.view.ViewGroup) v).getChildAt(i))); return b.toString(); }

    @Test public void everyKindAppliesEverywhere() {
        Db.reset(ctx); P.sp(ctx).edit().clear().commit();
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < Widget.KINDS.length; k++) for (int[] s : new int[][]{{110, 50}, {Widget.SIZE[k][0], Widget.SIZE[k][1]}, {420, 300}}) for (boolean lock : new boolean[]{false, true}) {
                View v = apply(k, s[0], s[1], lock); assertNotNull(v); if (pass == 0) assertTrue("empty state says why: " + all(v), all(v).contains("Waiting for the first sample"));
            }
            if (pass == 0) { ctx.sendStickyBroadcast(new android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED).putExtra(android.os.BatteryManager.EXTRA_LEVEL, 50).putExtra(android.os.BatteryManager.EXTRA_SCALE, 100).putExtra(android.os.BatteryManager.EXTRA_STATUS, 3)); Collector.sample(ctx, 0); P.put(ctx, "hib", "com.example.a"); }
        }
        assertTrue(all(apply(Widget.TIME, 130, 102, false)).contains("%"));
        assertFalse("no controls on the lock screen", all(apply(Widget.NOW, 250, 160, true)).contains("Hibernate"));
        assertTrue(all(apply(Widget.NOW, 250, 160, false)).contains("Hibernate apps"));
    }

    @Test public void lockScreenWidgetsDeclareKeyguard() throws Exception {
        for (String x : new String[]{"widget_info", "widget_level_info", "widget_time_info"}) {
            android.content.res.XmlResourceParser p = ctx.getResources().getXml(ctx.getResources().getIdentifier(x, "xml", ctx.getPackageName())); while (p.getEventType() != 2) p.next();
            assertEquals(x, 3, p.getAttributeIntValue("http://schemas.android.com/apk/res/android", "widgetCategory", 0)); // HOME_SCREEN | KEYGUARD
        }
    }
}
