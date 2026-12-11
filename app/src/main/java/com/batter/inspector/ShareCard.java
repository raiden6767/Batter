package com.batter.inspector;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Locale;

/** A weekly battery card as a PNG, drawn locally and shared through a tiny read-only provider (no library, no network). */
public class ShareCard extends ContentProvider {
    static final String AUTH = "com.batter.inspector.share";

    /** Draws the card; `d` is the 7-day samples (oldest first). Pure drawing, unit-testable. */
    static Bitmap draw(Typeface face, Db.S last, String eta, double on, double off, double index, List<Db.S> d) {
        int W = 1080, H = 1350; Bitmap bm = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); Canvas c = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); c.drawColor(Ui.BG); p.setTypeface(face);
        p.setColor(Ui.DIM); p.setTextSize(46); c.drawText("My battery, this week", 72, 130, p);
        int lvl = last == null ? 0 : (int) Math.round(last.lvl);
        p.setColor(Ui.TXT); p.setTextSize(420); c.drawText(String.valueOf(lvl), 60, 520, p); float nw = p.measureText(String.valueOf(lvl));
        p.setColor(Ui.DIM); p.setTextSize(120); c.drawText("%", 60 + nw + 16, 520, p);
        p.setColor(Ui.ACC); p.setTextSize(78); c.drawText(eta, 72, 640, p);
        p.setStyle(Paint.Style.FILL); float x0 = 72, x1 = W - 72, y0 = 720, y1 = 1060;
        p.setColor(Ui.LINE); p.setStrokeWidth(3); for (int g = 0; g <= 100; g += 50) { float y = y1 - (y1 - y0) * g / 100f; c.drawLine(x0, y, x1, y, p); }
        if (d != null && d.size() > 1) {
            long t0 = d.get(0).wall, t1 = d.get(d.size() - 1).wall; Path path = new Path(); boolean open = false; Db.S pv = null;
            for (Db.S s : d) {
                float x = x0 + (x1 - x0) * (s.wall - t0) / (float) Math.max(1, t1 - t0), y = (float) (y1 - (y1 - y0) * s.lvl / 100);
                if (!open || (pv != null && s.wall - pv.wall > 3 * 3600000L)) path.moveTo(x, y); else path.lineTo(x, y); open = true; pv = s;
            }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(7); p.setStrokeJoin(Paint.Join.ROUND); p.setColor(Ui.ACC); c.drawPath(path, p); p.setStyle(Paint.Style.FILL);
        }
        p.setColor(Ui.DIM); p.setTextSize(36); c.drawText("last 7 days", x0, y1 + 56, p);
        p.setColor(Ui.TXT); p.setTextSize(56);
        String l1 = Double.isNaN(on) || Double.isNaN(off) ? "" : String.format(Locale.US, "%.1f %%/h screen on · %.2f %%/h standby", on, off);
        c.drawText(l1, 72, 1190, p);
        if (!Double.isNaN(index)) c.drawText(String.format(Locale.US, "Capacity %.0f%% of when I started tracking", index), 72, 1260, p);
        p.setColor(Ui.DIM); p.setTextSize(40); c.drawText("Batter", W - 72 - p.measureText("Batter"), H - 40, p);
        return bm;
    }

    /** Renders from the current report and returns the shareable URI. Call off the UI thread. */
    static Uri make(Context ctx, Insights.Report r) throws Exception {
        long now = System.currentTimeMillis(); Insights.Eta e = r.last == null || r.last.plug != 0 ? null : r.eta(r.last.lvl);
        String eta = r.last != null && r.last.plug != 0 ? "Charging" : e != null ? "≈ " + Ui.dur(e.h) + " left" : "";
        Bitmap b = draw(Ui.disp(ctx), r.last, eta, r.fit.on, r.fit.off, r.health == null ? Double.NaN : r.health.indexPct, Db.get(ctx).since(now - 7 * 86400000L, false));
        File d = new File(ctx.getCacheDir(), "share"); d.mkdirs(); File f = new File(d, "batter-week.png");
        try (FileOutputStream o = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
        return Uri.parse("content://" + AUTH + "/batter-week.png");
    }

    @Override public boolean onCreate() { return true; }
    private File file(Uri u) { return new File(new File(getContext().getCacheDir(), "share"), "batter-week.png"); } // one fixed file: nothing else is ever served
    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws java.io.FileNotFoundException { return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY); }
    @Override public Cursor query(Uri u, String[] pr, String sel, String[] sa, String so) {
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}); c.addRow(new Object[]{"batter-week.png", file(u).length()}); return c;
    }
    @Override public String getType(Uri u) { return "image/png"; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
