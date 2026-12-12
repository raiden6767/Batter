package com.batter.inspector;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import java.util.List;
import java.util.Locale;

/**
 * Draws every home-screen widget with the same parts as the app: a flat hairline card (radius 6), the Barlow Condensed numeral, the 25-cell level strip,
 * dim labels over display-face values, lime for good, amber and red as it drains. RemoteViews cannot carry a custom font, so each widget is one bitmap.
 */
final class WidgetArt {
    static final int GLANCE = 0, LEVEL = 1, NOW = 2, APPS = 3, CHART = 4;
    /** Default size in dp when the launcher has not told us one: {w, h}. */
    static final int[][] SIZE = {{150, 50}, {110, 110}, {250, 110}, {250, 110}, {250, 110}};

    /** Test seam: rows to draw in the Apps widget instead of reading usage stats. */
    static List<Object[]> forceTop;
    private final Context c; private final Canvas cv; private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); private final float d, w, h;
    private WidgetArt(Context c, Canvas cv, float d, float w, float h) { this.c = c; this.cv = cv; this.d = d; this.w = w; this.h = h; }
    private float dp(float v) { return v * d; }

    static Bitmap render(Context c, int kind, int wDp, int hDp) {
        float d = Math.min(c.getResources().getDisplayMetrics().density, 2.5f);
        wDp = Math.max(60, Math.min(wDp, 420)); hDp = Math.max(40, Math.min(hDp, 300));
        Bitmap bm = Bitmap.createBitmap(Math.round(wDp * d), Math.round(hDp * d), Bitmap.Config.ARGB_8888);
        WidgetArt a = new WidgetArt(c, new Canvas(bm), d, bm.getWidth(), bm.getHeight());
        try { a.card(); a.body(kind); } catch (Throwable t) { Sys.recordCrash(c, "WidgetArt", t); }
        return bm;
    }

    // ---- the app's parts ----
    private void card() {
        RectF r = new RectF(dp(1), dp(1), w - dp(1), h - dp(1)); p.setStyle(Paint.Style.FILL); p.setColor(Ui.CARD); cv.drawRoundRect(r, dp(6), dp(6), p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1)); p.setColor(Ui.LINE); cv.drawRoundRect(r, dp(6), dp(6), p); p.setStyle(Paint.Style.FILL);
    }
    private void text(String s, float x, float y, float sp, int col, boolean disp, boolean right) {
        p.setTypeface(disp ? Ui.disp(c) : android.graphics.Typeface.DEFAULT); p.setTextSize(dp(sp)); p.setColor(col); p.setTextAlign(right ? Paint.Align.RIGHT : Paint.Align.LEFT); cv.drawText(s, x, y, p);
    }
    private float measure(String s, float sp, boolean disp) { p.setTypeface(disp ? Ui.disp(c) : android.graphics.Typeface.DEFAULT); p.setTextSize(dp(sp)); return p.measureText(s); }
    /** Fits `s` to maxW by shortening with an ellipsis (display text must never run off the card). */
    private String fit(String s, float sp, boolean disp, float maxW) { while (s.length() > 1 && measure(s, sp, disp) > maxW) s = s.substring(0, s.length() - 2).trim() + "…"; return s; }
    private void numeral(float pct, float x, float base, float sp, int col) {
        String n = String.valueOf(Math.round(pct)); text(n, x, base, sp, Ui.TXT, true, false); text("%", x + measure(n, sp, true) + dp(2), base, sp * 0.36f, Ui.DIM, true, false);
    }
    private void strip(float pct, float x, float y, float width, float height, int col) {
        int n = 25; float gap = dp(2), cw = (width - gap * (n - 1)) / n;
        for (int i = 0; i < n; i++) {
            float f = Math.max(0, Math.min(1, pct / 100f * n - i)), cx = x + i * (cw + gap);
            p.setColor(Ui.LINE); cv.drawRect(cx, y, cx + cw, y + height, p);
            if (f > 0) { p.setColor(col); p.setAlpha(f < 1 ? 90 : 255); cv.drawRect(cx, y, cx + cw, y + height, p); p.setAlpha(255); }
        }
    }
    private int levelColor(float pct, boolean charging) { return charging ? Ui.BLUE : pct <= 15 ? Ui.BAD : pct <= 30 ? Ui.WARN : Ui.ACC; }
    private void stat(String label, String value, float x, float y) { text(label, x, y, 10, Ui.DIM, false, false); text(value, x, y + dp(17), 15, Ui.TXT, true, false); }

    // ---- the widgets ----
    private void body(int kind) {
        Db.S s = Db.get(c).last(); float pad = dp(12);
        if (s == null) { text("Batter", pad, pad + dp(22), 22, Ui.TXT, true, false); text("Waiting for the first sample", pad, pad + dp(40), 11, Ui.DIM, false, false); return; }
        boolean ch = s.plug != 0; float lvl = (float) s.lvl; int col = levelColor(lvl, ch); String[] t = Widget.summary(c);
        switch (kind) {
            case GLANCE: {
                float big = h * 0.62f / d; numeral(lvl, pad, h * 0.62f, big, col);
                float tx = pad + measure(String.valueOf(Math.round(lvl)), big, true) + measure("%", big * 0.36f, true) + dp(14);
                String gm = t[0].replace(" left", ""); text(fit(gm, 15, true, w - tx - pad), tx, h * 0.44f, 15, Ui.TXT, true, false); if (measure(t[1], 10, false) <= w - tx - pad) text(t[1], tx, h * 0.44f + dp(14), 10, Ui.DIM, false, false);
                strip(lvl, pad, h - dp(10), w - 2 * pad, dp(4), col); break;
            }
            case LEVEL: {
                text(ch ? "Charging" : "Battery", pad, dp(21), 11, Ui.DIM, false, false);
                numeral(lvl, pad, dp(64), 44, col); strip(lvl, pad, dp(73), w - 2 * pad, dp(7), col);
                text(fit(t[0].replace("≈ ", ""), 14, true, w - 2 * pad), pad, dp(99), 14, Ui.TXT, true, false); break;
            }
            case NOW: {
                float half = w * 0.43f; numeral(lvl, pad, h * 0.46f, h * 0.36f / d, col); strip(lvl, pad, h * 0.54f, half - pad, dp(8), col);
                text(fit(t[0].replace("≈ ", ""), 14, true, half - pad), pad, h * 0.54f + dp(28), 14, Ui.TXT, true, false);
                Units u = new Units(c); double mA = u.mA(s.cur); float x1 = half + dp(6), x2 = x1 + (w - half - dp(6) - pad) / 2f, y1 = pad + dp(8), y2 = y1 + h * 0.42f;
                stat("Current", Double.isNaN(mA) ? "n/a" : String.format(Locale.US, "%+d mA", Math.round(mA)), x1, y1); stat("Power", Double.isNaN(mA) || s.volt == Db.NA ? "n/a" : String.format(Locale.US, "%+.2f W", mA * s.volt / 1e6), x2, y1);
                stat("Voltage", s.volt == Db.NA ? "n/a" : String.format(Locale.US, "%.2f V", s.volt / 1000.0), x1, y2); stat("Temperature", s.temp == Db.NA ? "n/a" : String.format(Locale.US, "%.1f °C", s.temp / 10.0), x2, y2);
                break;
            }
            case APPS: {
                text("Apps today", pad, pad + dp(12), 15, Ui.TXT, true, false);
                if (forceTop == null && !Usage.has(c)) { text("Turn on usage access in Batter", pad, h / 2f, 11, Ui.DIM, false, false); break; }
                List<Object[]> top = forceTop != null ? forceTop : Usage.top24h(c, 3); if (top.isEmpty()) { text("No app use recorded yet", pad, h / 2f, 11, Ui.DIM, false, false); break; }
                long max = 1; for (Object[] o : top) max = Math.max(max, (Long) o[1]); float y = pad + dp(22), rowH = (h - y - pad) / 3f;
                for (int i = 0; i < Math.min(3, top.size()); i++) {
                    Object[] o = top.get(i); long ms = (Long) o[1], mins = ms / 60000; String v = mins >= 60 ? (mins / 60) + " h " + (mins % 60) + " min" : mins + " min"; float yy = y + i * rowH;
                    text(fit(Usage.label(c, (String) o[0]), 11, false, w * 0.38f), pad, yy + dp(9), 11, Ui.TXT, false, false); text(v, w - pad, yy + dp(9), 11, Ui.DIM, false, true);
                    float bx = pad, bw = w - 2 * pad; p.setColor(Ui.LINE); cv.drawRect(bx, yy + dp(13), bx + bw, yy + dp(16), p); p.setColor(Ui.ACC); cv.drawRect(bx, yy + dp(13), bx + bw * ms / max, yy + dp(16), p);
                }
                break;
            }
            default: { // CHART
                numeral(lvl, pad, pad + dp(30), 34, col); text(fit(t[0], 14, true, w - dp(100) - pad), pad + dp(76), pad + dp(14), 14, Ui.TXT, true, false); text(fit(t[1], 10, false, w - dp(100) - pad), pad + dp(76), pad + dp(28), 10, Ui.DIM, false, false);
                float cy = pad + dp(40), ch2 = h - cy - pad, cw = w - 2 * pad; long now = System.currentTimeMillis(), t0 = now - 86400000L;
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1)); p.setColor(Ui.LINE); for (int g = 0; g <= 100; g += 50) { float gy = cy + ch2 * (1 - g / 100f); cv.drawLine(pad, gy, pad + cw, gy, p); }
                Path path = new Path(); Db.S pv = null;
                for (Db.S q : Db.get(c).since(t0, false)) { float x = pad + cw * (q.wall - t0) / 86400000f, y = cy + ch2 * (1 - (float) q.lvl / 100f); if (pv == null || q.wall - pv.wall > 3 * 3600000L) path.moveTo(x, y); else path.lineTo(x, y); pv = q; } // gaps break the line, never interpolated
                p.setStrokeWidth(dp(2)); p.setStrokeJoin(Paint.Join.ROUND); p.setColor(Ui.ACC); cv.drawPath(path, p); p.setStyle(Paint.Style.FILL); break;
            }
        }
        if ((kind == NOW || kind == CHART || kind == APPS) && !Hibernate.list(c).isEmpty()) text("Hibernate", w - pad, h - pad + dp(1), 11, Ui.ACC, true, true);
    }
}
