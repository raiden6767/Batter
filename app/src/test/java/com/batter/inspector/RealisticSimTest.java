package com.batter.inspector;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

/** Messier-than-PipelineTest world: Markov screen sessions, 1% level steps, irregular sampling (passive 30-60 min and/or event rows per 1%), multi-hour tracking outages, nightly charging. Checks learned rates and time-left against the simulated truth. */
public class RealisticSimTest {
    static final double ON = 14, OFF = 0.6; // true %/h

    static List<Db.S> world(long seed, boolean events, boolean outages, long now) {
        Random r = new Random(seed); List<Db.S> out = new ArrayList<>();
        long t = now - 8 * 86400000L, el = 5_000_000; double lvl = 80; boolean scr = false; int boot = 1;
        long nextPassive = t, outUntil = 0, onMsAcc = 0; int lastShown = (int) Math.round(lvl); long prevEl = -1; Db.S prev = null;
        for (; t < now; t += 60000, el += 60000) {
            int hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY); Calendar c = Calendar.getInstance(); c.setTimeInMillis(t); hr = c.get(Calendar.HOUR_OF_DAY);
            boolean plugged = hr >= 5 && hr < 7; // short morning charge so every other hour of the day is observed unplugged
            if (scr) { if (r.nextDouble() < 1 / 10.0) scr = false; } else if (r.nextDouble() < (hr >= 7 && hr < 23 ? 1 / 40.0 : 1 / 600.0)) scr = true;
            if (plugged) scr = scr && r.nextDouble() < 0.9;
            lvl = plugged ? Math.min(100, lvl + 45 / 60.0) : Math.max(3, lvl - (scr ? ON : OFF) * (1 + 0.1 * r.nextGaussian()) / 60.0);
            if (scr) onMsAcc += 60000;
            if (outages && outUntil == 0 && r.nextDouble() < 1 / (24 * 60.0)) outUntil = t + (2 + r.nextInt(5)) * 3600000L; // ~daily 2-6 h blackout
            boolean blackout = t < outUntil; if (t >= outUntil) outUntil = 0;
            int shown = (int) Math.round(lvl); boolean ev = events && shown != lastShown; lastShown = shown;
            boolean pass = t >= nextPassive; if (pass) nextPassive = t + (30 + r.nextInt(31)) * 60000L;
            if ((ev || pass) && !blackout) {
                Db.S s = new Db.S(); s.wall = t; s.el = el; s.boot = boot; s.mode = ev && !pass ? Collector.EVENT : Collector.PASSIVE; s.lvl = shown; s.volt = 3900; s.temp = 300; s.cur = plugged ? 1500000 : -400000; s.chg = Math.round(shown * 50000);
                s.status = plugged ? 2 : 3; s.plug = plugged ? 1 : 0; s.scr = scr ? 1 : 0; s.dt = prev == null ? Db.NA : el - prev.el; s.on = onMsAcc; onMsAcc = 0;
                out.add(s); prev = s;
            }
        }
        return out;
    }

    /** Mean hours to empty from `lvl` at `now` (screen-on/off by the same Markov rules, never plugged in), by Monte Carlo. */
    static double truthHours(double lvl0, long now) {
        Random r = new Random(99); double sum = 0; int N = 400;
        for (int k = 0; k < N; k++) {
            double lvl = lvl0; boolean scr = false; long t = now;
            while (lvl > 0 && t < now + 400 * 3600000L) {
                Calendar c = Calendar.getInstance(); c.setTimeInMillis(t); int hr = c.get(Calendar.HOUR_OF_DAY);
                if (scr) { if (r.nextDouble() < 1 / 10.0) scr = false; } else if (r.nextDouble() < (hr >= 7 && hr < 23 ? 1 / 40.0 : 1 / 600.0)) scr = true;
                lvl -= (scr ? ON : OFF) / 60.0; t += 60000;
            }
            sum += (t - now) / 3.6e6;
        }
        return sum / N;
    }

    @Test public void learnedRatesAndTimeLeftSurviveMessySampling() {
        Calendar cal = Calendar.getInstance(); cal.set(Calendar.HOUR_OF_DAY, 14); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0); long now = cal.getTimeInMillis();
        StringBuilder rep = new StringBuilder(); int bad = 0, n = 0, etaN = 0, etaOut = 0; double etaErr = 0;
        for (boolean events : new boolean[]{false, true}) for (boolean outages : new boolean[]{false, true}) for (long seed = 1; seed <= 4; seed++) {
            List<Db.S> ss = world(seed, events, outages, now); Insights.Report r = Insights.analyze(now, ss, new Units(1000, 1, 1000), 0); n++;
            double on = r.fit.on, off = r.fit.off; Db.S ls = ss.get(ss.size() - 1); Insights.Eta e = ls.plug == 0 ? r.eta(ls.lvl) : null; double truth = ls.plug == 0 ? truthHours(ls.lvl, now) : Double.NaN;
            rep.append(String.format(Locale.US, "events=%b outages=%b seed=%d samples=%d hours=%.1f on=%.1f off=%.2f eta=%s%n", events, outages, seed, ss.size(), r.hours, on, off, e == null ? "-" : String.format(Locale.US, "%.1fh [%.1f,%.1f] %s truth=%.1f", e.h, e.lo, e.hi, e.basis, truth)));
            if (e != null) { etaN++; if (truth < e.lo || truth > e.hi) etaOut++; etaErr += Math.abs(e.h - truth) / truth; }
            if (Double.isNaN(on) || Math.abs(on - ON) > 0.35 * ON || Double.isNaN(off) || Math.abs(off - OFF) > 0.6) bad++;
        }
        rep.append(String.format(Locale.US, "ETA: %d of %d outside their band, mean abs error %.0f%%%n", etaOut, etaN, 100 * etaErr / Math.max(1, etaN)));
        System.out.println(rep);
        assertTrue("time-left bands should hold the truth in most worlds:\n" + rep, etaOut <= 3);
        assertTrue("time-left should be within 30% on average:\n" + rep, etaErr / Math.max(1, etaN) <= 0.30);
        assertTrue("fits off the truth in " + bad + "/" + n + " worlds:\n" + rep, bad <= n / 4);
    }
}
