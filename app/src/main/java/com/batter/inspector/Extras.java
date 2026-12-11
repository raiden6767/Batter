package com.batter.inspector;

import android.content.Context;
import android.content.res.Configuration;
import android.os.PowerManager;
import android.provider.Settings;
import java.util.*;

/** Cheap add-ons: dwell/heat/gauge/energy accounting, setting change log + natural experiments, day types, reminders. All pure over stored samples. */
final class Extras {
    static final long H = 3600000L, DAY = 86400000L;

    // ------------------------------------------------------------------ dwell, heat, gauge, energy
    static final class Dwell {
        double hours, hLow, hHigh, hHot, hHotCharging, hottest = Double.NaN, kwh, spanDays; long hottestAt; int gaugeJumps;
        /** 0-100: points are lost for time under 20%, time above 90% and time above 40 °C. Null-safe: NaN when there is too little data. */
        double score() { return hours < 12 ? Double.NaN : Math.round(100 - Math.min(30, 200 * hLow / hours) - Math.min(35, 100 * hHigh / hours) - Math.min(35, 350 * hHot / hours)); }
    }

    /** Walks consecutive samples (same boot, gap <= 100 min, no diagnostic rows) from `since` to `now`. */
    static Dwell dwell(List<Db.S> ss, Units u, long since) {
        Dwell d = new Dwell(); Db.S p = null; long first = Long.MAX_VALUE, last = 0;
        for (Db.S s : ss) {
            if (s.mode == Collector.DIAG || s.wall < since) { p = null; continue; }
            if (s.temp != Db.NA && (Double.isNaN(d.hottest) || s.temp / 10.0 > d.hottest)) { d.hottest = s.temp / 10.0; d.hottestAt = s.wall; }
            if (p != null && p.boot == s.boot && s.el > p.el && s.el - p.el <= 100 * 60000L) {
                double h = (s.el - p.el) / (double) H; d.hours += h; first = Math.min(first, p.wall); last = Math.max(last, s.wall);
                if (p.plug == 0 && p.lvl < 20) d.hLow += h;
                if (p.lvl > 90) d.hHigh += h;
                if (p.temp != Db.NA && p.temp >= 400) { d.hHot += h; if (p.plug != 0) d.hHotCharging += h; }
                if (p.plug == 0 && s.plug == 0 && s.el - p.el <= 15 * 60000L && p.lvl - s.lvl >= 5) d.gaugeJumps++;
                if (p.plug != 0 && s.plug != 0 && p.volt != Db.NA && s.volt != Db.NA) {
                    double a = u.mAh(p.chg), b = u.mAh(s.chg);
                    if (!Double.isNaN(a) && !Double.isNaN(b) && b > a && b - a < 2000) d.kwh += (b - a) * (p.volt + s.volt) / 2e6 / 0.85 / 1000; // Wh into the cell / assumed 85% wall-to-cell efficiency, in kWh
                }
            }
            p = s;
        }
        d.spanDays = last > first ? (last - first) / (double) DAY : 0;
        return d;
    }

    // ------------------------------------------------------------------ days, day types
    /** {day start, hours covered, screen-on hours, drain points} for each local day with at least 14 h of intervals. */
    static List<double[]> days(List<Insights.Iv> ivs) {
        TreeMap<Long, double[]> m = new TreeMap<>(); Calendar c = Calendar.getInstance();
        for (Insights.Iv v : ivs) {
            c.setTimeInMillis(v.s0); c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
            double[] a = m.get(c.getTimeInMillis()); if (a == null) { a = new double[]{c.getTimeInMillis(), 0, 0, 0}; m.put(c.getTimeInMillis(), a); }
            a[1] += v.dtH; a[2] += v.dtH * Math.max(0, Math.min(1, v.on)); a[3] += v.rawDrop;
        }
        List<double[]> out = new ArrayList<>(); for (double[] a : m.values()) if (a[1] >= 14) out.add(a); return out;
    }

