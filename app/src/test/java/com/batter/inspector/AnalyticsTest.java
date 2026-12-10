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

    @Test public void theilSenResistsOutliersAndLevelAfterMatchesRuntime() {
        double[] x = new double[20], y = new double[20]; for (int i = 0; i < 20; i++) { x[i] = i; y[i] = 5000 - 3 * i; } y[4] = 100; y[17] = 9000;
        assertEquals(-3, Analytics.theilSen(x, y), 0.01);
        double[] f = new double[24]; java.util.Arrays.fill(f, Double.NaN);
        double t = Analytics.runtime(80, 10, 1, f, 0.3, 9, 0, 1);
        assertEquals(0, Analytics.levelAfter(80, 10, 1, f, 0.3, 9, 0, t + 0.5, 1), 1e-9);
        assertEquals(80 - 0.3 * 10 * 2 - 0.7 * 1 * 2, Analytics.levelAfter(80, 10, 1, f, 0.3, 9, 0, 2, 1), 1e-6);
    }

    @Test public void modelDrivenSmootherBeatsRawIntegerLevelsAtRecoveringDrops() {
        java.util.Random rnd = new java.util.Random(5); double rawSq = 0, smSq = 0; int cnt = 0;
        for (int trial = 0; trial < 40; trial++) {
            int n = 30; double[] dt = new double[n], rate = new double[n], truth = new double[n], lvl = new double[n], ctr = new double[n];
            double x = 80 + rnd.nextDouble() * 10;
            for (int k = 0; k < n; k++) {
                double r = rnd.nextInt(3) == 0 ? 10 : 0.8; dt[k] = 0.5; rate[k] = r;
                if (k > 0) x -= r * dt[k] * (1 + 0.12 * rnd.nextGaussian());   // the model is only approximately right
                truth[k] = x; lvl[k] = Math.round(x); ctr[k] = rnd.nextBoolean() ? x + 0.3 * rnd.nextGaussian() : Double.NaN;
            }
            double[][] sm = Analytics.smooth(dt, rate, lvl, ctr, 0.25);
            for (int k = 1; k < n; k++) { double dTrue = truth[k - 1] - truth[k]; rawSq += sq(lvl[k - 1] - lvl[k] - dTrue); smSq += sq(sm[0][k - 1] - sm[0][k] - dTrue); cnt++; }
            assertTrue(sm[1][5] > 0 && sm[1][5] < 1.0 / 12);
        }
        double raw = Math.sqrt(rawSq / cnt), smo = Math.sqrt(smSq / cnt);
        System.out.printf("SMOOTH rmse raw %.3f smoothed %.3f%n", raw, smo);
        assertTrue("smoothed drops must be closer to truth: " + raw + " vs " + smo, smo < 0.85 * raw);
    }
    static double sq(double v) { return v * v; }

    @Test public void conformalQuantileAndSamplingRule() {
        double[] sc = new double[19]; for (int i = 0; i < 19; i++) sc[i] = i + 1;
        assertEquals(18, Analytics.conformal(sc, 0.1), 0);        // ceil(20*0.9) = 18th smallest
        assertTrue(Double.isNaN(Analytics.conformal(new double[]{1, 2, 3}, 0.1)));
        assertEquals(15, Analytics.nextDelayMin(20, 0.25, 15, 120), 0);   // heavy use: sample often
        assertEquals(120, Analytics.nextDelayMin(0.5, 0.25, 15, 120), 0); // quiet standby: rarely
        assertTrue(Analytics.nextDelayMin(4, 0.25, 15, 120) > Analytics.nextDelayMin(8, 0.25, 15, 120));
    }

    @Test public void thermalModelRecoversTimeConstantAndHeatingGain() {
        java.util.Random rnd = new java.util.Random(2); int n = 200; double tau = 12, amb = 24, gain = 3.0, T = 26; // gain: °C per W
        double[] t = new double[n], temp = new double[n], pow = new double[n]; boolean[] link = new boolean[n];
        for (int i = 0; i < n; i++) {
            double P = (i / 25) % 2 == 0 ? 1.0 : 6.0 + 0.5 * rnd.nextGaussian(); t[i] = i * 5; pow[i] = P;
            temp[i] = Math.round((T + 0.03 * rnd.nextGaussian()) * 10) / 10.0; link[i] = true;
            T += 5 * ((amb + gain * P - T) / tau);
        }
        Analytics.Thermal r = Analytics.thermal(t, temp, pow, link);
        assertFalse(Double.isNaN(r.tau)); assertEquals(tau, r.tau, 4); assertEquals(amb, r.ambient, 2.5); assertTrue(r.hasGain); assertEquals(gain, r.gain, 1.0);
    }

    @Test public void weekendProfileChangesTheForecastAcrossMidnight() {
        double[][] f = new double[2][24]; java.util.Arrays.fill(f[0], 0.05); java.util.Arrays.fill(f[1], 0.5);
        double wk = Analytics.runtime(100, 12, 1, f, 0.1, java.util.Calendar.TUESDAY, 9, 0, 1), we = Analytics.runtime(100, 12, 1, f, 0.1, java.util.Calendar.SATURDAY, 9, 0, 1);
        assertTrue("weekend heavier use -> shorter", we < wk);
        double fri = Analytics.runtime(100, 12, 1, f, 0.1, java.util.Calendar.FRIDAY, 20, 0, 1), tue = Analytics.runtime(100, 12, 1, f, 0.1, java.util.Calendar.TUESDAY, 20, 0, 1);
        assertTrue("Friday evening runs into the weekend profile", fri < tue);
        assertEquals(Analytics.runtime(70, 12, 1, f[0], 0.1, 9, 0, 1), Analytics.runtime(70, 12, 1, new double[][]{f[0], f[0]}, 0.1, java.util.Calendar.MONDAY, 9, 0, 1), 1e-9);
    }

    @Test public void isotonicRegressionIsMonotoneAndOptimalOnAKnownCase() {
        double[] y = {1, 3, 2, 4, 3.5, 5}, w = {1, 1, 1, 1, 1, 1}; double[] f = Analytics.isotonic(y, w);
        for (int i = 1; i < f.length; i++) assertTrue(f[i] >= f[i - 1]);
        assertEquals(2.5, f[1], 1e-9); assertEquals(2.5, f[2], 1e-9); assertEquals(3.75, f[3], 1e-9); assertEquals(3.75, f[4], 1e-9);
    }

    @Test public void bayesianChangePointSeesShiftButNotNoise() {
        double calm = 0, shifted = 0; int trials = 30;
        for (int sd = 0; sd < trials; sd++) {
            java.util.Random r = new java.util.Random(sd); double[] a = new double[40], b = new double[40];
            for (int i = 0; i < 40; i++) { a[i] = Math.log(0.7) + 0.1 * r.nextGaussian(); b[i] = Math.log(i < 34 ? 0.7 : 1.4) + 0.1 * r.nextGaussian(); }
            calm += Analytics.bocpd(a, 0.01, 8, 80).pRecent / trials; shifted += Analytics.bocpd(b, 0.01, 8, 80).pRecent / trials;
        }
        System.out.printf("BOCPD calm %.2f shifted %.2f%n", calm, shifted);
        assertTrue("no shift should rarely look like one: " + calm, calm < 0.25); assertTrue("shift should be seen: " + shifted, shifted > 0.8);
        assertEquals(34, Analytics.bocpd(shiftSeries(), 0.01, 8, 80).start, 3);
    }
    static double[] shiftSeries() { java.util.Random r = new java.util.Random(99); double[] b = new double[40]; for (int i = 0; i < 40; i++) b[i] = Math.log(i < 34 ? 0.7 : 1.4) + 0.05 * r.nextGaussian(); return b; }

    @Test public void eDetectorKeepsItsFalseAlarmBudget() {
        java.util.Random r = new java.util.Random(3); int steps = 40000, alarms = 0; double[] z = new double[steps];
        for (int i = 0; i < steps; i++) z[i] = r.nextGaussian();
        alarms = Analytics.srDetector(z, 40).alarms.length;
        System.out.printf("SR false alarms %d in %d null steps (budget <= %d)%n", alarms, steps, steps / 40);
        assertTrue("average run length must be >= 40: alarms " + alarms, alarms <= steps / 40);
        double[] sh = new double[30]; for (int i = 0; i < 30; i++) sh[i] = i < 10 ? r.nextGaussian() : 3 + r.nextGaussian();
        Analytics.Sr d = Analytics.srDetector(sh, 40); assertTrue(d.alarms.length > 0 && d.alarms[0] < 15);
    }

    @Test public void counterNoiseIsLearnedPerDevice() {
        java.util.Random r = new java.util.Random(6); double[] noise = {0.1, 0.5, 2.0}, est = new double[3];
        for (int c = 0; c < 3; c++) {
            int n = 200; double[] dt = new double[n], rate = new double[n], lvl = new double[n], ctr = new double[n];
            double x = 95; for (int k = 0; k < n; k++) { dt[k] = 0.5; rate[k] = 1; if (k > 0) x -= 0.5 * (1 + 0.1 * r.nextGaussian()) * (k % 40 == 0 ? 0 : 1); lvl[k] = Math.round(x); ctr[k] = x + noise[c] * r.nextGaussian(); if (x < 10) x = 95; }
            double[] none = new double[n]; java.util.Arrays.fill(none, Double.NaN); double[][] sm = Analytics.smooth(dt, rate, lvl, none, 0.25);
            est[c] = Analytics.counterNoise(ctr, sm[0], sm[1]);
        }
        System.out.printf("COUNTER noise var est %s (truth %.2f %.2f %.2f)%n", java.util.Arrays.toString(est), 0.01, 0.25, 4.0);
        assertTrue(est[0] < est[1] && est[1] < est[2]); assertEquals(4.0, est[2], 2.0);
    }

    @Test public void fadeOutlookForecastsWhenCapacityEndsTheLimit() {
        java.util.Random r = new java.util.Random(4); int n = 40; double[] d = new double[n], h = new double[n];
        for (int i = 0; i < n; i++) { d[i] = i * 10; h[i] = 100 - 0.5 * Math.sqrt(d[i]) + 0.3 * r.nextGaussian(); } // reaches 85% at t = 900 days
        double[] o = Analytics.fadeOutlook(d, h, 85, 1); assertNotNull(o);
        double remaining = 900 - d[n - 1];
        System.out.printf("RUL %.0f [%.0f,%.0f] truth %.0f%n", o[0], o[1], o[2], remaining);
        assertTrue(o[1] <= remaining * 1.15 && o[2] >= remaining * 0.85); assertNull(Analytics.fadeOutlook(d, new double[n], 85, 1));
    }
}
