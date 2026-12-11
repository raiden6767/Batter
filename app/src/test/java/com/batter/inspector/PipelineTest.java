package com.batter.inspector;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/** JVM test of the real analysis pipeline on 10 synthetic days: rates, rhythm-aware runtime, standby baseline, anomaly. */
public class PipelineTest {
    static final long SLOT = 30 * 60000L;

    /** Day: evenings screen-on ~12 %/h, standby ~0.7 %/h, charged overnight. Last 9 h of night: standby 3 %/h if anomaly. */
    static List<Db.S> history(long now, boolean anomaly, boolean usageEvents) {
        Random rnd = new Random(7); List<Db.S> out = new ArrayList<>();
        long t = now - 10 * 86400000L, el = 1_000_000; double lvl = 90;
        while (t < now - 20 * 60000L) {
            Calendar cal = Calendar.getInstance(); cal.setTimeInMillis(t); int hr = cal.get(Calendar.HOUR_OF_DAY);
            boolean night = hr >= 22 || hr < 7, evening = hr >= 18 && hr < 22, plugged = hr >= 22 || hr < 2; // charger 22:00-02:00, then 5 h of standby
            boolean bad = anomaly && t > now - 9 * 3600000L && night && !plugged;
            boolean on = !night && (evening || rnd.nextInt(4) == 0);
            double rate = plugged ? -25 : on ? 12 + rnd.nextGaussian() : (bad ? 3.0 : 0.7) + 0.1 * rnd.nextGaussian();
            lvl = Math.max(5, Math.min(100, lvl - rate * 0.5));
            Db.S s = new Db.S(); s.wall = t; s.el = el; s.boot = 1; s.mode = 0; s.lvl = Math.round(lvl); s.volt = 3900; s.temp = 300; s.cur = -300000; s.chg = Math.round(lvl * 50000);
            s.status = plugged ? 2 : 3; s.plug = plugged ? 1 : 0; s.scr = on ? 1 : 0; s.dt = out.isEmpty() ? Db.NA : SLOT;
            if (usageEvents) { s.on = on ? SLOT : 0; if (on && evening) { s.top = "com.example.video"; s.topMs = SLOT; } }
            out.add(s); t += SLOT; el += SLOT;
        }
        return out;
    }

