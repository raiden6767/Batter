package com.batter.inspector;

import java.util.Arrays;
import java.util.Calendar;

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
    static Fit fit(double[] drop, double[] onH, double[] offH) { double[] one = new double[drop.length]; java.util.Arrays.fill(one, 1); return fit(drop, onH, offH, one); }
    /** As above with prior weights (1/variance of each interval's drop, normalised): noisy short intervals count less. */
    static Fit fit(double[] drop, double[] onH, double[] offH, double[] w0) {
        int n = drop.length; double[] w = w0.clone();
        Fit f = fitW(drop, onH, offH, w);
        for (int it = 0; it < 4 && n > 5; it++) {
            double[] ar = new double[n];
            for (int i = 0; i < n; i++) ar[i] = Math.abs(drop[i] - nz(f.on) * onH[i] - nz(f.off) * offH[i]);
            double s = 1.4826 * median(ar);
            if (s < 1e-6) break;
            for (int i = 0; i < n; i++) w[i] = w0[i] * (ar[i] <= 1.5 * s ? 1 : 1.5 * s / ar[i]);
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
        if (f.hOn >= 1 && f.hOff >= 2 && det > 1e-9 * Math.max(1e-12, soo * sff)) {
            double a = (sod * sff - sfd * sof) / det, b = (soo * sfd - sof * sod) / det;
            if (b < 0) { b = 0; a = sod / soo; } else if (a < 0) { a = 0; b = sfd / sff; }
            f.on = Math.max(0, a); f.off = Math.max(0, b);
        } else if (f.hOn >= 1 && f.hOff < 0.1 * f.hOn) f.on = sod / soo;
        else if (f.hOff >= 2 && f.hOn < 0.1 * f.hOff) f.off = sfd / sff;
        return f;
    }

    /** Block bootstrap (blocks = days, since neighbouring intervals are not independent). Returns {on, off} per resample. */
    static double[][] bootstrap(double[] drop, double[] onH, double[] offH, int[] block, int draws, long seed) { double[] one = new double[drop.length]; java.util.Arrays.fill(one, 1); return bootstrap(drop, onH, offH, one, block, draws, seed); }
    static double[][] bootstrap(double[] drop, double[] onH, double[] offH, double[] w0, int[] block, int draws, long seed) {
        int n = drop.length, m = 0; for (int b : block) m = Math.max(m, b + 1);
        java.util.Random rnd = new java.util.Random(seed); double[][] out = new double[draws][]; int k = 0;
        if (m < 3) return new double[0][];
        for (int d = 0; d < draws; d++) {
            double[] cb = new double[m]; for (int j = 0; j < m; j++) cb[rnd.nextInt(m)]++;
            double[] w = new double[n]; for (int i = 0; i < n; i++) w[i] = w0[i] * cb[block[i]];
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

    /** Day-block bootstrap of nnls(): returns coefficient vectors, one per resample (empty if fewer than 3 blocks). */
    static double[][] bootNnls(double[][] cols, double[] y, double[] lam, int[] block, int draws, long seed) {
        int n = y.length, m = 0; for (int b : block) m = Math.max(m, b + 1);
        if (m < 3) return new double[0][];
        java.util.Random rnd = new java.util.Random(seed); double[][] out = new double[draws][];
        for (int d = 0; d < draws; d++) {
            double[] cb = new double[m]; for (int j = 0; j < m; j++) cb[rnd.nextInt(m)]++;
            double[] w = new double[n]; for (int i = 0; i < n; i++) w[i] = cb[block[i]];
            out[d] = nnls(cols, y, w, lam, 100);
        }
        return out;
    }

    /**
     * Model-driven scalar Kalman filter + Rauch-Tung-Striebel smoother for battery level along one continuous discharge chain.
     * Prediction: level falls by the learned context rate (rate[k] %/h over dt[k] h) with process noise (kappa*rate*dt)^2.
     * Measurements: the integer level (quantisation = uniform, variance 1/12) and optionally a finer charge-counter percentage (NaN = absent).
     * Returns {smoothed level, variance}: sub-percent resolution and a per-sample uncertainty that downstream fits use as weights.
     * dt[0], rate[0] unused (first sample has no predecessor).
     */
    static double[][] smooth(double[] dt, double[] rate, double[] lvl, double[] ctr, double kappa) { return smooth(dt, rate, lvl, ctr, kappa, 0.09); }
    static double[][] smooth(double[] dt, double[] rate, double[] lvl, double[] ctr, double kappa, double rc) {
        int n = lvl.length; double[] xf = new double[n], pf = new double[n], xp = new double[n], pp = new double[n];
        for (int k = 0; k < n; k++) {
            double x, p;
            if (k == 0) { x = lvl[0]; p = 1.0 / 12; xp[0] = x; pp[0] = p; }
            else { double r = Math.max(0, rate[k]); x = xf[k - 1] - r * dt[k]; p = pf[k - 1] + sq(kappa * r * dt[k]) + 1e-4 * dt[k]; xp[k] = x; pp[k] = p; }
            double R = 1.0 / 12; double z = lvl[k];
            { double K = p / (p + R); x += K * (z - x); p *= 1 - K; }
            if (!Double.isNaN(ctr[k])) { double Rc = rc, K = p / (p + Rc); x += K * (ctr[k] - x); p *= 1 - K; }
            xf[k] = x; pf[k] = p;
        }
        double[] xs = xf.clone(), ps = pf.clone();
        for (int k = n - 2; k >= 0; k--) { double c = pf[k] / pp[k + 1]; xs[k] = xf[k] + c * (xs[k + 1] - xp[k + 1]); ps[k] = pf[k] + c * c * (ps[k + 1] - pp[k + 1]); }
        return new double[][]{xs, ps};
    }
    private static double sq(double v) { return v * v; }

    /** Split-conformal quantile: the ceil((n+1)(1-alpha))-th smallest score, so a new score falls below it with probability >= 1-alpha. NaN if too few. */
    /** Weighted quantile (first value whose cumulative weight reaches p of the total). */
    static double wquantile(double[] x, double[] w, double p) {
        Integer[] o = new Integer[x.length]; double z = 0; for (int i = 0; i < o.length; i++) { o[i] = i; z += w[i]; }
        java.util.Arrays.sort(o, (a, b) -> Double.compare(x[a], x[b])); double c = 0; for (int i : o) { c += w[i]; if (c >= p * z - 1e-12) return x[i]; } return x[o[o.length - 1]];
    }
    static double conformal(double[] scores, double alpha) {
        int n = scores.length; int k = (int) Math.ceil((n + 1) * (1 - alpha)); if (n < 5 || k > n) return Double.NaN;
        double[] c = scores.clone(); Arrays.sort(c); return c[k - 1];
    }

    /**
     * Information-driven sampling interval (minutes). One sample carries information about the drain rate that grows with the drop it spans,
     * x = rate*tau, as I(x) = x^2 / (s^2 + kappa^2 x^2): quantisation noise (s^2 = 2/12) dominates short spans, context mixing (kappa) caps long ones.
     * Waiting until I reaches 80% of its ceiling gives x* = 2 s / kappa points of drop. Clamped to [lo, hi] minutes.
     */
    static double nextDelayMin(double ratePerH, double kappa, double lo, double hi) {
        double xStar = 2 * Math.sqrt(2.0 / 12) / kappa;
        if (!(ratePerH > 1e-6)) return hi;
        return Math.max(lo, Math.min(hi, 60 * xStar / ratePerH));
    }

    /** First-order thermal model fitted to temperature samples: dT/dt = c - k T + h P. tau = 1/k (min), ambient = c/k, gain = h/k (°C per W). */
    static final class Thermal { double tau = Double.NaN, ambient = Double.NaN, gain = Double.NaN, seTau = Double.NaN; int n; boolean hasGain; }
    /** t in minutes, temp in °C, pow in W; consecutive pairs (i, i+1) within one run only are passed via `link` (true = pair i->i+1 is valid). */
    static Thermal thermal(double[] t, double[] temp, double[] pow, boolean[] link) {
        Thermal r = new Thermal(); int m = 0; double[] y = new double[t.length], T = new double[t.length], P = new double[t.length];
        for (int i = 0; i + 1 < t.length; i++) if (link[i] && t[i + 1] > t[i]) { y[m] = (temp[i + 1] - temp[i]) / (t[i + 1] - t[i]); T[m] = (temp[i] + temp[i + 1]) / 2; P[m] = (pow[i] + pow[i + 1]) / 2; m++; }
        r.n = m; if (m < 10) return r;
        double mT = 0, mP = 0; for (int i = 0; i < m; i++) { mT += T[i]; mP += P[i]; } mT /= m; mP /= m;
        double vT = 0, vP = 0; for (int i = 0; i < m; i++) { vT += sq(T[i] - mT); vP += sq(P[i] - mP); } vT /= m; vP /= m;
        if (Math.sqrt(vT) < 0.15) return r;                 // temperature never moved: nothing to identify
        boolean usePow = Math.sqrt(vP) > 0.4;               // constant power would be collinear with the intercept
        int q = usePow ? 3 : 2; double[][] A = new double[q][q + 1];
        for (int i = 0; i < m; i++) { double[] x = usePow ? new double[]{1, T[i], P[i]} : new double[]{1, T[i]}; for (int a = 0; a < q; a++) { for (int b = 0; b < q; b++) A[a][b] += x[a] * x[b]; A[a][q] += x[a] * y[i]; } }
        double[][] inv = invert(A, q); if (inv == null) return r;
        double[] beta = new double[q]; for (int a = 0; a < q; a++) for (int b = 0; b < q; b++) beta[a] += inv[a][b] * A[b][q];
        double sse = 0; for (int i = 0; i < m; i++) { double e = y[i] - beta[0] - beta[1] * T[i] - (usePow ? beta[2] * P[i] : 0); sse += e * e; }
        double s2 = sse / Math.max(1, m - q), k = -beta[1]; if (k <= 1e-4) return r;
        double seK = Math.sqrt(s2 * inv[1][1]); if (seK > 0.6 * k) return r;
        r.tau = 1 / k; r.seTau = seK / (k * k); r.ambient = beta[0] / k; r.hasGain = usePow; r.gain = usePow ? beta[2] / k : Double.NaN;
        return r;
    }
    /** Gauss-Jordan inverse of the leading q x q block of A (small, q <= 3). */
    private static double[][] invert(double[][] A, int q) {
        double[][] M = new double[q][2 * q]; for (int i = 0; i < q; i++) { for (int j = 0; j < q; j++) M[i][j] = A[i][j]; M[i][q + i] = 1; }
        for (int c = 0; c < q; c++) {
            int p = c; for (int r = c + 1; r < q; r++) if (Math.abs(M[r][c]) > Math.abs(M[p][c])) p = r;
            if (Math.abs(M[p][c]) < 1e-12) return null; double[] tmp = M[c]; M[c] = M[p]; M[p] = tmp;
            double d = M[c][c]; for (int j = 0; j < 2 * q; j++) M[c][j] /= d;
            for (int r = 0; r < q; r++) if (r != c) { double f = M[r][c]; for (int j = 0; j < 2 * q; j++) M[r][j] -= f * M[c][j]; }
        }
        double[][] out = new double[q][q]; for (int i = 0; i < q; i++) for (int j = 0; j < q; j++) out[i][j] = M[i][q + j]; return out;
    }

    /** Pool-adjacent-violators: the non-decreasing sequence closest (weighted least squares) to y. O(n). */
    static double[] isotonic(double[] y, double[] w) {
        int n = y.length; double[] v = new double[n], ww = new double[n]; int[] len = new int[n]; int m = 0;
        for (int i = 0; i < n; i++) {
            v[m] = y[i]; ww[m] = w[i]; len[m] = 1; m++;
            while (m > 1 && v[m - 2] > v[m - 1]) { double t = ww[m - 2] + ww[m - 1]; v[m - 2] = (v[m - 2] * ww[m - 2] + v[m - 1] * ww[m - 1]) / t; ww[m - 2] = t; len[m - 2] += len[m - 1]; m--; }
        }
        double[] out = new double[n]; int k = 0; for (int b = 0; b < m; b++) for (int q = 0; q < len[b]; q++) out[k++] = v[b]; return out;
    }

    /** Lanczos log-gamma (g = 7), for the Student-t predictive below. */
    static double lgamma(double x) {
        if (x < 0.5) return Math.log(Math.PI / Math.abs(Math.sin(Math.PI * x))) - lgamma(1 - x);
        x -= 1; double[] c = {0.99999999999980993, 676.5203681218851, -1259.1392167224028, 771.32342877765313, -176.61502916214059, 12.507343278686905, -0.13857109526572012, 9.9843695780195716e-6, 1.5056327351493116e-7};
        double a = c[0], t = x + 7.5; for (int i = 1; i < 9; i++) a += c[i] / (x + i);
        return 0.5 * Math.log(2 * Math.PI) + (x + 0.5) * Math.log(t) - t + Math.log(a);
    }

    /** Result of Bayesian online change-point detection: probability that the series changed within the last `recent` points, and the most likely start of the current regime. */
    static final class Bocpd { double pRecent, ll, hazard; int start; }
    /** Runs the detector at each hazard rate and keeps the one with the highest marginal likelihood of the series, so the expected time between changes is learned, not assumed. */
    static Bocpd bocpdBest(double[] x, double[] hazards, int recent, int cap) { Bocpd best = null; for (double h : hazards) { Bocpd b = bocpd(x, h, recent, cap); b.hazard = h; if (best == null || b.ll > best.ll) best = b; } return best; }
    /**
     * Adams & MacKay (2007) with a Normal-Gamma conjugate model (Student-t predictive) and constant hazard. Posterior over "run length" kept to `cap` entries.
     * Cost O(n * cap); memory O(cap).
     */
    static Bocpd bocpd(double[] x, double hazard, int recent, int cap) {
        Bocpd out = new Bocpd(); int n = x.length; if (n < 8) return out;
        double med = median(x), sd = Math.max(1.4826 * mad(x, med), 0.05 * Math.max(Math.abs(med), 1e-3) + 0.02);
        double[] mu = {med}, ka = {1}, al = {1}, be = {sd * sd}, p = {1};
        for (int t = 0; t < n; t++) {
            int m = p.length; double[] pred = new double[m];
            for (int r = 0; r < m; r++) {
                double df = 2 * al[r], sc2 = be[r] * (ka[r] + 1) / (al[r] * ka[r]), z = (x[t] - mu[r]);
                pred[r] = Math.exp(lgamma((df + 1) / 2) - lgamma(df / 2) - 0.5 * Math.log(df * Math.PI * sc2) - (df + 1) / 2 * Math.log(1 + z * z / (df * sc2)));
            }
            int m2 = Math.min(m + 1, cap); double[] np = new double[m2], nm = new double[m2], nk = new double[m2], na = new double[m2], nb = new double[m2];
            double cp = 0; for (int r = 0; r < m; r++) cp += p[r] * pred[r] * hazard;
            out.ll += Math.log(Math.max(1e-300, cp / hazard));
            np[0] = cp; nm[0] = med; nk[0] = 1; na[0] = 1; nb[0] = sd * sd;
            for (int r = 0; r < m && r + 1 < m2; r++) {
                np[r + 1] = p[r] * pred[r] * (1 - hazard);
                nm[r + 1] = (ka[r] * mu[r] + x[t]) / (ka[r] + 1); nk[r + 1] = ka[r] + 1; na[r + 1] = al[r] + 0.5; nb[r + 1] = be[r] + ka[r] * (x[t] - mu[r]) * (x[t] - mu[r]) / (2 * (ka[r] + 1));
            }
            double z = 0; for (double v : np) z += v; if (z <= 0) { return out; } for (int r = 0; r < m2; r++) np[r] /= z;
            mu = nm; ka = nk; al = na; be = nb; p = np;
        }
        int best = 0; for (int r = 1; r < p.length; r++) if (p[r] > p[best]) best = r;
        for (int r = 0; r <= Math.min(recent, p.length - 1); r++) out.pRecent += p[r];
        out.start = Math.max(0, n - best); return out;
    }

    /**
     * Shiryaev-Roberts e-detector on standard scores: R_t = (1 + R_{t-1}) * e_t with e_t = mean over delta in {1,2,3} of exp(delta z - delta^2 / 2).
     * Under "no change" each e_t has mean <= 1, so the average run length to a false alarm is >= c (Shin, Ramdas, Rinaldo): c = 40 means at most one
     * false alarm per 40 tested runs on average, by construction. z is clipped to [-5, 5] (clipping only lowers e). Resets after each alarm.
     */
    static final class Sr { double R; int[] alarms = new int[0]; }
    static Sr srDetector(double[] z, double c) {
        Sr o = new Sr(); double R = 0; java.util.ArrayList<Integer> al = new java.util.ArrayList<>();
        for (int t = 0; t < z.length; t++) {
            double q = Math.max(-5, Math.min(5, z[t])), e = 0; for (int d = 1; d <= 3; d++) e += Math.exp(d * q - d * d / 2.0) / 3;
            R = (1 + R) * e; if (R >= c) { al.add(t); R = 0; }
        }
        o.R = R; o.alarms = new int[al.size()]; for (int i = 0; i < o.alarms.length; i++) o.alarms[i] = al.get(i); return o;
    }

    /**
     * Adaptive measurement noise for the charge counter (Sage-Husa idea, robust form): compare the counter percentage with the level-only smoothed state.
     * var(resid) = Rc + var(state), so Rc = (1.4826*MAD)^2 - mean state variance. Clamped to [0.01, 9]. NaN when fewer than 20 paired points.
     */
    static double counterNoise(double[] ctr, double[] state, double[] stateVar) {
        java.util.ArrayList<Double> r = new java.util.ArrayList<>(); double sv = 0; int n = 0;
        for (int i = 0; i < ctr.length; i++) if (!Double.isNaN(ctr[i]) && !Double.isNaN(state[i])) { r.add(ctr[i] - state[i]); sv += stateVar[i]; n++; }
        if (n < 20) return Double.NaN;
        double[] a = new double[n]; for (int i = 0; i < n; i++) a[i] = r.get(i); double m = median(a), s = 1.4826 * mad(a, m);
        return Math.max(0.01, Math.min(9, s * s - sv / n));
    }

    /**
     * Capacity-fade outlook: health h(t) = a - b*sqrt(t) (the diffusion-limited growth law that dominates early calendar ageing), fitted with Theil-Sen on sqrt(t).
     * Returns {median, p10, p90} days from the last point until h reaches `target`, by bootstrap over points; null if fade is not clearly positive.
     */
    static double[] fadeOutlook(double[] days, double[] h, double target, long seed) {
        int n = days.length; if (n < 8) return null;
        double[] sx = new double[n]; for (int i = 0; i < n; i++) sx[i] = Math.sqrt(Math.max(0, days[i] - days[0]));
        double tNow = sx[n - 1]; java.util.Random rnd = new java.util.Random(seed); double[] res = new double[200]; int k = 0, pos = 0;
        for (int d = 0; d < 200; d++) {
            double[] bx = new double[n], by = new double[n]; Integer[] idx = new Integer[n]; for (int i = 0; i < n; i++) idx[i] = rnd.nextInt(n);
            java.util.Arrays.sort(idx); for (int i = 0; i < n; i++) { bx[i] = sx[idx[i]]; by[i] = h[idx[i]]; }
            double sl = theilSen(bx, by); if (Double.isNaN(sl)) continue;
            double[] ic = new double[n]; for (int i = 0; i < n; i++) ic[i] = by[i] - sl * bx[i]; double a = median(ic);
            if (sl < 0) { pos++; double ts = (a - target) / -sl; res[k++] = Math.max(0, ts * ts - tNow * tNow); }
        }
        if (k < 100 || pos < 0.9 * 200) return null;
        double[] r = java.util.Arrays.copyOf(res, k); return new double[]{median(r), quantile(r, 0.1), quantile(r, 0.9)};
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
     * f[d][h] = expected screen-on fraction in local hour h on day type d (0 weekday, 1 weekend; NaN = unknown -> fallback).
     * dow = Calendar.DAY_OF_WEEK at the start, so a simulation that crosses midnight switches profile. scale multiplies both rates.
     */
    /** Drain multipliers at level centres 80/45/22/8%, interpolated; set from the personal fit (1,1,1,1 = flat). */
    static volatile double[] LF = {1, 1, 1, 1};
    static double lf(double level) {
        double[] g = LF, c = {80, 45, 22, 8}; if (level >= c[0]) return g[0]; if (level <= c[3]) return g[3];
        for (int k = 0; k < 3; k++) if (level >= c[k + 1]) return g[k + 1] + (g[k] - g[k + 1]) * (level - c[k + 1]) / (c[k] - c[k + 1]);
        return 1;
    }
    static double runtime(double level, double rOn, double rOff, double[][] f, double fallback, int dow, int hour, int minute, double scale) {
        double left = level, t = 0; int steps = 0;
        double h = hour + minute / 60.0;
        while (steps++ < 480) { // cap 120 h
            double d = rate(rOn, rOff, f, fallback, dow, h, scale) * 0.25 * lf(left);
            if (d <= 0) { t += 0.25; h += 0.25; continue; }
            if (left <= d) return t + 0.25 * (left / d);
            left -= d; t += 0.25; h += 0.25;
        }
        return 120;
    }
    static double runtime(double level, double rOn, double rOff, double[] f24, double fallback, int hour, int minute, double scale) {
        return runtime(level, rOn, rOff, new double[][]{f24, f24}, fallback, Calendar.WEDNESDAY, hour, minute, scale);
    }
    private static double rate(double rOn, double rOff, double[][] f, double fallback, int dow, double h, double scale) {
        int day = ((int) Math.floor(h / 24) + dow - 1) % 7 + 1, hh = ((int) Math.floor(h)) % 24, wk = day == Calendar.SATURDAY || day == Calendar.SUNDAY ? 1 : 0;
        double fr = Double.isNaN(f[wk][hh]) ? fallback : f[wk][hh];
        return (fr * rOn + (1 - fr) * rOff) * scale;
    }
    /** Battery level after `hours`, same model as runtime(); floors at 0. */
    static double levelAfter(double level, double rOn, double rOff, double[][] f, double fallback, int dow, int hour, int minute, double hours, double scale) {
        double left = level, h = hour + minute / 60.0; int steps = (int) Math.ceil(hours * 4);
        for (int i = 0; i < steps; i++) {
            double frac = Math.min(1, hours * 4 - i);
            left -= rate(rOn, rOff, f, fallback, dow, h, scale) * 0.25 * frac * lf(left); h += 0.25;
            if (left <= 0) return 0;
        }
        return left;
    }
    static double levelAfter(double level, double rOn, double rOff, double[] f24, double fallback, int hour, int minute, double hours, double scale) {
        return levelAfter(level, rOn, rOff, new double[][]{f24, f24}, fallback, Calendar.WEDNESDAY, hour, minute, hours, scale);
    }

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
