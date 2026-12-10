package com.batter.inspector;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import java.util.*;

/** Builds the evidence-backed picture from stored samples: rates by context, runtime, anomalies, habits, apps, recommendations. */
final class Insights {
    static final long DAY = 86400000L, H = 3600000L;
    static final int A_NONE = 0, A_APP = 1, A_USAGE = 2, A_OPT = 3;

    /** One discharge interval between two non-diagnostic samples; drop in percentage points of full charge. */
    static final class Iv { long s0, end; double dtH, drop, on, rateOn = Double.NaN; int hour; String top; long topMs; Map<String, Long> apps; }
    static final class Run { long s0, end; double dtH, drop, rate; }
    static final class AppA { String pkg; int n; double rate, lo, hi, ratio, hours; }
    static final class Backtest { int n; double mae, bias, naive, skill; }
    static final class Plan { int hour; double hours, mid, lo, hi; }
    static final class Trend { double pctPer30d; int n; double cycles; }
    static final class Rec { String key, pkg, title, evidence, conf, risk; int action; }
    static final class Eta { double h, lo, hi; String conf; }
    static final class Anom { Run run; double med, z, floor; int n; boolean flag; String state; }
    static final class Habits { int n; double startLvl, endLvl, toFull; int hour = -1, hourShare, overnight, hot, longFull, n14; }

    static final class Report {
        Db.S last; long nSamples, since, now;
        List<Iv> ivs = new ArrayList<>(); List<Run> runs = new ArrayList<>();
        Analytics.Fit fit = new Analytics.Fit(); double[] f24 = new double[24]; double fallbackOn = 0.2; double hours;
        Analytics.Cap cap = new Analytics.Cap(); double rated = Double.NaN;
        Anom anom; Habits habits = new Habits(); List<AppA> apps = new ArrayList<>(); List<Rec> recs = new ArrayList<>();
        List<String> outcomes = new ArrayList<>(); String postUpdate; boolean postUpdateWindow;
        int gaps48; double gapHours48; double onToday = Double.NaN; Db.Sess sess;
        double sinceDrop = Double.NaN, sinceHours = Double.NaN;
        int learnHave, learnNeed = 6; int runsHave, runsNeed = 8;
        double[][] boot = new double[0][]; Backtest back; Analytics.Change change; Plan plan; Trend trend; double cycles; int daysOfData;

        /** Hours remaining from this level using the user's own rates and daily screen rhythm; null while still learning. */
        Eta eta(double level) {
            if (Double.isNaN(fit.on) || Double.isNaN(fit.off) || hours < learnNeed) return null;
            Calendar c = Calendar.getInstance();
            int hr = c.get(Calendar.HOUR_OF_DAY), mi = c.get(Calendar.MINUTE);
            Eta e = new Eta();
            e.h = Analytics.runtime(level, fit.on, fit.off, f24, fallbackOn, hr, mi, 1);
            if (boot.length >= 20) { // range = 10th..90th percentile of runtimes over day-block bootstrap fits
                double[] t = new double[boot.length];
                for (int i = 0; i < t.length; i++) t[i] = Analytics.runtime(level, boot[i][0], boot[i][1], f24, fallbackOn, hr, mi, 1);
                e.lo = Analytics.quantile(t, 0.1); e.hi = Analytics.quantile(t, 0.9);
            } else { double u = hours < 12 ? 0.5 : 0.3; e.lo = Analytics.runtime(level, fit.on, fit.off, f24, fallbackOn, hr, mi, 1 + u); e.hi = Analytics.runtime(level, fit.on, fit.off, f24, fallbackOn, hr, mi, 1 - u); }
            e.lo = Math.min(e.lo, e.h); e.hi = Math.max(e.hi, e.h);
            double w = (e.hi - e.lo) / Math.max(e.h, 1e-9);
            e.conf = hours < 12 || boot.length < 20 ? "low" : w < 0.25 ? "high" : w < 0.5 ? "medium" : "low";
            return e;
        }
    }

    private static double[] arr(List<Double> l) { double[] a = new double[l.size()]; for (int i = 0; i < a.length; i++) a[i] = l.get(i); return a; }

