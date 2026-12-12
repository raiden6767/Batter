package com.batter.inspector;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.RemoteViews;
import java.util.Locale;

/** Home-screen widgets (glance, level, now, apps, chart). No timer of their own: they are refreshed only when Batter takes a sample, and only if one is placed. Drawing lives in WidgetArt. */
public class Widget extends AppWidgetProvider {
    /** {headline, detail} from the cached analysis. */
    static String[] summary(Context c) {
        Db.S s = Db.get(c).last(); if (s == null) return new String[]{"Batter", "Waiting for the first sample"};
        Insights.Report r = Insights.get(c); Insights.Eta e = s.plug != 0 ? null : r.eta(s.lvl);
        String main = s.plug != 0 ? String.format(Locale.US, "Charging · %.0f%%", s.lvl) : e != null ? "≈ " + Ui.dur(e.h) + " left" : String.format(Locale.US, "%.0f%%", s.lvl);
        java.util.List<String> L = Extras.lines(Extras.loadLive(c), Db.get(c).since(System.currentTimeMillis() - 3 * 3600000L, false), s, p -> Usage.label(c, p));
        String sub = !L.isEmpty() ? L.get(0) : s.plug != 0 ? "Plugged in" : r.plan != null ? String.format(Locale.US, "≈ %.0f%% at %02d:00 · %.0f%% now", r.plan.mid, r.plan.hour, s.lvl) : String.format(Locale.US, "%.0f%% now", s.lvl);
        return new String[]{main, sub};
    }

    /** Provider class per WidgetArt kind, in kind order. */
    static final Class<?>[] KINDS = {Widget.class, WidgetLevel.class, WidgetNow.class, WidgetApps.class, WidgetLarge.class};

    static void update(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        PendingIntent open = PendingIntent.getActivity(c, 5, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent hib = PendingIntent.getBroadcast(c, 6, new Intent(c, PowerReceiver.class).setAction(PowerReceiver.HIB), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        boolean showHib = !Hibernate.list(c).isEmpty();
        for (int kind = 0; kind < KINDS.length; kind++) for (int id : m.getAppWidgetIds(new ComponentName(c, KINDS[kind]))) {
            try {
                Bundle o = m.getAppWidgetOptions(id); int w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0), h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
                if (w <= 0 || h <= 0) { w = WidgetArt.SIZE[kind][0]; h = WidgetArt.SIZE[kind][1]; }
                RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_art); v.setImageViewBitmap(R.id.w_art, WidgetArt.render(c, kind, w, h));
                String[] t = summary(c); v.setContentDescription(R.id.w_art, "Battery " + t[0] + ". " + t[1]);
                v.setOnClickPendingIntent(R.id.w_root, open); boolean hibHere = showHib && kind >= WidgetArt.NOW; v.setViewVisibility(R.id.w_hib, hibHere ? android.view.View.VISIBLE : android.view.View.GONE); if (hibHere) v.setOnClickPendingIntent(R.id.w_hib, hib);
                m.updateAppWidget(id, v);
            } catch (Throwable t) { Sys.recordCrash(c, "Widget", t); }
        }
    }

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { Collector.IO.execute(() -> update(c)); }
    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) { Collector.IO.execute(() -> update(c)); } // resized
}
