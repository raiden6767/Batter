package com.batter.inspector;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

/** Wall time of the heavy analysis on a 30-day history. A JVM (laptop) figure printed for the record; the bound only guards against an accidental blow-up. */
public class CostTest {
    @Test public void analysisCostOnThirtyDaysOfData() {
        long now = PipelineTest.now8am(); List<Db.S> h = PipelineTest.history(now, false, true); Units u = new Units(1, 1, 1);
        for (int i = 0; i < 3; i++) Insights.analyze(now, h, u, 0); // JIT warm-up
        int runs = 10; long t0 = System.nanoTime();
        for (int i = 0; i < runs; i++) Insights.analyze(now, h, u, 0);
        double ms = (System.nanoTime() - t0) / 1e6 / runs;
        System.out.printf("COST samples=%d analysis=%.0f ms per run (JVM wall, warm)%n", h.size(), ms);
        assertTrue("analysis took " + ms + " ms", ms < 2000);
    }
}
