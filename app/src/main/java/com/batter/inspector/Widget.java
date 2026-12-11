package com.batter.inspector;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.RemoteViews;
import java.util.Locale;

/** Home-screen widget. No timer of its own: it is refreshed only when Batter takes a sample (and only if a widget exists). */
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

    static void update(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c); int[] ids = m.getAppWidgetIds(new ComponentName(c, Widget.class)); if (ids.length == 0) return;
        String[] t = summary(c); RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        v.setTextViewText(R.id.w_main, t[0]); v.setTextViewText(R.id.w_sub, t[1]);
        v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(c, 5, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        m.updateAppWidget(ids, v);
    }

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { Collector.IO.execute(() -> update(c)); }
}

/** Quick Settings tile: shows time left when the shade is opened. */
class BatterTile extends TileService {
    @Override public void onStartListening() {
        Tile t = getQsTile(); if (t == null) return;
        Collector.IO.execute(() -> { String[] s = Widget.summary(this); t.setLabel(s[0]); t.setSubtitle(s[1]); t.setState(Tile.STATE_ACTIVE); t.updateTile(); });
    }
    @Override public void onClick() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (android.os.Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 6, i, PendingIntent.FLAG_IMMUTABLE)); else startActivityAndCollapse(i);
    }
}
