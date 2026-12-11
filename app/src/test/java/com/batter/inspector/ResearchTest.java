package com.batter.inspector;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class ResearchTest {
    @Test public void researchExportCarriesNoNamesDatesOrBrightness() {
        List<Db.S> h = PipelineTest.history(PipelineTest.now8am(), false, true); h.get(3).top = "com.secret.bank"; h.get(3).br = 200;
        String out = CsvIO.research(h, "device: Test Phone\nandroid_sdk: 34");
        assertTrue(out.startsWith("# batter-research v1")); assertTrue(out.contains("# device: Test Phone"));
        assertFalse(out.contains("secret")); assertFalse("no calendar date", out.matches("(?s).*20\\d\\d-\\d\\d-\\d\\d.*"));
        String[] lines = out.split("\n"); long data = Arrays.stream(lines).filter(l -> !l.startsWith("#") && !l.startsWith("t_h") && !l.isEmpty()).count(); assertEquals(h.size(), data);
        assertTrue("time starts at zero", Arrays.stream(lines).filter(l -> !l.startsWith("#")).skip(1).findFirst().get().startsWith("0.00,"));
        assertFalse(CsvIO.research(new ArrayList<>(), "x").isEmpty());
    }

    @Test public void meterCheckSeparatesHonestCountersFromBrokenOnes() {
        assertTrue("11.5 Wh in battery of 13.2 Wh drawn", Insights.refCheck(3000, 3.85, 13.2).ok);
        assertFalse("counter claims more than the meter saw", Insights.refCheck(4500, 3.85, 13.2).ok);
        assertFalse("counter reads half", Insights.refCheck(1500, 3.85, 13.2).ok);
        assertTrue("unit mix-up is named", Insights.refCheck(3_000_000, 3.85, 13.2).verdict.contains("1000"));
        assertFalse(Insights.refCheck(Double.NaN, 3.85, 13).ok);
    }
}