    /** Percentage level, refined with the charge counter when that agrees with the integer level (counter has finer resolution). */
    private static double fine(Db.S s, double cap, Units u) {
        double c = u.mAh(s.chg);
        if (!Double.isNaN(c) && !Double.isNaN(cap)) { double p = c / cap * 100; if (Math.abs(p - s.lvl) <= 2.5) return p; }
        return s.lvl;
    }

    static List<Iv> intervals(List<Db.S> ss, double cap, Units u) {
        List<Iv> out = new ArrayList<>();
        Db.S an = null, prev = null; double accOn = 0; boolean onOk = true, plug = false, ctx = true; HashMap<String, Long> top = new HashMap<>(), tot = new HashMap<>();
        for (Db.S b : ss) {
            if (prev == null || b.boot != prev.boot || b.el < prev.el || b.el - prev.el > 100 * 60000L) { an = b; prev = b; accOn = 0; onOk = true; ctx = true; plug = b.plug != 0; top.clear(); tot.clear(); continue; }
            boolean adj = b.dt != Db.NA && b.dt == b.el - prev.el;
            if (!adj) ctx = false; // a (removed) diagnostic row sat in between: its screen context is unknown, so don't guess it
            if (b.on != Db.NA && adj) accOn += b.on; else onOk = false;
            if (adj && b.top != null && b.topMs != Db.NA) top.merge(b.top, b.topMs, Long::sum);
            if (adj && b.apps != null) for (Map.Entry<String, Long> x : b.apps.entrySet()) tot.merge(x.getKey(), x.getValue(), Long::sum);
            plug |= b.plug != 0; prev = b;
            long span = b.el - an.el;
            if (span < 10 * 60000L) continue; // long enough to carry attribution evidence (8 min) even at Reliable-mode cadence
            if (!plug && ctx && span <= 110 * 60000L) {
                double dtH = span / 3.6e6, drop = fine(an, cap, u) - fine(b, cap, u);
                if (drop >= 0 && drop / dtH <= 80) {
                    Iv v = new Iv(); v.s0 = an.wall; v.end = b.wall; v.dtH = dtH; v.drop = drop;
                    v.on = onOk ? Math.max(0, Math.min(1, accOn / span)) : (an.scr + b.scr) / 2.0;
                    Calendar c = Calendar.getInstance(); c.setTimeInMillis(b.wall); v.hour = c.get(Calendar.HOUR_OF_DAY);
                    if (onOk) v.apps = new HashMap<>(tot);
                    for (Map.Entry<String, Long> x : top.entrySet()) if (v.top == null || x.getValue() > v.topMs) { v.top = x.getKey(); v.topMs = x.getValue(); }
                    if (v.top != null && !(onOk && v.topMs >= 0.7 * accOn && v.topMs >= 8 * 60000L)) v.top = null; // only when one app clearly dominated screen time
                    out.add(v);
                }
            }
            an = b; accOn = 0; onOk = true; ctx = true; plug = b.plug != 0; top.clear(); tot.clear();
        }
        return out;
    }

    static double ratedCapacity(Context c) {
        long m = P.l(c, "rated", 0);
        if (m > 0) return m;
        long auto = P.l(c, "ratedAuto", -1);
        if (auto == -1) { // internal PowerProfile; blocked on some builds, so best-effort
            try {
                Object pp = Class.forName("com.android.internal.os.PowerProfile").getConstructor(Context.class).newInstance(c.getApplicationContext());
                auto = Math.round((Double) pp.getClass().getMethod("getBatteryCapacity").invoke(pp));
            } catch (Throwable t) { auto = 0; }
            P.put(c, "ratedAuto", auto);
        }
        return auto > 500 ? auto : Double.NaN;
    }