    static final class Types { double[] on = new double[2], drain = new double[2]; double lightShare; int n; }
    /** Two-cluster k-means on daily screen-on hours (1-D, deterministic start at min/max). Null unless the clusters are clearly apart. */
    static Types dayTypes(List<double[]> days) {
        if (days.size() < 8) return null;
        double lo = Double.MAX_VALUE, hi = -1; for (double[] d : days) { lo = Math.min(lo, d[2]); hi = Math.max(hi, d[2]); }
        double a = lo, b = hi; boolean[] big = new boolean[days.size()];
        for (int it = 0; it < 20; it++) {
            double sa = 0, sb = 0; int na = 0, nb = 0;
            for (int i = 0; i < big.length; i++) { big[i] = Math.abs(days.get(i)[2] - b) < Math.abs(days.get(i)[2] - a); if (big[i]) { sb += days.get(i)[2]; nb++; } else { sa += days.get(i)[2]; na++; } }
            if (na == 0 || nb == 0) return null; a = sa / na; b = sb / nb;
        }
        Types t = new Types(); t.n = days.size(); int na = 0; double[] dr = new double[2], on = new double[2]; int[] cnt = new int[2];
        for (int i = 0; i < big.length; i++) { int k = big[i] ? 1 : 0; double[] d = days.get(i); dr[k] += d[3] * 24 / d[1]; on[k] += d[2] * 24 / d[1]; cnt[k]++; }
        for (int k = 0; k < 2; k++) { t.on[k] = on[k] / cnt[k]; t.drain[k] = dr[k] / cnt[k]; }
        if (t.on[1] - t.on[0] < 1.5 || cnt[0] < 2 || cnt[1] < 2) return null;
        t.lightShare = cnt[0] / (double) days.size(); return t;
    }

    // ------------------------------------------------------------------ setting log + natural experiments
    static final String[] KEYS = {"dark mode", "battery saver", "auto-brightness", "refresh rate"};

    /** Appends a row to the setting log when a tracked setting differs from its last logged value. Cheap reads only. */
    static void logSettings(Context c, long wall) {
        try {
            String[] now = new String[4];
            now[0] = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES ? "on" : "off";
            now[1] = c.getSystemService(PowerManager.class).isPowerSaveMode() ? "on" : "off";
            now[2] = Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 1 ? "on" : "off";
            float pk = Settings.System.getFloat(c.getContentResolver(), "peak_refresh_rate", -1); now[3] = pk > 30 && pk < 400 && pk != Float.POSITIVE_INFINITY ? String.valueOf(Math.round(pk)) : null;
            String log = P.s(c, "setlog"); StringBuilder add = new StringBuilder();
            for (int i = 0; i < 4; i++) if (now[i] != null && !now[i].equals(lastValue(log, KEYS[i]))) add.append(wall).append(',').append(KEYS[i]).append(',').append(now[i]).append(';');
            if (add.length() == 0) return;
            String[] rows = (log + add).split(";"); if (rows.length > 300) rows = Arrays.copyOfRange(rows, rows.length - 300, rows.length);
            P.put(c, "setlog", String.join(";", rows) + ";");
        } catch (Exception ignored) { }
    }
    static String lastValue(String log, String key) {
        String v = null; for (String r : log.split(";")) { String[] f = r.split(","); if (f.length == 3 && f[1].equals(key)) v = f[2]; } return v;
    }

