package com.batter.inspector;

import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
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

    static Extras.Live live() {
        Extras.Live L = new Extras.Live(); L.on = 12; L.off = 0.5; L.fb = 0.1; L.ok = true; L.plugH = 23; L.share = 0.3; L.onX = 3; L.offX = 0.3;
        for (int k = 0; k < 2; k++) for (int i = 0; i < 24; i++) L.fw[k][i] = i < 8 ? 0.02 : 0.2;
        L.app.put("com.insta", 14.0); return L;
    }
    static List<Db.S> rec(long now, int plug, double startLvl, double perStep) {
        List<Db.S> rec = new ArrayList<>(); for (int i = 0; i <= 4; i++) rec.add(s(now - (4 - i) * 1800000L, 1_000_000L + i * 1800000L, startLvl + i * perStep, plug, 300, 0, 3800)); return rec;
    }

    @Test public void notificationLinesUseTheModelAppRateChargePlanAndNetwork() {
        long now = System.currentTimeMillis(); List<Db.S> r = rec(now, 0, 66, -3); Db.S last = r.get(4); last.scr = 1; last.top = "com.insta"; last.net = 1;
        List<String> a = Extras.lines(live(), r, last, p -> "Instagram");
        assertTrue(a.toString(), a.size() >= 2 && a.get(0).startsWith("6.0 %/h · ~") && a.get(0).endsWith("left"));
        assertTrue(a.get(1), a.get(1).startsWith("Instagram: ~14 %/h"));
        last.net = 2; List<String> b = Extras.lines(live(), r, last, p -> "Instagram"); assertNotEquals("mobile data changes the estimate", a.get(0), b.get(0));
        last.scr = 0; assertEquals(1, Extras.lines(live(), r, last, p -> p).stream().filter(x -> x.contains("%/h")).count() - Extras.lines(live(), r, last, p -> p).stream().filter(x -> x.contains("Instagram")).count());
        Extras.Live noModel = new Extras.Live(); List<String> c = Extras.lines(noModel, r, last, p -> p); assertEquals(1, c.size()); assertTrue(c.get(0), c.get(0).contains("at this rate"));
        List<Db.S> flat = rec(now, 0, 66, 0); assertTrue(Extras.lines(live(), flat, flat.get(4), p -> p).isEmpty()); // no drop: nothing to say
        assertTrue(Extras.lines(live(), null, last, p -> p).isEmpty());
    }

    @Test public void chargingLineAndSavedStateRoundTrip() {
        long now = System.currentTimeMillis(); List<Db.S> r = rec(now, 1, 40, 4); // +8 %/h
        List<String> a = Extras.lines(live(), r, r.get(4), p -> p); assertEquals(1, a.size()); assertTrue(a.get(0), a.get(0).startsWith("+8 %/h") && a.get(0).contains("80% in"));
        List<Db.S> still = rec(now, 1, 40, 0); assertTrue(Extras.lines(live(), still, still.get(4), p -> p).isEmpty());
        android.content.Context ctx = org.robolectric.RuntimeEnvironment.getApplication(); // garbage in the pref must never throw
        P.put(ctx, "live", "garbage|x|"); assertFalse(Extras.loadLive(ctx).ok);
    }

    @Test public void chargeLimitAlertFiresOncePerChargeAtTheUsersLevel() {
        android.content.Context ctx = org.robolectric.RuntimeEnvironment.getApplication(); P.put(ctx, "remDone", false);
        android.app.NotificationManager nm = ctx.getSystemService(android.app.NotificationManager.class); long t = System.currentTimeMillis();
        P.put(ctx, "remLvl", 85L);
        Extras.chargeReminder(ctx, s(t, 1, 80, 1, 300, 0, 4000)); assertEquals("below the limit: silent", 0, org.robolectric.Shadows.shadowOf(nm).size());
        Extras.chargeReminder(ctx, s(t, 2, 86, 1, 300, 0, 4000)); assertEquals(1, org.robolectric.Shadows.shadowOf(nm).size());
        Extras.chargeReminder(ctx, s(t, 3, 90, 1, 300, 0, 4000)); assertEquals("only once per charge", 1, org.robolectric.Shadows.shadowOf(nm).size());
        nm.cancelAll(); Extras.chargeReminder(ctx, s(t, 4, 88, 0, 300, 0, 4000)); Extras.chargeReminder(ctx, s(t, 5, 86, 1, 300, 0, 4000)); assertEquals("re-armed after unplugging", 1, org.robolectric.Shadows.shadowOf(nm).size());
        P.put(ctx, "remLvl", 0L); P.put(ctx, "remDone", false);
    }

    @Test public void summaryAndTripPlan() {
        Insights.Report r = new Insights.Report(); long now = 1_700_000_000_000L; r.now = now;
        assertTrue(Insights.summary(r).startsWith("Battery report"));
        assertNull("still learning: no trip plan", Insights.plan2(r, 8, 1));
    }
}