    /** Pure analysis of a sample history (no Android services): intervals, rates by context, daily rhythm, standby runs, anomaly. */
    static Report analyze(long now, List<Db.S> ss, Units u, long osEpoch) {
        Report r = new Report(); r.now = now;
        List<Double> cg = new ArrayList<>();
        for (Db.S s : ss) { double c = u.mAh(s.chg); if (!Double.isNaN(c) && s.lvl >= 20) cg.add(c * 100 / s.lvl); }
        double capGuess = cg.size() >= 5 ? Analytics.median(arr(cg)) : Double.NaN;
        r.ivs = intervals(ss, capGuess, u);

        // ----- rates by context (last 14 days) -----
        List<Double> d = new ArrayList<>(), on = new ArrayList<>(), off = new ArrayList<>();
        double[] sOn = new double[24], sT = new double[24]; double totOn = 0, tot = 0;
        for (Iv v : r.ivs) {
            if (v.end < now - 14 * DAY) continue;
            d.add(v.drop); on.add(v.dtH * v.on); off.add(v.dtH * (1 - v.on));
            sOn[v.hour] += v.on * v.dtH; sT[v.hour] += v.dtH; totOn += v.on * v.dtH; tot += v.dtH;
        }
        r.fit = Analytics.fit(arr(d), arr(on), arr(off)); r.hours = tot; r.learnHave = (int) Math.min(r.learnNeed, tot);
        int[] blk = new int[d.size()]; long d0 = Long.MAX_VALUE; List<Long> dayOf = new ArrayList<>();
        for (Iv v : r.ivs) if (v.end >= now - 14 * DAY) { long dd = v.end / DAY; dayOf.add(dd); d0 = Math.min(d0, dd); }
        TreeSet<Long> days = new TreeSet<>(dayOf); r.daysOfData = days.size();
        for (int i = 0; i < blk.length; i++) blk[i] = days.headSet(dayOf.get(i)).size();
        r.boot = Analytics.bootstrap(arr(d), arr(on), arr(off), blk, 80, 7);
        r.fallbackOn = tot > 0 ? totOn / tot : 0.2;
        for (int h = 0; h < 24; h++) r.f24[h] = sT[h] >= 1 ? sOn[h] / sT[h] : Double.NaN;
        for (Iv v : r.ivs) if (v.on >= 0.5 && v.dtH * v.on > 0.05) v.rateOn = Math.max(0, (v.drop - (Double.isNaN(r.fit.off) ? 0 : r.fit.off) * v.dtH * (1 - v.on)) / (v.dtH * v.on));

        // ----- screen-off standby runs & anomaly -----
        Run cur = null; Iv last = null;
        for (Iv v : r.ivs) {
            boolean off_ = v.on < 0.08;
            if (off_ && cur != null && last != null && last.end == v.s0) { cur.end = v.end; cur.dtH += v.dtH; cur.drop += v.drop; }
            else { if (cur != null) r.runs.add(cur); cur = null; if (off_) { cur = new Run(); cur.s0 = v.s0; cur.end = v.end; cur.dtH = v.dtH; cur.drop = v.drop; } }
            last = v;
        }
        if (cur != null) r.runs.add(cur);
        List<Run> long_ = new ArrayList<>();
        for (Run x : r.runs) { x.rate = x.drop / x.dtH; if (x.dtH >= 1.5) long_.add(x); }
        r.runs = long_;
        r.runsHave = Math.min(r.runsNeed, r.runs.size());
        r.postUpdateWindow = osEpoch > 0 && now - osEpoch < 7 * DAY;
        r.anom = anomaly(r.runs, now, osEpoch > 0 && now - osEpoch < 3 * DAY);
        postUpdate(osEpoch, r);
        if (r.runs.size() >= 12) { double[] rr = new double[r.runs.size()]; for (int i = 0; i < rr.length; i++) rr[i] = r.runs.get(i).rate; r.change = Analytics.cusum(rr, 8); }
        r.back = backtest(r.ivs);
        r.apps = appRates(r.ivs, now, r.fit.on);
        return r;
    }

