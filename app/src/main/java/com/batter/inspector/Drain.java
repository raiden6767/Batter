package com.batter.inspector;

import java.util.List;

/**
 * Recent drain in %/h from a stretch of unplugged samples, using the finest signal that is trustworthy, in this order:
 * charge counter, time between 1% steps, average current, plain percentage. Each estimate carries how many battery-% it rests on; that becomes its weight,
 * so the caller blends it into the learned typical rate instead of jumping from "typical" to "measured".
 */
final class Drain {
    static final double SETTLE_MIN = 3, FULL = 0.25; // hours of data for full trust
    static final class Est {
        final double rate, pts, span, w; final String src;
        /** Trust grows with the battery-% it rests on (pts/need) and with the time it covers (span/FULL): a few minutes of any signal can be a burst or a settling counter. */
        Est(double rate, double pts, double span, double need, String src) { this.rate = rate; this.pts = pts; this.span = span; this.w = Math.min(1, pts / need) * Math.min(1, span / FULL); this.src = src; }
    }

    /** w = samples of one unplugged stretch, oldest first (same boot). Null when nothing is measurable yet. cap in mAh (NaN if unknown); u may be null. */
    static Est measure(List<Db.S> w, Units u, double cap) {
        if (w == null || w.size() < 2) return null;
        Est best = null;
        for (Est e : new Est[]{charge(w, u, cap), step(w), current(w, u, cap), percent(w)}) if (e != null && (best == null || e.w > best.w + 1e-9)) best = e; // ties keep the earlier (finer) source
        return best;
    }

    private static double hours(Db.S a, Db.S b) { return (b.el - a.el) / 3600000.0; }
    /** First index past the settling minutes after unplugging, when the counters are still catching up. */
    private static int settled(List<Db.S> w) { int i = 0; while (i < w.size() && hours(w.get(0), w.get(i)) * 60 < SETTLE_MIN) i++; return i; }

    /** Charge counter: sub-percent resolution. Rejected if it disagrees with the percentage drop (wrong capacity, or a counter that jumps or lags). */
    static Est charge(List<Db.S> w, Units u, double cap) {
        if (u == null || !(cap > 0)) return null;
        Db.S a = null, b = null; for (int i = settled(w); i < w.size(); i++) { Db.S s = w.get(i); if (Double.isNaN(u.mAh(s.chg))) continue; if (a == null) a = s; b = s; }
        if (a == null || a == b) return null;
        double h = hours(a, b), pts = (u.mAh(a.chg) - u.mAh(b.chg)) / cap * 100, drop = a.lvl - b.lvl;
        if (h < 5 / 60.0 || pts < 0.3 || Math.abs(pts - drop) > 1 + 0.2 * Math.max(0, drop) || pts / h > 60) return null;
        return new Est(pts / h, pts, h, 1.5, "charge counter");
    }

    /** Time between percentage ticks. The first tick after unplugging is a partial step, so timing starts there and counts the whole steps after it. */
    static Est step(List<Db.S> w) {
        Db.S t0 = null, tl = null; for (int i = 1; i < w.size(); i++) if (w.get(i).lvl < w.get(i - 1).lvl) { if (t0 == null) t0 = w.get(i); tl = w.get(i); }
        if (t0 == null || t0 == tl) return null;
        double drop = t0.lvl - tl.lvl, h = hours(t0, tl); if (drop <= 0 || h < 4 / 60.0) return null;
        double rate = drop / h, quiet = hours(tl, w.get(w.size() - 1)); if (quiet * rate > 1) rate = 1 / quiet; // no tick for a while: the drain is slower than the last steps said
        return rate > 60 ? null : new Est(rate, drop, h, 3, "1% step timing");
    }

    /** Time-weighted average of current_now over settled samples; gaps over 15 min (Doze) are not counted. */
    static Est current(List<Db.S> w, Units u, double cap) {
        if (u == null || !u.curOk || !(cap > 0)) return null;
        double sum = 0, cov = 0; int n = 0;
        for (int i = settled(w); i + 1 < w.size(); i++) { Db.S s = w.get(i); double ma = u.mA(s.cur), dt = hours(s, w.get(i + 1)); if (Double.isNaN(ma) || dt <= 0 || dt > 0.25) continue; sum += -ma * dt; cov += dt; n++; }
        if (n < 3 || cov < 5 / 60.0) return null;
        double rate = sum / cov / cap * 100; return rate <= 0 || rate > 60 ? null : new Est(rate, rate * cov, cov, 3, "average current");
    }

    /** Plain percentage: needs 3 points over 30 min, because 1% rounding makes anything shorter swing by several %/h. */
    static Est percent(List<Db.S> w) {
        Db.S a = w.get(0), b = w.get(w.size() - 1); double drop = a.lvl - b.lvl, h = hours(a, b);
        return drop >= 3 && h >= 0.5 ? new Est(drop / h, drop, h, 3, "percentage") : null;
    }
}
