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

    private static double nz(double v) { return Double.isNaN(v) ? 0 : v; }

    /**
     * Robust fit of drop_i ≈ on*onH_i + off*offH_i (no intercept). Mixed screen-on/off intervals are used, not discarded.
     * Huber IRLS (k = 1.5 robust sigmas) stops a few mislabelled intervals (e.g. an unnoticed charge) from bending the rates.
     */
    static Fit fit(double[] drop, double[] onH, double[] offH) {
        int n = drop.length; double[] w = new double[n]; java.util.Arrays.fill(w, 1);
        Fit f = fitW(drop, onH, offH, w);
        for (int it = 0; it < 4 && n > 5; it++) {
            double[] ar = new double[n];
            for (int i = 0; i < n; i++) ar[i] = Math.abs(drop[i] - nz(f.on) * onH[i] - nz(f.off) * offH[i]);
            double s = 1.4826 * median(ar);
            if (s < 1e-6) break;
            for (int i = 0; i < n; i++) w[i] = ar[i] <= 1.5 * s ? 1 : 1.5 * s / ar[i];
            f = fitW(drop, onH, offH, w);
        }
        return f;
    }

    /** Weighted least squares core (weights may be bootstrap counts). Falls back to a single-context ratio when the other has almost no hours. */
    static Fit fitW(double[] drop, double[] onH, double[] offH, double[] w) {
        Fit f = new Fit(); f.n = drop.length;
        double soo = 0, sff = 0, sof = 0, sod = 0, sfd = 0, wOn = 0, wOff = 0;
        for (int i = 0; i < drop.length; i++) {
            double q = w[i]; if (q == 0) continue;
            soo += q * onH[i] * onH[i]; sff += q * offH[i] * offH[i]; sof += q * onH[i] * offH[i];
            sod += q * onH[i] * drop[i]; sfd += q * offH[i] * drop[i]; wOn += q * onH[i]; wOff += q * offH[i];
            f.hOn += onH[i]; f.hOff += offH[i];
        }
        double det = soo * sff - sof * sof;
        if (wOn >= 1 && wOff >= 2 && det > 1e-9 * Math.max(1e-12, soo * sff)) {
            double a = (sod * sff - sfd * sof) / det, b = (soo * sfd - sof * sod) / det;
            if (b < 0) { b = 0; a = sod / soo; } else if (a < 0) { a = 0; b = sfd / sff; }
            f.on = Math.max(0, a); f.off = Math.max(0, b);
        } else if (wOn >= 1 && wOff < 0.1 * wOn) f.on = sod / soo;
        else if (wOff >= 2 && wOn < 0.1 * wOff) f.off = sfd / sff;
        return f;
    }

    /** Block bootstrap (blocks = days, since neighbouring intervals are not independent). Returns {on, off} per resample. */
    static double[][] bootstrap(double[] drop, double[] onH, double[] offH, int[] block, int draws, long seed) {
        int n = drop.length, m = 0; for (int b : block) m = Math.max(m, b + 1);
        java.util.Random rnd = new java.util.Random(seed); double[][] out = new double[draws][]; int k = 0;
        if (m < 3) return new double[0][];
        for (int d = 0; d < draws; d++) {
            double[] cb = new double[m]; for (int j = 0; j < m; j++) cb[rnd.nextInt(m)]++;
            double[] w = new double[n]; for (int i = 0; i < n; i++) w[i] = cb[block[i]];
            Fit f = fitW(drop, onH, offH, w);
            if (!Double.isNaN(f.on) && !Double.isNaN(f.off)) out[k++] = new double[]{f.on, f.off};
        }
        return java.util.Arrays.copyOf(out, k);
    }

    /**
     * Non-negative ridge regression by weighted coordinate descent: min Σ w_i (y_i − Σ_j x_j cols[j][i])² + Σ lam_j x_j², x ≥ 0.
     * Used to split drain across many apps at once instead of blaming whichever app was in front.
     */
    static double[] nnls(double[][] cols, double[] y, double[] w, double[] lam, int sweeps) {
        int p = cols.length, n = y.length; double[] x = new double[p], r = y.clone(), den = new double[p];
        for (int j = 0; j < p; j++) { double d = 0; for (int i = 0; i < n; i++) d += w[i] * cols[j][i] * cols[j][i]; den[j] = d + lam[j]; }
        for (int s = 0; s < sweeps; s++) {
            double move = 0;
            for (int j = 0; j < p; j++) {
                if (den[j] <= 1e-12) continue;
                double num = 0; for (int i = 0; i < n; i++) num += w[i] * cols[j][i] * r[i];
                double nx = Math.max(0, x[j] + num / den[j]), d = nx - x[j];
                if (d != 0) { for (int i = 0; i < n; i++) r[i] -= d * cols[j][i]; x[j] = nx; move = Math.max(move, Math.abs(d)); }
            }
            if (move < 1e-7) break;
        }
        return x;
    }

    /** Persistent shift in a series (Page's CUSUM on robust z-scores). idx = first index of the new regime. Null if none. */
    static final class Change { int idx; double before, after; }
    static Change cusum(double[] x, int base) {
        if (x.length < base + 4 || base < 4) return null;
        double[] b = java.util.Arrays.copyOf(x, base); double med = median(b), sd = 1.4826 * Math.max(Math.max(mad(b, med), 0.1 * med), 0.05);
        double sp = 0, sm = 0; int stP = base, stM = base;
        for (int t = base; t < x.length; t++) {
            double z = (x[t] - med) / sd;
            sp = Math.max(0, sp + z - 0.5); if (sp == 0) stP = t + 1;
            sm = Math.max(0, sm - z - 0.5); if (sm == 0) stM = t + 1;
            boolean up = sp > 5, down = sm > 5;
            if (!up && !down) continue;
            int idx = up ? stP : stM;
            if (x.length - idx < 3 || idx < 3) return null;
            double before = median(java.util.Arrays.copyOf(x, idx)), after = median(java.util.Arrays.copyOfRange(x, idx, x.length));
            if (Math.abs(after - before) < 0.25 * Math.max(before, 1e-9)) return null;
            Change c = new Change(); c.idx = idx; c.before = before; c.after = after; return c;
        }
        return null;
    }

    /** Median of pairwise slopes: a trend line that a few outliers cannot drag around. */
    static double theilSen(double[] x, double[] y) {
        int n = Math.min(x.length, 150); int off = x.length - n; java.util.ArrayList<Double> s = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) if (x[off + j] != x[off + i]) s.add((y[off + j] - y[off + i]) / (x[off + j] - x[off + i]));
        double[] a = new double[s.size()]; for (int i = 0; i < a.length; i++) a[i] = s.get(i);
        return median(a);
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

    /** Battery level after `hours`, same model as runtime(); floors at 0. */
    static double levelAfter(double level, double rOn, double rOff, double[] f24, double fallback, int hour, int minute, double hours, double scale) {
        double left = level, h = hour + minute / 60.0; int steps = (int) Math.ceil(hours * 4);
        for (int i = 0; i < steps; i++) {
            double frac = Math.min(1, hours * 4 - i);
            int hh = ((int) Math.floor(h)) % 24; double f = Double.isNaN(f24[hh]) ? fallback : f24[hh];
            left -= (f * rOn + (1 - f) * rOff) * scale * 0.25 * frac; h += 0.25;
            if (left <= 0) return 0;
        }
        return left;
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
