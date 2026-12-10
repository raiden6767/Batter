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
}
