package com.batter.inspector;

import static org.junit.Assert.*;
import org.junit.Test;

public class AnalyticsTest {
    @Test public void medianAndMad() {
        double[] a = {1, 2, 3, 4, 100};
        assertEquals(3, Analytics.median(a), 1e-9);
        assertEquals(1, Analytics.mad(a, 3), 1e-9); // |x-3| = 2,1,0,1,97 -> median 1
        assertTrue(Double.isNaN(Analytics.median(new double[0])));
    }
    @Test public void robustZIgnoresOutlierInBaselineAndRespectsFloor() {
        double[] base = {0.6, 0.7, 0.8, 0.7, 0.65, 0.75, 5.0};
        double med = Analytics.median(base), mad = Analytics.mad(base, med);
        assertTrue(Analytics.robustZ(2.0, med, mad, 0.15) > 3.5);
        assertTrue(Analytics.robustZ(0.8, med, mad, 0.15) < 3.5);
        assertTrue(Math.abs(Analytics.robustZ(0.8, 0.7, 0, 0.2)) < 1); // zero MAD must not explode
    }
    @Test public void fitRecoversOnAndOffRatesFromMixedIntervals() {
        double on = 14, off = 0.8; // %/h
        double[] frac = {1, 0, 0.5, 0.2, 0.9, 0, 0.35, 0.6, 0, 1, 0.1, 0};
        double[] dt = {0.5, 1.5, 0.5, 0.5, 0.5, 1.0, 0.5, 0.5, 1.5, 0.5, 0.5, 1.0};
        int n = frac.length; double[] d = new double[n], on_ = new double[n], off_ = new double[n];
        for (int i = 0; i < n; i++) { on_[i] = frac[i] * dt[i]; off_[i] = (1 - frac[i]) * dt[i]; d[i] = on * on_[i] + off * off_[i]; }
        Analytics.Fit f = Analytics.fit(d, on_, off_);
        assertEquals(on, f.on, 1e-6); assertEquals(off, f.off, 1e-6);
    }
    @Test public void fitWithOnlyOffDataGivesOffOnly() {
        Analytics.Fit f = Analytics.fit(new double[]{0.8, 1.6, 0.4}, new double[]{0, 0, 0}, new double[]{1, 2, 0.5});
        assertEquals(0.8, f.off, 1e-9); assertTrue(Double.isNaN(f.on));
    }
    @Test public void runtimeConstantRateMatchesClosedForm() {
        double[] f24 = new double[24]; java.util.Arrays.fill(f24, Double.NaN);
        assertEquals(50 / 2.0, Analytics.runtime(50, 2, 2, f24, 0.3, 9, 0, 1), 0.01);
    }
    @Test public void runtimeUsesTimeOfDay() {
        double[] f24 = new double[24]; java.util.Arrays.fill(f24, 0); for (int h = 8; h < 20; h++) f24[h] = 1; // on by day, off at night
        double day = Analytics.runtime(60, 10, 1, f24, 0, 8, 0, 1), night = Analytics.runtime(60, 10, 1, f24, 0, 20, 0, 1);
        assertTrue(night > day * 2);
        assertTrue(Analytics.runtime(60, 10, 1, f24, 0, 8, 0, 1.3) < day);
    }
    @Test public void capacityRange() {
        Analytics.Cap c = Analytics.capacity(new double[]{4800, 5000, 5100});
        assertEquals(5000, c.med, 1e-9); assertEquals(4800, c.lo, 1e-9); assertEquals(5100, c.hi, 1e-9);
        assertTrue(Double.isNaN(Analytics.capacity(new double[0]).med));
    }
    @Test public void ewmaAndQuantile() {
        assertEquals(10, Analytics.ewma(new double[]{10, 10, 10}, 0.3), 1e-9);
        assertEquals(2.5, Analytics.quantile(new double[]{1, 2, 3, 4}, 0.5), 1e-9);
    }

    @Test public void robustFitIgnoresMislabelledIntervals() {
        java.util.Random r = new java.util.Random(3); int n = 80; double[] d = new double[n], on = new double[n], off = new double[n];
        for (int i = 0; i < n; i++) { double f = r.nextDouble(); double dt = 0.5; on[i] = f * dt; off[i] = (1 - f) * dt; d[i] = 14 * on[i] + 0.8 * off[i] + 0.05 * r.nextGaussian(); }
        for (int i = 0; i < 4; i++) d[i * 20] += 12; // four intervals that secretly contained a charge/anomaly
        Analytics.Fit plain = Analytics.fitW(d, on, off, ones(n)), robust = Analytics.fit(d, on, off);
        assertTrue(Math.abs(robust.on - 14) < Math.abs(plain.on - 14) || Math.abs(robust.off - 0.8) < Math.abs(plain.off - 0.8));
        assertEquals(14, robust.on, 1.2); assertEquals(0.8, robust.off, 0.5);
    }
    static double[] ones(int n) { double[] w = new double[n]; java.util.Arrays.fill(w, 1); return w; }

