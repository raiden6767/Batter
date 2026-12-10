package com.batter.inspector;

import java.text.SimpleDateFormat;
import java.util.*;

/** Parses Batter's own CSV export back into samples (restore after a reinstall, or offline replay). Needs the raw-value columns written since v2.4. */
final class CsvIO {
    static final class Parsed { List<Db.S> rows = new ArrayList<>(); long curMax, chgMax; int sgn = 1; int skipped; }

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