    static final class Nat { String key, a, b; double effect, p, hoursA, hoursB; int daysA, daysB; }
    /**
     * For each setting seen with two values: screen-on drain per (day, value) unit, difference of unit means, permutation p-value over unit labels.
     * Observational (nobody randomised when you flipped the setting), so it is reported as a pattern, never as proof.
     */
    static List<Nat> natural(List<Insights.Iv> ivs, String log) {
        List<Nat> out = new ArrayList<>(); Calendar c = Calendar.getInstance();
        for (String key : KEYS) {
            List<long[]> ch = new ArrayList<>(); List<String> vals = new ArrayList<>();
            for (String r : log.split(";")) { String[] f = r.split(","); if (f.length == 3 && f[1].equals(key)) { try { ch.add(new long[]{Long.parseLong(f[0])}); vals.add(f[2]); } catch (NumberFormatException ignored) { } } }
            if (new HashSet<>(vals).size() < 2) continue;
            Map<String, double[]> unit = new LinkedHashMap<>(); // "day|value" -> {sum drain, sum on-hours, value index}
            for (Insights.Iv v : ivs) {
                if (!(v.on >= 0.5) || Double.isNaN(v.rateOn)) continue;
                long t = (v.s0 + v.end) / 2; int k = -1; for (int i = 0; i < ch.size(); i++) if (ch.get(i)[0] <= t) k = i; if (k < 0) continue;
                c.setTimeInMillis(t); String id = c.get(Calendar.YEAR) + "-" + c.get(Calendar.DAY_OF_YEAR) + "|" + vals.get(k);
                double[] a = unit.get(id); if (a == null) { a = new double[3]; unit.put(id, a); } a[0] += v.rateOn * v.dtH * v.on; a[1] += v.dtH * v.on;
            }
            Map<String, double[]> best = new HashMap<>(); // value -> {n units, hours}
            List<String> uv = new ArrayList<>(); List<Double> ur = new ArrayList<>();
            for (Map.Entry<String, double[]> e : unit.entrySet()) { if (e.getValue()[1] < 1) continue; String val = e.getKey().substring(e.getKey().indexOf('|') + 1); uv.add(val); ur.add(e.getValue()[0] / e.getValue()[1]); double[] b = best.get(val); if (b == null) { b = new double[2]; best.put(val, b); } b[0]++; b[1] += e.getValue()[1]; }
            List<String> good = new ArrayList<>(); for (Map.Entry<String, double[]> e : best.entrySet()) if (e.getValue()[0] >= 3) good.add(e.getKey());
            if (good.size() < 2) continue;
            Collections.sort(good, (x, y) -> Double.compare(best.get(y)[1], best.get(x)[1])); String A = good.get(0), B = good.get(1);
            List<Double> ra = new ArrayList<>(), rb = new ArrayList<>(); for (int i = 0; i < uv.size(); i++) { if (uv.get(i).equals(A)) ra.add(ur.get(i)); else if (uv.get(i).equals(B)) rb.add(ur.get(i)); }
            double[] all = new double[ra.size() + rb.size()]; for (int i = 0; i < ra.size(); i++) all[i] = ra.get(i); for (int i = 0; i < rb.size(); i++) all[ra.size() + i] = rb.get(i);
            double obs = mean(all, 0, ra.size()) - mean(all, ra.size(), all.length); Random rnd = new Random(11); int ge = 0, N = 2000;
            for (int it = 0; it < N; it++) { double[] s = all.clone(); for (int i = s.length - 1; i > 0; i--) { int j = rnd.nextInt(i + 1); double t = s[i]; s[i] = s[j]; s[j] = t; } if (Math.abs(mean(s, 0, ra.size()) - mean(s, ra.size(), s.length)) >= Math.abs(obs) - 1e-12) ge++; }
            Nat n = new Nat(); n.key = key; n.a = A; n.b = B; n.effect = obs; n.p = (ge + 1.0) / (N + 1); n.daysA = ra.size(); n.daysB = rb.size(); n.hoursA = best.get(A)[1]; n.hoursB = best.get(B)[1]; out.add(n);
        }
        return out;
    }
    private static double mean(double[] a, int from, int to) { double s = 0; for (int i = from; i < to; i++) s += a[i]; return to > from ? s / (to - from) : 0; }