    /** Rolling-origin check: for each ~3 h window, fit only on earlier data, predict the drop, compare with what happened and with a flat-rate guess. */
    static Backtest backtest(List<Iv> ivs) {
        List<Double> err = new ArrayList<>(), nv = new ArrayList<>(); int i = 0;
        while (i < ivs.size()) {
            int j = i; double h = 0, act = 0; while (j < ivs.size() && h < 3 && (j == i || ivs.get(j).s0 == ivs.get(j - 1).end)) { h += ivs.get(j).dtH; act += ivs.get(j).drop; j++; }
            if (h >= 2.5 && j - 1 < ivs.size()) {
                long t0 = ivs.get(i).s0; List<Double> d = new ArrayList<>(), on = new ArrayList<>(), off = new ArrayList<>();
                double[] sOn = new double[24], sT = new double[24]; double tOn = 0, tT = 0, pd = 0;
                for (Iv v : ivs) if (v.end <= t0 && v.end > t0 - 14 * DAY) { d.add(v.drop); on.add(v.dtH * v.on); off.add(v.dtH * (1 - v.on)); sOn[v.hour] += v.on * v.dtH; sT[v.hour] += v.dtH; tOn += v.on * v.dtH; tT += v.dtH; pd += v.drop; }
                if (tT >= 12) {
                    Analytics.Fit f = Analytics.fit(arr(d), arr(on), arr(off));
                    if (!Double.isNaN(f.on) && !Double.isNaN(f.off)) {
                        double pred = 0;
                        for (int k = i; k < j; k++) { Iv v = ivs.get(k); double fr = sT[v.hour] >= 1 ? sOn[v.hour] / sT[v.hour] : tOn / tT; pred += v.dtH * (fr * f.on + (1 - fr) * f.off); }
                        err.add(pred - act); nv.add(pd / tT * h - act);
                    }
                }
            }
            i = Math.max(j, i + 1);
        }
        if (err.size() < 5) return null;
        Backtest b = new Backtest(); b.n = err.size(); double a = 0, c = 0, m = 0;
        for (int k = 0; k < b.n; k++) { a += Math.abs(err.get(k)); c += Math.abs(nv.get(k)); m += err.get(k); }
        b.mae = a / b.n; b.naive = c / b.n; b.bias = m / b.n; b.skill = b.naive > 1e-9 ? 1 - b.mae / b.naive : 0; return b;
    }

    /**
     * Multi-app attribution: all intervals fitted together as drain = off·h_off + other·h_other + Σ app·h_app (non-negative ridge),
     * so an app is not blamed for time spent with others. Range from a day-block bootstrap.
     */
    static List<AppA> appRates(List<Iv> ivs, long now, double typical) {
        List<Iv> use = new ArrayList<>(); HashMap<String, double[]> st = new HashMap<>(); // pkg -> {hours, intervals}
        for (Iv v : ivs) if (v.end >= now - 21 * DAY && v.apps != null && !Double.isNaN(v.on)) {
            use.add(v); for (Map.Entry<String, Long> x : v.apps.entrySet()) { double[] q = st.computeIfAbsent(x.getKey(), k -> new double[2]); q[0] += x.getValue() / 3.6e6; q[1]++; }
        }
        List<String> pk = new ArrayList<>(); for (Map.Entry<String, double[]> e : st.entrySet()) if (e.getValue()[0] >= 1 && e.getValue()[1] >= 4) pk.add(e.getKey());
        pk.sort((a, b) -> Double.compare(st.get(b)[0], st.get(a)[0])); if (pk.size() > 12) pk = pk.subList(0, 12);
        List<AppA> out = new ArrayList<>(); int n = use.size(), p = pk.size() + 2;
        if (pk.isEmpty() || n < 12) return out;
        double[][] cols = new double[p][n]; double[] y = new double[n]; TreeSet<Long> dset = new TreeSet<>(); int[] day = new int[n];
        for (int i = 0; i < n; i++) {
            Iv v = use.get(i); y[i] = v.drop; cols[0][i] = v.dtH * (1 - v.on); double known = 0;
            for (int k = 0; k < pk.size(); k++) { Long ms = v.apps.get(pk.get(k)); double h = ms == null ? 0 : ms / 3.6e6; cols[k + 2][i] = h; known += h; }
            cols[1][i] = Math.max(0, v.dtH * v.on - known); dset.add(v.end / DAY);
        }
        List<Long> dl = new ArrayList<>(dset); for (int i = 0; i < n; i++) day[i] = dl.indexOf(use.get(i).end / DAY);
        double[] lam = new double[p]; double[] one = new double[n]; Arrays.fill(one, 1);
        for (int j = 2; j < p; j++) { double c = 0; for (int i = 0; i < n; i++) c += cols[j][i] * cols[j][i]; lam[j] = 0.05 * c; }
        double[] x = Analytics.nnls(cols, y, one, lam, 200);
        int m = dl.size(); double[][] bs = new double[m >= 3 ? 60 : 0][]; Random rnd = new Random(11);
        for (int d = 0; d < bs.length; d++) {
            double[] cb = new double[m]; for (int j = 0; j < m; j++) cb[rnd.nextInt(m)]++;
            double[] w = new double[n]; for (int i = 0; i < n; i++) w[i] = cb[day[i]];
            bs[d] = Analytics.nnls(cols, y, w, lam, 100);
        }
        for (int k = 0; k < pk.size(); k++) {
            AppA a = new AppA(); a.pkg = pk.get(k); a.rate = x[k + 2]; a.hours = st.get(a.pkg)[0]; a.n = (int) st.get(a.pkg)[1];
            if (bs.length >= 20) { double[] q = new double[bs.length]; for (int d = 0; d < q.length; d++) q[d] = bs[d][k + 2]; a.lo = Analytics.quantile(q, 0.1); a.hi = Analytics.quantile(q, 0.9); } else { a.lo = Double.NaN; a.hi = Double.NaN; }
            a.ratio = Double.isNaN(typical) || typical <= 0 ? Double.NaN : a.rate / typical; out.add(a);
        }
        out.sort((a, b) -> Double.compare(b.rate, a.rate));
        return out;
    }

