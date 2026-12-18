package com.batter.inspector;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class BedtimeTest {
    @Test public void learnsWhenTheScreenGoesQuiet() {
        Insights.Report r = new Insights.Report(); r.hours = 100; r.f24 = new double[24];
        for (int h = 0; h < 24; h++) r.f24[h] = h >= 7 && h < 23 ? 0.4 : 0.02;
        assertEquals(23, Insights.bedtime(r));
        r.hours = 5; assertEquals(-1, Insights.bedtime(r)); // not enough data yet
        r.hours = 100; for (int h = 0; h < 24; h++) r.f24[h] = 0.4; assertEquals(-1, Insights.bedtime(r)); // never quiet
    }
}