    /** 90% intervals should cover the truth most of the time across many simulated datasets (checks calibration, not one lucky draw). */
    @Test public void blockBootstrapIntervalsAreRoughlyCalibrated() {
        int covered = 0, runs = 60; double width = 0;
        for (int seed = 0; seed < runs; seed++) {
            java.util.Random r = new java.util.Random(100 + seed); int n = 200; double[] d = new double[n], on = new double[n], off = new double[n]; int[] blk = new int[n];
            for (int i = 0; i < n; i++) { double f = r.nextDouble(); on[i] = f * 0.5; off[i] = (1 - f) * 0.5; d[i] = 10 * on[i] + 1.0 * off[i] + 0.3 * r.nextGaussian(); blk[i] = i / 10; }
            double[][] b = Analytics.bootstrap(d, on, off, blk, 120, seed);
            assertTrue(b.length >= 100);
            double[] ons = new double[b.length]; for (int i = 0; i < b.length; i++) ons[i] = b[i][0];
            double lo = Analytics.quantile(ons, 0.05), hi = Analytics.quantile(ons, 0.95); width += hi - lo;
            if (lo <= 10 && 10 <= hi) covered++;
        }
        System.out.println("BOOT coverage " + covered + "/" + runs + " mean width " + width / runs);
        assertTrue("coverage " + covered + "/" + runs, covered >= 0.8 * runs); // nominal 90%; block bootstrap with 20 blocks is slightly optimistic
        assertTrue(width / runs < 3);
        assertEquals(0, Analytics.bootstrap(new double[10], new double[10], new double[10], new int[10], 50, 1).length); // one block => no honest resampling
    }

    @Test public void nnlsSplitsDrainAcrossAppsFromMixedIntervals() {
        java.util.Random r = new java.util.Random(11); int n = 300; double[] rate = {0.8, 3.0, 15, 6, 1.5}; // off, other, A, B, C (%/h)
        double[][] cols = new double[5][n]; double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            double dt = 0.5, onF = r.nextDouble(); cols[0][i] = dt * (1 - onF) ; double on = dt * onF;
            double a = on * r.nextDouble(), b = (on - a) * r.nextDouble(), c = (on - a - b) * r.nextDouble();
            cols[2][i] = a; cols[3][i] = b; cols[4][i] = c; cols[1][i] = on - a - b - c;
            for (int j = 0; j < 5; j++) y[i] += rate[j] * cols[j][i];
            y[i] += 0.08 * r.nextGaussian();
        }
        double[] x = Analytics.nnls(cols, y, ones(n), new double[]{0, 0, 0.1, 0.1, 0.1}, 400);
        for (int j = 0; j < 5; j++) assertEquals("col " + j, rate[j], x[j], Math.max(0.6, rate[j] * 0.12));
        for (double v : x) assertTrue(v >= 0);
    }

    @Test public void cusumFindsSustainedShiftButNotNoiseOrASpike() {
        java.util.Random r = new java.util.Random(2); double[] x = new double[24];
        for (int i = 0; i < 24; i++) x[i] = (i < 14 ? 0.7 : 1.4) + 0.05 * r.nextGaussian();
        Analytics.Change c = Analytics.cusum(x, 8);
        assertNotNull(c); assertTrue(c.idx >= 12 && c.idx <= 15); assertTrue(c.after > c.before * 1.6);
        double[] flat = new double[24]; for (int i = 0; i < 24; i++) flat[i] = 0.7 + 0.05 * r.nextGaussian();
        assertNull(Analytics.cusum(flat, 8));
        flat[15] = 3.0; assertNull("a single bad night is not a regime change", Analytics.cusum(flat, 8));
    }

    @Test public void theilSenResistsOutliersAndLevelAfterMatchesRuntime() {
        double[] x = new double[20], y = new double[20]; for (int i = 0; i < 20; i++) { x[i] = i; y[i] = 5000 - 3 * i; } y[4] = 100; y[17] = 9000;
        assertEquals(-3, Analytics.theilSen(x, y), 0.01);
        double[] f = new double[24]; java.util.Arrays.fill(f, Double.NaN);
        double t = Analytics.runtime(80, 10, 1, f, 0.3, 9, 0, 1);
        assertEquals(0, Analytics.levelAfter(80, 10, 1, f, 0.3, 9, 0, t + 0.5, 1), 1e-9);
        assertEquals(80 - 0.3 * 10 * 2 - 0.7 * 1 * 2, Analytics.levelAfter(80, 10, 1, f, 0.3, 9, 0, 2, 1), 1e-6);
    }
}