    static Report build(Context ctx) {
        long now = System.currentTimeMillis(); Db db = Db.get(ctx); Units u = new Units(ctx);
        List<Db.S> ss = db.since(now - 30 * DAY, false);
        Report r = analyze(now, ss, u, P.l(ctx, "osEpoch", 0));
        r.last = db.last(); r.nSamples = db.count(); r.since = P.l(ctx, "since", now);

        // ----- capacity, sessions, habits -----
        List<Db.Sess> ses = db.sessions(now - 60 * DAY, -1);
        List<Double> ce = new ArrayList<>();
        for (Db.Sess s : ses) {
            double dl = s.l1 - s.l0, c0 = u.mAh(s.c0), c1 = u.mAh(s.c1);
            if (Math.abs(dl) < 25 || Double.isNaN(c0) || Double.isNaN(c1) || (s.tmax != Db.NA && s.tmax > 450)) continue;
            double est = (c1 - c0) / dl * 100; if (est > 800 && est < 12000) ce.add(est);
        }
        if (ce.size() > 20) ce = ce.subList(ce.size() - 20, ce.size());
        r.cap = Analytics.capacity(arr(ce)); r.rated = ratedCapacity(ctx);
        List<Double> tx = new ArrayList<>(), ty = new ArrayList<>();
        for (Db.Sess s : ses) {
            double dl = s.l1 - s.l0, c0 = u.mAh(s.c0), c1 = u.mAh(s.c1);
            if (Math.abs(dl) < 25 || Double.isNaN(c0) || Double.isNaN(c1) || (s.tmax != Db.NA && s.tmax > 450)) continue;
            double est = (c1 - c0) / dl * 100; if (est > 800 && est < 12000) { tx.add(s.t1 / (double) DAY); ty.add(est); }
        }
        if (tx.size() >= 6 && tx.get(tx.size() - 1) - tx.get(0) >= 21) {
            Trend t = new Trend(); t.n = tx.size(); t.pctPer30d = Analytics.theilSen(arr(tx), arr(ty)) * 30 / Analytics.median(arr(ty)) * 100; r.trend = t;
        }
        for (Iv v : r.ivs) if (v.end >= now - 30 * DAY) r.cycles += v.drop / 100;
        habits(r, ses, now);
        r.sess = db.lastSess();
        if (r.sess != null && r.last != null) { r.sinceDrop = r.sess.l0 - r.last.lvl; r.sinceHours = (r.last.wall - r.sess.t0) / 3.6e6; }

        // ----- today & monitoring health -----
        Calendar mid = Calendar.getInstance(); mid.set(Calendar.HOUR_OF_DAY, 0); mid.set(Calendar.MINUTE, 0); mid.set(Calendar.SECOND, 0); mid.set(Calendar.MILLISECOND, 0);
        double onMs = 0; boolean any = false; Db.S pv = null;
        for (Db.S s : ss) {
            if (s.wall >= mid.getTimeInMillis() && pv != null && s.dt != Db.NA && s.dt < 100 * 60000L && s.dt == s.el - pv.el) { onMs += s.on != Db.NA ? s.on : (pv.scr + s.scr) / 2.0 * s.dt; any = true; }
            pv = s;
        }
        if (any) r.onToday = onMs / 3.6e6;
        for (Db.Ev e : db.events(now - 2 * DAY, "gap", 200)) { r.gaps48++; r.gapHours48 += e.dur / 3.6e6; }

        recommend(ctx, r, db);
        outcomes(r, db, now);
        plan(r);
        return r;
    }

