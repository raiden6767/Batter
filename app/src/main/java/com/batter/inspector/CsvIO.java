package com.batter.inspector;

import java.text.SimpleDateFormat;
import java.util.*;

/** Parses Batter's own CSV export back into samples (restore after a reinstall, or offline replay). Needs the raw-value columns written since v2.4. */
final class CsvIO {
    static final class Parsed { List<Db.S> rows = new ArrayList<>(); long curMax, chgMax; int sgn = 1; int skipped; }

    /** Anonymised export for research: no app names, no brightness, no calendar dates (time is hours since the first row plus hour-of-day and weekday). Raw sensor values, so units stay checkable. */
    static String research(List<Db.S> rows, String meta) {
        StringBuilder b = new StringBuilder("# batter-research v1\n"); for (String m : meta.split("\n")) b.append("# ").append(m).append('\n');
        b.append("t_h,hod,dow,level_pct,temp_dC,volt_mV,cur_raw,chg_raw,status,plug,screen,mode,dt_ms,net\n"); if (rows.isEmpty()) return b.toString();
        long t0 = rows.get(0).wall; Calendar c = Calendar.getInstance();
        for (Db.S s : rows) {
            c.setTimeInMillis(s.wall);
            b.append(String.format(Locale.US, "%.2f,%d,%d,%.1f,", (s.wall - t0) / 3.6e6, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.DAY_OF_WEEK), s.lvl)).append(f(s.temp)).append(',').append(f(s.volt)).append(',').append(f(s.cur)).append(',').append(f(s.chg)).append(',')
             .append(s.status).append(',').append(s.plug).append(',').append(s.scr).append(',').append(s.mode).append(',').append(f(s.dt)).append(',').append(f(s.net)).append('\n');
        }
        return b.toString();
    }
    /** Full export of the last `days` days; the same file Restore reads. */
    static String full(android.content.Context ctx, int days) {
        Units u = new Units(ctx); StringBuilder sb = new StringBuilder("time,level_pct,temp_c,voltage_v,current_ma,charge_mah,status,plugged,screen_on,mode,elapsed_ms,boot,dt_ms,on_ms,top,top_ms,brightness,cur_raw,chg_raw,net\n");
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        for (Db.S s : Db.get(ctx).since(System.currentTimeMillis() - days * 86400000L, true)) {
            double mA = u.mA(s.cur), mAh = u.mAh(s.chg);
            sb.append(f.format(new Date(s.wall))).append(',').append(String.format(Locale.US, "%.1f", s.lvl)).append(',').append(s.temp == Db.NA ? "" : String.format(Locale.US, "%.1f", s.temp / 10.0)).append(',')
              .append(s.volt == Db.NA ? "" : String.format(Locale.US, "%.3f", s.volt / 1000.0)).append(',').append(Double.isNaN(mA) ? "" : String.format(Locale.US, "%.0f", mA)).append(',').append(Double.isNaN(mAh) ? "" : String.format(Locale.US, "%.0f", mAh))
              .append(',').append(s.status).append(',').append(s.plug).append(',').append(s.scr).append(',').append(s.mode).append(',').append(s.el).append(',').append(s.boot).append(',').append(s.dt == Db.NA ? "" : s.dt).append(',').append(s.on == Db.NA ? "" : s.on)
              .append(',').append(s.top == null ? "" : s.top).append(',').append(s.topMs == Db.NA ? "" : s.topMs).append(',').append(s.br == Db.NA ? "" : s.br).append(',').append(s.cur == Db.NA ? "" : s.cur).append(',').append(s.chg == Db.NA ? "" : s.chg).append(',').append(s.net == Db.NA ? "" : s.net).append('\n');
        }
        return sb.toString();
    }
    private static String f(long v) { return v == Db.NA ? "" : String.valueOf(v); }

    static Parsed parse(String csv) {
        Parsed p = new Parsed(); SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US); boolean sgnKnown = false; String[] lines = csv.split("\\r?\\n");
        for (int i = 1; i < lines.length; i++) {
            String[] c = lines[i].split(",", -1); if (c.length < 19) { if (!lines[i].trim().isEmpty()) p.skipped++; continue; }
            try {
                Db.S s = new Db.S(); s.wall = f.parse(c[0]).getTime(); s.lvl = Double.parseDouble(c[1]);
                s.temp = c[2].isEmpty() ? Db.NA : Math.round(Double.parseDouble(c[2]) * 10); s.volt = c[3].isEmpty() ? Db.NA : Math.round(Double.parseDouble(c[3]) * 1000);
                s.status = Integer.parseInt(c[6]); s.plug = Integer.parseInt(c[7]); s.scr = Integer.parseInt(c[8]); s.mode = Integer.parseInt(c[9]);
                s.el = Long.parseLong(c[10]); s.boot = Long.parseLong(c[11]); s.dt = c[12].isEmpty() ? Db.NA : Long.parseLong(c[12]); s.on = c[13].isEmpty() ? Db.NA : Long.parseLong(c[13]);
                s.top = c[14].isEmpty() ? null : c[14]; s.topMs = c[15].isEmpty() ? Db.NA : Long.parseLong(c[15]); s.br = c[16].isEmpty() ? Db.NA : Long.parseLong(c[16]);
                s.cur = c[17].isEmpty() ? Db.NA : Long.parseLong(c[17]); s.chg = c[18].isEmpty() ? Db.NA : Long.parseLong(c[18]); s.net = c.length > 19 && !c[19].isEmpty() ? Long.parseLong(c[19]) : Db.NA;
                if (s.cur != Db.NA) p.curMax = Math.max(p.curMax, Math.abs(s.cur)); if (s.chg != Db.NA) p.chgMax = Math.max(p.chgMax, s.chg);
                if (!sgnKnown && s.cur != Db.NA && s.cur != 0 && !c[4].isEmpty()) { double mA = Double.parseDouble(c[4]); if (mA != 0) { p.sgn = (mA > 0) == (s.cur > 0) ? 1 : -1; sgnKnown = true; } }
                p.rows.add(s);
            } catch (Exception e) { p.skipped++; }
        }
        p.rows.sort((a, b) -> Long.compare(a.wall, b.wall)); return p;
    }
}
