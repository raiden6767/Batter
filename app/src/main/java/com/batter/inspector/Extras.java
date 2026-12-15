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
    static Dwell dwell(List<Db.S> ss, Units u, long since) { return dwell(ss, u, since, Long.MAX_VALUE); }
    static Dwell dwell(List<Db.S> ss, Units u, long since, long until) {
        Dwell d = new Dwell(); Db.S p = null; long first = Long.MAX_VALUE, last = 0;
        for (Db.S s : ss) {
            if (s.wall > until) break;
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
        if (s.plug == 0) { P.put(c, "remDone", false); c.getSystemService(android.app.NotificationManager.class).cancel(3); return; } // unplugged: silence a still-ringing alarm
        if (s.lvl < lim || P.b(c, "remDone", false)) return;
        P.put(c, "remDone", true); if (!mayNotify(c, "chg")) return;
        android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
        boolean loud = P.b(c, "chgLoud", false);
        String ch = loud ? "alarm" : "alerts";
        if (loud) {
            android.app.NotificationChannel a = new android.app.NotificationChannel("alarm", "Charge limit alarm", android.app.NotificationManager.IMPORTANCE_HIGH);
            a.setSound(android.provider.Settings.System.DEFAULT_ALARM_ALERT_URI, new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            a.enableVibration(true); nm.createNotificationChannel(a);
        } else nm.createNotificationChannel(new android.app.NotificationChannel("alerts", "Drain alerts", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        android.app.Notification n = new android.app.Notification.Builder(c, ch).setSmallIcon(R.drawable.ic_stat).setContentTitle("Battery at " + Math.round(s.lvl) + "%")
                .setContentText("You set a limit of " + lim + "%. Unplugging now keeps the battery gentler.").setAutoCancel(true).build();
        if (loud) n.flags |= android.app.Notification.FLAG_INSISTENT; // repeats until dismissed or unplugged
        nm.notify(3, n);
    }

    /** Hot (45 °C+, at most every 30 min) and low (15%, once per discharge) alerts. Called from the sampler. */
    static void hotLow(Context c, Db.S s) {
        if (s == null) return;
        if (s.temp != Db.NA && s.temp >= 450 && s.wall - P.l(c, "hotT", 0) >= 30 * 60000L && mayNotify(c, "hot")) { P.put(c, "hotT", s.wall); note(c, 11, "Phone is hot: " + String.format(Locale.US, "%.1f °C", s.temp / 10.0), s.plug != 0 ? "Heat ages the battery. Unplug or take it off a soft surface." : "Close heavy apps and keep it out of the sun."); }
        if (s.plug != 0 || s.lvl > 20) { P.put(c, "lowDone", false); return; }
        if (s.lvl <= 15 && !P.b(c, "lowDone", false) && mayNotify(c, "lowp")) { P.put(c, "lowDone", true); note(c, 12, "Battery at " + Math.round(s.lvl) + "%", "Time to plug in."); }
    }

    // ------------------------------------------------------------------ live notification state
    /** What the notification needs from the analysis, saved after each analysis so the sampler never has to run one. */
    static final class Live { double on, off, fb, bias, offX, onX, share; int plugH = -1; double[][] fw = new double[2][24]; Map<String, Double> app = new HashMap<>(); double[] curve = noCurve(), lf = {1, 1, 1, 1}; double cold = Double.NaN, cap = Double.NaN; Units u; boolean ok; }

    static void saveLive(Context c, Insights.Report r) {
        StringBuilder b = new StringBuilder();
        b.append(r.fit.on).append(',').append(r.fit.off).append(',').append(r.fallbackOn).append(',').append(r.back != null && r.back.nT >= 10 ? r.back.learnB : 0);
        boolean net = r.net != null && r.net.ok; b.append(',').append(net ? r.net.offExtra : 0).append(',').append(net ? r.net.onExtra : 0).append(',').append(net ? r.net.mobileShare : 0);
        Insights.Habits h = r.habits; b.append(',').append(h.hour >= 0 && h.n >= 3 && h.hourShare >= 0.35 * h.n ? h.hour : -1).append('|');
        for (int k = 0; k < 2; k++) for (int i = 0; i < 24; i++) b.append(r.fw[k][i]).append(i < 23 || k == 0 ? "," : "");
        b.append('|'); boolean first = true;
        for (Insights.AppA a : r.apps) if (a.rate >= 1 && a.pkg.indexOf('=') < 0 && a.pkg.indexOf(',') < 0) { b.append(first ? "" : ",").append(a.pkg).append('=').append(a.rate); first = false; }
        b.append('|'); for (int k = 0; k < 4; k++) b.append(r.curve == null ? Double.NaN : r.curve[k]).append(k < 3 ? "," : "");
        b.append('|'); for (int k = 0; k < 4; k++) b.append(r.lf[k]).append(','); b.append(r.cold);
        b.append('|').append(r.cap != null && !Double.isNaN(r.cap.med) ? r.cap.med : !Double.isNaN(r.rated) && r.rated > 0 ? r.rated : Double.NaN); // capacity for the drain estimators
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
            if (sec.length >= 4) { String[] cv = sec[3].split(","); if (cv.length == 4) for (int i = 0; i < 4; i++) L.curve[i] = Double.parseDouble(cv[i]); }
            if (sec.length >= 5) { String[] lf = sec[4].split(","); if (lf.length == 5) { for (int i = 0; i < 4; i++) L.lf[i] = Double.parseDouble(lf[i]); L.cold = Double.parseDouble(lf[4]); } }
            if (sec.length >= 6 && !sec[5].isEmpty()) L.cap = Double.parseDouble(sec[5]);
            L.u = new Units(c); if (!(L.cap > 0)) L.cap = Insights.ratedCapacity(c);
            L.ok = !Double.isNaN(L.on) && !Double.isNaN(L.off) && L.on > 0 && L.off >= 0;
        } catch (RuntimeException e) { L.ok = false; }
        return L;
    }

    /**
     * Notification lines. Unplugged: [0] recent drain (last 3 h, needs a 3+ point drop) and time left from the personal model (weekday/weekend rhythm,
     * mobile-data effect, self-correction), else "at this rate"; then, if the screen is on in an app Batter has priced, that app's rate; then the
     * level expected at the usual plug-in hour. Charging: speed over the last 90 min and time to 80% / full. Empty when there is not enough data.
     */
    /** Not enough recent drain to measure (just unplugged, or under 3% dropped): fall back to your learned typical rate so the notification keeps its usual shape. Worded "Typically" because it is your learned rate, not a measurement of the last few minutes. */
    static List<String> typical(Live L, Db.S last, int hr, int mi, int dow) {
        List<String> out = new ArrayList<>(); if (!L.ok) return out;
        double rate = last.scr == 1 ? L.on : L.off; if (!(rate > 0.05)) return out; Analytics.LF = L.lf;
        out.add(String.format(Locale.US, "Typically %.1f %%/h screen %s · ~%s left", rate, last.scr == 1 ? "on" : "off", Ui.dur(Analytics.runtime(last.lvl, L.on, L.off, L.fw, L.fb, dow, hr, mi, 1) * (1 + Math.max(-0.4, Math.min(0.6, L.bias))))));
        return out;
    }
    static List<String> lines(Live L, List<Db.S> recent, Db.S last, java.util.function.Function<String, String> label) {
        List<String> out = new ArrayList<>(); if (recent == null || last == null) return out;
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(last.wall); int hr = c.get(Calendar.HOUR_OF_DAY), mi = c.get(Calendar.MINUTE), dow = c.get(Calendar.DAY_OF_WEEK);
        boolean plugged = last.plug != 0; Db.S first = null; int fi = recent.size();
        for (int i = recent.size() - 1; i >= 0; i--) { Db.S s = recent.get(i); if ((s.plug != 0) != plugged || s.boot != last.boot || s.wall < last.wall - (plugged ? 90 : 180) * 60000L) break; first = s; fi = i; }
        if (first == null || first == last) return plugged ? out : typical(L, last, hr, mi, dow);
        if (plugged) {
            double h = (last.el - first.el) / (double) H;
            double rise = last.lvl - first.lvl; if (h < 0.15 || rise < 2) return out; double rate = rise / h;
            boolean learned = false; for (double x : L.curve) if (!Double.isNaN(x)) learned = true;
            out.add(String.format(Locale.US, "+%.0f %%/h · %sfull in ~%s %s", rate, last.lvl < 80 ? "80% in ~" + Ui.dur(chargeH(L.curve, last.lvl, 80, rate)) + " · " : "", Ui.dur(chargeH(L.curve, last.lvl, 100, rate)), learned ? "(from your past charges)" : "(slows near the top)")); return out;
        }
        Drain.Est e = Drain.measure(recent.subList(fi, recent.size()), L.u, L.cap); if (e == null || e.w < 0.5) return typical(L, last, hr, mi, dow); // too little moved to call it a measurement
        double prior = !L.ok ? Double.NaN : last.scr == 1 ? (L.app.containsKey(last.top) ? L.app.get(last.top) : L.on) : L.off, rate = Double.isNaN(prior) ? e.rate : e.w * e.rate + (1 - e.w) * prior; // eases from your typical rate to the measured one as evidence builds
        double on = L.on, off = L.off; Analytics.LF = L.lf; boolean cold = last.temp != Db.NA && last.temp < 120 && !Double.isNaN(L.cold) && L.cold > 1.05; double cs = cold ? L.cold : 1;
        if (L.ok && (last.net == 1 || last.net == 2)) { double m = last.net == 2 ? 1 : 0; on = Math.max(0.1, on + (m - L.share) * L.onX); off = Math.max(0, off + (m - L.share) * L.offX); }
        if (L.ok) out.add(String.format(Locale.US, "%.1f %%/h · ~%s left", rate, Ui.dur(Analytics.runtime(last.lvl, on, off, L.fw, L.fb, dow, hr, mi, cs) * (1 + Math.max(-0.4, Math.min(0.6, L.bias))))));
        else out.add(String.format(Locale.US, "%.1f %%/h · %s at this rate", rate, Ui.dur(last.lvl / rate)));
        Double ar = last.scr == 1 && last.top != null ? L.app.get(last.top) : null;
        if (ar != null) out.add(String.format(Locale.US, "%s: ~%.0f %%/h · %s if you stay in it", label.apply(last.top), ar, Ui.dur(last.lvl / ar)));
        if (L.ok && L.plugH >= 0) {
            double dh = L.plugH - (hr + mi / 60.0); if (dh <= 0.25) dh += 24;
            if (dh <= 20) { double lv = Analytics.levelAfter(last.lvl, on, off, L.fw, L.fb, dow, hr, mi, dh, 1); double sv = 0.5 * (on - off); out.add(String.format(Locale.US, "%s≈ %.0f%% at your usual %02d:00 charge%s", lv < 10 ? "Low: " : "", lv, L.plugH, lv < 15 && sv >= 1 ? String.format(Locale.US, " · 30 min less screen ≈ +%.0f%%", sv) : "")); }
        }
        if (last.temp != Db.NA && last.temp < 100) out.add(cold ? String.format(Locale.US, "Cold battery (%.0f °C): your drain runs about ×%.1f when it is this cold, included above", last.temp / 10.0, L.cold) : String.format(Locale.US, "Cold battery (%.0f °C): cold lowers usable capacity, so real time left may be shorter", last.temp / 10.0));
        out.add(String.format(Locale.US, "Measured over %.0f min from the %s (%.0f%% of the figure above; the rest is your typical rate)", e.span * 60, e.src, e.w * 100)); // so a surprising number can be traced
        return out;
    }

    // ------------------------------------------------------------------ alert switches, quiet hours, helper
    static final String[][] ALERTS = {{"low", "Low before usual charge"}, {"anom", "Unusual standby drain"}, {"chg", "Charge-limit alert"}, {"rep", "Charge report on unplug"},
            {"app", "App behaviour changes"}, {"rcpt", "Nightly receipt"}, {"recal", "Gauge recalibration steps"}, {"cap", "Capacity milestones"}, {"health", "Batter missed data"}, {"hot", "Phone running hot"}, {"lowp", "Battery low (15%)"}};
    /** False when this alert type is switched off, or quiet hours (22:00-07:00) are on and it is night. */
    static boolean mayNotify(Context c, String key) {
        if (!P.b(c, "al_" + key, true)) return false;
        if (P.b(c, "quiet", false)) { int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY); if (h >= 22 || h < 7) return false; }
        return true;
    }
    static void note(Context c, int id, String title, String text) {
        android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
        nm.createNotificationChannel(new android.app.NotificationChannel("alerts", "Drain alerts", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        nm.notify(id, new android.app.Notification.Builder(c, "alerts").setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
                .setStyle(new android.app.Notification.BigTextStyle().bigText(text)).setAutoCancel(true).build());
    }
    static double[] noCurve() { return new double[]{Double.NaN, Double.NaN, Double.NaN, Double.NaN}; }

    // ------------------------------------------------------------------ learned charge curve
    /** %/h gained in the bands <50, 50-80, 80-90, 90-100 from consecutive charging samples; NaN for a band with under 0.5 h of data. */
    static double[] curve(List<Db.S> ss) {
        double[] pts = new double[4], hrs = new double[4], out = noCurve(); Db.S p = null;
        for (Db.S s : ss) {
            if (s.mode == Collector.DIAG) { p = null; continue; }
            if (p != null && p.plug != 0 && s.plug != 0 && p.boot == s.boot && s.el > p.el && s.el - p.el <= 40 * 60000L && s.lvl >= p.lvl && p.lvl < 99) {
                double mid = (s.lvl + p.lvl) / 2; int k = mid < 50 ? 0 : mid < 80 ? 1 : mid < 90 ? 2 : 3; pts[k] += s.lvl - p.lvl; hrs[k] += (s.el - p.el) / (double) H;
            }
            p = s;
        }
        for (int k = 0; k < 4; k++) if (hrs[k] >= 0.5 && pts[k] >= 2) out[k] = pts[k] / hrs[k];
        return out;
    }
    /** Hours to charge from `from` to `to`: learned band rates where known, else the live rate (halved above 80%). NaN when nothing is known. */
    static double chargeH(double[] cv, double from, double to, double rateNow) {
        double sum = 0; int n = 0; for (double x : cv) if (!Double.isNaN(x)) { sum += x; n++; }
        double base = rateNow > 0 ? rateNow : n > 0 ? sum / n : Double.NaN; if (Double.isNaN(base)) return Double.NaN;
        int[] b = {0, 50, 80, 90, 100}; double t = 0;
        for (int k = 0; k < 4; k++) { double lo = Math.max(from, b[k]), hi = Math.min(to, b[k + 1]); if (hi > lo) t += (hi - lo) / (!Double.isNaN(cv[k]) ? cv[k] : k < 2 ? base : base * 0.5); }
        return t;
    }

    // ------------------------------------------------------------------ charge report on unplug
    static void onUnplug(Context c) {
        try {
            if (!mayNotify(c, "rep")) return;
            List<Db.Sess> cs = Db.get(c).sessions(System.currentTimeMillis() - 30 * DAY, 1); if (cs.isEmpty()) return;
            String t = chargeReport(cs.get(cs.size() - 1), cs.subList(0, cs.size() - 1), new Units(c)); if (t != null) note(c, 5, "Charge finished", t);
        } catch (Exception ignored) { }
    }
    static String chargeReport(Db.Sess s, List<Db.Sess> before, Units u) {
        double h = (s.t1 - s.t0) / (double) H, rise = s.l1 - s.l0; if (h < 0.17 || rise < 3) return null;
        StringBuilder b = new StringBuilder(String.format(Locale.US, "%.0f%% → %.0f%% in %s (+%.0f %%/h)", s.l0, s.l1, Ui.dur(h), rise / h));
        double a = u.mAh(s.c0), z = u.mAh(s.c1); if (!Double.isNaN(a) && !Double.isNaN(z) && z > a) b.append(String.format(Locale.US, " · ~%.1f Wh into the battery", (z - a) * 3.85 / 1000));
        if (s.tmax != Db.NA) b.append(String.format(Locale.US, " · max %.1f °C", s.tmax / 10.0));
        List<Double> r = new ArrayList<>();
        for (Db.Sess x : before) { double hh = (x.t1 - x.t0) / (double) H, rs = x.l1 - x.l0; if (hh >= 0.17 && rs >= 15 && x.src == s.src) r.add(rs / hh); }
        if (r.size() >= 3 && rise >= 15) { Collections.sort(r); double med = r.get(r.size() / 2); if (rise / h < 0.75 * med) b.append(String.format(Locale.US, ". Slower than your usual +%.0f %%/h on this charger. Try another cable or adapter.", med)); }
        return b.toString();
    }

    // ------------------------------------------------------------------ per-app behaviour baselines
    /**
     * st: pkg -> {days seen, mean background bytes, mean fg-service ms, smoothed error and mean absolute deviation for each}. The mean adapts with a Trigg-Leach gain (fast when the app's usage
     * is trending, slow when it is noise), and an alert needs both 3x the mean and mean + 6 mean-deviations, so a naturally jumpy app needs a bigger jump than a steady one.
     */
    static List<String> appStep(Map<String, double[]> st, List<Object[]> l, java.util.function.Function<String, String> label) {
        List<String> out = new ArrayList<>();
        for (Object[] o : l) {
            String p = (String) o[0]; double fgs = ((Number) o[2]).doubleValue(), net = o.length > 3 ? ((Number) o[3]).doubleValue() : 0;
            double[] b = st.get(p); if (b == null) { b = new double[7]; st.put(p, b); }
            if (b[0] >= 5) {
                if (net >= 50e6 && net >= Math.max(3 * Math.max(b[1], 1e6), b[1] + 6 * Math.max(b[4], 1e6))) out.add(String.format(Locale.US, "%s used %.0f MB of background data in the last day (usually %.0f MB).", label.apply(p), net / 1e6, b[1] / 1e6));
                if (fgs >= 30 * 60000.0 && fgs >= Math.max(3 * Math.max(b[2], 5 * 60000.0), b[2] + 6 * Math.max(b[6], 60000.0))) out.add(String.format(Locale.US, "%s ran a foreground service for %.0f min in the last day (usually %.0f min).", label.apply(p), fgs / 60000, b[2] / 60000));
            }
            for (int j = 0; j < 2; j++) { int m = 1 + j, e = 3 + 2 * j; double x = j == 0 ? net : fgs, err = x - b[m];
                double k = b[0] < 5 ? 1.0 / (b[0] + 1) : Math.max(0.05, Math.min(0.5, Math.abs(b[e]) / Math.max(b[e + 1], 1e-9)));
                b[e] = 0.2 * err + 0.8 * b[e]; b[e + 1] = 0.2 * Math.abs(err) + 0.8 * b[e + 1]; b[m] += k * err; }
            b[0]++;
        }
        return out;
    }
    static Map<String, double[]> loadBase(String s) {
        Map<String, double[]> m = new HashMap<>();
        for (String e : s.split(",")) { try { int i = e.lastIndexOf('='); String[] f = e.substring(i + 1).split(":"); if (i > 0) { double[] v = new double[7]; for (int q = 0; q < f.length && q < 7; q++) v[q] = Double.parseDouble(f[q]); m.put(e.substring(0, i), v); } } catch (RuntimeException ignored) { } }
        return m;
    }
    static String saveBase(Map<String, double[]> m) {
        List<Map.Entry<String, double[]>> l = new ArrayList<>(m.entrySet()); l.sort((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0])); StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size() && i < 80; i++) { String k = l.get(i).getKey(); if (k.indexOf(',') >= 0 || k.indexOf('=') >= 0) continue; double[] v = l.get(i).getValue(); b.append(b.length() > 0 ? "," : "").append(k).append('=');
            for (int q = 0; q < 7; q++) b.append(q == 0 ? "" : ":").append(v[q]); }
        return b.toString();
    }
    /** About once a day: compare each app's last 24 h with its own history. Needs usage access. */
    static void appWatch(Context c) {
        long now = System.currentTimeMillis(); if (now - P.l(c, "appT", 0) < 20 * H || !Usage.has(c)) return; P.put(c, "appT", now);
        Map<String, double[]> st = loadBase(P.s(c, "appb")); List<String> a = appStep(st, Usage.top24h(c, 40), p -> Usage.label(c, p)); P.put(c, "appb", saveBase(st));
        if (!a.isEmpty() && mayNotify(c, "app")) note(c, 6, "An app is behaving differently", String.join("\n", a.subList(0, Math.min(3, a.size()))));
    }

    // ------------------------------------------------------------------ week-on-week, bedtime, receipt, status, streak
    static String compare(List<double[]> days) {
        if (days.size() < 2) return null; double[] a = days.get(days.size() - 1), b = null;
        for (double[] x : days) if (Math.abs(x[0] - (a[0] - 7 * DAY)) < 3 * H) b = x;
        if (b == null) return null;
        return String.format(Locale.US, "%s vs the same day last week: %.0f%% vs %.0f%% used · screen %.1f h vs %.1f h", new java.text.SimpleDateFormat("EEEE", Locale.getDefault()).format(new Date((long) a[0])),
                a[3] * 24 / a[1], b[3] * 24 / b[1], a[2] * 24 / a[1], b[2] * 24 / b[1]);
    }
    /** Median end time (hour of day) of your overnight screen-off stretches, NaN with under 4. */
    static double wakeHour(List<Insights.Run> runs) {
        List<Double> w = new ArrayList<>(); Calendar c = Calendar.getInstance();
        for (Insights.Run x : runs) { if (x.dtH < 4) continue; c.setTimeInMillis(x.s0); int h = c.get(Calendar.HOUR_OF_DAY); if (h < 21 && h > 3) continue; c.setTimeInMillis(x.end); w.add(c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60.0); }
        if (w.size() < 4) return Double.NaN; Collections.sort(w); return w.get(w.size() / 2);
    }
    static String hm(double h) { h = ((h % 24) + 24) % 24; int m = (int) Math.round(h * 60) % 1440; return String.format(Locale.US, "%02d:%02d", m / 60, m % 60); }
    /** Evening only. Advice, not control: when to plug in so 80% is reached about when you usually wake. */
    static String bedtime(Insights.Report r, Calendar now) {
        int hr = now.get(Calendar.HOUR_OF_DAY); if (r.last == null || r.last.plug != 0 || r.curve == null || !(hr >= 20 || hr <= 2) || r.last.lvl >= 80) return null;
        double w = wakeHour(r.runs), t = chargeH(r.curve, r.last.lvl, 80, 0); if (Double.isNaN(w) || Double.isNaN(t)) return null;
        double nowH = hr + now.get(Calendar.MINUTE) / 60.0, left = ((w - nowH) % 24 + 24) % 24;
        if (t + 0.25 >= left) return String.format(Locale.US, "Plug in now: reaching 80%% takes about %s and you usually wake around %s.", Ui.dur(t), hm(w));
        return String.format(Locale.US, "To be at 80%% when you wake (~%s), plug in around %s. Charging takes about %s from here.", hm(w), hm(w - t - 0.25), Ui.dur(t));
    }
    static String receipt(Insights.Report r, java.util.function.Function<String, String> label) {
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(r.now); c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        double[] d = null; double sum = 0; int n = 0;
        for (double[] a : r.days) { if (a[0] == c.getTimeInMillis()) d = a; else { sum += a[3] * 24 / a[1]; n++; } }
        if (d == null) return null;
        StringBuilder b = new StringBuilder(String.format(Locale.US, "Used about %.0f%% today", d[3] * 24 / d[1])); if (n >= 3) b.append(String.format(Locale.US, " (usual %.0f%%)", sum / n));
        b.append(String.format(Locale.US, " · screen on %.1f h", d[2] * 24 / d[1]));
        if (r.apps.size() >= 1) { b.append(" · top: ").append(label.apply(r.apps.get(0).pkg)); if (r.apps.size() >= 2) b.append(", ").append(label.apply(r.apps.get(1).pkg)); }
        return b.toString();
    }
    static void maybeReceipt(Context c, Insights.Report r) {
        long day = Trial.today(); if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) < 21 || P.l(c, "rcptDay", -1) == day) return; P.put(c, "rcptDay", day);
        String t = receipt(r, p -> Usage.label(c, p)); if (t != null && mayNotify(c, "rcpt")) note(c, 7, "Today's battery", t);
    }
    /** One line for the top of Now. */
    static String status(Insights.Report r) {
        if (r.last == null) return null; List<String> p = new ArrayList<>();
        Insights.Eta e = r.last.plug != 0 ? null : r.eta(r.last.lvl); if (e != null) p.add("~" + Ui.dur(e.h) + " left");
        if (r.dw7 != null && !Double.isNaN(r.dw7.score())) p.add("battery care " + Math.round(r.dw7.score()) + "/100");
        if (r.streak >= 2) p.add(r.streak + "-day streak");
        if (r.anom != null && r.anom.flag) p.add("standby drain unusual");
        if (r.last.temp != Db.NA && r.last.temp < 100) p.add("cold battery");
        return p.isEmpty() ? null : String.join(" · ", p);
    }
    /** Complete days (up to 14, back from yesterday) with under 15 min below 20%, under 1 h above 90% and under 30 min above 40 C. */
    static int streak(List<Db.S> all, Units u, long now) {
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(now); c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0); int n = 0;
        for (int k = 0; k < 14; k++) {
            long end = c.getTimeInMillis(); c.add(Calendar.DAY_OF_YEAR, -1); Dwell d = dwell(all, u, c.getTimeInMillis(), end);
            if (d.hours < 12 || d.hLow >= 0.25 || d.hHigh >= 1 || d.hHot >= 0.5) break; n++;
        }
        return n;
    }

    // ------------------------------------------------------------------ session log
    /** Stretches of use (screen on >= 30% of each interval, gaps under 5 min): {start, minutes, points, app}. Newest last; only 10+ min and 2+ points. */
    static List<Object[]> sessions(List<Insights.Iv> ivs) {
        List<Object[]> out = new ArrayList<>(); long s0 = 0, last = 0; double h = 0, drop = 0; Map<String, Long> app = new HashMap<>();
        for (int i = 0; i <= ivs.size(); i++) {
            Insights.Iv v = i < ivs.size() ? ivs.get(i) : null; boolean use = v != null && v.on >= 0.3 && v.dtH > 0;
            if (use && s0 > 0 && v.s0 - last > 5 * 60000L) { flush(out, s0, h, drop, app); s0 = 0; }
            if (use) { if (s0 == 0) { s0 = v.s0; h = 0; drop = 0; app.clear(); } h += v.dtH; drop += v.rawDrop; last = v.end; if (v.top != null) app.merge(v.top, v.topMs, Long::sum); }
            else if (s0 > 0) { flush(out, s0, h, drop, app); s0 = 0; }
        }
        return out.size() > 8 ? out.subList(out.size() - 8, out.size()) : out;
    }
    private static void flush(List<Object[]> out, long s0, double h, double drop, Map<String, Long> app) {
        if (h * 60 < 10 || drop < 2) return; String top = null; long m = -1; for (Map.Entry<String, Long> e : app.entrySet()) if (e.getValue() > m) { m = e.getValue(); top = e.getKey(); }
        out.add(new Object[]{s0, h * 60, drop, top});
    }

    // ------------------------------------------------------------------ guided gauge recalibration
    /** 0 off, 1 drain to 5% unplugged, 2 charge to 100% without unplugging. Returns the next state. */
    static int recalStep(int st, Db.S s) {
        if (st == 1 && s.plug == 0 && s.lvl <= 5) return 2;
        if (st == 1 && s.plug != 0 && s.lvl >= 99.5) return 1;
        if (st == 2 && s.plug == 0 && s.lvl > 10) return 1; // unplugged early: start the charge phase over
        if (st == 2 && s.plug != 0 && (s.lvl >= 99.5 || s.status == 5)) return 0;
        return st;
    }
    static void recal(Context c, Db.S s) {
        int st = (int) P.l(c, "recalT", 0); if (st == 0) return; int nx = recalStep(st, s); if (nx == st) return; P.put(c, "recalT", (long) nx);
        if (!mayNotify(c, "recal")) return;
        if (nx == 2) note(c, 8, "Recalibration: charge now", "Battery is at " + Math.round(s.lvl) + "%. Plug in and charge to 100% without unplugging, ideally with the screen off.");
        else if (nx == 0) note(c, 8, "Recalibration done", "Reached 100%. The percentage should now track the real charge more closely.");
        else note(c, 8, "Recalibration: drain first", "Unplugged before 100%. Use the phone down to 5%, then charge to 100%.");
    }

    // ------------------------------------------------------------------ movement context (experimental)
    /** Logs whether the phone is being carried (accelerometer spread over ~0.6 s) at screen-off, unplugged samples, at most every 10 min. */
    static void motion(Context c, Db.S s) {
        long now = s.wall; if (s.scr != 0 || s.plug != 0 || now - P.l(c, "motT", 0) < 10 * 60000L) return;
        try {
            android.hardware.SensorManager sm = c.getSystemService(android.hardware.SensorManager.class); android.hardware.Sensor a = sm.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER); if (a == null) return;
            final double[] acc = new double[3];
            android.hardware.SensorEventListener l = new android.hardware.SensorEventListener() {
                @Override public void onSensorChanged(android.hardware.SensorEvent e) { synchronized (acc) { double m = Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]); acc[0]++; acc[1] += m; acc[2] += m * m; } }
                @Override public void onAccuracyChanged(android.hardware.Sensor x, int y) { }
            };
            P.put(c, "motT", now); sm.registerListener(l, a, android.hardware.SensorManager.SENSOR_DELAY_GAME); try { Thread.sleep(600); } finally { sm.unregisterListener(l); }
            double n, sd; synchronized (acc) { n = acc[0]; sd = n > 1 ? Math.sqrt(Math.max(0, acc[2] / n - (acc[1] / n) * (acc[1] / n))) : 0; } if (n < 5) return;
            String log = P.s(c, "motlog") + now + "," + (sd > 0.3 ? 1 : 0) + ";"; String[] rows = log.split(";"); if (rows.length > 400) log = String.join(";", Arrays.copyOfRange(rows, rows.length - 400, rows.length)) + ";";
            P.put(c, "motlog", log);
        } catch (Exception ignored) { }
    }
    static double[] signalEffect(List<Insights.Iv> ivs, String log) { return split(ivs, log, 4); }
    /** {%/h while carried, %/h while still, hours carried, hours still} over screen-off intervals that contain a motion reading; null under 6 h of either. Observational. */
    static double[] motionEffect(List<Insights.Iv> ivs, String log) { return split(ivs, log, 6); }
    /** Same split for any 0/1 log (1 = carried, or weak signal): {%/h with 1, %/h with 0, hours with 1, hours with 0}, null under minH of either. */
    static double[] split(List<Insights.Iv> ivs, String log, double minH) {
        List<long[]> m = new ArrayList<>(); for (String r : log.split(";")) { String[] f = r.split(","); if (f.length == 2) try { m.add(new long[]{Long.parseLong(f[0]), Long.parseLong(f[1])}); } catch (NumberFormatException ignored) { } }
        double[] d = new double[4];
        for (Insights.Iv v : ivs) {
            if (!(v.on < 0.05) || v.dtH < 0.2) continue; int n = 0, mv = 0; for (long[] x : m) if (x[0] > v.s0 && x[0] <= v.end) { n++; mv += (int) x[1]; } if (n == 0) continue;
            int k = mv * 2 > n ? 0 : 1; d[k] += v.rawDrop; d[2 + k] += v.dtH;
        }
        if (d[2] < minH || d[3] < minH) return null; return new double[]{d[0] / d[2], d[1] / d[3], d[2], d[3]};
    }

    // ------------------------------------------------------------------ charger scoreboard
    /** Sessions grouped by plug type and peak-current bucket (a proxy for adapter+cable): {label, sessions, median %/h, median max °C (NaN if none)}. Groups with 2+ qualifying charges, fastest first. */
    static List<Object[]> chargers(List<Db.Sess> cs, Units u) {
        Map<String, List<double[]>> g = new TreeMap<>(); Map<String, String> lab = new HashMap<>();
        for (Db.Sess s : cs) {
            double h = (s.t1 - s.t0) / (double) H, rise = s.l1 - s.l0; if (h < 0.17 || rise < 15 || s.peak == Db.NA) continue;
            double a = Math.abs(s.peak * u.sgn / u.curDiv) / 1000; double b = Math.max(0.5, Math.round(a * 2) / 2.0); String k = s.src + "|" + b;
            lab.put(k, (s.src == 4 ? "Wireless" : s.src == 2 ? "USB port" : s.src == 1 ? "Wall adapter" : "Charger") + String.format(Locale.US, " · up to ~%.1f A", b));
            List<double[]> l = g.get(k); if (l == null) { l = new ArrayList<>(); g.put(k, l); } l.add(new double[]{rise / h, s.tmax == Db.NA ? Double.NaN : s.tmax / 10.0});
        }
        List<Object[]> out = new ArrayList<>();
        for (Map.Entry<String, List<double[]>> e : g.entrySet()) {
            if (e.getValue().size() < 2) continue; double[] r = new double[e.getValue().size()]; List<Double> t = new ArrayList<>();
            for (int i = 0; i < r.length; i++) { r[i] = e.getValue().get(i)[0]; if (!Double.isNaN(e.getValue().get(i)[1])) t.add(e.getValue().get(i)[1]); }
            Arrays.sort(r); Collections.sort(t); out.add(new Object[]{lab.get(e.getKey()), r.length, r[r.length / 2], t.isEmpty() ? Double.NaN : t.get(t.size() / 2)});
        }
        out.sort((a, b) -> Double.compare((Double) b[2], (Double) a[2])); return out;
    }

    // ------------------------------------------------------------------ what heats the phone
    /** Logs a row when the battery is at 40 C or more (at most one per 20 min): wall, context. Cheap; reads only the sample. */
    static void logHeat(Context c, Db.S s) {
        if (s.temp == Db.NA || s.temp < 400 || s.wall - P.l(c, "heatT", 0) < 20 * 60000L) return; P.put(c, "heatT", s.wall);
        String ctx = s.plug != 0 ? "charging" : s.scr == 1 ? (s.top != null && s.top.indexOf(',') < 0 && s.top.indexOf(';') < 0 ? "app:" + s.top : "screen on") : "screen off";
        if (s.net == 2 && s.plug == 0) ctx += "+mobile";
        String[] rows = (P.s(c, "heatlog") + s.wall + "," + ctx + ";").split(";"); if (rows.length > 200) rows = Arrays.copyOfRange(rows, rows.length - 200, rows.length);
        P.put(c, "heatlog", String.join(";", rows) + ";");
    }
    /** Share of hot moments by context, biggest first: {label, count}. Null under 6 events. */
    static List<Object[]> heatWhy(String log, java.util.function.Function<String, String> label) {
        Map<String, Integer> m = new HashMap<>(); int n = 0;
        for (String r : log.split(";")) { String[] f = r.split(","); if (f.length != 2) continue; String k = f[1]; boolean mob = k.endsWith("+mobile"); if (mob) k = k.substring(0, k.length() - 7);
            k = k.startsWith("app:") ? "Using " + label.apply(k.substring(4)) : k.equals("charging") ? "Charging" : k.equals("screen on") ? "Screen on" : "Idle, screen off"; if (mob) k += " on mobile data"; m.merge(k, 1, Integer::sum); n++; }
        if (n < 6) return null; List<Object[]> out = new ArrayList<>(); for (Map.Entry<String, Integer> e : m.entrySet()) out.add(new Object[]{e.getKey(), e.getValue()});
        out.sort((a, b) -> (Integer) b[1] - (Integer) a[1]); return out;
    }

    // ------------------------------------------------------------------ tomorrow
    /** Compares the usual drain on tomorrow's weekday with the all-days average (needs 2+ of that weekday and 7+ days). Null unless it differs by 20%+. */
    static String tomorrow(List<double[]> days, long now) {
        if (days.size() < 7) return null; Calendar c = Calendar.getInstance(); c.setTimeInMillis(now); c.add(Calendar.DAY_OF_YEAR, 1); int dow = c.get(Calendar.DAY_OF_WEEK);
        double all = 0, wd = 0; int nw = 0;
        for (double[] d : days) { double x = d[3] * 24 / d[1]; all += x; c.setTimeInMillis((long) d[0] + 12 * H); if (c.get(Calendar.DAY_OF_WEEK) == dow) { wd += x; nw++; } }
        all /= days.size(); if (nw < 2) return null; wd /= nw; if (Math.abs(wd / all - 1) < 0.2) return null;
        c.setTimeInMillis(now + DAY);
        return String.format(Locale.US, "%s usually uses about %.0f%% for you, %s than your average day (%.0f%%). %s", new java.text.SimpleDateFormat("EEEE", Locale.getDefault()).format(c.getTime()), wd, wd > all ? "more" : "less", all,
                wd > all ? "Consider charging a little more tonight." : "An easy day for the battery.");
    }

    // ------------------------------------------------------------------ standby leak finder
    /** Possible causes of an unusual standby run: apps installed/updated and tracked settings changed in the 24 h before it ended. */
    static List<String> leakHints(Context c, Insights.Run run) {
        List<String> out = new ArrayList<>(); long from = run.s0 - 24 * H;
        for (String s : Usage.changedBetween(c, from, run.end)) out.add(s);
        for (String r : P.s(c, "setlog").split(";")) { String[] f = r.split(","); try { if (f.length == 3 && Long.parseLong(f[0]) >= from && Long.parseLong(f[0]) <= run.end) out.add("Setting changed: " + f[1] + " → " + f[2]); } catch (NumberFormatException ignored) { } }
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    // ------------------------------------------------------------------ signal strength (experimental)
    /** Logs weak (1) or fine (0) signal for the active network at unplugged samples, at most every 10 min. Uses only the connectivity capabilities, so no extra permission; many phones report nothing for mobile. */
    static void signal(Context c, Db.S s) {
        if (s.plug != 0 || (s.net != 1 && s.net != 2) || android.os.Build.VERSION.SDK_INT < 29 || s.wall - P.l(c, "sigT", 0) < 10 * 60000L) return;
        try {
            android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class); android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
            int dbm = nc == null ? Integer.MIN_VALUE : nc.getSignalStrength(); if (dbm == Integer.MIN_VALUE || dbm >= 0 || dbm < -140) return;
            P.put(c, "sigT", s.wall); int weak = dbm < (s.net == 1 ? -75 : -105) ? 1 : 0;
            String[] rows = (P.s(c, "siglog") + s.wall + "," + weak + ";").split(";"); if (rows.length > 400) rows = Arrays.copyOfRange(rows, rows.length - 400, rows.length);
            P.put(c, "siglog", String.join(";", rows) + ";");
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ level / cold drain factors, shifts, milestones, health
    /** Multipliers on drain by starting level (>=62, 33-62, 15-33, <15), relative to the fitted on/off rates. The shrinkage toward 1 is chosen by 2-fold cross-validation on this phone's own intervals. */
    static double[] levelFactors(List<Insights.Iv> ivs, Analytics.Fit f) {
        double[] id = {1, 1, 1, 1}; if (Double.isNaN(f.on) || Double.isNaN(f.off)) return id;
        double[][] O = new double[2][4], Pp = new double[2][4]; int i = 0;
        for (Insights.Iv v : ivs) { if (Double.isNaN(v.lvl) || v.dtH < 0.2) continue; int b = v.lvl >= 62 ? 0 : v.lvl >= 33 ? 1 : v.lvl >= 15 ? 2 : 3, h = (i++ / 3) % 2; O[h][b] += v.rawDrop; Pp[h][b] += v.dtH * (v.on * f.on + (1 - v.on) * f.off); }
        double[] all = new double[4], pall = new double[4]; for (int k = 0; k < 4; k++) { all[k] = O[0][k] + O[1][k]; pall[k] = Pp[0][k] + Pp[1][k]; }
        return shrinkFactors(all, pall, cvTau(O, Pp));
    }
    /** Shrinkage strength (points of drain of pseudo-evidence) with the lowest held-out squared error when fitted on one half and tested on the other. */
    static double cvTau(double[][] O, double[][] Pp) {
        double best = 4, bs = Double.MAX_VALUE;
        for (double tau : new double[]{0.5, 2, 8, 32, 128}) { double s = 0;
            for (int h = 0; h < 2; h++) { double[] g = shrinkFactors(O[h], Pp[h], tau); for (int k = 0; k < g.length; k++) { double e = O[1 - h][k] - g[k] * Pp[1 - h][k]; s += e * e; } }
            if (s < bs - 1e-12) { bs = s; best = tau; } }
        return best;
    }
    static double[] shrinkFactors(double[] O, double[] Pp, double tau) {
        int m = O.length; double[] g = new double[m]; double num = 0, den = 0; for (int k = 0; k < m; k++) { g[k] = (O[k] + tau) / (Pp[k] + tau); num += Pp[k]; den += Pp[k] * g[k]; }
        if (den <= 0) { Arrays.fill(g, 1); return g; } for (int k = 0; k < m; k++) g[k] = Math.max(0.6, Math.min(1.8, g[k] * num / den)); return g;
    }
    /** Drain multiplier when the battery is under 12 C versus warmer; NaN with under 3 h of cold data. Shrinkage chosen by cross-validation like the level factors. */
    static double coldFactor(List<Insights.Iv> ivs, Analytics.Fit f) {
        if (Double.isNaN(f.on) || Double.isNaN(f.off)) return Double.NaN; double[][] O = new double[2][2], Pp = new double[2][2]; double[] H2 = new double[2]; int i = 0;
        for (Insights.Iv v : ivs) { if (Double.isNaN(v.tmp) || v.dtH < 0.2) continue; int k = v.tmp < 12 ? 0 : 1, h = (i++ / 3) % 2; O[h][k] += v.rawDrop; Pp[h][k] += v.dtH * (v.on * f.on + (1 - v.on) * f.off); H2[k] += v.dtH; }
        if (H2[0] < 3 || H2[1] < 6) return Double.NaN;
        double[] o = {O[0][0] + O[1][0], O[0][1] + O[1][1]}, p = {Pp[0][0] + Pp[1][0], Pp[0][1] + Pp[1][1]}, g = shrinkFactors(o, p, cvTau(O, Pp));
        return Math.max(0.8, Math.min(2, g[0] / g[1]));
    }
    /** Change-point (Adams-MacKay) on a series; a sentence when the level after the most probable change point differs by 8%+ and 3 standard deviations. */
    static String shift(double[] x, String what, String unit) {
        if (x.length < 12) return null; Analytics.Bocpd b = Analytics.bocpdBest(x, new double[]{0.005, 0.02, 0.08}, 3, 60); if (b.start < 4 || b.start > x.length - 3) return null; // start = most probable change position
        double a = 0, z = 0; for (int i = 0; i < b.start; i++) a += x[i]; for (int i = b.start; i < x.length; i++) z += x[i]; a /= b.start; z /= x.length - b.start;
        double v = 0; for (int i = 0; i < b.start; i++) v += (x[i] - a) * (x[i] - a); v = Math.sqrt(v / b.start);
        if (a <= 0 || Math.abs(z - a) < Math.max(0.08 * a, 3 * v)) return null; // needs 8% and 3 pre-change standard deviations
        return String.format(Locale.US, "%s changed: %.0f → %.0f %s (%+.0f%%) in the last %d readings.", what, a, z, unit, 100 * (z / a - 1), x.length - b.start);
    }
    static void capMilestone(Context c, Insights.Report r) {
        if (Double.isNaN(r.rated) || r.cap.n < 3 || Double.isNaN(r.cap.med)) return; double pct = Math.min(100, r.cap.med / r.rated * 100); long last = P.l(c, "capMs", 100), hit = -1;
        for (int t : new int[]{90, 85, 80}) if (pct < t && t < last) hit = t; if (hit < 0) return; P.put(c, "capMs", hit);
        if (mayNotify(c, "cap")) note(c, 10, "Battery capacity below " + hit + "%", String.format(Locale.US, "Estimated %.0f mAh, about %.0f%% of the %.0f mAh rating.", r.cap.med, pct, r.rated));
    }
    /** Once a day: if Batter missed 6+ hours in the last 24, say so and say what usually fixes it. */
    static void healthCheck(Context c) {
        long now = System.currentTimeMillis(); if (now - P.l(c, "hcT", 0) < 24 * H) return; double missed = 0;
        for (Db.Ev e : Db.get(c).events(now - DAY, "gap", 50)) missed += e.dur / (double) H; if (missed < 6) return; P.put(c, "hcT", now); if (!mayNotify(c, "health")) return;
        boolean rel = P.b(c, "reliable", false), res = android.os.Build.VERSION.SDK_INT >= 28 && c.getSystemService(android.app.ActivityManager.class).isBackgroundRestricted();
        note(c, 9, String.format(Locale.US, "Batter missed %.0f h of data today", missed), res ? "Background activity is restricted for Batter. Allow it in the phone's battery settings (Device tab → Monitoring)." : rel ? "Reliable mode is on, so the phone's own battery manager is probably stopping Batter. See the Device tab → Monitoring for your phone's setting." : "Turn on Reliable mode in the Device tab: it keeps a small notification and misses far less.");
    }

    // ------------------------------------------------------------------ deep sleep (uptime vs elapsed time)
    /** Folds the time since the last sample into today's bucket: elapsed vs awake (uptime) time, and the same restricted to stretches with the screen off. Unplugged, same boot only. */
    static void deepSleep(Context c, Db.S s) {
        long up = android.os.SystemClock.uptimeMillis(); String[] l = P.s(c, "dsLast").split(","); P.put(c, "dsLast", s.boot + "," + s.el + "," + up + "," + s.scr + "," + s.plug);
        try {
            if (l.length != 5 || Long.parseLong(l[0]) != s.boot || s.plug != 0 || Integer.parseInt(l[4]) != 0) return;
            long dEl = s.el - Long.parseLong(l[1]), dUp = up - Long.parseLong(l[2]); if (dEl <= 0 || dEl > 12 * H || dUp < 0) return;
            P.put(c, "ds", dsAdd(P.s(c, "ds"), s.wall, dEl, Math.min(dUp, dEl), Integer.parseInt(l[3]) == 0 && s.scr == 0));
        } catch (RuntimeException ignored) { }
    }
    /** Rows "day:elapsed:awake:offElapsed:offAwake" (ms), newest 45 days. */
    static String dsAdd(String ds, long wall, long el, long up, boolean off) {
        TreeMap<Long, long[]> m = new TreeMap<>();
        for (String r : ds.split(";")) { String[] f = r.split(":"); if (f.length == 5) try { m.put(Long.parseLong(f[0]), new long[]{Long.parseLong(f[1]), Long.parseLong(f[2]), Long.parseLong(f[3]), Long.parseLong(f[4])}); } catch (NumberFormatException ignored) { } }
        long day = (wall + TimeZone.getDefault().getOffset(wall)) / DAY; long[] a = m.get(day); if (a == null) { a = new long[4]; m.put(day, a); }
        a[0] += el; a[1] += up; if (off) { a[2] += el; a[3] += up; }
        while (m.size() > 45) m.remove(m.firstKey());
        StringBuilder b = new StringBuilder(); for (Map.Entry<Long, long[]> e : m.entrySet()) b.append(e.getKey()).append(':').append(e.getValue()[0]).append(':').append(e.getValue()[1]).append(':').append(e.getValue()[2]).append(':').append(e.getValue()[3]).append(';');
        return b.toString();
    }
    /** {hours observed, deep-sleep share, screen-off hours, screen-off deep-sleep share} over the last `days` days, null with under 2 h. */
    static double[] dsStats(String ds, long wallNow, int days) {
        long today = (wallNow + TimeZone.getDefault().getOffset(wallNow)) / DAY; double[] t = new double[4];
        for (String r : ds.split(";")) { String[] f = r.split(":"); if (f.length != 5) continue; try { long d = Long.parseLong(f[0]); if (d <= today - days) continue; for (int i = 0; i < 4; i++) t[i] += Long.parseLong(f[i + 1]); } catch (NumberFormatException ignored) { } }
        if (t[0] < 2 * H) return null; return new double[]{t[0] / H, 1 - t[1] / t[0], t[2] / H, t[2] > 0 ? 1 - t[3] / t[2] : Double.NaN};
    }

    // ------------------------------------------------------------------ per-charge stress
    /** {points, text}: heat, time held at 100% and starting from under 10% each add points; under 1 gentle, under 3 moderate, else stressful. A heuristic, not a measurement of wear. */
    static Object[] stress(Db.Sess s) {
        double pts = 0; List<String> why = new ArrayList<>(); double t = s.tmax == Db.NA ? Double.NaN : s.tmax / 10.0, hi = s.hi / (double) H;
        if (!Double.isNaN(t) && t >= 38) { pts += Math.min(3, (t - 38) / 2); why.add(String.format(Locale.US, "%.0f °C", t)); }
        if (hi >= 0.5) { pts += Math.min(3, hi); why.add(String.format(Locale.US, "%.1f h at 100%%", hi)); }
        if (s.l0 < 10 && s.l1 - s.l0 >= 50) { pts += 0.5; why.add("from under 10%"); }
        return new Object[]{pts, (pts < 1 ? "gentle" : pts < 3 ? "moderate" : "stressful") + (why.isEmpty() ? "" : " (" + String.join(", ", why) + ")")};
    }

    // ------------------------------------------------------------------ wakelocks (optional, needs a one-time adb grant of DUMP)
    static boolean canDump(Context c) { return c.checkSelfPermission("android.permission.DUMP") == android.content.pm.PackageManager.PERMISSION_GRANTED; }
    /** {tag, uid} for each partial wake lock listed by `dumpsys power`. */
    static List<String[]> parseWakelocks(String dump) {
        List<String[]> out = new ArrayList<>(); java.util.regex.Pattern p = java.util.regex.Pattern.compile("PARTIAL_WAKE_LOCK\\s+'([^']*)'.*?\\(uid=(\\d+)");
        for (String ln : dump.split("\n")) { java.util.regex.Matcher m = p.matcher(ln); if (m.find()) out.add(new String[]{m.group(1), m.group(2)}); }
        return out;
    }
    /** Counts one more check, plus one for each key held in it (once per check). Format "checks;key=count;..." capped at 60 keys. */
    static String wlMerge(String cur, Collection<String> keys) {
        String[] r = cur.split(";"); long n = 0; Map<String, Long> m = new LinkedHashMap<>(); for (int i = 0; i < r.length; i++) { if (i == 0) { try { n = Long.parseLong(r[0]); } catch (NumberFormatException ignored) { } continue; } int e = r[i].lastIndexOf('='); if (e > 0) try { m.put(r[i].substring(0, e), Long.parseLong(r[i].substring(e + 1))); } catch (NumberFormatException ignored) { } }
        for (String k : new LinkedHashSet<>(keys)) m.merge(k.replaceAll("[;=]", "_"), 1L, Long::sum);
        List<Map.Entry<String, Long>> l = new ArrayList<>(m.entrySet()); l.sort((a, b) -> Long.compare(b.getValue(), a.getValue())); StringBuilder b = new StringBuilder().append(n + 1);
        for (int i = 0; i < l.size() && i < 60; i++) b.append(';').append(l.get(i).getKey()).append('=').append(l.get(i).getValue()); return b.toString();
    }
    /** Samples the held wake locks while the screen is off and unplugged (at most every 10 min). A statistical sample of who keeps the CPU awake, not a total. */
    static void wakelocks(Context c, Db.S s) {
        if (s.scr != 0 || s.plug != 0 || s.wall - P.l(c, "wlT", 0) < 10 * 60000L || !canDump(c)) return; P.put(c, "wlT", s.wall);
        try {
            final Process p = new ProcessBuilder("dumpsys", "power").redirectErrorStream(true).start(); final StringBuilder b = new StringBuilder();
            Thread t = new Thread(() -> { try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) { String ln; while ((ln = r.readLine()) != null && b.length() < 400000) b.append(ln).append('\n'); } catch (java.io.IOException ignored) { } });
            t.start(); t.join(3000); if (t.isAlive()) { p.destroy(); return; }
            String out; synchronized (b) { out = b.toString(); } if (out.contains("Permission Denial") || out.isEmpty()) return;
            android.content.pm.PackageManager pm = c.getPackageManager(); List<String> keys = new ArrayList<>();
            for (String[] w : parseWakelocks(out)) { int uid = Integer.parseInt(w[1]); String[] pk = pm.getPackagesForUid(uid); keys.add((pk != null && pk.length > 0 ? pk[0] : uid < 10000 ? "android" : "uid" + uid) + "|" + w[0]); }
            P.put(c, "wlc", wlMerge(P.s(c, "wlc"), keys));
        } catch (Exception ignored) { }
    }
    /** {app|tag, share of checks 0-1} for the most frequently held locks, needing 10+ checks. */
    static List<Object[]> wlTop(String cur, int k) {
        List<Object[]> out = new ArrayList<>(); String[] r = cur.split(";"); long n; try { n = Long.parseLong(r[0]); } catch (NumberFormatException e) { return out; } if (n < 10) return out;
        for (int i = 1; i < r.length && out.size() < k; i++) { int e = r[i].lastIndexOf('='); if (e > 0) try { out.add(new Object[]{r[i].substring(0, e), Long.parseLong(r[i].substring(e + 1)) / (double) n}); } catch (NumberFormatException ignored) { } }
        return out;
    }
}