    /** Predicted level at the user's usual plug-in hour, with bootstrap range. Needs a clear habit (>= 3 charges, >= 35% at that hour). */
    static void plan(Report r) {
        Habits h = r.habits;
        if (r.last == null || h.hour < 0 || h.n < 3 || h.hourShare < 0.35 * h.n || Double.isNaN(r.fit.on) || Double.isNaN(r.fit.off) || r.hours < r.learnNeed) return;
        Calendar c = Calendar.getInstance(); double nowH = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60.0;
        double dh = h.hour - nowH; if (dh <= 0.25) dh += 24; if (dh > 20) return;
        int hr = c.get(Calendar.HOUR_OF_DAY), mi = c.get(Calendar.MINUTE);
        Plan p = new Plan(); p.hour = h.hour; p.hours = dh; p.mid = Analytics.levelAfter(r.last.lvl, r.fit.on, r.fit.off, r.f24, r.fallbackOn, hr, mi, dh, 1);
        p.lo = p.hi = p.mid;
        if (r.boot.length >= 20) { double[] t = new double[r.boot.length]; for (int i = 0; i < t.length; i++) t[i] = Analytics.levelAfter(r.last.lvl, r.boot[i][0], r.boot[i][1], r.f24, r.fallbackOn, hr, mi, dh, 1); p.lo = Math.min(p.mid, Analytics.quantile(t, 0.1)); p.hi = Math.max(p.mid, Analytics.quantile(t, 0.9)); }
        r.plan = p;
    }

    static Anom anomaly(List<Run> runs, long now, boolean suppressed) {
        Anom a = new Anom(); if (runs.isEmpty()) { a.state = "No screen-off runs yet"; return a; }
        Run c = runs.get(runs.size() - 1);
        if (c.end < now - DAY) { a.state = "No recent screen-off run"; return a; }
        List<Double> base = new ArrayList<>(); for (Run x : runs) if (x.end < c.s0) base.add(x.rate);
        a.run = c; a.n = base.size();
        if (base.size() < 8) { a.state = "Learning your normal standby drain (" + base.size() + "/8 runs)"; return a; }
        double[] b = arr(base); a.med = Analytics.median(b); a.floor = Math.max(0.15, 0.2 * a.med);
        a.z = Analytics.robustZ(c.rate, a.med, Analytics.mad(b, a.med), a.floor);
        boolean hi = a.z >= 3.5 && c.rate >= 1.5 * a.med && c.rate - a.med >= 0.3;
        a.flag = hi && !suppressed;
        a.state = hi ? (suppressed ? "Higher than usual, but a recent system update makes this expected for now" : "Higher than your usual standby drain") : "Within your normal range";
        return a;
    }

    private static void postUpdate(long ep, Report r) {
        if (ep <= 0) return;
        List<Double> pre = new ArrayList<>(), post = new ArrayList<>();
        for (Run x : r.runs) (x.end < ep ? pre : post).add(x.rate);
        String when = new java.text.SimpleDateFormat("d MMM", Locale.getDefault()).format(new Date(ep));
        if (pre.size() >= 3 && post.size() >= 3)
            r.postUpdate = String.format(Locale.US, "Since the system update on %s, typical screen-off drain moved from %.2f to %.2f %%/h (%d vs %d runs). Early post-update activity is usually temporary.", when, Analytics.median(arr(pre)), Analytics.median(arr(post)), pre.size(), post.size());
        else r.postUpdate = "System update detected on " + when + ". Re-learning your baseline (" + post.size() + " screen-off runs since). Alerts are held back for 3 days.";
    }

