package com.batter.inspector;

import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;

public class ExtrasTest {
    static final Units U = new Units(1000, 1, 1000);
    static Db.S s(long wall, long el, double lvl, int plug, int tempTenths, long chgUah, long mv) {
        Db.S x = new Db.S(); x.wall = wall; x.el = el; x.boot = 1; x.lvl = lvl; x.plug = plug; x.status = plug != 0 ? 2 : 3; x.temp = tempTenths; x.chg = chgUah; x.volt = mv; x.mode = Collector.PASSIVE; return x;
    }
    static Insights.Iv iv(long s0, double h, double on, double rateOn) {
        Insights.Iv v = new Insights.Iv(); v.s0 = s0; v.end = s0 + (long) (h * 3600000); v.dtH = h; v.on = on; v.rateOn = rateOn; v.rawDrop = v.drop = rateOn * h * on + 0.3 * h * (1 - on); return v;
    }

    @Test public void dwellCountsLowHighHotGaugeJumpsAndEnergy() {
        List<Db.S> l = new ArrayList<>(); long t = 1_000_000_000L, el = 5_000_000L;
        l.add(s(t, el, 15, 0, 300, 3_000_000, 3700));
        l.add(s(t + 3600000, el + 3600000, 14, 0, 300, 2_900_000, 3700));        // 1 h under 20%
        l.add(s(t + 7200000, el + 7200000, 90.5, 1, 410, 3_000_000, 4100));      // charging, hot afterwards
        l.add(s(t + 10800000, el + 10800000, 95, 1, 410, 3_500_000, 4100));      // 1 h hot + above 90, +500 mAh
        l.add(s(t + 10800000 + 300000, el + 10800000 + 300000, 95, 0, 300, 3_500_000, 4000));
        l.add(s(t + 10800000 + 900000, el + 10800000 + 900000, 80, 0, 300, 3_400_000, 4000)); // 15-point jump in 10 min while unplugged
        Extras.Dwell d = Extras.dwell(l, U, 0);
        assertEquals(2.0, d.hLow, 1e-6); assertTrue(d.hHot >= 0.99 && d.hHotCharging >= 0.99); assertTrue(d.hHigh >= 1.0);
        assertEquals(1, d.gaugeJumps); assertEquals(41.0, d.hottest, 1e-9);
        assertEquals(0.5 * 4.1 / 0.85 / 1000, d.kwh, 1e-6); // 500 mAh at 4.1 V, 85% efficient
        assertTrue(Double.isNaN(d.score())); // under 12 h of data: no score
    }

    @Test public void dayTypesSeparatesLightFromHeavyDays() {
        List<double[]> days = new ArrayList<>();
        for (int i = 0; i < 12; i++) { boolean heavy = i % 3 == 0; days.add(new double[]{i * 86400000.0, 20, heavy ? 6 : 2, heavy ? 70 : 35}); }
        Extras.Types t = Extras.dayTypes(days); assertNotNull(t);
        assertEquals(2.4, t.on[0], 0.05); assertEquals(7.2, t.on[1], 0.05); assertTrue(t.drain[1] > t.drain[0]); assertEquals(8 / 12.0, t.lightShare, 1e-9);
        for (double[] d : days) d[2] = 3; assertNull(Extras.dayTypes(days));
    }

    @Test public void naturalExperimentFindsARealSettingEffectAndNotANullOne() {
        long day = 86400000L, t0 = 1_700_000_000_000L; List<Insights.Iv> real = new ArrayList<>(), nul = new ArrayList<>(); StringBuilder log = new StringBuilder();
        Random rnd = new Random(3);
        for (int d = 0; d < 16; d++) {
            boolean on = d % 2 == 1; long a = t0 + d * day; log.append(a - 1000).append(",dark mode,").append(on ? "on" : "off").append(';');
            real.add(iv(a + 3600000, 3, 0.9, (on ? 10 : 14) + 0.3 * rnd.nextGaussian())); nul.add(iv(a + 3600000, 3, 0.9, 12 + 0.8 * rnd.nextGaussian()));
        }
        List<Extras.Nat> r = Extras.natural(real, log.toString()); assertEquals(1, r.size());
        assertTrue("effect " + r.get(0).effect, Math.abs(r.get(0).effect - 4) < 0.5 || Math.abs(r.get(0).effect + 4) < 0.5); assertTrue("p " + r.get(0).p, r.get(0).p < 0.01);
        List<Extras.Nat> q = Extras.natural(nul, log.toString()); assertTrue("null p " + (q.isEmpty() ? -1 : q.get(0).p), q.isEmpty() || q.get(0).p > 0.05);
        assertEquals("on", Extras.lastValue(log.toString(), "dark mode")); assertNull(Extras.lastValue("", "dark mode"));
    }

    @Test public void liveLineAndSummaryAndTripPlan() {
        Insights.Report r = new Insights.Report(); long now = 1_700_000_000_000L; r.now = now;
        List<Db.S> rec = new ArrayList<>(); for (int i = 0; i <= 4; i++) rec.add(s(now - (4 - i) * 1800000L, 1_000_000L + i * 1800000L, 66 - i * 3, 0, 300, 0, 3800)); // 3 points per 30 min = 6 %/h
        Db.S last = rec.get(4); String line = Insights.liveLine(rec, last, "", "", 0); assertNotNull(line); assertTrue(line, line.startsWith("6.0 %/h") && line.contains("at this rate"));
        assertTrue(line, line.contains("9 h 0 min") || line.contains("9 h"));
        StringBuilder fon = new StringBuilder(); for (int i = 0; i < 24; i++) fon.append(i < 8 ? 0.02 : 0.2).append(i < 23 ? "," : "");
        String pm = Insights.liveLine(rec, last, "12,0.5", fon.toString(), 0); assertNotNull(pm); assertTrue(pm, pm.contains("your usual day") && pm.startsWith("6.0 %/h"));
        String pm2 = Insights.liveLine(rec, last, "12,0.5", fon.toString(), 0.5); assertNotEquals(pm, pm2); assertNotNull(Insights.liveLine(rec, last, "garbage", "x", 0));
        Db.S plugged = s(now, 1_000_000L + 4 * 1800000L, 54, 1, 300, 0, 3800); assertNull(Insights.liveLine(rec, plugged, "", "", 0));
        List<Db.S> flat = new ArrayList<>(); for (int i = 0; i <= 4; i++) flat.add(s(now - (4 - i) * 1800000L, 1_000_000L + i * 1800000L, 66, 0, 300, 0, 3800)); assertNull("no drop: no estimate", Insights.liveLine(flat, flat.get(4), "", "", 0));
        assertNull(Insights.liveLine(null, last, "", "", 0));
        assertTrue(Insights.summary(r).startsWith("Battery report"));
        assertNull("still learning: no trip plan", Insights.plan2(r, 8, 1));
    }
}
