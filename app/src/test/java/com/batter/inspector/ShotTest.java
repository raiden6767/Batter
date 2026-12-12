package com.batter.inspector;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import androidx.test.core.app.ApplicationProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.util.*;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** Renders the real activity (every tab, a month of seeded history) to PNGs. Only runs when SHOTS_DIR is set; used for the promo video, not part of the normal suite. */
@RunWith(RobolectricTestRunner.class) @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = 34, qualifiers = "w393dp-h851dp-xxhdpi")
public class ShotTest {
    final Context ctx = ApplicationProvider.getApplicationContext();

    static ScrollView findScroll(View v) { if (v instanceof ScrollView) return (ScrollView) v; if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) { ScrollView s = findScroll(((ViewGroup) v).getChildAt(i)); if (s != null) return s; } return null; }

    static void dropLoading(View v) { if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = g.getChildCount() - 1; i >= 0; i--) { View c = g.getChildAt(i); if (c instanceof android.widget.TextView && (String.valueOf(((android.widget.TextView) c).getText()).startsWith("Reading your history") || String.valueOf(((android.widget.TextView) c).getText()).startsWith("Analysing"))) { ((ViewGroup) g.getParent()).removeView(g); return; } dropLoading(c); } } }
    static String firstText(View v) { if (v instanceof android.widget.TextView) return String.valueOf(((android.widget.TextView) v).getText()); if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) { String t = firstText(((ViewGroup) v).getChildAt(i)); if (!t.isEmpty()) return t; } return ""; }
    void shot(MainActivity a, String name, int maxH) throws Exception {
        View decor = a.getWindow().getDecorView(); int w = 1179;
        decor.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2553, View.MeasureSpec.EXACTLY)); decor.layout(0, 0, w, 2553);
        ScrollView sv = findScroll(decor); View content = sv.getChildAt(0);
        content.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)); content.layout(0, 0, w, content.getMeasuredHeight());
        int h = Math.min(content.getMeasuredHeight(), maxH); Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Canvas c = new Canvas(bm); c.drawColor(0xFF0D1311); content.draw(c);
        StringBuilder js = new StringBuilder("["); ViewGroup cg = (ViewGroup) content;
        List<View> flat = new ArrayList<>(); List<Integer> offs = new ArrayList<>(); for (int i = 0; i < cg.getChildCount(); i++) { View ch = cg.getChildAt(i); if (ch instanceof ViewGroup && ch.getHeight() > 1500 && ((ViewGroup) ch).getChildCount() >= 4) { for (int j = 0; j < ((ViewGroup) ch).getChildCount(); j++) { flat.add(((ViewGroup) ch).getChildAt(j)); offs.add(ch.getTop()); } } else { flat.add(ch); offs.add(0); } }
        for (int i = 0; i < flat.size(); i++) { View ch = flat.get(i); if (ch.getVisibility() != View.VISIBLE) continue; String t = firstText(ch); js.append(js.length() > 1 ? "," : "").append("{\"y\":").append(ch.getTop() + offs.get(i)).append(",\"h\":").append(ch.getHeight()).append(",\"t\":\"").append(t.replace("\"", "'").replace("\n", " ")).append("\"}"); }
        try (FileOutputStream jo = new FileOutputStream(new File(System.getenv("SHOTS_DIR"), name + ".json"))) { jo.write(js.append("]").toString().getBytes("UTF-8")); }
        try (FileOutputStream o = new FileOutputStream(new File(System.getenv("SHOTS_DIR"), name + ".png"))) { bm.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    /** Applies the real RemoteViews into a view, as a launcher host would, and draws it on a surface-coloured card. */
    void widgetPng(String name, int kind, int wDp, int hDp, boolean lock) throws Exception {
        float d = ctx.getResources().getDisplayMetrics().density; int w = Math.round(wDp * d), h = Math.round(hDp * d);
        android.widget.FrameLayout host = new android.widget.FrameLayout(ctx); View v = Widget.build(ctx, kind, wDp, hDp, lock).apply(ctx, host); host.addView(v);
        host.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); host.layout(0, 0, w, h);
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Canvas c = new Canvas(bm); c.drawColor(0xFF777777); host.draw(c);
        try (FileOutputStream o = new FileOutputStream(new File(System.getenv("SHOTS_DIR"), "widget_" + name + ".png"))) { bm.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    @Test public void shots() throws Exception {
        Assume.assumeTrue(System.getenv("SHOTS_DIR") != null);
        Db.reset(ctx); P.sp(ctx).edit().clear().commit(); P.put(ctx, "onb", true);
        long now = System.currentTimeMillis(); List<Db.S> h = PipelineTest.history(now, false, true);
        int cut = h.size() - 1; while (cut > 0 && !(h.get(cut).plug == 0 && h.get(cut).lvl >= 55 && h.get(cut).lvl <= 70)) cut--; // end the demo mid-discharge so every card is consistent
        List<Db.S> rows = new ArrayList<>(h.subList(0, cut + 1)); long delta = now - rows.get(rows.size() - 1).wall; for (Db.S x : rows) x.wall += delta; Db.S ls = rows.get(rows.size() - 1);
        CsvIO.Parsed p = new CsvIO.Parsed(); p.rows = rows; p.curMax = 900_000; p.chgMax = 4_000_000; Collector.restore(ctx, p);
        android.content.Intent bi = new android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED).putExtra("level", (int) Math.round(ls.lvl)).putExtra("scale", 100).putExtra("plugged", 0).putExtra("status", 3).putExtra("voltage", ls.volt == Db.NA ? 3912 : (int) ls.volt).putExtra("temperature", ls.temp == Db.NA ? 312 : (int) ls.temp).putExtra("health", 2);
        ctx.sendStickyBroadcast(bi); android.os.BatteryManager bm = ctx.getSystemService(android.os.BatteryManager.class);
        org.robolectric.Shadows.shadowOf(bm).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW, -412000); org.robolectric.Shadows.shadowOf(bm).setIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, 2_900_000);
        Db dbx = Db.get(ctx); // demo events so the tracking-health card has something to show
        dbx.event("gap", now - 30 * 3600000L, 4 * 3600000L, "No sample for 240 min (Doze, battery restrictions or app not running)");
        dbx.event("gap", now - 80 * 3600000L, 100 * 60000L, "No sample for 100 min (Doze, battery restrictions or app not running)");
        dbx.event("exit", now - 30 * 3600000L, 0, "Batter was killed for memory"); dbx.event("exit", now - 80 * 3600000L, 0, "Sampling job stopped by your background restriction");
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get(); Insights.Report r = Insights.get(ctx);
        a.opened.add("Monitoring"); a.opened.add("System state"); a.opened.add("Battery health sources");
        try (FileOutputStream o = new FileOutputStream(new File(System.getenv("SHOTS_DIR"), "sharecard.png"))) { ShareCard.draw(Ui.disp(ctx), ls, r.eta(ls.lvl) == null ? "" : "≈ " + Ui.dur(r.eta(ls.lvl).h) + " left", r.fit.on, r.fit.off, r.health == null ? Double.NaN : r.health.indexPct, Db.get(ctx).since(now - 7 * 86400000L, false)).compress(Bitmap.CompressFormat.PNG, 100, o); }
        Widget.forceTop = Arrays.asList(new Object[]{"com.example.video", 5400000L}, new Object[]{"com.example.chat", 2700000L}, new Object[]{"com.example.maps", 900000L}, new Object[]{"com.example.mail", 600000L});
        String[] wn = {"glance", "level", "now", "apps", "chart", "time"}; int[][] sz = {{250, 102}, {110, 110}, {250, 110}, {250, 220}, {250, 220}, {130, 102}};
        for (int k = 0; k < wn.length; k++) widgetPng(wn[k], k, sz[k][0], sz[k][1], false);
        widgetPng("glance_small", 0, 130, 70, false); widgetPng("glance_wide", 0, 300, 70, false); widgetPng("level_tall", 1, 110, 160, false); widgetPng("chart_big", 4, 300, 300, false); widgetPng("time_short", 5, 130, 60, false); widgetPng("now_tall", 2, 250, 160, false); widgetPng("apps_short", 3, 250, 110, false); widgetPng("chart_short", 4, 250, 110, false); widgetPng("lock_glance", 0, 250, 70, true); widgetPng("lock_time", 5, 130, 60, true);
        for (int t : new int[]{0, 1, 3, 4}) {
            a.select(t, false); dropLoading(a.getWindow().getDecorView());
            switch (t) { case 0: a.fillNow(r); break; case 1: a.fillHistory(r, Db.get(ctx).since(now - 72 * 3600000L, false), 72); break; case 3: a.fillInsights(r); break; case 4: a.fillDevice(r); break; default: break; }
            shot(a, "tab" + t, 7000);
        }
    }
}
