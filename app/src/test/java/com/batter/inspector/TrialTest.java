package com.batter.inspector;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class TrialTest {
    @Test public void exactRandomisationTestMatchesHandCalculation() {
        // 4 pairs, B is lower every time by the same amount: only the two all-same-sign flips are as extreme -> p = 2/16
        Trial.Result r = Trial.test(new double[]{1, 1, 1, 1}, new double[]{0.9, 0.9, 0.9, 0.9});
        assertEquals(0.125, r.p, 1e-12); assertEquals(-10, r.effectPct, 1e-9); assertEquals(0.125, r.minP, 1e-12);
        assertTrue("pairs with a missing day are dropped", Trial.test(new double[]{1, 1, 1, 1, Double.NaN}, new double[]{0.9, 0.9, 0.9, 0.9, 1}).pairs == 4);
        assertTrue(Double.isNaN(Trial.test(new double[]{1, 1}, new double[]{0.9, 0.9}).p));
    }

    @Test public void falsePositiveRateIsControlledAndRealEffectsAreFound() {
        Random rnd = new Random(10); int nullHits = 0, effHits = 0, sims = 500;
        for (int s = 0; s < sims; s++) {
            double[] a = new double[8], b0 = new double[8], b1 = new double[8];
            for (int i = 0; i < 8; i++) { a[i] = 1 + 0.08 * rnd.nextGaussian(); b0[i] = 1 + 0.08 * rnd.nextGaussian(); b1[i] = 0.88 + 0.08 * rnd.nextGaussian(); }
            if (Trial.test(a, b0).p < 0.05) nullHits++; if (Trial.test(a, b1).p < 0.05) effHits++;
        }
        System.out.printf("TRIAL null rejections %.3f, power at -12%% with 8 pairs %.2f%n", nullHits / (double) sims, effHits / (double) sims);
        assertTrue("size must not exceed 5%: " + nullHits, nullHits / (double) sims <= 0.07); assertTrue("power " + effHits, effHits / (double) sims > 0.5);
    }

    @Test public void randomisationIsBalancedWithinPairsAndScheduleMapsDays() {
        String[] o = Trial.randomOrder(2000, new Random(1)); int ab = 0; for (String x : o) if (x.equals("AB")) ab++;
        assertEquals(1000, ab, 100);
        Trial.Plan p = new Trial.Plan(); p.start = 100; p.pairs = 2; p.order = new String[]{"BA", "AB"};
        assertEquals("B", Trial.armOn(p, 100)); assertEquals("A", Trial.armOn(p, 101)); assertEquals("A", Trial.armOn(p, 102)); assertEquals("B", Trial.armOn(p, 103)); assertNull(Trial.armOn(p, 104)); assertNull(Trial.armOn(p, 99));
    }

    @Test public void dayIndexAdjustsForScreenMixSoHeavyDaysAreNotBlamed() {
        Analytics.Fit f = new Analytics.Fit(); f.on = 10; f.off = 1; long day = Trial.today() - 3; long a = Trial.dayStart(day);
        List<Insights.Iv> ivs = new ArrayList<>();
        for (int i = 0; i < 12; i++) { Insights.Iv v = new Insights.Iv(); v.end = a + (i + 1) * 3600000L; v.dtH = 1; v.on = i < 6 ? 1 : 0; v.drop = v.on * 10 * 0.9 + (1 - v.on) * 0.9; ivs.add(v); }
        assertEquals(0.9, Trial.dayIndex(ivs, f, day), 1e-9);
        assertTrue(Double.isNaN(Trial.dayIndex(ivs, f, day + 1)));
    }
}