    private static void habits(Report r, List<Db.Sess> ses, long now) {
        Habits h = r.habits; List<Double> st = new ArrayList<>(), en = new ArrayList<>(); int[] hist = new int[24]; int full = 0;
        for (Db.Sess s : ses) {
            if (s.type != 1 || s.t1 - s.t0 < 10 * 60000L || s.t1 < now - 30 * DAY) continue;
            h.n++; st.add(s.l0); en.add(s.l1); if (s.l1 >= 95) full++;
            Calendar c = Calendar.getInstance(); c.setTimeInMillis(s.t0); int hr = c.get(Calendar.HOUR_OF_DAY); hist[hr]++;
            if ((hr >= 20 || hr <= 2) && s.t1 - s.t0 >= 5 * H) h.overnight++;
            if (s.t1 >= now - 14 * DAY) { h.n14++; if (s.tmax != Db.NA && s.tmax >= 400) h.hot++; if (s.hi >= 3 * H) h.longFull++; }
        }
        if (h.n == 0) return;
        h.startLvl = Analytics.median(arr(st)); h.endLvl = Analytics.median(arr(en)); h.toFull = full / (double) h.n;
        int best = 0; for (int i = 1; i < 24; i++) if (hist[i] > hist[best]) best = i;
        h.hour = best; h.hourShare = hist[best];
    }

    private static void recommend(Context ctx, Report r, Db db) {
        Set<String> imp = db.important(); long now = r.now;
        Set<String> hidden = new HashSet<>(); Set<String> acted = new HashSet<>();
        for (Db.Rec x : db.recs()) { if (x.dec == 2 && now - x.t < 14 * DAY) hidden.add(x.k); if (x.dec == 1) acted.add(x.k); }
        Anom a = r.anom;
        if (a != null && a.run != null && a.n >= 8 && a.flag && !hidden.contains("anom") && !acted.contains("anom")) {
            Rec c = new Rec(); c.key = "anom"; c.title = "Standby drain is higher than usual"; c.action = A_USAGE;
            c.evidence = String.format(Locale.US, "Screen-off run %s → %s (%.1f h): %.2f %%/h versus your usual %.2f %%/h (robust z-score %.1f, baseline of %d runs).", hm(a.run.s0), hm(a.run.end), a.run.dtH, a.run.rate, a.med, a.z, a.n);
            c.conf = a.n >= 14 && a.z >= 5 ? "high" : "medium";
            c.risk = "Nothing is changed automatically. Android's own battery usage screen lists what it attributes the drain to; look for apps allowed to run freely in the background.";
            r.recs.add(c);
        }
        if (r.gaps48 >= 3 && r.gapHours48 >= 3 && !hidden.contains("gaps")) {
            Rec c = new Rec(); c.key = "gaps"; c.title = "Android is pausing Batter's monitoring"; c.action = A_OPT;
            c.evidence = String.format(Locale.US, "%d sampling gaps (%.1f h in total) in the last 48 h. Calculations skip gaps, so accuracy drops until this is fixed.", r.gaps48, r.gapHours48);
            c.conf = "high";
            c.risk = "Allowing Batter to run in the background costs almost nothing (passive mode is a few milliseconds of work per sample). Turning on Reliable mode in Device also helps.";
            r.recs.add(c);
        }
        Habits h = r.habits;
        if (h.n14 >= 3 && h.hot >= 3 && !hidden.contains("hot")) {
            Rec c = new Rec(); c.key = "hot"; c.title = "Charging often runs hot"; c.action = A_NONE; c.conf = h.hot >= 5 ? "high" : "medium";
            c.evidence = h.hot + " of your last " + h.n14 + " charges reached 40 °C or more. Sustained heat while charging ages lithium cells faster.";
            c.risk = "Try charging with the screen off, out of a case or sunlight, and with a lower-power charger when you are not in a hurry. Batter cannot change charging itself.";
            r.recs.add(c);
        }
        if (h.n14 >= 5 && h.longFull >= 5 && !hidden.contains("full")) {
            Rec c = new Rec(); c.key = "full"; c.title = "Phone often sits at full charge for hours"; c.action = A_OPT; c.conf = "medium";
            c.evidence = h.longFull + " of your last " + h.n14 + " charges spent 3 h or more at 98–100%. Long time at full charge is hard on the battery.";
            c.risk = "Look for an adaptive-charging or charge-limit option in your phone's battery settings (names vary by maker). Batter cannot control the charger and will not try to.";
            r.recs.add(c);
        }
        int n = 0;
        for (AppA x : r.apps) {
            if (n >= 2 || Double.isNaN(x.ratio) || x.ratio < 1.4 || Double.isNaN(x.lo) || x.lo < 1.1 * r.fit.on || x.n < 5 || x.hours < 1.5 || hidden.contains("app:" + x.pkg) || acted.contains("app:" + x.pkg)) continue;
            Rec c = new Rec(); c.key = "app:" + x.pkg; c.pkg = x.pkg; c.title = Usage.label(ctx, x.pkg) + " is associated with above-typical drain while in use"; c.action = A_APP;
            c.conf = x.n >= 10 && x.ratio >= 1.8 && x.lo >= 1.4 * r.fit.on ? "medium" : "low";
            c.evidence = String.format(Locale.US, "Fitting all your apps together, time in this one (%d intervals, %.1f h) costs about %.1f %%/h of full charge (range %.1f–%.1f) versus %.1f %%/h for typical screen-on time (%.1f×). Statistical association, not proof the app is the cause.", x.n, x.hours, x.rate, x.lo, x.hi, r.fit.on, x.ratio);
            c.risk = imp.contains(x.pkg) ? "You marked this app important, so no restriction is suggested. Foreground-heavy apps (video, games, maps) naturally use more power."
                    : "Restricting background activity will not reduce drain while you are actively using the app. Foreground-heavy apps (video, games, maps) naturally use more power; brightness and refresh rate matter more.";
            r.recs.add(c); n++;
        }
    }

