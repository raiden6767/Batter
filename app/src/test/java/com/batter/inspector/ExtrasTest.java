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
        Extras.Live noModel = new Extras.Live(); List<String> c = Extras.lines(noModel, r, last, p -> p); assertEquals(c.toString(), 2, c.size()); assertTrue(c.get(0), c.get(0).contains("at this rate")); assertTrue(c.get(1), c.get(1).startsWith("Measured over "));
        List<Db.S> flat = rec(now, 0, 66, 0); List<String> fl = Extras.lines(live(), flat, flat.get(4), p -> p); assertEquals(fl.toString(), 1, fl.size()); assertTrue(fl.get(0), fl.get(0).matches("Typically \\d.*%/h screen (on|off) · ~.* left")); assertEquals("never shown as live drain", fl.get(0), MonitorService.pretty(fl.get(0))); // no recent drop: your learned rate, worded as typical so it is not read as a measurement
        assertTrue(Extras.lines(new Extras.Live(), flat, flat.get(4), p -> p).isEmpty()); // no model yet: nothing to say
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

    @Test public void chargeCurveReportAndLines() {
        List<Db.S> l = new ArrayList<>(); long t = 1_000_000_000L, el = 5_000_000L;
        for (int i = 0; i <= 8; i++) l.add(s(t + i * 600000L, el + i * 600000L, 20 + i * 6, 1, 300, 0, 3800)); // 36 %/h over 80 min, <50 band and a bit above
        for (int i = 0; i <= 8; i++) l.add(s(t + 6000000L + i * 600000L, el + 6000000L + i * 600000L, 70 + i * 3, 1, 300, 0, 4000)); // 18 %/h in 70-94
        double[] c = Extras.curve(l);
        assertEquals(36, c[0], 1); assertTrue(Double.isNaN(c[3]));
        assertEquals(30.0 / 36 , Extras.chargeH(new double[]{36, 36, Double.NaN, Double.NaN}, 20, 50, 0), 1e-9);
        assertEquals(1.0, Extras.chargeH(new double[]{Double.NaN, 30, Double.NaN, Double.NaN}, 50, 80, 0), 1e-9);
        assertTrue(Double.isNaN(Extras.chargeH(Extras.noCurve(), 20, 80, 0)));
        Db.Sess a = new Db.Sess(); a.t0 = 0; a.t1 = 3600000L; a.l0 = 20; a.l1 = 80; a.tmax = 385; a.c0 = 1_000_000; a.c1 = 2_000_000; a.src = 1;
        List<Db.Sess> before = new ArrayList<>(); for (int i = 0; i < 4; i++) { Db.Sess b = new Db.Sess(); b.t0 = 0; b.t1 = 3600000L; b.l0 = 10; b.l1 = 100; b.src = 1; before.add(b); }
        String rep = Extras.chargeReport(a, before, U); assertTrue(rep, rep.contains("20% → 80%") && rep.contains("Wh") && rep.contains("38.5") && rep.contains("Slower"));
        a.l1 = 25; assertFalse(Extras.chargeReport(a, before, U).contains("Slower")); a.l1 = 21; assertNull(Extras.chargeReport(a, before, U));
    }

    @Test public void appBaselinesFireOnlyAfterHistoryAndAtThreeTimesUsual() {
        Map<String, double[]> st = new HashMap<>();
        for (int d = 0; d < 6; d++) assertTrue(Extras.appStep(st, Collections.singletonList(new Object[]{"a.b", 0L, 600000L, 20_000_000L}), p -> p).isEmpty());
        List<String> out = Extras.appStep(st, Collections.singletonList(new Object[]{"a.b", 0L, 600000L, 300_000_000L}), p -> p);
        assertEquals(1, out.size()); assertTrue(out.get(0).contains("300 MB"));
        assertTrue(Extras.appStep(new HashMap<>(), Collections.singletonList(new Object[]{"x", 0L, 0L, 900_000_000L}), p -> p).isEmpty()); // new app: no baseline yet
        Map<String, double[]> back = Extras.loadBase(Extras.saveBase(st)); assertEquals(st.get("a.b")[0], back.get("a.b")[0], 1e-9);
    }

    @Test public void compareSessionsRecalStatusMotion() {
        List<double[]> days = new ArrayList<>(); long d0 = 1_700_000_000_000L;
        days.add(new double[]{d0, 24, 3, 50}); days.add(new double[]{d0 + 86400000L, 24, 2, 30}); days.add(new double[]{d0 + 7 * 86400000L, 24, 4, 60});
        String c = Extras.compare(days); assertTrue(c, c.contains("60% vs 50%"));
        assertNull(Extras.compare(days.subList(0, 2)));
        List<Insights.Iv> ivs = new ArrayList<>(); long t = d0;
        for (int i = 0; i < 4; i++) { Insights.Iv v = iv(t, 0.25, 1, 20); v.top = "app.x"; v.topMs = 600000; ivs.add(v); t = v.end; }
        ivs.add(iv(t + 3600000L, 0.1, 1, 20)); // under 10 min
        List<Object[]> se = Extras.sessions(ivs); assertEquals(1, se.size()); assertEquals("app.x", se.get(0)[3]); assertEquals(60, (Double) se.get(0)[1], 1e-6);
        Db.S x = s(1, 1, 5, 0, 300, 0, 3600);
        assertEquals(2, Extras.recalStep(1, x)); x.plug = 1; x.lvl = 100; assertEquals(0, Extras.recalStep(2, x)); assertEquals(2, Extras.recalStep(2, s(1, 1, 60, 1, 300, 0, 3600)));
        assertEquals(1, Extras.recalStep(2, s(1, 1, 50, 0, 300, 0, 3600))); assertEquals(0, Extras.recalStep(0, x));
        List<Insights.Iv> sb = new ArrayList<>(); StringBuilder log = new StringBuilder(); t = d0;
        for (int i = 0; i < 40; i++) { Insights.Iv v = iv(t, 0.5, 0, 0); v.rawDrop = (i % 2 == 0 ? 1.0 : 0.2) * 0.5; sb.add(v); log.append(v.s0 + 1000).append(',').append(i % 2 == 0 ? 1 : 0).append(';'); t = v.end; }
        double[] m = Extras.motionEffect(sb, log.toString()); assertNotNull(m); assertEquals(1.0, m[0], 1e-6); assertEquals(0.2, m[1], 1e-6);
        assertNull(Extras.motionEffect(sb.subList(0, 6), log.toString()));
        assertEquals("07:30", Extras.hm(7.5)); assertEquals("23:00", Extras.hm(-1));
    }

    @Test public void alertSwitchesAndQuietHours() {
        android.content.Context c = androidx_ctx(); assertTrue(Extras.mayNotify(c, "low")); P.put(c, "al_low", false); assertFalse(Extras.mayNotify(c, "low"));
        P.put(c, "al_low", true); P.put(c, "quiet", true); int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY); assertEquals(!(h >= 22 || h < 7), Extras.mayNotify(c, "low"));
    }
    static android.content.Context androidx_ctx() { return org.robolectric.RuntimeEnvironment.getApplication(); }

    @Test public void chargersHeatTomorrowSignal() {
        List<Db.Sess> cs = new ArrayList<>();
        for (int i = 0; i < 3; i++) { Db.Sess a = new Db.Sess(); a.t0 = 0; a.t1 = 3600000L; a.l0 = 10; a.l1 = 70; a.src = 1; a.peak = 2_000_000; a.tmax = 400; cs.add(a); }
        for (int i = 0; i < 2; i++) { Db.Sess a = new Db.Sess(); a.t0 = 0; a.t1 = 3 * 3600000L; a.l0 = 10; a.l1 = 70; a.src = 2; a.peak = 500_000; cs.add(a); }
        List<Object[]> g = Extras.chargers(cs, U); assertEquals(2, g.size()); assertEquals(60.0, (Double) g.get(0)[2], 1e-9); assertTrue(((String) g.get(0)[0]).contains("Wall adapter")); assertEquals(20.0, (Double) g.get(1)[2], 1e-9);
        StringBuilder log = new StringBuilder(); for (int i = 0; i < 8; i++) log.append(i).append(i < 5 ? ",charging;" : ",app:a.b+mobile;");
        List<Object[]> w = Extras.heatWhy(log.toString(), p -> p); assertEquals("Charging", w.get(0)[0]); assertEquals(5, w.get(0)[1]); assertNull(Extras.heatWhy("1,charging;", p -> p));
        List<double[]> days = new ArrayList<>(); Calendar c = Calendar.getInstance(); c.set(2024, Calendar.JANUARY, 1, 0, 0, 0); long now = c.getTimeInMillis() + 20 * 3600000L; // Monday evening; tomorrow is Tuesday
        for (int i = -14; i < 0; i++) { c.setTimeInMillis(now + i * 86400000L); c.set(Calendar.HOUR_OF_DAY, 0); days.add(new double[]{c.getTimeInMillis(), 24, 3, c.get(Calendar.DAY_OF_WEEK) == Calendar.TUESDAY ? 80 : 40}); }
        String t = Extras.tomorrow(days, now); assertNotNull(t); assertTrue(t, t.contains("more"));
        for (double[] d : days) d[3] = 40; assertNull(Extras.tomorrow(days, now));
        List<Insights.Iv> ivs = new ArrayList<>(); StringBuilder sl = new StringBuilder(); long t0 = 1_700_000_000_000L;
        for (int i = 0; i < 20; i++) { Insights.Iv v = iv(t0 + i * 3600000L, 0.5, 0, 0); v.rawDrop = (i % 2 == 0 ? 1.0 : 0.5) * 0.5; ivs.add(v); sl.append(v.s0 + 1000).append(',').append(i % 2 == 0 ? 1 : 0).append(';'); }
        double[] sg = Extras.signalEffect(ivs, sl.toString()); assertNotNull(sg); assertEquals(1.0, sg[0], 1e-6); assertEquals(0.5, sg[1], 1e-6);
    }

    @Test public void levelColdShiftAndWeightedBands() {
        Analytics.Fit f = new Analytics.Fit(); f.on = 10; f.off = 1; List<Insights.Iv> ivs = new ArrayList<>();
        for (int i = 0; i < 40; i++) { Insights.Iv v = iv(1_700_000_000_000L + i * 7200000L, 1, 0, 0); v.lvl = i % 2 == 0 ? 80 : 10; v.rawDrop = i % 2 == 0 ? 1.0 : 1.6; v.tmp = i % 4 < 2 ? 5 : 20; ivs.add(v); }
        double[] g = Extras.levelFactors(ivs, f); assertTrue(g[3] > g[0] * 1.3); assertEquals(1.0, (g[0] * 1.0 * 20 + g[3] * 1.0 * 20) / 40.0 / 1.3 * 1.3 / 1.3 + 0.0, 5); // sane, bounded
        assertTrue(g[3] <= 1.8 && g[0] >= 0.6);
        double[] flat = Extras.levelFactors(new ArrayList<>(), f); assertEquals(1.0, flat[0], 0);
        assertTrue(Double.isNaN(Extras.coldFactor(new ArrayList<>(), f)));
        Analytics.LF = new double[]{1, 1, 1, 2}; double slow = Analytics.runtime(20, 5, 1, new double[24], 0.2, 12, 0, 1); Analytics.LF = new double[]{1, 1, 1, 1}; double base = Analytics.runtime(20, 5, 1, new double[24], 0.2, 12, 0, 1); assertTrue(slow < base);
        double[] x = new double[30]; for (int i = 0; i < 30; i++) x[i] = (i < 20 ? 3000 : 2500) + (i % 3) * 5; String sh = Extras.shift(x, "Estimated capacity", "mAh"); assertNotNull(sh); assertTrue(sh, sh.contains("−") || sh.contains("-"));
        double[] flatx = new double[30]; for (int i = 0; i < 30; i++) flatx[i] = 3000 + (i % 3) * 5; assertNull(Extras.shift(flatx, "x", "y"));
        assertEquals(3, Analytics.wquantile(new double[]{1, 3, 5}, new double[]{1, 1, 1}, 0.5), 0);
        assertEquals(5, Analytics.wquantile(new double[]{1, 3, 5}, new double[]{1, 1, 10}, 0.5), 0);
        Insights.Backtest b = new Insights.Backtest(); b.nT = 20; b.h0 = 4; for (int k = 0; k < 20; k++) b.log.add(new double[]{k, 4, k % 2 == 0 ? 3 : 5, 1});
        assertEquals(0.5, b.prob(4, 4), 0.1); assertTrue(b.prob(4, 2) > 0.99); assertTrue(b.prob(4, 8) < 0.01); assertTrue(Double.isNaN(new Insights.Backtest().prob(4, 4)));
    }

    @Test public void tuningIsDataDriven() {
        // hazard: a series with frequent steps should favour a higher hazard than a flat one
        double[] flat = new double[60], steppy = new double[60]; Random rnd = new Random(3);
        for (int i = 0; i < 60; i++) { flat[i] = 10 + rnd.nextGaussian() * 0.2; steppy[i] = (i / 6 % 2 == 0 ? 10 : 14) + rnd.nextGaussian() * 0.2; }
        double[] hz = {0.005, 0.02, 0.08}; // frequent changes make high hazards relatively less costly than they are on a flat series
        assertTrue(Analytics.bocpd(steppy, 0.08, 3, 60).ll - Analytics.bocpd(steppy, 0.005, 3, 60).ll > Analytics.bocpd(flat, 0.08, 3, 60).ll - Analytics.bocpd(flat, 0.005, 3, 60).ll);
        Analytics.Bocpd bb = Analytics.bocpdBest(flat, hz, 3, 60); assertEquals(0.005, bb.hazard, 0); assertEquals(Analytics.bocpd(flat, 0.005, 3, 60).ll, bb.ll, 1e-9);
        // CV shrinkage: pure noise around 1 wants strong shrinkage; a real, consistent effect wants weak shrinkage
        double[][] O = new double[2][4], P = new double[2][4]; Random r2 = new Random(5);
        for (int h = 0; h < 2; h++) for (int k = 0; k < 4; k++) { P[h][k] = 10; O[h][k] = 10 * (1 + r2.nextGaussian() * 0.3); }
        double noisy = Extras.cvTau(O, P); for (int h = 0; h < 2; h++) for (int k = 0; k < 4; k++) O[h][k] = 10 * (k == 3 ? 1.5 : 0.9) + (h == 0 ? 0.1 : -0.1);
        assertTrue(noisy > Extras.cvTau(O, P));
        // app baseline: steady app stays quiet, jumpy app needs a bigger jump
        Map<String, double[]> st = new HashMap<>(); double[] vals = {20e6, 140e6, 30e6, 160e6, 25e6, 150e6, 20e6, 140e6};
        for (double v : vals) Extras.appStep(st, Collections.singletonList(new Object[]{"j", 0L, 0L, (long) v}), p -> p);
        assertTrue(Extras.appStep(st, Collections.singletonList(new Object[]{"j", 0L, 0L, 210_000_000L}), p -> p).isEmpty());
        assertEquals(7, Extras.loadBase(Extras.saveBase(st)).get("j").length);
        // legacy 3-field state still loads
        assertEquals(5.0, Extras.loadBase("a.b=5.0:1.0:2.0").get("a.b")[0], 0);
    }
    @Test public void deepSleepStressAndWakelocks() {
        String ds = ""; long w = 1_700_000_000_000L;
        ds = Extras.dsAdd(ds, w, 3600000L, 100000L, true); ds = Extras.dsAdd(ds, w + 1000, 3600000L, 500000L, false); ds = Extras.dsAdd(ds, w + 2000, 3600000L, 100000L, true);
        double[] st = Extras.dsStats(ds, w + 5000, 7); assertEquals(3.0, st[0], 1e-9); assertEquals(1 - 700000.0 / 10800000, st[1], 1e-9); assertEquals(2.0, st[2], 1e-9); assertEquals(1 - 200000.0 / 7200000, st[3], 1e-9);
        assertNull(Extras.dsStats("", w, 7)); assertNull(Extras.dsStats(ds, w + 30L * 86400000L, 7));
        Db.Sess s = new Db.Sess(); s.l0 = 5; s.l1 = 100; s.tmax = 430; s.hi = 2 * 3600000L; Object[] r = Extras.stress(s); assertTrue((Double) r[0] > 3); assertTrue(((String) r[1]).startsWith("stressful"));
        Db.Sess g = new Db.Sess(); g.l0 = 30; g.l1 = 80; g.tmax = 330; assertTrue(((String) Extras.stress(g)[1]).startsWith("gentle"));
        String dump = "Wake Locks: size=2\n  PARTIAL_WAKE_LOCK              'GCoreFlp' ACQ=-5m (uid=10123 pid=1234 ws=WorkSource{10123})\n  PARTIAL_WAKE_LOCK              'AudioIn' ACQ=-1s (uid=1041 pid=9)\nother line";
        List<String[]> wl = Extras.parseWakelocks(dump); assertEquals(2, wl.size()); assertEquals("GCoreFlp", wl.get(0)[0]); assertEquals("10123", wl.get(0)[1]);
        String cur = ""; for (int i = 0; i < 12; i++) cur = Extras.wlMerge(cur, i % 3 == 0 ? Arrays.asList("a.b|x", "a.b|x", "c.d|y") : Arrays.asList("c.d|y"));
        List<Object[]> top = Extras.wlTop(cur, 5); assertEquals("c.d|y", top.get(0)[0]); assertEquals(1.0, (Double) top.get(0)[1], 1e-9); assertEquals(4 / 12.0, (Double) top.get(1)[1], 1e-9); assertTrue(Extras.wlTop("5;a|b=3", 5).isEmpty());
    }
}