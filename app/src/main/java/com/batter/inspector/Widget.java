package com.batter.inspector;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;
import java.util.List;
import java.util.Locale;

/**
 * Home-screen and lock-screen widgets (glance, level, time, now, apps, chart). Native RemoteViews on the system palette (Material You on Android 12+, a neutral fallback below),
 * the launcher's own corner radius, system fonts and sp text, so every skin renders them as its own. Content is added or dropped by size breakpoints.
 * No timer of their own: refreshed only when Batter takes a sample, and only if one is placed.
 */
public class Widget extends AppWidgetProvider {
    static final int GLANCE = 0, LEVEL = 1, NOW = 2, APPS = 3, CHART = 4, TIME = 5;
    /** Provider class per kind. */
    static final Class<?>[] KINDS = {Widget.class, WidgetLevel.class, WidgetNow.class, WidgetApps.class, WidgetLarge.class, WidgetTime.class};
    static final int[] LAYOUT = {R.layout.w_glance, R.layout.w_level, R.layout.w_now, R.layout.w_apps, R.layout.w_chart, R.layout.w_time};
    /** Size in dp used until the launcher reports one: {w, h}. */
    static final int[][] SIZE = {{250, 70}, {110, 110}, {250, 110}, {250, 150}, {250, 150}, {110, 70}};
    static final int[] ROW = {R.id.ar0, R.id.ar1, R.id.ar2, R.id.ar3, R.id.ar4}, NAME = {R.id.an0, R.id.an1, R.id.an2, R.id.an3, R.id.an4}, TIMEV = {R.id.at0, R.id.at1, R.id.at2, R.id.at3, R.id.at4}, BAR = {R.id.ab0, R.id.ab1, R.id.ab2, R.id.ab3, R.id.ab4};

    /** Test seam: rows for the Apps widget instead of reading usage stats. */
    static List<Object[]> forceTop;

    /** {headline, detail} from the cached analysis. */
    static String[] summary(Context c) {
        Db.S s = Db.get(c).last(); if (s == null) return new String[]{"Batter", "Waiting for the first sample"};
        Insights.Report r = Insights.get(c); Insights.Eta e = s.plug != 0 ? null : r.eta(s.lvl);
        String main = s.plug != 0 ? String.format(Locale.US, "Charging · %.0f%%", s.lvl) : e != null ? "≈ " + Ui.dur(e.h) + " left" : String.format(Locale.US, "%.0f%%", s.lvl);
        java.util.List<String> L = Extras.lines(Extras.loadLive(c), Db.get(c).since(System.currentTimeMillis() - 3 * 3600000L, false), s, p -> Usage.label(c, p));
        String sub = !L.isEmpty() ? L.get(0) : s.plug != 0 ? "Plugged in" : r.plan != null ? String.format(Locale.US, "≈ %.0f%% at %02d:00 · %.0f%% now", r.plan.mid, r.plan.hour, s.lvl) : String.format(Locale.US, "%.0f%% now", s.lvl);
        return new String[]{main, sub};
    }

    private static void t(RemoteViews v, int id, String s) { v.setTextViewText(id, s); }
    private static void show(RemoteViews v, int id, boolean on) { v.setViewVisibility(id, on ? View.VISIBLE : View.GONE); }