    private static String hm(long t) { return new java.text.SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(new Date(t)); }

    /** Before/after comparison of the metric a past recommendation targeted. Uncontrolled, so worded as evidence only. */
    private static void outcomes(Report r, Db db, long now) {
        Set<String> seen = new HashSet<>();
        for (Db.Rec x : db.recs()) {
            if (x.dec != 1 || !seen.add(x.k)) continue;
            List<Double> bef = new ArrayList<>(), aft = new ArrayList<>(); String what;
            if (x.k.equals("anom")) { what = "screen-off drain"; for (Run q : r.runs) (q.end < x.t ? bef : aft).add(q.rate); }
            else if (x.k.startsWith("app:")) { what = "drain while in use"; for (Iv v : r.ivs) if (x.pkg.equals(v.top) && !Double.isNaN(v.rateOn)) (v.end < x.t ? bef : aft).add(v.rateOn); }
            else { r.outcomes.add(x.title + " — no automatic outcome metric for this type of advice."); continue; }
            String t;
            if (bef.size() < 3 || aft.size() < 3) t = "not enough comparable data yet (" + bef.size() + " before, " + aft.size() + " after)";
            else {
                double b = Analytics.median(arr(bef)), a = Analytics.median(arr(aft)), q = a / b;
                t = String.format(Locale.US, "%s %.2f → %.2f %%/h (%d before, %d after): %s", what, b, a, bef.size(), aft.size(), q <= 0.85 ? "improved" : q >= 1.15 ? "got worse" : "no meaningful change");
            }
            r.outcomes.add(x.title + " — " + t + ". Not a controlled test; usage and conditions differ between periods.");
        }
    }

    // ---------- alerts ----------
    static void maybeAlert(Context ctx) {
        if (!P.b(ctx, "alerts", true)) return;
        long now = System.currentTimeMillis();
        if (now - P.l(ctx, "alertChk", 0) < 3 * H) return;
        P.put(ctx, "alertChk", now);
        Report r = build(ctx);
        if (r.anom == null || !r.anom.flag || now - P.l(ctx, "alertT", 0) < 12 * H) return;
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("alerts", "Drain alerts", NotificationManager.IMPORTANCE_DEFAULT));
        Intent i = new Intent(ctx, MainActivity.class).putExtra("tab", 3).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        String txt = String.format(Locale.US, "Screen-off drain %.1f %%/h vs your usual %.1f %%/h. Tap for the evidence.", r.anom.run.rate, r.anom.med);
        nm.notify(2, new Notification.Builder(ctx, "alerts").setSmallIcon(R.drawable.ic_stat).setContentTitle("Unusual standby drain").setContentText(txt).setStyle(new Notification.BigTextStyle().bigText(txt)).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(ctx, 2, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        P.put(ctx, "alertT", now);
        Db.get(ctx).event("alert", now, 0, txt);
    }
}