    // ------------------------------------------------------------------ charge reminder
    /** Once per charge: when plugged in and at or above the user's chosen level, say so. Called from the sampler. */
    static void chargeReminder(Context c, Db.S s) {
        long lim = P.l(c, "remLvl", 0);
        if (lim <= 0 || s == null) return;
        if (s.plug == 0) { P.put(c, "remDone", false); return; }
        if (s.lvl < lim || P.b(c, "remDone", false)) return;
        P.put(c, "remDone", true);
        android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
        nm.createNotificationChannel(new android.app.NotificationChannel("alerts", "Drain alerts", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        nm.notify(3, new android.app.Notification.Builder(c, "alerts").setSmallIcon(R.drawable.ic_stat).setContentTitle("Battery at " + Math.round(s.lvl) + "%")
                .setContentText("You set a limit of " + lim + "%. Unplugging now keeps the battery gentler.").setAutoCancel(true).build());
    }

    // ------------------------------------------------------------------ live notification state
    /** What the notification needs from the analysis, saved after each analysis so the sampler never has to run one. */
    static final class Live { double on, off, fb, bias, offX, onX, share; int plugH = -1; double[][] fw = new double[2][24]; Map<String, Double> app = new HashMap<>(); boolean ok; }

    static void saveLive(Context c, Insights.Report r) {
        StringBuilder b = new StringBuilder();
        b.append(r.fit.on).append(',').append(r.fit.off).append(',').append(r.fallbackOn).append(',').append(r.back != null && r.back.nT >= 10 ? r.back.learnB : 0);
        boolean net = r.net != null && r.net.ok; b.append(',').append(net ? r.net.offExtra : 0).append(',').append(net ? r.net.onExtra : 0).append(',').append(net ? r.net.mobileShare : 0);
        Insights.Habits h = r.habits; b.append(',').append(h.hour >= 0 && h.n >= 3 && h.hourShare >= 0.35 * h.n ? h.hour : -1).append('|');
        for (int k = 0; k < 2; k++) for (int i = 0; i < 24; i++) b.append(r.fw[k][i]).append(i < 23 || k == 0 ? "," : "");
        b.append('|'); boolean first = true;
        for (Insights.AppA a : r.apps) if (a.rate >= 1 && a.pkg.indexOf('=') < 0 && a.pkg.indexOf(',') < 0) { b.append(first ? "" : ",").append(a.pkg).append('=').append(a.rate); first = false; }
        P.put(c, "live", b.toString());
    }

    static Live loadLive(Context c) {
        Live L = new Live();
        try {
            String[] sec = P.s(c, "live").split("\\|", -1); if (sec.length < 3) return L;
            String[] h = sec[0].split(","); L.on = Double.parseDouble(h[0]); L.off = Double.parseDouble(h[1]); L.fb = Double.parseDouble(h[2]); L.bias = Double.parseDouble(h[3]);
            L.offX = Double.parseDouble(h[4]); L.onX = Double.parseDouble(h[5]); L.share = Double.parseDouble(h[6]); L.plugH = Integer.parseInt(h[7]);
            String[] f = sec[1].split(","); if (f.length != 48) return L; for (int i = 0; i < 48; i++) L.fw[i / 24][i % 24] = Double.parseDouble(f[i]);
            if (!sec[2].isEmpty()) for (String a : sec[2].split(",")) { int e = a.lastIndexOf('='); if (e > 0) L.app.put(a.substring(0, e), Double.parseDouble(a.substring(e + 1))); }
            L.ok = !Double.isNaN(L.on) && !Double.isNaN(L.off) && L.on > 0 && L.off >= 0;
        } catch (RuntimeException e) { L.ok = false; }
        return L;
    }

    /**
     * Notification lines. Unplugged: [0] recent drain (last 3 h, needs a 3+ point drop) and time left from the personal model (weekday/weekend rhythm,
     * mobile-data effect, self-correction), else "at this rate"; then, if the screen is on in an app Batter has priced, that app's rate; then the
     * level expected at the usual plug-in hour. Charging: speed over the last 90 min and time to 80% / full. Empty when there is not enough data.
     */
    static List<String> lines(Live L, List<Db.S> recent, Db.S last, java.util.function.Function<String, String> label) {
        List<String> out = new ArrayList<>(); if (recent == null || last == null) return out;
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(last.wall); int hr = c.get(Calendar.HOUR_OF_DAY), mi = c.get(Calendar.MINUTE), dow = c.get(Calendar.DAY_OF_WEEK);
        boolean plugged = last.plug != 0; Db.S first = null;
        for (int i = recent.size() - 1; i >= 0; i--) { Db.S s = recent.get(i); if ((s.plug != 0) != plugged || s.boot != last.boot || s.wall < last.wall - (plugged ? 90 : 180) * 60000L) break; first = s; }
        if (first == null || first == last) return out;
        double h = (last.el - first.el) / (double) H;
        if (plugged) {
            double rise = last.lvl - first.lvl; if (h < 0.15 || rise < 2) return out; double rate = rise / h;
            String t80 = last.lvl < 80 ? "80% in ~" + Ui.dur((80 - last.lvl) / rate) + " · " : "";
            out.add(String.format(Locale.US, "+%.0f %%/h · %sfull in ~%s (slows near the top)", rate, t80, Ui.dur(Math.max(0, 80 - last.lvl) / rate + (100 - Math.max(80, last.lvl)) / (rate * 0.5)))); return out;
        }
        double drop = first.lvl - last.lvl; if (h < 0.4 || drop < 3) return out; double rate = drop / h;
        double on = L.on, off = L.off;
        if (L.ok && (last.net == 1 || last.net == 2)) { double m = last.net == 2 ? 1 : 0; on = Math.max(0.1, on + (m - L.share) * L.onX); off = Math.max(0, off + (m - L.share) * L.offX); }
        if (L.ok) out.add(String.format(Locale.US, "%.1f %%/h · ~%s left", rate, Ui.dur(Analytics.runtime(last.lvl, on, off, L.fw, L.fb, dow, hr, mi, 1) * (1 + Math.max(-0.4, Math.min(0.6, L.bias))))));
        else out.add(String.format(Locale.US, "%.1f %%/h · %s at this rate", rate, Ui.dur(last.lvl / rate)));
        Double ar = last.scr == 1 && last.top != null ? L.app.get(last.top) : null;
        if (ar != null) out.add(String.format(Locale.US, "%s: ~%.0f %%/h · %s if you stay in it", label.apply(last.top), ar, Ui.dur(last.lvl / ar)));
        if (L.ok && L.plugH >= 0) {
            double dh = L.plugH - (hr + mi / 60.0); if (dh <= 0.25) dh += 24;
            if (dh <= 20) { double lv = Analytics.levelAfter(last.lvl, on, off, L.fw, L.fb, dow, hr, mi, dh, 1); out.add(String.format(Locale.US, "%s≈ %.0f%% at your usual %02d:00 charge", lv < 10 ? "Low: " : "", lv, L.plugH)); }
        }
        return out;
    }
}
