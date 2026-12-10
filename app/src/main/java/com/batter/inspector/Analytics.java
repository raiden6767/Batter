package com.batter.inspector;

import java.util.Arrays;

/** Pure maths (no Android dependencies) so it can be unit-tested on the JVM. */
final class Analytics {
    static double median(double[] a) {
        if (a.length == 0) return Double.NaN;
        double[] c = a.clone(); Arrays.sort(c); int n = c.length;
        return n % 2 == 1 ? c[n / 2] : (c[n / 2 - 1] + c[n / 2]) / 2;
    }
    static double mad(double[] a, double med) {
        double[] d = new double[a.length];
        for (int i = 0; i < d.length; i++) d[i] = Math.abs(a[i] - med);
        return median(d);
    }
    /** Linear-interpolated quantile, q in [0,1]. */
    static double quantile(double[] a, double q) {
        if (a.length == 0) return Double.NaN;
        double[] c = a.clone(); Arrays.sort(c);
        double p = q * (c.length - 1); int i = (int) Math.floor(p);
        return i + 1 < c.length ? c[i] + (p - i) * (c[i + 1] - c[i]) : c[i];
    }
    /** Robust z-score. The MAD floor stops a very tight baseline from turning tiny changes into huge scores. */
    static double robustZ(double x, double med, double mad, double floor) { return (x - med) / (1.4826 * Math.max(mad, floor)); }

    static double ewma(double[] x, double alpha) {
        if (x.length == 0) return Double.NaN;
        double b = x[0];
        for (int i = 1; i < x.length; i++) b = alpha * x[i] + (1 - alpha) * b;
        return b;
    }

    /** Result of splitting drain into screen-on and screen-off rates (percentage points per hour). */
    static final class Fit { double on = Double.NaN, off = Double.NaN, hOn, hOff; int n; }

    /**
     * Least squares of drop_i ≈ on*onH_i + off*offH_i (no intercept). Intervals that mix screen-on and screen-off time
     * are therefore used instead of discarded. Falls back to a single-context ratio when the other context has almost no hours.
     */
    static Fit fit(double[] drop, double[] onH, double[] offH) {
        Fit f = new Fit(); f.n = drop.length;
        double soo = 0, sff = 0, sof = 0, sod = 0, sfd = 0;
        for (int i = 0; i < drop.length; i++) {
            soo += onH[i] * onH[i]; sff += offH[i] * offH[i]; sof += onH[i] * offH[i];
            sod += onH[i] * drop[i]; sfd += offH[i] * drop[i]; f.hOn += onH[i]; f.hOff += offH[i];
        }
        double det = soo * sff - sof * sof;
        if (f.hOn >= 1 && f.hOff >= 2 && det > 1e-9 * Math.max(1e-12, soo * sff)) {
            double a = (sod * sff - sfd * sof) / det, b = (soo * sfd - sof * sod) / det;
            if (b < 0) { b = 0; a = sod / soo; } else if (a < 0) { a = 0; b = sfd / sff; }
            f.on = Math.max(0, a); f.off = Math.max(0, b);
        } else if (f.hOn >= 1 && f.hOff < 0.1 * f.hOn) f.on = sod / soo;
        else if (f.hOff >= 2 && f.hOn < 0.1 * f.hOff) f.off = sfd / sff;
        return f;
    }

    /**
     * Hours until empty, simulated in 15-minute steps so the user's own daily rhythm matters (e.g. the night is mostly screen-off).
     * f24[h] = expected screen-on fraction in local hour h (NaN = unknown -> fallback). scale multiplies both rates (uncertainty band).
     */
    static double runtime(double level, double rOn, double rOff, double[] f24, double fallback, int hour, int minute, double scale) {
        double left = level, t = 0; int steps = 0;
        double h = hour + minute / 60.0;
        while (steps++ < 480) { // cap 120 h
            int hh = ((int) Math.floor(h)) % 24;
            double f = Double.isNaN(f24[hh]) ? fallback : f24[hh];
            double rate = (f * rOn + (1 - f) * rOff) * scale;
            double d = rate * 0.25;
            if (d <= 0) { t += 0.25; h += 0.25; continue; }
            if (left <= d) return t + 0.25 * (left / d);
            left -= d; t += 0.25; h += 0.25;
        }
        return 120;
    }

    /** Capacity estimate summary from per-session estimates (mAh). */
    static final class Cap { double med = Double.NaN, lo = Double.NaN, hi = Double.NaN; int n; }
    static Cap capacity(double[] est) {
        Cap c = new Cap(); c.n = est.length;
        if (est.length == 0) return c;
        c.med = median(est);
        if (est.length >= 5) { c.lo = quantile(est, 0.2); c.hi = quantile(est, 0.8); }
        else { double[] s = est.clone(); Arrays.sort(s); c.lo = s[0]; c.hi = s[s.length - 1]; }
        return c;
    }
}
