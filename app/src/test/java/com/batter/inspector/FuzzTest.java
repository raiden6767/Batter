package com.batter.inspector;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

/** Chaos input: clock jumps, reboots, duplicate and out-of-order rows, missing sensors, absurd values. The pipeline must never throw and never emit Infinity. */
public class FuzzTest {
    static long rv(Random r, long v, double pNa) { return r.nextDouble() < pNa ? Db.NA : v; }

    static List<Db.S> chaos(long seed, long now) {
        Random r = new Random(seed); int n = 150 + r.nextInt(600); List<Db.S> out = new ArrayList<>(); long wall = 0, el = r.nextInt(1_000_000), boot = 1; double lvl = 20 + r.nextInt(80);
        double k = r.nextDouble() * (seed % 3 == 0 ? 0.1 : 1), pNa = 0.5 * k; // every third seed is nearly clean, so the model actually runs
        for (int i = 0; i < n; i++) {
            long step = r.nextDouble() < 0.15 * k ? r.nextInt(8 * 3600000) : 600000L + r.nextInt(1_800_000); wall += r.nextDouble() < 0.05 * k ? -step : step; el += r.nextDouble() < 0.04 * k ? -r.nextInt(100000) : step;
            if (r.nextDouble() < 0.025 * k) { boot++; el = r.nextInt(100000); }
            boolean plug = (i / 40) % 3 == 2 || r.nextDouble() < 0.1 * k, on = r.nextInt(4) == 0;
            lvl = Math.max(0, Math.min(100, lvl + (r.nextDouble() < 0.03 * k ? r.nextGaussian() * 30 : plug ? 3 : -(on ? 6 : 0.4) * step / 3.6e6)));
            Db.S s = new Db.S(); s.wall = wall; s.el = el; s.boot = boot; s.mode = r.nextDouble() < 0.1 * k ? 2 : r.nextInt(2); s.lvl = Math.round(lvl); s.plug = plug ? 1 : 0; s.status = plug ? 2 : 3; s.scr = on ? 1 : 0;
            s.volt = rv(r, 3000 + r.nextInt(1300), pNa); s.temp = rv(r, r.nextInt(600) - 100, pNa); s.cur = rv(r, (plug ? 1500 : -300 - r.nextInt(300)) * 1000L * (r.nextDouble() < 0.02 * k ? 1000 : 1), pNa); s.chg = rv(r, (long) (lvl * 50000), pNa);
            s.dt = i > 0 && r.nextDouble() > 0.1 * k ? el - out.get(i - 1).el : Db.NA; s.on = s.dt == Db.NA || r.nextInt(3) == 0 ? Db.NA : (long) ((on ? 1 : 0.02) * s.dt * (r.nextDouble() < 0.03 * k ? 3 : 1)); s.br = rv(r, r.nextInt(300), 0.7);
            if (r.nextInt(3) == 0) { s.top = "app" + r.nextInt(6); s.topMs = rv(r, r.nextInt(3_600_000), 0.1); s.apps = new HashMap<>(); s.apps.put(s.top, Math.max(0, s.topMs == Db.NA ? 1000 : s.topMs)); }
            out.add(s); if (r.nextDouble() < 0.03 * k) out.add(out.get(out.size() - 1)); // duplicate row
        }
        long shift = now - 3600000L - out.get(out.size() - 1).wall; for (Db.S s : out) s.wall += shift; // the history ends just before "now"
        return out;
    }

    static void finite(String what, double v) { assertFalse(what + " must not be infinite", Double.isInfinite(v)); }

    @Test public void pipelineSurvivesChaos() {
        long now = PipelineTest.now8am(); Units[] us = {new Units(1000, 1, 1000), new Units(1, -1, 1), new Units(1000, 1, 1)};
        int withModel = 0, withEta = 0, totalIv = 0;
        for (long seed = 0; seed < 150; seed++) {
            List<Db.S> all = chaos(seed, now), ss = new ArrayList<>(); for (Db.S x : all) if (x.mode != 2) ss.add(x); Units u = us[(int) (seed % 3)];
            try {
                Insights.Report r = Insights.analyze(now, ss, u, seed % 5 == 0 ? now - 86400000L : 0, 255);
                totalIv += r.ivs.size(); if (!Double.isNaN(r.fit.on) && !Double.isNaN(r.fit.off)) withModel++;
                finite("on", r.fit.on); finite("off", r.fit.off);
                for (Insights.Iv v : r.ivs) { assertTrue("positive finite weight", v.w > 0 && Double.isFinite(v.w)); finite("drop", v.drop); assertTrue(v.drop >= 0); }
                Insights.Eta e = r.eta(10 + seed % 90); if (e != null) { withEta++; assertTrue("eta " + e.h + " [" + e.lo + "," + e.hi + "]", Double.isFinite(e.h) && Double.isFinite(e.lo) && Double.isFinite(e.hi) && e.lo <= e.h + 1e-9 && e.hi >= e.h - 1e-9 && e.h > 0); }
                if (!Double.isNaN(r.fit.on) && !Double.isNaN(r.fit.off)) { double[] w = Insights.whatIf(r, 50, -0.1, 0.8, null, 0); for (double x : w) assertTrue(Double.isFinite(x)); }
                Insights.resistance(all, u); Insights.thermal(all, u); Insights.Ocv o = Insights.ocv(all, u, 0.1); Insights.windowCap(all, u, 0.1, 3.75, 4.05); Insights.wear(all, now); Insights.currentCheck(all, u, new Insights.Audit());
                Insights.appRates(r.ivs, now, r.fit.on);
            } catch (Throwable t) { throw new AssertionError("seed " + seed + " " + t, t); }
        }
        System.out.printf("FUZZ intervals=%d seedsWithModel=%d seedsWithEta=%d%n", totalIv, withModel, withEta);
        assertTrue("fuzz must actually exercise the model", withModel >= 30 && withEta >= 20 && totalIv > 5000);
    }

    @Test public void csvRoundTripParsesAndRejectsGarbage() {
        String csv = "time,level_pct,temp_c,voltage_v,current_ma,charge_mah,status,plugged,screen_on,mode,elapsed_ms,boot,dt_ms,on_ms,top,top_ms,brightness,cur_raw,chg_raw\n"
                + "2026-01-01 10:00:00,80.0,25.0,3.900,-300,3000,3,0,1,0,1000,5,,,,,128,-300000,3000000\n"
                + "2026-01-01 10:30:00,79.0,25.1,3.890,-250,2990,3,0,0,0,1801000,5,1800000,0,,,,-250000,2990000\n"
                + "garbage line\n";
        CsvIO.Parsed p = CsvIO.parse(csv);
        assertEquals(2, p.rows.size()); assertEquals(1, p.skipped); assertEquals(300000, p.curMax); assertEquals(3000000, p.chgMax); assertEquals(1, p.sgn);
        assertEquals(128, p.rows.get(0).br); assertEquals(Db.NA, p.rows.get(1).br); assertEquals(1800000, p.rows.get(1).dt);
    }
}
