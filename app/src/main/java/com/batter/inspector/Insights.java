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
    static final class Iv { long s0, end; double lvl = Double.NaN, tmp = Double.NaN, dtH, drop, rawDrop, var = 1.0 / 6, w = 1, on, rateOn = Double.NaN, br = Double.NaN, mob = Double.NaN; int hour, wk; String top; long topMs; Map<String, Long> apps; }
    static final class Run { long s0, end; double dtH, drop, rate; }
    /** Last night's screen-off stretch against the user's usual nights. */
    static final class Night { long s0, end; double hours, drop, rate, usual = Double.NaN; int n; }
    static final class AppA { String pkg; int n; double rate, lo, hi, ratio, hours; }
    /** Rolling-origin evaluation. mae[0..3] = flat rate / on-off split / + hour profile / + weekday profile. q = conformal 80% relative-error bound; cover = coverage of that bound on the held-out newest 30%. */
    static final class Backtest { int n; double[] mae = new double[4]; double mae3, bias, naive, skill, qLo = Double.NaN, qHi = Double.NaN, cover = Double.NaN, learnB, errEarly = Double.NaN, errLate = Double.NaN, alpha = 0.2, h0, half = 25, gm = 0.05, gam = 0.5, gain = Double.NaN; int nTest, nT; List<double[]> log = new ArrayList<>();
        /** Band scale for a forecast of h hours: relative error grows with horizon (calibrated on ~h0-hour forecasts). */
        double hs(double h) { return h0 > 0 ? Math.max(0.7, Math.min(2, Math.pow(h / h0, gam))) : 1; }
        /** Recency-weighted share of past errors under which a forecast of predH hours would still reach needH. NaN under 10 scored forecasts. */
        double prob(double predH, double needH) {
            int n = log.size(); if (nT < 10 || n < 10) return Double.NaN; double s = 0, z = 0, sc = hs(predH);
            for (int k = 0; k < n; k++) { double[] g = log.get(k); double er = (g[2] - g[1]) / g[1] * sc, w = Math.pow(0.5, (n - 1 - k) / half); z += w; if (predH * (1 + er) >= needH) s += w; }
            return s / z;
        } }
    static final class Net { boolean ok; String why; double offExtra, offLo, offHi, onExtra, onLo, onHi, mobileShare; }
    static final class Charger { int src, n; double refW, recentW, dropPct; boolean flag; }
    static final class Bright { boolean ok; String why; double slope, lo, hi, med, sd, hoursOn, savePerH; }
    static final class Audit { double ctrNoise = Double.NaN; int ctrN; double curRatio = Double.NaN; int curSessions; }
    static final class Ocv { double[] v = new double[51]; int[] n = new int[51]; int bins; double at(double lvl) { return v[(int) Math.max(0, Math.min(50, Math.round(lvl / 2)))]; } }
    static final class Health { double indexPct = Double.NaN; int n; double[] rulDays, rul80; boolean vsRated; double v1, v2; }
    static final class Ref { double eff; boolean ok; String verdict; }
    /** Does the phone's charge counter agree with an external meter? Energy into the battery (counter x mean voltage) over energy the meter saw leaving the charger = charging efficiency, which is physically 0.6-1.0. */
    static Ref refCheck(double counterMah, double avgV, double meterWh) {
        Ref r = new Ref(); if (!(counterMah > 0) || !(meterWh > 0)) { r.verdict = "Need a positive counter change and meter reading."; return r; }
        r.eff = counterMah * avgV / 1000 / meterWh;
        if (r.eff > 300 || r.eff < 0.003) r.verdict = String.format(Locale.US, "Off by about a factor of 1000 (implied efficiency %.3g): a mAh/µAh unit mix-up. Batter's unit rule should already correct this, so please report it.", r.eff);
        else if (r.eff > 1.05) r.verdict = String.format(Locale.US, "The counter claims %.0f%% of what the meter measured, which is impossible: it reads high (or the meter was started late).", r.eff * 100);
        else if (r.eff < 0.6) r.verdict = String.format(Locale.US, "Only %.0f%% reached the counter. Normal losses are 5–30%%, so the counter reads low, or the meter ran past the end of charging.", r.eff * 100);
        else { r.ok = true; r.verdict = String.format(Locale.US, "Consistent: %.0f%% of the meter's energy reached the battery, inside the normal 60–100%% range for charger, cable and heat losses.", r.eff * 100); }
        return r;
    }
    static final class Explain { double hours, obs, base, screen, bright, onOther, off; }
    static final class Suff { double need, d90, horizonH; int hour; boolean calibrated, impossible; }
    static final class Wear { double perDay, shareHighSoc, shareHeat; double days, fullHPerDay; }
    static final class Res { double mOhm, iqr, trend30 = Double.NaN; int n, days; }
    static final class Plan { int hour; double hours, mid, lo, hi; }
    static final class Trend { double pctPer30d; int n; double cycles; }
    static final class Rec { String key, pkg, title, evidence, conf, risk; int action; }
    static final class Eta { double h, lo, hi; String conf, basis, note; }
    static final class Anom { Run run; double med, z, floor, sr; int n; boolean flag; String state; }
    static final double FA_RUNS = 40; // false-alarm budget: on average >= 40 tested standby runs (~8 weeks) between false alerts
    static final class Habits { int n; double startLvl, endLvl, toFull; int hour = -1, hourShare, overnight, hot, longFull, n14; }

    static final class Report {
        Db.S last; long nSamples, since, now;
        List<Iv> ivs = new ArrayList<>(); List<Run> runs = new ArrayList<>();
        Analytics.Fit fit = new Analytics.Fit(); double[] f24 = new double[24]; double fallbackOn = 0.2; double hours;
        Analytics.Cap cap = new Analytics.Cap(); double rated = Double.NaN;
        Anom anom; Habits habits = new Habits(); List<AppA> apps = new ArrayList<>(); List<Rec> recs = new ArrayList<>();
        List<String> outcomes = new ArrayList<>(); String postUpdate; boolean postUpdateWindow;
        int gaps48; double gapHours48; double cov = 1; double onToday = Double.NaN; Db.Sess sess;
        double sinceDrop = Double.NaN, sinceHours = Double.NaN;
        int learnHave, learnNeed = 6; int runsHave, runsNeed = 8;
        double[][] boot = new double[0][]; double[][] fw = new double[2][24]; Backtest back; Bright bright; Res res; Analytics.Thermal therm; double chargeW = Double.NaN;
        boolean usingPrior; double priorShare; Net net; List<Charger> chargers = new ArrayList<>(); Analytics.Bocpd cp; double cpBefore, cpAfter; int cpRuns; long cpFrom, cpTo; List<String> cpCause = new ArrayList<>(); double hl = 10; double[] curve, sig, lf = {1, 1, 1, 1}; double cold = Double.NaN; List<String> shifts = new ArrayList<>(); List<String> leak = new ArrayList<>(); int streak; double[] mot; Night night; Extras.Dwell dw7, dw30; List<Extras.Nat> nat = new ArrayList<>(); List<double[]> days = new ArrayList<>(); Extras.Types types; Audit audit; Ocv ocv; Health health; Wear wear; Plan plan; Trend trend; double cycles; int daysOfData;

        /** Hours remaining from this level using the user's own rates and daily screen rhythm; null while still learning. */
        /** Chance (0-1) of still being above 10% after needH hours, from this phone's own forecast errors; NaN while it has too few. */
        double chance(double needH) { if (last == null || last.lvl <= 10 || back == null) return Double.NaN; Eta e = eta(last.lvl - 10); return e == null ? Double.NaN : back.prob(e.h, needH); }
        Eta eta(double level) {
            if (Double.isNaN(fit.on) || Double.isNaN(fit.off)) return null;
            Calendar c = Calendar.getInstance(); int hr = c.get(Calendar.HOUR_OF_DAY), mi = c.get(Calendar.MINUTE), dow = c.get(Calendar.DAY_OF_WEEK);
            Eta e = new Eta(); e.h = Analytics.runtime(level, fit.on, fit.off, fw, fallbackOn, dow, hr, mi, 1); if (back != null && back.nT >= 10) e.h *= 1 + back.learnB;
            if (hours < learnNeed) { e.basis = "typical"; e.conf = "low"; e.lo = Math.min(e.h, Analytics.runtime(level, fit.on, fit.off, fw, fallbackOn, dow, hr, mi, 1.4)); e.hi = Math.max(e.h, Analytics.runtime(level, fit.on, fit.off, fw, fallbackOn, dow, hr, mi, 0.7)); return e; }
            e.basis = "bootstrap"; boolean conf = back != null && !Double.isNaN(back.qHi) && back.nT >= 10;
            if (conf) { // split-conformal band on hours-to-empty, calibrated on this phone's own past time-to-drain forecasts (signed, so skew is kept)
                e.basis = "conformal"; double hs = back.hs(e.h); e.lo = e.h * (1 + Math.max(back.qLo * hs, -0.6)); e.hi = e.h * (1 + Math.min(back.qHi * hs, 1.5));
            } else if (boot.length >= 20) { // 10th..90th percentile of runtimes over day-block bootstrap fits
                double[] t = new double[boot.length];
                for (int i = 0; i < t.length; i++) t[i] = Analytics.runtime(level, boot[i][0], boot[i][1], fw, fallbackOn, dow, hr, mi, 1);
                e.lo = Analytics.quantile(t, 0.1); e.hi = Analytics.quantile(t, 0.9);
            } else { double u = hours < 12 ? 0.5 : 0.3; e.lo = Analytics.runtime(level, fit.on, fit.off, fw, fallbackOn, dow, hr, mi, 1 + u); e.hi = Analytics.runtime(level, fit.on, fit.off, fw, fallbackOn, dow, hr, mi, 1 - u); }
            e.lo = Math.min(e.lo, e.h); e.hi = Math.max(e.hi, e.h);
            double w = (e.hi - e.lo) / Math.max(e.h, 1e-9);
            e.conf = hours < 12 || (boot.length < 20 && !conf) ? "low" : w < 0.25 ? "high" : w < 0.5 ? "medium" : "low";
            if (cov < 0.75) { // monitoring was paused for a good part of the last 3 days: say so and widen the band
                boolean bad = cov < 0.5; e.lo *= bad ? 0.7 : 0.85; e.hi *= bad ? 1.4 : 1.2; e.conf = bad || !"high".equals(e.conf) ? "low" : "medium";
                e.note = String.format(Locale.US, "rougher: Batter was paused for %.0f%% of the last 3 days", (1 - cov) * 100);
            }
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

    /** A gap between samples normally ends an interval after 100 min. When Android's usage events supplied the screen-on time across it, a gap up to 6 h (Doze, an OEM freezing Batter) still carries usable drain. */
    static final long GAP_MIN = 100 * 60000L, GAP_LONG = 360 * 60000L;
    static long maxGap(Db.S b) { return b.on != Db.NA ? GAP_LONG : GAP_MIN; }

    static List<Iv> intervals(List<Db.S> ss, double cap, Units u) { return intervals(ss, cap, u, null, 255); }

    /**
     * Continuous unplugged chains are run through the model-driven Kalman/RTS smoother (needs a prior rate fit), which turns integer levels into
     * sub-percent levels with a per-sample variance. Interval drops come from that; the variance becomes the interval's regression weight.
     */
    private static double[][] smoothLevels(List<Db.S> ss, double cap, Units u, Analytics.Fit prior, double[] audit) {
        int n = ss.size(); double[][] out = {new double[n], new double[n]}; Arrays.fill(out[0], Double.NaN); Arrays.fill(out[1], Double.NaN);
        if (prior == null || Double.isNaN(prior.on) || Double.isNaN(prior.off)) return out;
        List<int[]> segs = new ArrayList<>(); int i = 0;
        while (i < n) {
            if (ss.get(i).plug != 0) { i++; continue; }
            int j = i + 1;
            while (j < n) { Db.S a = ss.get(j - 1), b = ss.get(j); if (b.plug != 0 || b.boot != a.boot || b.el < a.el || b.el - a.el > 100 * 60000L || b.dt == Db.NA || b.dt != b.el - a.el) break; j++; }
            if (j - i >= 2) segs.add(new int[]{i, j}); i = j;
        }
        // pass A: level-only smoothing; compare the charge counter against it to learn this phone's counter noise (adaptive measurement variance)
        List<Double> cr = new ArrayList<>(), cs = new ArrayList<>(), cv = new ArrayList<>(); double[][][] pa = new double[segs.size()][][]; double[][] dts = new double[segs.size()][], rts = new double[segs.size()][], lvs = new double[segs.size()][], cts = new double[segs.size()][];
        for (int q = 0; q < segs.size(); q++) {
            int a0 = segs.get(q)[0], m = segs.get(q)[1] - a0; double[] dt = new double[m], rate = new double[m], lv = new double[m], ct = new double[m], none = new double[m]; Arrays.fill(none, Double.NaN);
            for (int k = 0; k < m; k++) {
                Db.S b = ss.get(a0 + k); lv[k] = b.lvl; double c = u.mAh(b.chg), pc = Double.isNaN(c) || Double.isNaN(cap) ? Double.NaN : c / cap * 100; ct[k] = !Double.isNaN(pc) && Math.abs(pc - b.lvl) <= 2.5 ? pc : Double.NaN;
                if (k > 0) { Db.S a = ss.get(a0 + k - 1); dt[k] = b.dt / 3.6e6; double f = b.on != Db.NA ? Math.min(1, b.on / (double) b.dt) : (a.scr + b.scr) / 2.0; rate[k] = f * prior.on + (1 - f) * prior.off; }
            }
            dts[q] = dt; rts[q] = rate; lvs[q] = lv; cts[q] = ct; pa[q] = Analytics.smooth(dt, rate, lv, none, 0.25);
            for (int k = 0; k < m; k++) if (!Double.isNaN(ct[k])) { cr.add(ct[k]); cs.add(pa[q][0][k]); cv.add(pa[q][1][k]); }
        }
        double rc = cr.size() >= 20 ? Analytics.counterNoise(arr(cr), arr(cs), arr(cv)) : Double.NaN;
        if (audit != null) { audit[0] = rc; audit[1] = cr.size(); }
        double Rc = Double.isNaN(rc) ? 0.09 : rc;
        for (int q = 0; q < segs.size(); q++) {
            double[][] sm = Analytics.smooth(dts[q], rts[q], lvs[q], cts[q], 0.25, Rc); int a0 = segs.get(q)[0];
            for (int k = 0; k < sm[0].length; k++) { out[0][a0 + k] = sm[0][k]; out[1][a0 + k] = sm[1][k]; }
        }
        return out;
    }

    static List<Iv> intervals(List<Db.S> ss, double cap, Units u, Analytics.Fit prior, double brMax) { return intervals(ss, cap, u, prior, brMax, null); }
    static List<Iv> intervals(List<Db.S> ss, double cap, Units u, Analytics.Fit prior, double brMax, double[] audit) {
        List<Iv> out = new ArrayList<>(); double[][] sm = smoothLevels(ss, cap, u, prior, audit);
        Db.S an = null, prev = null; int ai = 0; double accOn = 0, brSum = 0, mobSum = 0; int brN = 0, mobN = 0; boolean onOk = true, plug = false, ctx = true; HashMap<String, Long> top = new HashMap<>(), tot = new HashMap<>();
        for (int bi = 0; bi < ss.size(); bi++) {
            Db.S b = ss.get(bi);
            if (prev == null || b.boot != prev.boot || b.el < prev.el || b.el - prev.el > maxGap(b)) { an = b; ai = bi; prev = b; accOn = 0; brSum = 0; brN = 0; mobSum = 0; mobN = 0; onOk = true; ctx = true; plug = b.plug != 0; top.clear(); tot.clear(); continue; }
            boolean adj = b.dt != Db.NA && b.dt == b.el - prev.el;
            if (!adj) ctx = false; // a (removed) diagnostic row sat in between: its screen context is unknown, so don't guess it
            if (b.on != Db.NA && adj) accOn += b.on; else onOk = false;
            if (adj && b.scr == 1 && b.br != Db.NA) { brSum += b.br; brN++; }
            if (adj && b.net != Db.NA) { mobSum += b.net == 2 ? 1 : 0; mobN++; }
            if (adj && b.top != null && b.topMs != Db.NA) top.merge(b.top, b.topMs, Long::sum);
            if (adj && b.apps != null) for (Map.Entry<String, Long> x : b.apps.entrySet()) tot.merge(x.getKey(), x.getValue(), Long::sum);
            plug |= b.plug != 0; prev = b;
            long span = b.el - an.el;
            if (span < 10 * 60000L) continue; // long enough to carry attribution evidence (8 min) even at Reliable-mode cadence
            boolean longIv = span > 110 * 60000L; // only with screen-on time known for every part of it
            if (!plug && ctx && span <= (onOk ? GAP_LONG : 110 * 60000L) + 10 * 60000L) {
                double dtH = span / 3.6e6, raw = an.lvl - b.lvl; boolean sOk = !Double.isNaN(sm[0][ai]) && !Double.isNaN(sm[0][bi]);
                double drop = sOk ? sm[0][ai] - sm[0][bi] : fine(an, cap, u) - fine(b, cap, u), var = sOk ? sm[1][ai] + sm[1][bi] : 2.0 / 12;
                double expd0 = prior == null || Double.isNaN(prior.on) || Double.isNaN(prior.off) ? 0 : dtH * ((onOk ? Math.max(0, Math.min(1, accOn / span)) : (an.scr + b.scr) / 2.0) * prior.on + (1 - (onOk ? Math.max(0, Math.min(1, accOn / span)) : (an.scr + b.scr) / 2.0)) * prior.off);
                boolean plausible = !longIv || (onOk && drop / dtH <= 40 && (expd0 == 0 || (drop >= 0.4 * expd0 && drop <= 2.5 * expd0 + 2))); // a long gap may hide a charge: keep it only if the drop looks like ordinary use
                if (raw >= 0 && drop > -0.5 && drop / dtH <= 80 && plausible) {
                    drop = Math.max(0, drop);
                    Iv v = new Iv(); v.s0 = an.wall; v.end = b.wall; v.lvl = an.lvl; if (an.temp != Db.NA && b.temp != Db.NA) v.tmp = (an.temp + b.temp) / 20.0; v.dtH = dtH; v.drop = drop; v.rawDrop = raw; v.var = var;
                    v.on = onOk ? Math.max(0, Math.min(1, accOn / span)) : (an.scr + b.scr) / 2.0;
                    // weight = 1/Var(drop): quantisation variance + model-misfit variance from the *expected* drop. (Using the observed drop would bias rates downward.)
                    double expd = prior == null || Double.isNaN(prior.on) || Double.isNaN(prior.off) ? 0 : dtH * (v.on * prior.on + (1 - v.on) * prior.off);
                    v.w = 1 / (var + Math.pow((longIv ? 0.5 : 0.25) * expd, 2) + 0.02);
                    if (brN > 0) v.br = Math.min(1, brSum / brN / brMax);
                    if (mobN > 0) v.mob = mobSum / mobN;
                    Calendar c = Calendar.getInstance(); c.setTimeInMillis(b.wall); v.hour = c.get(Calendar.HOUR_OF_DAY); int dw = c.get(Calendar.DAY_OF_WEEK); v.wk = dw == Calendar.SATURDAY || dw == Calendar.SUNDAY ? 1 : 0;
                    if (onOk) v.apps = new HashMap<>(tot);
                    for (Map.Entry<String, Long> x : top.entrySet()) if (v.top == null || x.getValue() > v.topMs) { v.top = x.getKey(); v.topMs = x.getValue(); }
                    if (v.top != null && !(onOk && v.topMs >= 0.7 * accOn && v.topMs >= 8 * 60000L)) v.top = null; // only when one app clearly dominated screen time
                    out.add(v);
                }
            }
            an = b; ai = bi; accOn = 0; brSum = 0; brN = 0; mobSum = 0; mobN = 0; onOk = true; ctx = true; plug = b.plug != 0; top.clear(); tot.clear();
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
    static Report analyze(long now, List<Db.S> ss, Units u, long osEpoch) { return analyze(now, ss, u, osEpoch, 255); }
    static Report analyze(long now, List<Db.S> ss, Units u, long osEpoch, double brMax) {
        Report r = new Report(); r.now = now;
        List<Double> cg = new ArrayList<>();
        for (Db.S s : ss) { double c = u.mAh(s.chg); if (!Double.isNaN(c) && s.lvl >= 20) cg.add(c * 100 / s.lvl); }
        double capGuess = cg.size() >= 5 ? Analytics.median(arr(cg)) : Double.NaN;
        if (capGuess < 1500 || capGuess > 12000) capGuess = Double.NaN; // a phone battery is never outside this: the counter is in the wrong unit or scale, so do not trust it
        r.ivs = intervals(ss, capGuess, u, null, brMax);
        Analytics.Fit f0 = fitOf(r.ivs, now, false);
        double[] au = new double[2];
        if (!Double.isNaN(f0.on) && !Double.isNaN(f0.off)) { r.ivs = intervals(ss, capGuess, u, f0, brMax, au); r.audit = new Audit(); r.audit.ctrNoise = au[0]; r.audit.ctrN = (int) au[1]; } // pass 2: model-driven smoothed levels + variance weights

        // ----- rates by context: exponentially forgetting model over the last 45 days -----
        chooseHL(r.ivs); r.hl = HL;
        Model md = modelAt(r.ivs, now); r.fit = shrink(md.fit, Double.isNaN(capGuess) ? 4500 : capGuess, r);  r.fallbackOn = md.fb; r.fw = md.fw; r.f24 = md.f24;
        double tot = 0; for (Iv v : r.ivs) if (v.end >= now - 14 * DAY) tot += v.dtH;
        r.hours = tot; r.learnHave = (int) Math.min(r.learnNeed, tot); r.daysOfData = md.blk.length == 0 ? 0 : Arrays.stream(md.blk).max().getAsInt() + 1;
        r.boot = Analytics.bootstrap(md.d, md.on, md.off, md.w, md.blk, 80, 7);
        for (Iv v : r.ivs) if (v.on >= 0.5 && v.dtH * v.on > 0.05) v.rateOn = Math.max(0, (v.drop - (Double.isNaN(r.fit.off) ? 0 : r.fit.off) * v.dtH * (1 - v.on)) / (v.dtH * v.on));
        r.bright = bright(r.ivs, now); r.net = network(r.ivs, now);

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

        if (r.runs.size() >= 10) {
            int from = Math.max(0, r.runs.size() - 60); double[] lg = new double[r.runs.size() - from]; for (int i = from; i < r.runs.size(); i++) lg[i - from] = Math.log(Math.max(0.02, r.runs.get(i).rate));
            r.cp = Analytics.bocpdBest(lg, new double[]{0.003, 0.01, 0.04}, 8, 80);
            if (r.cp.pRecent >= 0.8 && r.cp.start >= 3 && lg.length - r.cp.start >= 2) {
                int k0 = from + r.cp.start; r.cpFrom = r.runs.get(k0 - 1).s0; r.cpTo = r.runs.get(k0).end;
                double[] be = Arrays.copyOfRange(lg, 0, r.cp.start), af = Arrays.copyOfRange(lg, r.cp.start, lg.length);
                r.cpBefore = Math.exp(Analytics.median(be)); r.cpAfter = Math.exp(Analytics.median(af)); r.cpRuns = af.length;
            }
        }
        r.night = night(r.runs, now);
        r.lf = Extras.levelFactors(r.ivs, r.fit); r.cold = Extras.coldFactor(r.ivs, r.fit); Analytics.LF = r.lf;
        r.back = backtest(r.ivs, 3); if (r.back != null) timeCalib(r.ivs, r.back);
        r.apps = appRates(r.ivs, now, r.fit.on);
        return r;
    }

    /** The latest long screen-off run that overlaps 23:00-07:00 and ended within 20 h, against the median rate of the earlier nights. */
    static Night night(List<Run> runs, long now) {
        List<Run> ns = new ArrayList<>();
        for (Run x : runs) {
            if (x.dtH < 4) continue;
            Calendar c = Calendar.getInstance(); c.setTimeInMillis((x.s0 + x.end) / 2); int h = c.get(Calendar.HOUR_OF_DAY);
            if (h >= 23 || h < 7) ns.add(x);
        }
        if (ns.isEmpty()) return null;
        Run l = ns.get(ns.size() - 1); if (now - l.end > 20 * H) return null;
        Night n = new Night(); n.s0 = l.s0; n.end = l.end; n.hours = l.dtH; n.drop = l.drop; n.rate = l.rate; n.n = ns.size() - 1;
        if (n.n >= 3) { double[] a = new double[n.n]; for (int i = 0; i < n.n; i++) a[i] = ns.get(i).rate; n.usual = Analytics.median(a); }
        return n;
    }

    
    /** Everything the forecast needs, learned from intervals ending at or before t0 with exponential forgetting (half-life 10 days): the model tracks drift (OS updates, new habits) instead of averaging over a fixed window. */
    static final class Model { Analytics.Fit fit = new Analytics.Fit(); double[][] fw = new double[2][24]; double[] f24 = new double[24]; double fb = 0.2, hours; double[] d, on, off, w; int[] blk; List<Iv> used = new ArrayList<>(); }
    static Model modelAt(List<Iv> ivs, long t0) {
        Model m = new Model(); double tOn = 0, wsum = 0;
        for (Iv v : ivs) if (v.end <= t0 && v.end > t0 - 45 * DAY) { m.used.add(v); m.hours += v.dtH; tOn += v.on * v.dtH; wsum += v.w; }
        int n = m.used.size(); m.d = new double[n]; m.on = new double[n]; m.off = new double[n]; m.w = new double[n];
        for (int i = 0; i < n; i++) { Iv v = m.used.get(i); m.d[i] = v.drop; m.on[i] = v.dtH * v.on; m.off[i] = v.dtH * (1 - v.on); m.w[i] = v.w * n / Math.max(wsum, 1e-9) * Math.pow(0.5, (t0 - v.end) / (HL * DAY)); }
        m.fit = Analytics.fit(m.d, m.on, m.off, m.w); m.fb = m.hours > 0 ? tOn / m.hours : 0.2; m.blk = dayBlocks(m.used);
        double[][] pr = profiles(m.used, m.fb, t0); m.fw = new double[][]{pr[0], pr[1]}; m.f24 = pr[2]; return m;
    }

    /**
     * Cold start: Bayesian shrinkage toward a typical phone scaled to this battery (about 650 mA screen-on, 25 mA standby) with prior weight of 3 hours per context,
     * so day one has an estimate and the prior fades as real hours accumulate (<10% after ~30 h).
     */
    static Analytics.Fit shrink(Analytics.Fit f, double capMah, Report r) {
        final double K = 3, pOn = 650 / capMah * 100, pOff = 25 / capMah * 100; Analytics.Fit o = new Analytics.Fit(); o.n = f.n; o.hOn = f.hOn; o.hOff = f.hOff;
        double hOn = Double.isNaN(f.on) ? 0 : f.hOn, hOff = Double.isNaN(f.off) ? 0 : f.hOff;
        o.on = (K * pOn + hOn * (Double.isNaN(f.on) ? 0 : f.on)) / (K + hOn); o.off = (K * pOff + hOff * (Double.isNaN(f.off) ? 0 : f.off)) / (K + hOff);
        r.priorShare = Math.max(K / (K + hOn), K / (K + hOff)); r.usingPrior = r.priorShare > 0.25; return o;
    }

    private static Analytics.Fit fitOf(List<Iv> ivs, long now, boolean weighted) {
        List<Double> d = new ArrayList<>(), on = new ArrayList<>(), off = new ArrayList<>();
        for (Iv v : ivs) if (v.end >= now - 14 * DAY) { d.add(v.drop); on.add(v.dtH * v.on); off.add(v.dtH * (1 - v.on)); }
        return Analytics.fit(arr(d), arr(on), arr(off));
    }

    /** Dense day index (0..m-1) per interval, so bootstrap resamples whole days (neighbouring intervals are not independent). */
    static int[] dayBlocks(List<Iv> ivs) {
        TreeSet<Long> days = new TreeSet<>(); for (Iv v : ivs) days.add(v.end / DAY);
        int[] b = new int[ivs.size()]; for (int i = 0; i < b.length; i++) b[i] = days.headSet(ivs.get(i).end / DAY).size(); return b;
    }

    /**
     * Screen-on fraction by hour of day for weekdays [0], weekends [1] and pooled [2]. Empirical-Bayes shrinkage: a weekday/weekend hour
     * is pooled-profile plus K = 2 pseudo-hours, so sparse cells borrow from the pooled value instead of trusting a few observations.
     */
    static double[][] profiles(List<Iv> ivs, double fallback) { return profiles(ivs, fallback, 0); }
    static double[][] profiles(List<Iv> ivs, double fallback, long t0) {
        double[][] on = new double[3][24], t = new double[3][24];
        for (Iv v : ivs) {
            double dc = t0 == 0 ? 1 : Math.pow(0.5, Math.max(0, t0 - v.end) / (HL * DAY));
            if (v.dtH <= 1.0 || v.end <= v.s0) { for (int k : new int[]{v.wk, 2}) { on[k][v.hour] += v.on * v.dtH * dc; t[k][v.hour] += v.dtH * dc; } continue; }
            Calendar cal = Calendar.getInstance(); // long (gap-spanning) interval: share its hours across the clock hours it covers, assuming the same on-fraction throughout
            for (long a = v.s0; a < v.end; ) {
                cal.setTimeInMillis(a); int h = cal.get(Calendar.HOUR_OF_DAY), dw = cal.get(Calendar.DAY_OF_WEEK), wkk = dw == Calendar.SATURDAY || dw == Calendar.SUNDAY ? 1 : 0;
                cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0); cal.add(Calendar.HOUR_OF_DAY, 1);
                long b = Math.min(v.end, cal.getTimeInMillis()); double part = v.dtH * (b - a) / (double) (v.end - v.s0);
                for (int k : new int[]{wkk, 2}) { on[k][h] += v.on * part * dc; t[k][h] += part * dc; }
                a = b;
            }
        }
        double[][] f = new double[3][24];
        for (int h = 0; h < 24; h++) {
            f[2][h] = t[2][h] >= 1 ? on[2][h] / t[2][h] : Double.NaN;
            double base = Double.isNaN(f[2][h]) ? fallback : f[2][h];
            for (int k = 0; k < 2; k++) f[k][h] = t[k][h] <= 0 && Double.isNaN(f[2][h]) ? Double.NaN : (on[k][h] + 2 * base) / (t[k][h] + 2);
        }
        return f;
    }

    /**
     * Rolling-origin backtest over ~H-hour windows of adjacent intervals: fit on strictly earlier data, predict the window's drop, compare with the
     * observed integer-level drop. Four nested models (flat / on-off / +hour / +weekday) give an ablation. The newest 30% of windows are held out from
     * the split-conformal calibration of the 80% bound, so the reported coverage is out-of-sample.
     */
    static Backtest backtest(List<Iv> ivs, double H) {
        List<double[]> rows = new ArrayList<>(); int i = 0;
        while (i < ivs.size()) {
            int j = i; double h = 0, act = 0; while (j < ivs.size() && h < H && (j == i || ivs.get(j).s0 == ivs.get(j - 1).end)) { h += ivs.get(j).dtH; act += ivs.get(j).rawDrop; j++; }
            if (h >= 0.8 * H) {
                long t0 = ivs.get(i).s0; Model mm = modelAt(ivs, t0); double pd = 0, tT = mm.hours; for (Iv v : mm.used) pd += v.drop;
                if (tT >= 12) {
                    Analytics.Fit f = mm.fit;
                    if (!Double.isNaN(f.on) && !Double.isNaN(f.off)) {
                        double[][] pr = {mm.fw[0], mm.fw[1], mm.f24}; double tOn = mm.fb * tT; double[] p = new double[4];
                        p[0] = pd / tT * h;
                        for (int k = i; k < j; k++) {
                            Iv v = ivs.get(k); double fg = tOn / tT, fh = Double.isNaN(pr[2][v.hour]) ? fg : pr[2][v.hour], fw = Double.isNaN(pr[v.wk][v.hour]) ? fg : pr[v.wk][v.hour];
                            p[1] += v.dtH * (fg * f.on + (1 - fg) * f.off); p[2] += v.dtH * (fh * f.on + (1 - fh) * f.off); p[3] += v.dtH * (fw * f.on + (1 - fw) * f.off);
                        }
                        rows.add(new double[]{act, p[0], p[1], p[2], p[3]});
                    }
                }
            }
            i = Math.max(j, i + 1);
        }
        if (rows.size() < 5) return null;
        Backtest b = new Backtest(); b.n = rows.size();
        for (double[] r : rows) for (int m = 0; m < 4; m++) b.mae[m] += Math.abs(r[1 + m] - r[0]) / b.n;
        for (double[] r : rows) b.bias += (r[4] - r[0]) / b.n;
        b.mae3 = b.mae[3]; b.naive = b.mae[0]; b.skill = b.naive > 1e-9 ? 1 - b.mae3 / b.naive : 0;
        return b;
    }

    /**
     * Conformal calibration of the quantity the app shows: hours to burn D = 15 points. For origins >= 3 h apart: predict with a model fitted on strictly earlier
     * data, measure the real time, and keep the signed relative error. 10%/90% conformal quantiles of those errors form the 80% band; the newest 30% of
     * origins are held out to measure real (out-of-sample) coverage.
     */
    /** Forecast memory (days) chosen from the data: the candidate with the smallest mean relative miss on this phone's own past "time to lose 15 points" forecasts. */
    static volatile double HL = 10;
    static double chooseHL(List<Iv> ivs) {
        double best = 10, bs = Double.MAX_VALUE;
        for (double h : new double[]{5, 10, 20, 60}) {
            HL = h; List<double[]> f = rawForecasts(ivs); if (f.size() < 12) { HL = 10; return 10; }
            double s = 0; for (double[] x : f) s += Math.abs(x[2] - x[1]) / x[1]; s /= f.size(); if (s < bs - 1e-9 || (Math.abs(s - bs) <= 1e-9 && h == 10)) { bs = s; best = h; }
        }
        HL = best; return best;
    }
    /** {origin, forecast hours to lose 15 points, actual hours} for origins at least 3 h apart, from the model as it stood at each origin. */
    static List<double[]> rawForecasts(List<Iv> ivs) {
        final double D = 15; List<double[]> out = new ArrayList<>(); long lastOrigin = 0;
        for (int i = 0; i < ivs.size(); i++) {
            Iv o = ivs.get(i); if (o.s0 < lastOrigin + 3 * 3600000L) continue;
            double cum = 0, hrs = 0, act = Double.NaN; int j = i;
            for (; j < ivs.size() && (j == i || ivs.get(j).s0 == ivs.get(j - 1).end) && hrs < 24; j++) {
                Iv v = ivs.get(j); if (cum + v.rawDrop >= D) { act = hrs + v.dtH * (D - cum) / Math.max(v.rawDrop, 1e-9); break; } cum += v.rawDrop; hrs += v.dtH;
            }
            if (Double.isNaN(act)) continue;
            Model mm = modelAt(ivs, o.s0); if (mm.hours < 12) continue; Analytics.Fit f = mm.fit; if (Double.isNaN(f.on) || Double.isNaN(f.off)) continue;
            Calendar c = Calendar.getInstance(); c.setTimeInMillis(o.s0); double tOn = mm.fb * mm.hours, tT = mm.hours;
            double pred = Analytics.runtime(D, f.on, f.off, new double[][]{mm.fw[0], mm.fw[1]}, tOn / tT, c.get(Calendar.DAY_OF_WEEK), c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), 1);
            out.add(new double[]{o.s0, pred, act}); lastOrigin = o.s0;
        }
        return out;
    }
    /**
     * Scores every forecast, learning online. The bias is a scalar Kalman filter: gain = (P+Q)/(P+Q+R), with the measurement noise R and the process noise Q both estimated from the
     * innovations (covariance matching), so it reacts fast when forecasts drift and settles when they are steady. The error band is a recency-weighted adaptive-conformal band whose memory
     * (half-life) and step size are picked by the lowest interval score on this phone's own history. The band's growth with horizon is fitted too.
     */
    static void timeCalib(List<Iv> ivs, Backtest out) {
        List<double[]> raw = rawForecasts(ivs); List<Double> errs = new ArrayList<>(); double b = 0, P = 0.25, R = 0.1, Q = 0.002;
        for (double[] x : raw) {
            double pred = x[1], act = x[2], pc = pred * (1 + b), er = (act - pc) / pc; errs.add(er); out.log.add(new double[]{x[0], pc, act, 0});
            double z = (act - pred) / pred, in = z - b, S = P + Q + R, K = (P + Q) / S; // z measures the bias directly
            b = Math.max(-0.4, Math.min(0.6, b + K * in)); P = (1 - K) * (P + Q); R = Math.max(0.005, 0.9 * R + 0.1 * in * in); Q = Math.max(1e-4, Math.min(0.05, 0.9 * Q + 0.1 * Math.max(1e-4, in * in - P - R))); out.gain = K;
        }
        int n = errs.size(); out.nT = n; out.learnB = b; if (n < 10) return;
        double[] e = arr(errs), neg = new double[n]; for (int k = 0; k < n; k++) neg[k] = -e[k];
        double[] best = null; double bh = 25, bg = 0.05;
        for (double hl : new double[]{10, 25, 60, 1e9}) for (double gm : new double[]{0.01, 0.05, 0.1}) { double[] s = band(e, neg, hl, gm, null); if (s != null && (best == null || s[0] < best[0] - 1e-12)) { best = s; bh = hl; bg = gm; } }
        double[] fin = band(e, neg, bh, bg, out.log); if (fin == null) return;
        double al = fin[1]; out.half = bh; out.gm = bg; out.alpha = al; double t = Math.max(0.01, Math.min(0.45, al / 2)), w[] = weights(n, bh);
        out.qHi = Analytics.wquantile(e, w, 1 - t); out.qLo = -Analytics.wquantile(neg, w, 1 - t);
        double[] acts = new double[n]; for (int k = 0; k < n; k++) acts[k] = out.log.get(k)[2]; out.h0 = Analytics.median(acts);
        if (n >= 20) { // horizon exponent: slope of log|miss| on log(forecast / typical), shrunk to 0.5 (a random walk) with 40 pseudo-observations
            double mx = 0, my = 0; double[] lx = new double[n], ly = new double[n]; for (int k = 0; k < n; k++) { lx[k] = Math.log(out.log.get(k)[1] / out.h0); ly[k] = Math.log(Math.abs(e[k]) + 0.03); mx += lx[k] / n; my += ly[k] / n; }
            double sxy = 0, sxx = 0; for (int k = 0; k < n; k++) { sxy += (lx[k] - mx) * (ly[k] - my); sxx += (lx[k] - mx) * (lx[k] - mx); }
            if (sxx > 1e-6) out.gam = Math.max(0.2, Math.min(0.9, 0.5 + (sxy / sxx - 0.5) * n / (n + 40.0)));
        }
        out.nTest = (int) fin[3]; if (out.nTest >= 3) out.cover = fin[2] / out.nTest;
        int h = n / 2; double a = 0, c2 = 0; for (int k = 0; k < h; k++) a += Math.abs(e[k]) / h; for (int k = h; k < n; k++) c2 += Math.abs(e[k]) / (n - h);
        out.errEarly = a; out.errLate = c2;
    }
    static double[] weights(int n, double half) { double[] w = new double[n]; for (int k = 0; k < n; k++) w[k] = Math.pow(0.5, (n - 1 - k) / half); return w; }
    /** Sequential adaptive-conformal run from the 11th error on: {mean interval score, final alpha, hits, tested}. Fills log[k][3] with 1/0 when given. */
    static double[] band(double[] e, double[] neg, double half, double gamma, List<double[]> log) {
        int n = e.length; double al = 0.2, sc = 0; int hit = 0, tested = 0;
        for (int k = 10; k < n; k++) {
            double t = Math.max(0.01, Math.min(0.45, al / 2)), w[] = weights(k, half), hi = Analytics.wquantile(Arrays.copyOf(e, k), w, 1 - t), lo = -Analytics.wquantile(Arrays.copyOf(neg, k), w, 1 - t);
            boolean in = e[k] <= hi && e[k] >= lo; tested++; if (in) hit++; if (log != null) log.get(k)[3] = in ? 1 : 0;
            sc += (hi - lo) + 10 * (Math.max(0, lo - e[k]) + Math.max(0, e[k] - hi)); al = Math.max(0.02, Math.min(0.6, al + gamma * (0.2 - (in ? 0 : 1))));
        }
        return tested < 3 ? null : new double[]{sc / tested, al, hit, tested};
    }

    /** Does mobile data cost extra? drain = (off + offM*mob)*h_off + (on + onM*mob)*h_on, non-negative, day-block bootstrap; reported only when mobile and non-mobile time are both well represented and the range clears zero. */
    static Net network(List<Iv> ivs, long now) {
        List<Iv> use = new ArrayList<>(); for (Iv v : ivs) if (v.end >= now - 30 * DAY && !Double.isNaN(v.mob)) use.add(v);
        Net o = new Net(); double hM = 0, hN = 0; for (Iv v : use) { hM += v.mob * v.dtH; hN += (1 - v.mob) * v.dtH; } o.mobileShare = hM + hN > 0 ? hM / (hM + hN) : 0;
        int[] day = dayBlocks(use); int days = day.length == 0 ? 0 : Arrays.stream(day).max().getAsInt() + 1;
        if (hM < 6 || hN < 6 || days < 3) { o.why = String.format(Locale.US, "Needs about 6 h each on mobile data and off it, over 3+ days (have %.1f h and %.1f h).", hM, hN); return o; }
        int n = use.size(); double[][] cols = new double[4][n]; double[] y = new double[n], w = new double[n]; double ws = 0; for (Iv v : use) ws += v.w;
        for (int k = 0; k < n; k++) { Iv v = use.get(k); y[k] = v.drop; cols[0][k] = v.dtH * (1 - v.on); cols[1][k] = v.dtH * v.on; cols[2][k] = v.dtH * (1 - v.on) * v.mob; cols[3][k] = v.dtH * v.on * v.mob; w[k] = v.w * n / ws; }
        double[] lam = new double[4]; for (int j = 2; j < 4; j++) { double c2 = 0; for (int k = 0; k < n; k++) c2 += w[k] * cols[j][k] * cols[j][k]; lam[j] = 0.02 * c2; }
        double[] x = Analytics.nnls(cols, y, w, lam, 200); o.offExtra = x[2]; o.onExtra = x[3];
        double[][] bs = Analytics.bootNnls(cols, y, lam, day, 60, 17); if (bs.length < 20) { o.why = "Not enough separate days yet."; return o; }
        double[] a = new double[bs.length], b = new double[bs.length]; for (int k = 0; k < a.length; k++) { a[k] = bs[k][2]; b[k] = bs[k][3]; }
        o.offLo = Analytics.quantile(a, 0.1); o.offHi = Analytics.quantile(a, 0.9); o.onLo = Analytics.quantile(b, 0.1); o.onHi = Analytics.quantile(b, 0.9);
        o.ok = o.offLo > 0.05 || o.onLo > 0.5; if (!o.ok) o.why = String.format(Locale.US, "No reliable mobile-data effect found yet (standby +%.2f…%.2f, screen-on +%.1f…%.1f %%/h).", o.offLo, o.offHi, o.onLo, o.onHi); return o;
    }

    /** Charger/cable health: median charging power in the 30-70% window per session and plug type; flags when the latest 3 sessions deliver >= 15% less than the earlier median (cool battery only, so thermal throttling is not mistaken for a bad charger). */
    static List<Charger> chargerCheck(List<Db.S> all, Units u) {
        TreeMap<Integer, List<Double>> bySrc = new TreeMap<>(); int i = 0;
        while (i < all.size()) {
            Db.S s0 = all.get(i); if (s0.plug == 0) { i++; continue; }
            int j = i + 1; List<Double> pw = new ArrayList<>(); double hot = 0;
            for (int k = i; k < all.size() && all.get(k).plug != 0 && all.get(k).boot == s0.boot; k++) {
                Db.S s = all.get(k); j = k + 1; double mA = u.mA(s.cur);
                if (s.lvl >= 30 && s.lvl <= 70 && s.volt != Db.NA && !Double.isNaN(mA) && mA > 200) { if (s.temp != Db.NA && s.temp > 400) hot++; else pw.add(mA * s.volt / 1e6); }
            }
            if (pw.size() >= 3 && hot == 0) bySrc.computeIfAbsent(s0.plug, k -> new ArrayList<>()).add(Analytics.median(arr(pw)));
            i = Math.max(j, i + 1);
        }
        List<Charger> out = new ArrayList<>();
        for (Map.Entry<Integer, List<Double>> e : bySrc.entrySet()) {
            List<Double> l = e.getValue(); if (l.size() < 6) continue; Charger c = new Charger(); c.src = e.getKey(); c.n = l.size();
            c.refW = Analytics.median(arr(l.subList(0, l.size() - 3))); c.recentW = Analytics.median(arr(l.subList(l.size() - 3, l.size())));
            c.dropPct = (1 - c.recentW / c.refW) * 100; c.flag = c.dropPct >= 15; out.add(c);
        }
        return out;
    }

    /** Does brightness explain drain? drain = off*h_off + (on0 + on1*B)*h_on, non-negative; reported only if the bootstrap says on1 > 0 and brightness actually varied. */
    static Bright bright(List<Iv> ivs, long now) {
        List<Iv> use = new ArrayList<>(); for (Iv v : ivs) if (v.end >= now - 21 * DAY && v.on >= 0.3 && !Double.isNaN(v.br)) use.add(v);
        Bright b = new Bright(); double hOn = 0, sB = 0; for (Iv v : use) { hOn += v.dtH * v.on; sB += v.br * v.dtH * v.on; }
        b.hoursOn = hOn; if (hOn <= 0) { b.why = "Needs screen time at a manual brightness setting (adaptive brightness is not readable)."; return b; }
        double mean = sB / hOn, var = 0; for (Iv v : use) var += Math.pow(v.br - mean, 2) * v.dtH * v.on; b.sd = Math.sqrt(var / hOn); b.med = mean;
        int[] day = dayBlocks(use); int days = day.length == 0 ? 0 : Arrays.stream(day).max().getAsInt() + 1;
        if (hOn < 8 || days < 3 || b.sd < 0.12) { b.why = String.format(Locale.US, "Needs about 8 h of screen-on time over 3+ days with varied manual brightness (have %.1f h, spread %.2f).", hOn, b.sd); return b; }
        int n = use.size(); double[][] cols = new double[3][n]; double[] y = new double[n], w = new double[n]; double ws = 0; for (Iv v : use) ws += v.w;
        for (int k = 0; k < n; k++) { Iv v = use.get(k); y[k] = v.drop; cols[0][k] = v.dtH * (1 - v.on); cols[1][k] = v.dtH * v.on; cols[2][k] = v.dtH * v.on * v.br; w[k] = v.w * n / ws; }
        double[] lam = new double[3]; double c2 = 0; for (int k = 0; k < n; k++) c2 += w[k] * cols[2][k] * cols[2][k]; lam[2] = 0.02 * c2;
        double[] x = Analytics.nnls(cols, y, w, lam, 200); b.slope = x[2];
        double[][] bs = Analytics.bootNnls(cols, y, lam, day, 60, 13);
        if (bs.length < 20) { b.why = "Not enough separate days to judge brightness yet."; return b; }
        double[] q = new double[bs.length]; for (int k = 0; k < q.length; k++) q[k] = bs[k][2]; b.lo = Analytics.quantile(q, 0.1); b.hi = Analytics.quantile(q, 0.9);
        b.ok = b.lo > 0.5; if (!b.ok) b.why = String.format(Locale.US, "No reliable brightness effect found yet (likely %.1f–%.1f %%/h from dim to full).", b.lo, b.hi);
        b.savePerH = b.lo * Math.max(0, mean - 0.3); return b;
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

    private static Report cache; private static String cacheKey = ""; static volatile int rev;
    /** Cached, fail-soft analysis: recomputed only when something it depends on changed; if it throws, the last good report (or an empty one) is returned and the error is counted instead of crashing the app. */
    static synchronized Report get(Context ctx) {
        Db.S l = Db.get(ctx).last();
        String key = (l == null ? 0 : l.id) + "|" + rev + "|" + P.s(ctx, "xp") + "|" + P.l(ctx, "rated", 0) + "|" + Trial.today();
        if (cache != null && key.equals(cacheKey)) return cache;
        try { long c0 = android.os.Process.getElapsedCpuTime(), n0 = System.nanoTime(); Report r = build(ctx); cache = r; cacheKey = key; P.add(ctx, "nA", 1); P.add(ctx, "msA", (System.nanoTime() - n0) / 1000000); P.add(ctx, "cpuA", android.os.Process.getElapsedCpuTime() - c0); return r; }
        catch (Throwable t) {
            P.add(ctx, "errN", 1); StackTraceElement[] st = t.getStackTrace(); String where = st.length > 0 ? st[0].getFileName() + ":" + st[0].getLineNumber() : "?";
            String msg = t.getClass().getSimpleName() + " at " + where; P.put(ctx, "errLast", msg);
            try { Db.get(ctx).event("error", System.currentTimeMillis(), 0, msg); } catch (Throwable ignored) { }
            if (cache != null) return cache; Report e = new Report(); e.now = System.currentTimeMillis(); e.last = l; return e;
        }
    }

    /** Plain-text battery report to share (e.g. when selling the phone). */
    static String summary(Report r) {
        StringBuilder b = new StringBuilder("Battery report (Batter)\n");
        b.append(String.format(Locale.US, "Phone: %s %s\nDate: %tF\n", android.os.Build.MANUFACTURER, android.os.Build.MODEL, new Date(r.now)));
        if (r.health != null && !Double.isNaN(r.health.indexPct)) b.append(String.format(Locale.US, "Capacity index: %.0f%% of when Batter started measuring\n", r.health.indexPct));
        if (!Double.isNaN(r.rated)) b.append(String.format(Locale.US, "Rated capacity: %.0f mAh\n", r.rated));
        if (r.cap != null && !Double.isNaN(r.cap.med)) b.append(String.format(Locale.US, "Measured capacity: about %.0f mAh\n", r.cap.med));
        if (r.trend != null) b.append(String.format(Locale.US, "Capacity trend: %+.1f%% per 30 days\n", r.trend.pctPer30d));
        if (r.health != null && r.health.rul80 != null) b.append(String.format(Locale.US, "Projected to reach 80%% around %tF\n", new Date(r.now + (long) (r.health.rul80[0] * DAY))));
        b.append(String.format(Locale.US, "Charge cycles, last 30 days: %.1f\n", r.cycles));
        if (r.res != null && r.res.n >= 5) b.append(String.format(Locale.US, "Internal resistance: about %.0f mOhm\n", r.res.mOhm));
        if (r.dw30 != null && r.dw30.hours >= 12) b.append(String.format(Locale.US, "Time above 40 C, last 30 days: %.1f h\nTime above 90%%: %.0f%% of the time\n", r.dw30.hHot, 100 * r.dw30.hHigh / r.dw30.hours));
        if (r.dw7 != null && !Double.isNaN(r.dw7.score())) b.append(String.format(Locale.US, "Battery care score (last 7 days): %.0f/100\n", r.dw7.score()));
        b.append("Measured on the phone from its own battery sensors. Estimates, not a lab test.");
        return b.toString();
    }

    static Report build(Context ctx) {
        long now = System.currentTimeMillis(); Db db = Db.get(ctx); Units u = new Units(ctx);
        List<Db.S> all = db.since(now - 30 * DAY, true), ss = new ArrayList<>();
        for (Db.S x : all) if (x.mode != Collector.DIAG) ss.add(x);
        Report r = analyze(now, ss, u, P.l(ctx, "osEpoch", 0), Math.max(255, P.l(ctx, "brMax", 255)));
        Trial.maybeFinish(ctx, r.ivs, r.fit);
        if (r.cp != null && r.cpRuns > 0 && r.cpTo > 0) r.cpCause = Usage.changedBetween(ctx, r.cpFrom - 12 * H, r.cpTo);
        r.dw7 = Extras.dwell(all, u, now - 7 * DAY); r.dw30 = Extras.dwell(all, u, now - 30 * DAY);
        r.days = Extras.days(r.ivs); r.types = Extras.dayTypes(r.days); r.nat = Extras.natural(r.ivs, P.s(ctx, "setlog"));
        r.curve = Extras.curve(all); r.streak = Extras.streak(all, u, now); r.mot = Extras.motionEffect(r.ivs, P.s(ctx, "motlog")); r.sig = Extras.signalEffect(r.ivs, P.s(ctx, "siglog"));
        if (r.anom != null && r.anom.flag && r.anom.run != null) r.leak = Extras.leakHints(ctx, r.anom.run);
        r.res = resistance(all, u); r.therm = thermal(all, u);
        if (r.audit == null) r.audit = new Audit(); currentCheck(all, u, r.audit);
        P.put(ctx, "curBad", r.audit.curSessions >= 2 && Math.abs(r.audit.curRatio - 1) > 0.35); // current_now disagrees with the charge counter: stop using it for live drain
        double rO = r.res.n >= 5 ? r.res.mOhm / 1000 : 0.1; r.ocv = ocv(all, u, rO);
        double v1 = r.ocv.at(30), v2 = r.ocv.at(80); boolean learned = !Double.isNaN(v1) && !Double.isNaN(v2) && v2 - v1 >= 0.15; if (!learned) { v1 = 3.75; v2 = 4.05; }
        List<double[]> wc = windowCap(all, u, rO, v1, v2); r.health = new Health(); r.health.n = wc.size(); r.health.v1 = v1; r.health.v2 = v2;
        if (wc.size() >= 8 && wc.get(wc.size() - 1)[0] - wc.get(0)[0] >= 21 * DAY) {
            double[] q0 = new double[4], q1 = new double[4]; for (int k = 0; k < 4; k++) { q0[k] = wc.get(k)[1]; q1[k] = wc.get(wc.size() - 1 - k)[1]; }
            double ref = Analytics.median(q0); r.health.indexPct = Analytics.median(q1) / ref * 100;
            double[] dd = new double[wc.size()], hh = new double[wc.size()]; for (int k = 0; k < dd.length; k++) { dd[k] = wc.get(k)[0] / DAY; hh[k] = wc.get(k)[1] / ref * 100; }
            if (r.health.indexPct > 91) r.health.rulDays = Analytics.fadeOutlook(dd, hh, 90, 5);
            if (r.health.indexPct > 82) r.health.rul80 = Analytics.fadeOutlook(dd, hh, 80, 5);
        }
        r.wear = wear(all, now); r.chargers = chargerCheck(all, u);
        List<Double> cw = new ArrayList<>(); for (Db.S x : all) if (x.plug != 0 && x.cur != Db.NA && x.volt != Db.NA && u.mA(x.cur) > 300) cw.add(u.mA(x.cur) * x.volt / 1e6);
        if (cw.size() >= 5) r.chargeW = Analytics.median(arr(cw));
        if (!Double.isNaN(r.fit.on) && !Double.isNaN(r.fit.off) && r.hours >= r.learnNeed) { // lightweight state for the sampler (it must not run a full analysis)
            StringBuilder fo = new StringBuilder(); for (int h = 0; h < 24; h++) fo.append(Double.isNaN(r.f24[h]) ? r.fallbackOn : r.f24[h]).append(h < 23 ? "," : "");
            P.put(ctx, "rates", r.fit.on + "," + r.fit.off); P.put(ctx, "fon", fo.toString());
        }
        r.last = db.last(); r.nSamples = db.count(); r.since = P.l(ctx, "since", now);

        // ----- capacity, sessions, habits -----
        List<Db.Sess> ses = db.sessions(now - 60 * DAY, -1);
        List<Double> ce = new ArrayList<>();
        for (Db.Sess s : ses) {
            double dl = s.l1 - s.l0, c0 = u.mAh(s.c0), c1 = u.mAh(s.c1);
            if (Math.abs(dl) < 25 || Double.isNaN(c0) || Double.isNaN(c1) || (s.tmax != Db.NA && s.tmax > 450)) continue;
            double est = (c1 - c0) / dl * 100; if (est > 800 && est < 12000) ce.add(est);
        }
        { String sh = Extras.shift(arr(ce), "Estimated capacity", "mAh"); if (sh != null) r.shifts.add(sh); List<Double> cr = new ArrayList<>(); for (Db.Sess s2 : db.sessions(now - 90 * DAY, 1)) { double hh = (s2.t1 - s2.t0) / (double) H, rs = s2.l1 - s2.l0; if (hh >= 0.17 && rs >= 15) cr.add(rs / hh); } sh = Extras.shift(arr(cr), "Charging speed", "%/h"); if (sh != null) r.shifts.add(sh); }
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
        r.cov = db.coverage(now, 3, null);

        recommend(ctx, r, db);
        outcomes(r, db, now);
        plan(r);
        if (r.hours >= r.learnNeed && !Double.isNaN(r.fit.on) && !Double.isNaN(r.fit.off)) Extras.saveLive(ctx, r);
        return r;
    }

    /** Predicted level at the user's usual plug-in hour, with bootstrap range. Needs a clear habit (>= 3 charges, >= 35% at that hour). */
    static void plan(Report r) {
        Habits h = r.habits;
        if (r.last == null || h.hour < 0 || h.n < 3 || h.hourShare < 0.35 * h.n || Double.isNaN(r.fit.on) || Double.isNaN(r.fit.off) || r.hours < r.learnNeed) return;
        Calendar c = Calendar.getInstance(); double nowH = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60.0;
        double dh = h.hour - nowH; if (dh <= 0.25) dh += 24; if (dh > 20) return;
        Plan p = plan2(r, dh, 1); if (p != null) { p.hour = h.hour; r.plan = p; }
    }

    /** Level after dh hours of the user's own rhythm (scale multiplies drain), with a bootstrap range. Null while still learning. */
    static Plan plan2(Report r, double dh, double scale) {
        if (r.last == null || Double.isNaN(r.fit.on) || Double.isNaN(r.fit.off) || r.hours < r.learnNeed) return null;
        Calendar c = Calendar.getInstance(); int hr = c.get(Calendar.HOUR_OF_DAY), mi = c.get(Calendar.MINUTE), dow = c.get(Calendar.DAY_OF_WEEK);
        Plan p = new Plan(); p.hours = dh; p.mid = Analytics.levelAfter(r.last.lvl, r.fit.on, r.fit.off, r.fw, r.fallbackOn, dow, hr, mi, dh, scale);
        p.lo = p.hi = p.mid;
        if (r.boot.length >= 20) { double[] t = new double[r.boot.length]; for (int i = 0; i < t.length; i++) t[i] = Analytics.levelAfter(r.last.lvl, r.boot[i][0], r.boot[i][1], r.fw, r.fallbackOn, dow, hr, mi, dh, scale); p.lo = Math.min(p.mid, Analytics.quantile(t, 0.1)); p.hi = Math.max(p.mid, Analytics.quantile(t, 0.9)); }
        return p;
    }

    /**
     * Effective DC resistance from pairs of samples at (almost) the same state of charge but different current: R = dV / dI.
     * Plug/unplug steps are the strongest signal (current jumps by amps). Indicative only: includes polarisation and charger behaviour.
     */
    static Res resistance(List<Db.S> all, Units u) {
        List<Double> rs = new ArrayList<>(); List<Long> when = new ArrayList<>();
        for (int i = 1; i < all.size(); i++) {
            Db.S a = all.get(i - 1), b = all.get(i); long dt = b.el - a.el;
            if (b.boot != a.boot || dt <= 0 || a.volt == Db.NA || b.volt == Db.NA || a.cur == Db.NA || b.cur == Db.NA || a.temp == Db.NA || b.temp == Db.NA) continue;
            boolean flip = (a.plug != 0) != (b.plug != 0);
            if (dt > (flip ? 45 * 60000L : 3 * 60000L) || Math.abs(a.lvl - b.lvl) > 1 || a.temp < 150 || a.temp > 400 || b.temp < 150 || b.temp > 400) continue;
            double dI = (u.mA(b.cur) - u.mA(a.cur)) / 1000, dV = (b.volt - a.volt) / 1000.0; // A, V (current positive = charging)
            if (Math.abs(dI) < 0.5) continue;
            double R = dV / dI; if (R < 0.02 || R > 0.8) continue;
            rs.add(R * 1000); when.add(b.wall);
        }
        Res r = new Res(); r.n = rs.size(); if (r.n < 5) return r;
        double[] a = arr(rs); r.mOhm = Analytics.median(a); r.iqr = Analytics.quantile(a, 0.75) - Analytics.quantile(a, 0.25);
        TreeMap<Long, List<Double>> byDay = new TreeMap<>(); for (int i = 0; i < a.length; i++) byDay.computeIfAbsent(when.get(i) / DAY, k -> new ArrayList<>()).add(a[i]);
        r.days = byDay.size();
        if (r.days >= 5 && byDay.lastKey() - byDay.firstKey() >= 14) {
            double[] x = new double[r.days], y = new double[r.days]; int k = 0; for (Map.Entry<Long, List<Double>> e : byDay.entrySet()) { x[k] = e.getKey(); y[k++] = Analytics.median(arr(e.getValue())); }
            r.trend30 = Analytics.theilSen(x, y) * 30;
        }
        return r;
    }

    /** First-order thermal model from diagnostic-session samples (20 s rows thinned to >= 4 min apart, within one session). */
    static Analytics.Thermal thermal(List<Db.S> all, Units u) {
        List<double[]> pts = new ArrayList<>(); List<Boolean> link = new ArrayList<>(); Db.S kept = null;
        for (Db.S s : all) {
            if (s.mode != 2 || s.temp == Db.NA || s.volt == Db.NA || s.cur == Db.NA) continue;
            if (kept != null && kept.boot == s.boot && s.el - kept.el < 4 * 60000L) continue;
            boolean ln = kept != null && kept.boot == s.boot && s.el - kept.el <= 15 * 60000L && !pts.isEmpty();
            if (!pts.isEmpty()) link.set(link.size() - 1, ln);
            pts.add(new double[]{s.el / 60000.0, s.temp / 10.0, Math.abs(u.mA(s.cur) * s.volt / 1e6)}); link.add(false); kept = s;
        }
        int n = pts.size(); double[] t = new double[n], T = new double[n], P = new double[n]; boolean[] l = new boolean[n];
        for (int i = 0; i < n; i++) { t[i] = pts.get(i)[0]; T[i] = pts.get(i)[1]; P[i] = pts.get(i)[2]; l[i] = link.get(i); }
        return Analytics.thermal(t, T, P, l);
    }

    /** Hour (0-23) the user usually stops using the phone for the night: the first hour from 20:00 on whose screen-on share is under 8% and stays under for the next two. -1 until learned. */
    static int bedtime(Report r) {
        if (r.f24 == null || r.hours < 24) return -1;
        for (int k = 20; k < 30; k++) { boolean q = true; for (int j = 0; j < 3; j++) { double f = r.f24[(k + j) % 24]; q &= !Double.isNaN(f) && f < 0.08; } if (q) return k % 24; }
        return -1;
    }
    /** The battery-budget target hour: the saved choice, or your learned bedtime when set to auto (-2). -1 = off. */
    static long budgetHour(Context c, Report r) { long b = P.l(c, "budgetH", -1); return b == -2 ? bedtime(r) : b; }

    /** Does current_now agree with the charge counter? Integrates |current| over unplugged diagnostic runs and compares with the counter's change. ~1.0 = consistent units and scale. */
    static void currentCheck(List<Db.S> all, Units u, Audit a) {
        List<Double> ratios = new ArrayList<>(); int i = 0;
        while (i < all.size()) {
            Db.S s0 = all.get(i); if (s0.mode != Collector.DIAG || s0.plug != 0) { i++; continue; }
            int j = i + 1; double mAhI = 0;
            while (j < all.size()) { Db.S p = all.get(j - 1), q = all.get(j); if (q.mode != Collector.DIAG || q.plug != 0 || q.boot != p.boot || q.el - p.el > 90000 || q.el <= p.el) break;
                double ca = u.mA(p.cur), cb = u.mA(q.cur); if (Double.isNaN(ca) || Double.isNaN(cb)) break; mAhI += (Math.abs(ca) + Math.abs(cb)) / 2 * (q.el - p.el) / 3.6e6; j++; }
            double q0 = u.mAh(s0.chg), q1 = u.mAh(all.get(j - 1).chg);
            if (j - i > 20 && all.get(j - 1).el - s0.el >= 10 * 60000L && !Double.isNaN(q0) && !Double.isNaN(q1) && Math.abs(q0 - q1) >= 8) ratios.add(mAhI / Math.abs(q0 - q1));
            i = j;
        }
        a.curSessions = ratios.size(); if (!ratios.isEmpty()) a.curRatio = Analytics.median(arr(ratios));
    }

    /** Monotone open-circuit-voltage curve vs reported level, from unplugged standby samples with the resistive drop removed (OCV = V - I*R). Isotonic (PAV) across 2%-wide bins. */
    static Ocv ocv(List<Db.S> all, Units u, double rOhm) {
        List<List<Double>> bin = new ArrayList<>(); for (int k = 0; k <= 50; k++) bin.add(new ArrayList<>());
        for (Db.S s : all) {
            double mA = u.mA(s.cur); if (s.plug != 0 || s.scr != 0 || s.volt == Db.NA || Double.isNaN(mA) || Math.abs(mA) > 150 || s.lvl < 0 || s.lvl > 100) continue;
            if (s.temp != Db.NA && (s.temp < 150 || s.temp > 400)) continue;
            bin.get((int) Math.round(s.lvl / 2)).add(s.volt / 1000.0 - mA / 1000.0 * rOhm);
        }
        Ocv o = new Ocv(); Arrays.fill(o.v, Double.NaN); List<Integer> ids = new ArrayList<>(); List<Double> y = new ArrayList<>(), w = new ArrayList<>();
        for (int k = 0; k <= 50; k++) if (bin.get(k).size() >= 3) { ids.add(k); y.add(Analytics.median(arr(bin.get(k)))); w.add((double) bin.get(k).size()); o.n[k] = bin.get(k).size(); }
        if (ids.size() < 6) return o;
        double[] f = Analytics.isotonic(arr(y), arr(w)); for (int i = 0; i < ids.size(); i++) o.v[ids.get(i)] = f[i]; o.bins = ids.size(); return o;
    }

    /**
     * Voltage-window capacity: charge-counter mAh added while the resistance-corrected voltage of a charging stretch crosses from v1 to v2 (interpolated between
     * the bracketing samples). Needs only a partial charge, and the window is set from this phone's own learned OCV curve (30% to 80%).
     */
    static List<double[]> windowCap(List<Db.S> all, Units u, double rOhm, double v1, double v2) {
        List<double[]> out = new ArrayList<>(); int i = 0;
        while (i < all.size()) {
            Db.S s0 = all.get(i); if (s0.plug == 0 || Double.isNaN(u.mA(s0.cur)) || u.mA(s0.cur) < 200) { i++; continue; }
            int j = i + 1;
            while (j < all.size()) { Db.S p = all.get(j - 1), q = all.get(j); if (q.plug == 0 || q.boot != p.boot || q.el - p.el > 45 * 60000L || q.el <= p.el || Double.isNaN(u.mA(q.cur)) || u.mA(q.cur) < 200) break; j++; }
            double[] q = new double[2], lv = new double[2]; boolean ok = true; int from = i;
            for (int w = 0; w < 2 && ok; w++) {
                double thr = w == 0 ? v1 : v2; ok = false;
                for (int k = Math.max(from, i + 1); k < j; k++) {
                    Db.S a = all.get(k - 1), b = all.get(k); if (a.volt == Db.NA || b.volt == Db.NA) continue;
                    double va = a.volt / 1000.0 - u.mA(a.cur) / 1000 * rOhm, vb = b.volt / 1000.0 - u.mA(b.cur) / 1000 * rOhm, qa = u.mAh(a.chg), qb = u.mAh(b.chg);
                    if (va < thr && vb >= thr && !Double.isNaN(qa) && !Double.isNaN(qb) && Math.abs(a.lvl - b.lvl) <= 15) { q[w] = qa + (thr - va) / (vb - va) * (qb - qa); lv[w] = b.lvl; ok = true; from = k + 1; break; }
                }
            }
            if (ok && q[1] - q[0] > 200) out.add(new double[]{all.get(j - 1).wall, q[1] - q[0]});
            i = j;
        }
        return out;
    }

    /** Relative ageing stress per hour (1.0 = sitting at 50% charge and 25 C): hours x exp(1.5*(SoC-0.5)) x 2^((T-25)/10). Constants are textbook-style heuristics, not measured for this cell. */
    static Wear wear(List<Db.S> all, long now) {
        double w = 0, w80 = 0, wT = 0, hrs = 0, full = 0; Db.S p = null;
        for (Db.S b : all) {
            if (p != null && b.boot == p.boot && b.el > p.el && b.wall >= now - 14 * DAY) {
                double h = Math.min((b.el - p.el) / 3.6e6, 3); if (p.plug != 0 && p.lvl >= 97 && b.plug != 0) full += h;
                double soc = (p.lvl + b.lvl) / 2, t = p.temp != Db.NA && b.temp != Db.NA ? (p.temp + b.temp) / 20.0 : 25;
                w += h * stress(soc, t); w80 += h * stress(Math.min(soc, 80), t); wT += h * stress(soc, Math.min(t, 30)); hrs += h;
            }
            p = b;
        }
        Wear o = new Wear(); o.days = hrs / 24; if (hrs < 72) return o;
        o.fullHPerDay = full / (hrs / 24); o.perDay = w / hrs; o.shareHighSoc = 1 - w80 / w; o.shareHeat = 1 - wT / w; return o;
    }
    static double stress(double soc, double tC) { return Math.exp(1.5 * (soc / 100 - 0.5)) * Math.pow(2, (tC - 25) / 10); }

    /** Counterfactual runtime: dBr = change in brightness fraction (negative = dimmer), screenScale multiplies screen-on time, cut = share of `pkg` time replaced by typical use. Returns {now, whatIf, low, high} hours. */
    static double[] whatIf(Report r, double level, double dBr, double screenScale, String pkg, double cut) {
        Calendar c = Calendar.getInstance(); int hr = c.get(Calendar.HOUR_OF_DAY), mi = c.get(Calendar.MINUTE), dow = c.get(Calendar.DAY_OF_WEEK);
        double base = Analytics.runtime(level, r.fit.on, r.fit.off, r.fw, r.fallbackOn, dow, hr, mi, 1);
        double[][] f = new double[2][24]; for (int d = 0; d < 2; d++) for (int h = 0; h < 24; h++) f[d][h] = Double.isNaN(r.fw[d][h]) ? Double.NaN : Math.min(1, r.fw[d][h] * screenScale);
        double fb = Math.min(1, r.fallbackOn * screenScale), mid = r.fit.on, lo = r.fit.on, hi = r.fit.on;
        if (dBr != 0 && r.bright != null && r.bright.ok) { mid += r.bright.slope * dBr; lo += r.bright.hi * dBr; hi += r.bright.lo * dBr; } // dBr < 0: bigger slope saves more
        if (cut > 0 && pkg != null) {
            for (AppA a : r.apps) if (a.pkg.equals(pkg) && !Double.isNaN(a.lo)) {
                double onH = 0; for (Iv v : r.ivs) if (v.end >= r.now - 21 * DAY) onH += v.on * v.dtH;
                double sh = onH > 0 ? Math.min(1, a.hours / onH) : 0;
                mid -= cut * sh * (a.rate - r.fit.on); lo -= cut * sh * (a.hi - r.fit.on); hi -= cut * sh * (a.lo - r.fit.on);
            }
        }
        double t = Analytics.runtime(level, Math.max(0.1, mid), r.fit.off, f, fb, dow, hr, mi, 1), a = Analytics.runtime(level, Math.max(0.1, hi), r.fit.off, f, fb, dow, hr, mi, 1), b = Analytics.runtime(level, Math.max(0.1, lo), r.fit.off, f, fb, dow, hr, mi, 1);
        return new double[]{base, t, Math.min(a, b), Math.max(a, b)};
    }

    /** Oaxaca-Blinder style decomposition of the last 24 h against "a typical day at the same hours" with your fitted rates: screen time, brightness, heavier use while on, standby. Parts sum exactly to (observed - baseline). */
    static Explain explain(Report r) {
        long from = r.now - DAY; Explain x = new Explain(); double onH = 0, brSum = 0, brH = 0, offPart = 0, expB = 0;
        if (Double.isNaN(r.fit.on) || Double.isNaN(r.fit.off)) return null;
        for (Iv v : r.ivs) if (v.end >= from) {
            double fb = Double.isNaN(r.f24[v.hour]) ? r.fallbackOn : r.f24[v.hour];
            x.hours += v.dtH; x.obs += v.drop; expB += v.dtH * (v.on * r.fit.on + (1 - v.on) * r.fit.off); x.base += v.dtH * (fb * r.fit.on + (1 - fb) * r.fit.off);
            onH += v.on * v.dtH; if (v.on < 0.1) offPart += v.drop - v.dtH * r.fit.off; if (!Double.isNaN(v.br)) { brSum += v.br * v.dtH * v.on; brH += v.dtH * v.on; }
        }
        if (x.hours < 4) return null;
        x.screen = expB - x.base; double rate = x.obs - expB; x.off = offPart; double onPart = rate - offPart;
        if (r.bright != null && r.bright.ok && brH > 0.5) { double bp = r.bright.lo * (brSum / brH - r.bright.med) * onH; x.bright = Math.signum(bp) == Math.signum(onPart) ? Math.signum(bp) * Math.min(Math.abs(bp), Math.abs(onPart)) : 0; }
        x.onOther = onPart - x.bright; return x;
    }

    /** Lowest unplug level that still covers the time to your usual plug-in hour with ~90% confidence (conformal drain margin), plus a 15% reserve. */
    static Suff sufficiency(Report r) {
        Habits h = r.habits;
        if (h.hour < 0 || h.n < 3 || h.hourShare < 0.35 * h.n || Double.isNaN(r.fit.on) || Double.isNaN(r.fit.off) || r.hours < r.learnNeed) return null;
        Calendar c = Calendar.getInstance(); double nowH = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60.0; double dh = h.hour - nowH; if (dh <= 1) dh += 24;
        Suff s = new Suff(); s.hour = h.hour; s.horizonH = dh;
        double dHat = 100 - Analytics.levelAfter(100, r.fit.on, r.fit.off, r.fw, r.fallbackOn, c.get(Calendar.DAY_OF_WEEK), c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), dh, 1);
        s.calibrated = r.back != null && !Double.isNaN(r.back.qLo) && r.back.nT >= 10;
        s.d90 = dHat * (s.calibrated ? 1 / Math.max(0.4, 1 + r.back.qLo) : 1.3); s.need = Math.min(100, Math.ceil(15 + s.d90)); s.impossible = 15 + s.d90 > 100; return s;
    }

    /** Predicted battery temperature after `minutes` of charging at `watts`, from the fitted first-order model. */
    static double chargeHeat(Analytics.Thermal t, double watts, double startC, double minutes) {
        if (t == null || Double.isNaN(t.tau) || !t.hasGain || Double.isNaN(watts)) return Double.NaN;
        double eq = t.ambient + t.gain * watts; return eq + (startC - eq) * Math.exp(-minutes / t.tau);
    }

    /** One notification per charge session when the level first reaches the sufficiency level. */
    static void maybeSufficiency(Context ctx, Db.S s) {
        if (!P.b(ctx, "suff", true) || s == null || s.plug == 0 || s.lvl < 60) return;
        Db.Sess ss = Db.get(ctx).lastSess(); if (ss == null || ss.type != 1 || P.l(ctx, "suffSess", 0) == ss.t0) return;
        Report r = get(ctx); Suff f = sufficiency(r); if (f == null || f.impossible || s.lvl < f.need) return;
        P.put(ctx, "suffSess", ss.t0);
        NotificationManager nm = ctx.getSystemService(NotificationManager.class); nm.createNotificationChannel(new NotificationChannel("alerts", "Drain alerts", NotificationManager.IMPORTANCE_DEFAULT));
        String txt = String.format(Locale.US, "%.0f%% covers your usual stretch until %02d:00 with about 90%% confidence%s. Staying plugged in longer only adds time at high charge.", s.lvl, f.hour, f.calibrated ? "" : " (provisional)");
        Intent i = new Intent(ctx, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        nm.notify(4, new Notification.Builder(ctx, "alerts").setSmallIcon(R.drawable.ic_stat).setContentTitle("You can unplug now").setContentText(txt).setStyle(new Notification.BigTextStyle().bigText(txt)).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(ctx, 4, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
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
        // Sequential evidence over every run (each scored against only the runs before it). Guarantee: average >= FA_RUNS tested runs between false alarms.
        int m = runs.size() - 8; double[] zs = new double[m];
        for (int t = 8; t < runs.size(); t++) {
            int from = Math.max(0, t - 40); double[] bs = new double[t - from]; for (int i = from; i < t; i++) bs[i - from] = runs.get(i).rate;
            double md = Analytics.median(bs); zs[t - 8] = Analytics.robustZ(runs.get(t).rate, md, Analytics.mad(bs, md), Math.max(0.15, 0.2 * md));
        }
        Analytics.Sr sr = Analytics.srDetector(zs, FA_RUNS); a.sr = sr.R;
        boolean alarm = sr.alarms.length > 0 && sr.alarms[sr.alarms.length - 1] == m - 1, big = c.rate >= 1.25 * a.med && c.rate - a.med >= 0.2; // practical-size gate only removes alarms
        boolean hi = alarm && big;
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
        Trial.remind(ctx);
        long now = System.currentTimeMillis();
        Extras.appWatch(ctx);
        if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) >= 21 && P.l(ctx, "rcptDay", -1) != Trial.today()) Extras.maybeReceipt(ctx, get(ctx));
        if (now - P.l(ctx, "alertChk", 0) < 3 * H) return;
        P.put(ctx, "alertChk", now);
        Report r = get(ctx); Extras.capMilestone(ctx, r); Extras.healthCheck(ctx);
        if (r.plan != null && r.last != null && r.last.plug == 0 && r.plan.hi < 10 && now - P.l(ctx, "lowT", 0) >= 20 * H && Extras.mayNotify(ctx, "low")) {
            P.put(ctx, "lowT", now);
            NotificationManager nm0 = ctx.getSystemService(NotificationManager.class);
            nm0.createNotificationChannel(new NotificationChannel("alerts", "Drain alerts", NotificationManager.IMPORTANCE_DEFAULT));
            nm0.notify(4, new Notification.Builder(ctx, "alerts").setSmallIcon(R.drawable.ic_stat).setContentTitle("You may run low before your usual charge")
                    .setContentText(String.format(Locale.US, "Expect about %.0f%% by %02d:00 (%.0f–%.0f%%). Charging earlier or easing off the screen avoids it.", r.plan.mid, r.plan.hour, r.plan.lo, r.plan.hi)).setAutoCancel(true).build());
        }
        if (r.anom == null || !r.anom.flag || now - P.l(ctx, "alertT", 0) < 12 * H || !Extras.mayNotify(ctx, "anom")) return;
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