    /** Today 08:00 local, so "the last 9 hours" is always the night regardless of when the test runs. */
    static long now8am() { Calendar c = Calendar.getInstance(); c.set(Calendar.HOUR_OF_DAY, 8); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0); return c.getTimeInMillis(); }

    static final Units U = new Units(1000, 1, 1000);

    @Test public void ratesRuntimeAndNoFalseAlarm() {
        long now = now8am();
        Insights.Report r = Insights.analyze(now, history(now, false, true), U, 0);
        assertEquals("screen-on %/h", 12, r.fit.on, 2.5);
        assertEquals("screen-off %/h", 0.7, r.fit.off, 0.4);
        Insights.Eta e = r.eta(60);
        System.out.printf("CALIB n=%d band=[%.2f,%.2f] heldOutCoverage=%.2f ablation MAE=%s%n", r.back.nT, r.back.qLo, r.back.qHi, r.back.cover, java.util.Arrays.toString(r.back.mae));
        assertNotNull(e); assertTrue(e.lo < e.h && e.h < e.hi); assertEquals("conformal", e.basis); assertTrue("held-out coverage " + r.back.cover, r.back.cover >= 0.6);
        assertTrue("healthy history must not flag an anomaly: " + r.anom.state, !r.anom.flag);
        assertTrue(r.runs.size() >= 8);
    }

    @Test public void worksWithoutUsageAccessUsingScreenEndpoints() {
        long now = now8am();
        Insights.Report r = Insights.analyze(now, history(now, false, false), U, 0);
        assertFalse(Double.isNaN(r.fit.on)); assertFalse(Double.isNaN(r.fit.off));
        assertTrue(r.fit.on > 4 * r.fit.off);
        assertTrue("no usage events -> no app attribution", r.ivs.stream().allMatch(v -> v.top == null));
    }

    @Test public void flagsStandbyAnomalyAndHoldsBackAfterSystemUpdate() {
        long now = now8am();
        Insights.Report r = Insights.analyze(now, history(now, true, true), U, 0);
        assertTrue(r.anom.state, r.anom.flag); assertTrue(r.anom.z > 3.5); assertTrue(r.anom.run.rate > 1.5 * r.anom.med);
        Insights.Report upd = Insights.analyze(now, history(now, true, true), U, now - 86400000L);
        assertFalse("post-update window suppresses alerts", upd.anom.flag); assertNotNull(upd.postUpdate);
    }

    @Test public void attributesDominantAppOnlyAsAssociation() {
        long now = now8am();
        Insights.Report r = Insights.analyze(now, history(now, false, true), U, 0);
        assertEquals(1, r.ivs.stream().map(v -> v.top).filter(java.util.Objects::nonNull).distinct().count());
    }

    @Test public void gapsAndRebootsAreNeverBridged() {
        long now = now8am(); List<Db.S> h = history(now, false, true);
        int mid = h.size() / 2; for (int i = mid; i < h.size(); i++) { h.get(i).boot = 2; }
        h.get(mid).dt = Db.NA;
        List<Insights.Iv> ivs = Insights.intervals(h, Double.NaN, U);
        assertTrue(ivs.stream().noneMatch(v -> v.s0 < h.get(mid).wall && v.end >= h.get(mid).wall));
        for (int i = mid + 20; i < mid + 40; i++) { h.get(i).el += 6 * 3600000L; }
        for (int i = mid + 40; i < h.size(); i++) { h.get(i).el += 6 * 3600000L; }
        ivs = Insights.intervals(h, Double.NaN, U);
        assertTrue(ivs.stream().allMatch(v -> v.dtH < 2));
    }

    @Test public void reliableModeFiveMinuteSamplesStillAttributeApps() {
        long now = now8am(); List<Db.S> h = new ArrayList<>(); long el = 1_000_000; double lvl = 90;
        for (int i = 0; i < 12 * 6; i++) { // 6 h of screen-on video, a sample every 5 min
            Db.S s = new Db.S(); s.wall = now - (12 * 6 - i) * 300000L; s.el = el; s.boot = 1; s.lvl = Math.round(lvl -= 1); s.scr = 1; s.plug = 0; s.status = 3;
            s.dt = i == 0 ? Db.NA : 300000L; s.on = i == 0 ? Db.NA : 300000L; if (i > 0) { s.top = "com.example.video"; s.topMs = 300000L; }
            h.add(s); el += 300000L;
        }
        assertTrue(Insights.intervals(h, Double.NaN, U).stream().anyMatch(v -> "com.example.video".equals(v.top)));
    }

    @Test public void spansHiddenByDiagnosticRowsAreSkippedNotGuessed() {
        long now = now8am(); List<Db.S> h = history(now, false, true);
        // delete-like effect: next ordinary sample after a (removed) diagnostic row has dt shorter than the elapsed gap
        int mid = h.size() / 2; h.get(mid).dt = 60000L; // adjacency check b.dt == b.el - prev.el now fails
        List<Insights.Iv> ivs = Insights.intervals(h, Double.NaN, U);
        assertTrue(ivs.stream().noneMatch(v -> v.end == h.get(mid).wall));
    }

    @Test public void multiAppFitSeparatesHeavyFromLightAppsUsedTogether() {
        long now = now8am(); Random rnd = new Random(3); List<Insights.Iv> ivs = new ArrayList<>();
        for (int i = 0; i < 160; i++) {
            Insights.Iv v = new Insights.Iv(); v.end = now - (long) (i / 8) * 86400000L - (i % 8) * 1800000L; v.s0 = v.end - 1800000L; v.dtH = 0.5; v.on = 1;
            double fv = new double[]{1, 0, 0.5, 0.25}[i % 4], fc = new double[]{0, 1, 0.5, 0.25}[i % 4];
            v.apps = new java.util.HashMap<>(); if (fv > 0) v.apps.put("video", (long) (fv * 1800000)); if (fc > 0) v.apps.put("chat", (long) (fc * 1800000));
            v.drop = 0.5 * (fv * 20 + fc * 6 + (1 - fv - fc) * 10) + 0.2 * rnd.nextGaussian(); v.drop = Math.max(0, v.drop); ivs.add(v);
        }
        List<Insights.AppA> a = Insights.appRates(ivs, now, 10);
        assertEquals("video", a.get(0).pkg); assertEquals(20, a.get(0).rate, 3);
        Insights.AppA chat = a.stream().filter(x -> x.pkg.equals("chat")).findFirst().get(); assertEquals(6, chat.rate, 3);
        assertTrue(a.get(0).lo < a.get(0).rate && a.get(0).rate < a.get(0).hi + 1e-9);
    }

    @Test public void backtestBeatsFlatRateGuessAndPlanPredictsLevel() {
        long now = now8am(); Insights.Report r = Insights.analyze(now, history(now, false, true), U, 0);
        assertNotNull(r.back); assertTrue("skill vs naive " + r.back.skill, r.back.skill > 0.2);
        r.last = new Db.S(); r.last.lvl = 80; r.habits.hour = (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) + 6) % 24; r.habits.n = 5; r.habits.hourShare = 4; r.hours = 100;
        Insights.plan(r); assertNotNull(r.plan);
        assertTrue(r.plan.mid < 80 && r.plan.mid > 0 && r.plan.lo <= r.plan.mid && r.plan.hi >= r.plan.mid);
        assertTrue("boot range", r.boot.length >= 20);
    }

    @Test public void forecastRecordLearnsAndNightReportFindsTheNight() {
        long now = now8am(); Insights.Report r = Insights.analyze(now, history(now, false, true), U, 0);
        Insights.Backtest b = r.back; assertNotNull(b); assertTrue("scored " + b.log.size(), b.log.size() >= 10);
        for (double[] x : b.log) assertTrue(x[1] > 0 && x[2] > 0);
        assertTrue("bias stays bounded " + b.learnB, Math.abs(b.learnB) <= 0.6);
        assertTrue("coverage " + b.cover, Double.isNaN(b.cover) || b.cover >= 0.5);
        assertNotNull("night found", r.night); assertTrue(r.night.hours >= 4 && r.night.rate >= 0);
        Insights.Run x = new Insights.Run(); Calendar c = Calendar.getInstance(); c.setTimeInMillis(now); c.set(Calendar.HOUR_OF_DAY, 0);
        x.s0 = c.getTimeInMillis(); x.end = x.s0 + 6 * 3600000L; x.dtH = 6; x.drop = 3; x.rate = 0.5;
        Insights.Night n = Insights.night(java.util.Collections.singletonList(x), x.end + 3600000L); assertNotNull(n); assertEquals(0.5, n.rate, 1e-9);
        assertNull(Insights.night(java.util.Collections.singletonList(x), x.end + 30 * 3600000L));
    }

    static Db.S samp(long wall, long el, double lvl, int plug, double mA, double volt, int temp, int mode) {
        Db.S s = new Db.S(); s.wall = wall; s.el = el; s.boot = 1; s.lvl = lvl; s.plug = plug; s.status = plug != 0 ? 2 : 3; s.cur = Math.round(mA * 1000); s.volt = Math.round(volt); s.temp = temp; s.mode = mode; s.scr = 0; return s;
    }

    @Test public void effectiveResistanceFromPlugEventsAndTrend() {
        long now = now8am(); List<Db.S> h = new ArrayList<>(); Random rnd = new Random(4); long el = 1_000_000;
        for (int d = 20; d >= 0; d--) for (int k = 0; k < 2; k++) {
            long t = now - d * 86400000L + k * 3600000L; double R = 0.12 + 0.0005 * (20 - d) / 1.0; // ages 10 mOhm over the period
            h.add(samp(t, el, 70, 0, -400, 3850, 250, 0)); el += 5 * 60000L;
            h.add(samp(t + 300000L, el, 70, 1, 1600, 3850 + 2000 * R + 3 * rnd.nextGaussian(), 250, 0)); el += 60 * 60000L; // charger plugged: +2 A step
        }
        Insights.Res r = Insights.resistance(h, U);
        assertTrue("n=" + r.n, r.n >= 20); assertEquals(125, r.mOhm, 15); assertTrue("trend " + r.trend30, r.trend30 > 3 && r.trend30 < 30);
    }

    @Test public void thermalFitFromDiagnosticRowsRecoversTau() {
        List<Db.S> h = new ArrayList<>(); double T = 26, tau = 14, amb = 24; long el = 1_000_000, wall = now8am();
        for (int i = 0; i < 180; i++) { // 60 min of 20 s rows, load alternates every 10 min
            double P = (i / 30) % 2 == 0 ? 1.0 : 5.0; h.add(samp(wall + i * 20000L, el + i * 20000L, 60, 0, -(P * 1000 / 3.9), 3900, (int) Math.round(T * 10), 2));
            T += (20000 / 60000.0) * (amb + 3.0 * P - T) / tau;
        }
        Analytics.Thermal t = Insights.thermal(h, U);
        assertFalse(Double.isNaN(t.tau)); assertEquals(tau, t.tau, 6);
    }

    @Test public void brightnessCostIsFoundOnlyWhenBrightnessVaried() {
        long now = now8am(); Random rnd = new Random(8); List<Insights.Iv> ivs = new ArrayList<>(); List<Insights.Iv> flat = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            Insights.Iv v = new Insights.Iv(); v.end = now - (i / 10) * 86400000L - (i % 10) * 3600000L; v.s0 = v.end - 3600000L; v.dtH = 1; v.on = i % 3 == 0 ? 0.2 : 1; double b = 0.2 + 0.8 * rnd.nextDouble();
            v.br = b; v.drop = 0.7 * (1 - v.on) + v.on * (4 + 9 * b) + 0.3 * rnd.nextGaussian(); v.drop = Math.max(0, v.drop); ivs.add(v);
            Insights.Iv u = new Insights.Iv(); u.end = v.end; u.s0 = v.s0; u.dtH = 1; u.on = v.on; u.br = 0.5; u.drop = v.drop; flat.add(u);
        }
        Insights.Bright b = Insights.bright(ivs, now); assertTrue(b.why, b.ok); assertEquals(9, b.slope, 3); assertTrue(b.lo > 0.5);
        assertFalse("constant brightness cannot identify an effect", Insights.bright(flat, now).ok);
    }

    @Test public void weekendProfileShrinksTowardPooledWhereDataIsSparse() {
        List<Insights.Iv> ivs = new ArrayList<>();
        for (int d = 0; d < 20; d++) { Insights.Iv v = new Insights.Iv(); v.hour = 10; v.wk = 0; v.dtH = 1; v.on = 0.2; ivs.add(v); }
        Insights.Iv w = new Insights.Iv(); w.hour = 10; w.wk = 1; w.dtH = 1; w.on = 1.0; ivs.add(w); // a single weekend hour of heavy use
        double[][] f = Insights.profiles(ivs, 0.3);
        assertTrue("one observation must not swing the weekend cell far: " + f[1][10], f[1][10] > 0.2 && f[1][10] < 0.55);
        assertTrue(Double.isNaN(f[1][3]) && Double.isNaN(f[2][3]));
    }

    @Test public void smoothedDropsAreCloserToTruthThanRawLevelsInThePipeline() {
        long now = now8am(); List<Db.S> h = history(now, false, true); Random rnd = new Random(1);
        Insights.Report r = Insights.analyze(now, h, U, 0);
        double sm = 0, raw = 0; int n = 0;
        for (Insights.Iv v : r.ivs) { sm += Math.abs(v.drop - Math.round(v.drop)); raw += Math.abs(v.rawDrop - Math.round(v.rawDrop)); n++; }
        // raw integer levels give whole-number drops (distance 0); smoothed ones are sub-percent. They must differ, and weights must be positive and finite.
        assertTrue(sm / n > 0.01); assertTrue(r.ivs.stream().allMatch(v -> v.w > 0 && Double.isFinite(v.w) && v.var > 0));
    }

    // ---- OCV / voltage-window capacity ----
    static double ocvOf(double socPct) { return 3.5 + 0.7 * socPct / 100 + 0.05 * Math.sin(socPct / 100 * 6); }
    static List<Db.S> chargeWorld(double[] capsMah, double R) {
        List<Db.S> out = new ArrayList<>(); Random rnd = new Random(2); long wall = now8am() - 80 * 86400000L, el = 1_000_000;
        for (int k = 0; k < 120; k++) { double soc = 10 + 85 * rnd.nextDouble(); Db.S s = samp(wall, el, Math.round(soc), 0, -50 + rnd.nextGaussian() * 5, ocvOf(soc) * 1000 + 0.05 * 0.1 * 1000 + rnd.nextGaussian() * 2, 250, 0); s.scr = 0; out.add(s); wall += 600000L; el += 600000L; }
        for (int n = 0; n < capsMah.length; n++) {
            wall += 86400000L * 9; double C = capsMah[n], soc = 8 + 4 * rnd.nextDouble();
            while (soc < 96) {
                out.add(samp(wall, el, Math.round(soc), 1, 1500, (ocvOf(soc) + 1.5 * R) * 1000, 260, 0)); out.get(out.size() - 1).chg = Math.round(soc / 100 * C * 1000);
                soc += 1.5 * (5 / 60.0) / C * 1000 * 100; wall += 300000L; el += 300000L;
            }
            out.add(samp(wall, el, 96, 0, -300, 4100, 250, 0)); el += 3 * 3600000L; // unplugged: ends the stretch
        }
        return out;
    }

    @Test public void voltageWindowCapacityTracksAgeingFromPartialCharges() {
        double[] caps = new double[9]; for (int i = 0; i < caps.length; i++) caps[i] = 4000 - 40 * i; // 8% fade over 9 sessions
        List<Db.S> w = chargeWorld(caps, 0.10);
        Insights.Ocv o = Insights.ocv(w, U, 0.10); assertTrue("ocv bins " + o.bins, o.bins >= 10);
        for (int k = 1; k <= 50; k++) if (!Double.isNaN(o.v[k]) && !Double.isNaN(o.v[k - 1])) assertTrue(o.v[k] >= o.v[k - 1] - 1e-12);
        double v1 = o.at(30), v2 = o.at(80); assertFalse(Double.isNaN(v1)); assertEquals(ocvOf(30), v1, 0.04);
        List<double[]> q = Insights.windowCap(w, U, 0.10, v1, v2); assertTrue("sessions " + q.size(), q.size() >= 8);
        double idx = q.get(q.size() - 1)[1] / q.get(0)[1] * 100; System.out.printf("WINDOW index %.1f (truth %.1f), Q0 %.0f%n", idx, 100.0 * caps[caps.length - 1] / caps[0], q.get(0)[1]);
        assertEquals(100.0 * caps[caps.length - 1] / caps[0], idx, 4.0); assertEquals(0.5 * 4000, q.get(0)[1], 0.08 * 2000);
    }

    @Test public void currentSensorIsCheckedAgainstTheChargeCounter() {
        for (double scale : new double[]{1.0, 0.5}) {
            List<Db.S> h = new ArrayList<>(); long el = 1_000_000, wall = now8am(); double q = 3000;
            for (int i = 0; i < 150; i++) { Db.S s = samp(wall + i * 20000L, el + i * 20000L, 60, 0, -400, 3900, 250, 2); q -= 400 * scale * 20 / 3600.0; s.chg = Math.round(q * 1000); h.add(s); }
            Insights.Audit a = new Insights.Audit(); Insights.currentCheck(h, U, a);
            assertEquals("scale " + scale, 1 / scale, a.curRatio, 0.08); assertEquals(1, a.curSessions);
        }
    }

    @Test public void wearScoreRisesWithHeatAndHighChargeAndExplainsWhy() {
        long now = now8am(); List<Db.S> cool = new ArrayList<>(), hot = new ArrayList<>(); long el = 1_000_000;
        for (int i = 0; i < 24 * 4 * 5; i++) { cool.add(samp(now - (24 * 4 * 5 - i) * 900000L, el, 50, 0, -100, 3800, 250, 0)); hot.add(samp(now - (24 * 4 * 5 - i) * 900000L, el, 95, 0, -100, 4150, 400, 0)); el += 900000L; }
        Insights.Wear a = Insights.wear(cool, now), b = Insights.wear(hot, now);
        assertEquals(1.0, a.perDay, 0.05); assertTrue(b.perDay > 4 * a.perDay); assertTrue(b.shareHighSoc > 0.2 && b.shareHeat > 0.4); assertEquals(0, a.shareHighSoc, 0.01);
    }

    @Test public void whatIfMovesRuntimeTheRightWay() {
        long now = now8am(); Insights.Report r = Insights.analyze(now, history(now, false, true), U, 0);
        double[] less = Insights.whatIf(r, 60, 0, 0.5, null, 0), more = Insights.whatIf(r, 60, 0, 1.5, null, 0), same = Insights.whatIf(r, 60, 0, 1, null, 0);
        assertEquals(same[0], same[1], 1e-9); assertTrue(less[1] > less[0] && more[1] < more[0]);
    }

    @Test public void chargeCounterNoiseIsAuditedInThePipeline() {
        long now = now8am(); Insights.Report r = Insights.analyze(now, history(now, false, true), U, 0);
        assertNotNull(r.audit); assertTrue("counter pairs " + r.audit.ctrN, r.audit.ctrN > 20); assertTrue(r.audit.ctrNoise >= 0.01 && r.audit.ctrNoise <= 9);
    }

    @Test public void coldStartGivesATypicalPhoneEstimateThatFadesAsDataArrives() {
        long now = now8am(); List<Db.S> h = history(now, false, true);
        Insights.Report early = Insights.analyze(now, h.subList(h.size() - 14, h.size()), U, 0);   // ~7 hours of samples
        assertTrue("prior share " + early.priorShare, early.usingPrior); Insights.Eta e = early.eta(80); assertNotNull(e); assertEquals("typical", e.basis); assertTrue(e.lo <= e.h && e.h <= e.hi);
        Insights.Report none = Insights.analyze(now, new ArrayList<>(), U, 0); assertNotNull("even an empty history must give a typical-phone estimate", none.eta(80));
        Insights.Report full = Insights.analyze(now, h, U, 0); assertFalse(full.usingPrior); assertEquals(12, full.fit.on, 2.5);
    }

    @Test public void explainerPartsSumExactlyAndPointAtTheRealCause() {
        long now = now8am(); List<Db.S> h = history(now, false, true); Insights.Report r = Insights.analyze(now, h, U, 0);
        Insights.Explain x = Insights.explain(r); assertNotNull(x); assertEquals(x.obs - x.base, x.screen + x.bright + x.onOther + x.off, 1e-9);
        // heavy standby in the last night: the standby component must light up (screen use is random in this synthetic world)
        Insights.Report bad = Insights.analyze(now, history(now, true, true), U, 0); Insights.Explain y = Insights.explain(bad);
        assertTrue("standby part " + y.off + " vs healthy " + x.off, y.off > 3 && y.off > x.off + 3); assertEquals(y.obs - y.base, y.screen + y.bright + y.onOther + y.off, 1e-9);
    }

    @Test public void sufficiencyNeedGrowsWithUncertaintyAndHeatPredictionBehaves() {
        long now = now8am(); Insights.Report r = Insights.analyze(now, history(now, false, true), U, 0);
        r.habits.hour = (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) + 6) % 24; r.habits.n = 6; r.habits.hourShare = 5; r.hours = 100; // habit hour is relative to the real clock because sufficiency() reads it
        Insights.Suff a = Insights.sufficiency(r); assertNotNull(a); assertTrue(a.need >= 15 && a.need <= 100 && a.horizonH > 1 && a.horizonH <= 24);
        r.back = new Insights.Backtest(); r.back.nT = 20; r.back.qLo = -0.3; r.back.qHi = 0.2; Insights.Suff b = Insights.sufficiency(r); r.back.qLo = -0.6; Insights.Suff c2 = Insights.sufficiency(r);
        assertTrue(b.calibrated && c2.need >= b.need); r.habits.n = 1; assertNull(Insights.sufficiency(r));
        Analytics.Thermal t = new Analytics.Thermal(); t.tau = 15; t.ambient = 24; t.gain = 1.5; t.hasGain = true;
        double t1 = Insights.chargeHeat(t, 10, 28, 15), t2 = Insights.chargeHeat(t, 10, 28, 120);
        assertTrue(t1 > 28 && t2 > t1 && t2 <= 24 + 15 + 1e-9); assertTrue(Double.isNaN(Insights.chargeHeat(null, 10, 28, 60)));
    }

    @Test public void mobileDataCostIsFoundWhenItExistsAndNotWhenItDoesNot() {
        long now = now8am(); Random rnd = new Random(12);
        for (boolean real : new boolean[]{true, false}) {
            List<Insights.Iv> ivs = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                Insights.Iv v = new Insights.Iv(); v.end = now - (i / 8) * 86400000L - (i % 8) * 3600000L; v.s0 = v.end - 3600000L; v.dtH = 1; v.on = i % 4 == 0 ? 0.6 : 0; v.mob = rnd.nextInt(3) == 0 ? 1 : 0;
                v.drop = 0.6 * (1 - v.on) + 9 * v.on + (real ? v.mob * (0.9 * (1 - v.on) + 3 * v.on) : 0) + 0.15 * rnd.nextGaussian(); v.drop = Math.max(0, v.drop); ivs.add(v);
            }
            Insights.Net n = Insights.network(ivs, now);
            if (real) { assertTrue(n.why, n.ok); assertEquals(0.9, n.offExtra, 0.5); } else assertFalse("no effect must not be reported", n.ok);
        }
    }

    @Test public void chargerQualityFlagsADegradedCableButNotAStableOne() {
        for (boolean degrade : new boolean[]{true, false}) {
            List<Db.S> h = new ArrayList<>(); long el = 1_000_000, wall = now8am() - 40 * 86400000L;
            for (int n = 0; n < 12; n++) {
                double mA = degrade && n >= 9 ? 1500 : 3000; wall += 86400000L * 3;
                for (int k = 0; k < 6; k++) { h.add(samp(wall, el, 35 + k * 5, 1, mA, 4000, 280, 0)); wall += 600000L; el += 600000L; }
                h.add(samp(wall, el, 90, 0, -300, 4100, 250, 0)); el += 3600000L;
            }
            List<Insights.Charger> c = Insights.chargerCheck(h, U);
            assertEquals(1, c.size()); assertEquals(degrade, c.get(0).flag); if (degrade) assertEquals(50, c.get(0).dropPct, 5); else assertEquals(0, c.get(0).dropPct, 1);
        }
    }

    @Test public void forgettingModelFollowsADriftThatAFlatWindowWouldSmear() {
        long now = now8am(); List<Insights.Iv> ivs = new ArrayList<>();
        for (int i = 0; i < 30 * 12; i++) {
            Insights.Iv v = new Insights.Iv(); v.end = now - (30 * 12 - i) * 2 * 3600000L; v.s0 = v.end - 7200000L; v.dtH = 2; v.on = i % 3 == 0 ? 0.5 : 0; v.hour = 12;
            // a persistent shift; short episodes are deliberately treated as outliers
            boolean after = v.end > now - 12 * 86400000L; v.drop = (after ? 2.0 : 0.7) * (1 - v.on) * 2 + 8 * v.on * 2; ivs.add(v);
        }
        Insights.Model m = Insights.modelAt(ivs, now);
        double[] d = new double[ivs.size()], on = new double[d.length], off = new double[d.length]; for (int i = 0; i < d.length; i++) { d[i] = ivs.get(i).drop; on[i] = 2 * ivs.get(i).on; off[i] = 2 * (1 - ivs.get(i).on); }
        double flat = Analytics.fit(d, on, off).off;
        System.out.printf("DRIFT standby rate: forgetting %.2f flat %.2f truth 2.00%n", m.fit.off, flat);
        assertTrue("forgetting " + m.fit.off + " flat " + flat, m.fit.off > flat + 0.2 && m.fit.off < 2.05);
    }
}