    /** One widget, laid out for a w×h dp box. `lock` is true on a lock-screen host: no controls there, they would need an unlock. */
    static RemoteViews build(Context c, int kind, int w, int h, boolean lock) {
        RemoteViews v = new RemoteViews(c.getPackageName(), LAYOUT[kind]);
        PendingIntent open = PendingIntent.getActivity(c, 5, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent hib = PendingIntent.getBroadcast(c, 6, new Intent(c, PowerReceiver.class).setAction(PowerReceiver.HIB), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        v.setOnClickPendingIntent(android.R.id.background, open);
        Db.S s = Db.get(c).last(); String[] sm = summary(c);
        if (s == null) { t(v, R.id.w_head, sm[0]); t(v, R.id.w_sub, sm[1]); t(v, R.id.w_pct, "–"); show(v, R.id.w_bar, false); show(v, R.id.w_sub, true); for (int r : ROW) show(v, r, false); show(v, R.id.w_hib, false); v.setContentDescription(android.R.id.background, sm[0] + ". " + sm[1]); return v; }
        boolean ch = s.plug != 0; int pct = (int) Math.round(s.lvl); Units u = new Units(c); double mA = u.mA(s.cur);
        String cur = Double.isNaN(mA) ? "n/a" : String.format(Locale.US, "%+d mA", Math.round(mA)), pow = Double.isNaN(mA) || s.volt == Db.NA ? "n/a" : String.format(Locale.US, "%+.1f W", mA * s.volt / 1e6),
            vol = s.volt == Db.NA ? "n/a" : String.format(Locale.US, "%.2f V", s.volt / 1000.0), tmp = s.temp == Db.NA ? "n/a" : String.format(Locale.US, "%.1f °C", s.temp / 10.0);
        String head = sm[0].replace("≈ ", ""), sub = sm[1];
        t(v, R.id.w_pct, pct + "%"); t(v, R.id.w_label, ch ? "Charging" : "Battery"); t(v, R.id.w_head, head); t(v, R.id.w_sub, sub); t(v, R.id.w_temp, tmp);
        t(v, R.id.w_cur, cur); t(v, R.id.w_pow, pow); t(v, R.id.w_vol, vol); t(v, R.id.w_tmp, tmp);
        v.setProgressBar(R.id.w_bar, 100, pct, false);
        int col = ch ? R.color.w_charge : pct <= 15 ? R.color.w_bad : pct <= 30 ? R.color.w_warn : 0;
        if (col != 0 && Build.VERSION.SDK_INT >= 31) v.setColorStateList(R.id.w_bar, "setProgressTintList", ColorStateList.valueOf(c.getColor(col)));
        boolean hibOn = !lock && !Hibernate.list(c).isEmpty();
        switch (kind) {
            case GLANCE: show(v, R.id.w_head, w >= 170); show(v, R.id.w_sub, h >= 60 && w >= 170); show(v, R.id.w_bar, h >= 60); show(v, R.id.w_temp, w >= 290); break;
            case LEVEL: t(v, R.id.w_head, head.replace(" left", "")); t(v, R.id.w_label, ch ? "Charging" : "Battery · left"); t(v, R.id.w_sub, tmp + (pow.equals("n/a") ? "" : " · " + pow)); show(v, R.id.w_sub, h >= 120); break;
            case TIME: t(v, R.id.w_label, ch ? "Charging" : "Battery left"); t(v, R.id.w_head, ch ? pct + "%" : head.replace(" left", "")); t(v, R.id.w_sub, ch ? tmp : pct + "% now · " + tmp); show(v, R.id.w_label, h >= 80); show(v, R.id.w_sub, h >= 100); break;
            case NOW: t(v, R.id.w_head, head.replace(" left", "")); show(v, R.id.w_sub, h >= 120); show(v, R.id.w_hib, hibOn && h >= 150); if (hibOn) v.setOnClickPendingIntent(R.id.w_hib, hib); break;
            case APPS: apps(c, v, h, hibOn); if (hibOn) v.setOnClickPendingIntent(R.id.w_hib, hib); break;
            default: show(v, R.id.w_sub, w >= 180); show(v, R.id.w_axis, h >= 130); show(v, R.id.w_hib, hibOn && w >= 250); if (hibOn) v.setOnClickPendingIntent(R.id.w_hib, hib);
                v.setImageViewBitmap(R.id.w_chart, chart(c, w - 24, Math.max(40, h - 24 - 44 - (h >= 130 ? 20 : 0)))); break;
        }
        v.setContentDescription(android.R.id.background, "Battery " + pct + "%. " + sm[0] + ". " + sm[1]);
        return v;
    }

    private static void apps(Context c, RemoteViews v, int h, boolean hibOn) {
        show(v, R.id.w_hib, hibOn); t(v, R.id.w_head, "Apps today");
        boolean noUse = forceTop == null && !Usage.has(c); List<Object[]> top = noUse ? java.util.Collections.emptyList() : forceTop != null ? forceTop : Usage.top24h(c, 5);
        int n = Math.max(1, Math.min(5, (h - 44) / 36)); long max = 1; for (Object[] o : top) max = Math.max(max, (Long) o[1]);
        for (int i = 0; i < 5; i++) {
            boolean on = i < n && i < top.size(); show(v, ROW[i], on); if (!on) continue;
            Object[] o = top.get(i); long ms = (Long) o[1], mins = ms / 60000;
            t(v, NAME[i], Usage.label(c, (String) o[0])); t(v, TIMEV[i], mins >= 60 ? (mins / 60) + " h " + (mins % 60) + " min" : mins + " min"); v.setProgressBar(BAR[i], 100, (int) (100 * ms / max), false);
        }
        show(v, R.id.w_sub, top.isEmpty()); if (top.isEmpty()) t(v, R.id.w_sub, noUse ? "Turn on usage access in Batter to see which apps use your battery" : "No app use recorded yet");
    }

    /** Last 24 h as a white alpha mask; the ImageView tints it with the theme accent, so it follows dark mode and wallpaper colour with no redraw. Gaps break the line. */
    static Bitmap chart(Context c, int wDp, int hDp) {
        float d = Math.min(c.getResources().getDisplayMetrics().density, 2.5f); wDp = Math.max(60, Math.min(wDp, 420)); hDp = Math.max(30, Math.min(hDp, 300));
        Bitmap bm = Bitmap.createBitmap(Math.round(wDp * d), Math.round(hDp * d), Bitmap.Config.ARGB_8888); Canvas cv = new Canvas(bm); float w = bm.getWidth(), h = bm.getHeight(), in = 2 * d;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(d); p.setColor(Color.argb(70, 255, 255, 255)); for (int g = 0; g <= 100; g += 50) { float y = in + (h - 2 * in) * (1 - g / 100f); cv.drawLine(0, y, w, y, p); }
        long now = System.currentTimeMillis(), t0 = now - 86400000L; Path path = new Path(); Db.S pv = null;
        for (Db.S q : Db.get(c).since(t0, false)) { float x = w * (q.wall - t0) / 86400000f, y = in + (h - 2 * in) * (1 - (float) q.lvl / 100f); if (pv == null || q.wall - pv.wall > 3 * 3600000L) path.moveTo(x, y); else path.lineTo(x, y); pv = q; }
        p.setStrokeWidth(2.5f * d); p.setStrokeJoin(Paint.Join.ROUND); p.setStrokeCap(Paint.Cap.ROUND); p.setColor(Color.WHITE); cv.drawPath(path, p); return bm;
    }

    static void update(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        for (int kind = 0; kind < KINDS.length; kind++) for (int id : m.getAppWidgetIds(new ComponentName(c, KINDS[kind]))) {
            try {
                Bundle o = m.getAppWidgetOptions(id); int w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0), h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
                if (w <= 0 || h <= 0) { w = SIZE[kind][0]; h = SIZE[kind][1]; }
                m.updateAppWidget(id, build(c, kind, w, h, o.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, -1) == AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD));
            } catch (Throwable t) { Sys.recordCrash(c, "Widget", t); }
        }
    }

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { Collector.IO.execute(() -> update(c)); }
    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) { Collector.IO.execute(() -> update(c)); } // resized
}
