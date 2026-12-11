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

    /** Level over the last 24 h as a small bitmap (gaps break the line). */
    static android.graphics.Bitmap chart(Context c) {
        int W = 600, H = 200; android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(W, H, android.graphics.Bitmap.Config.ARGB_8888); android.graphics.Canvas cv = new android.graphics.Canvas(bm);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG); long now = System.currentTimeMillis(), t0 = now - 86400000L;
        p.setColor(Ui.LINE); p.setStrokeWidth(2); for (int g = 0; g <= 100; g += 50) { float y = 6 + (H - 12) * (1 - g / 100f); cv.drawLine(0, y, W, y, p); }
        android.graphics.Path path = new android.graphics.Path(); Db.S pv = null;
        for (Db.S s : Db.get(c).since(t0, false)) {
            float x = W * (s.wall - t0) / 86400000f, y = 6 + (H - 12) * (1 - (float) s.lvl / 100f);
            if (pv == null || s.wall - pv.wall > 3 * 3600000L) path.moveTo(x, y); else path.lineTo(x, y); pv = s;
        }
        p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(5); p.setStrokeJoin(android.graphics.Paint.Join.ROUND); p.setColor(Ui.ACC); cv.drawPath(path, p); return bm;
    }

    static void update(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c); int[] ids = m.getAppWidgetIds(new ComponentName(c, Widget.class)), big = m.getAppWidgetIds(new ComponentName(c, WidgetLarge.class));
        if (ids.length == 0 && big.length == 0) return;
        String[] t = summary(c); PendingIntent open = PendingIntent.getActivity(c, 5, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (ids.length > 0) { RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget); v.setTextViewText(R.id.w_main, t[0]); v.setTextViewText(R.id.w_sub, t[1]); v.setOnClickPendingIntent(R.id.w_root, open); m.updateAppWidget(ids, v); }
        if (big.length > 0) { RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_large); v.setTextViewText(R.id.w_main, t[0]); v.setTextViewText(R.id.w_sub, t[1]); v.setImageViewBitmap(R.id.w_chart, chart(c)); v.setOnClickPendingIntent(R.id.w_root, open); m.updateAppWidget(big, v); }
    }

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { Collector.IO.execute(() -> update(c)); }
}

/** Larger widget with the 24 h chart; shares Widget.update. */
class WidgetLarge extends AppWidgetProvider {
    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { Collector.IO.execute(() -> Widget.update(c)); }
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
