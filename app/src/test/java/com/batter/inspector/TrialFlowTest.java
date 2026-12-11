package com.batter.inspector;

import static org.junit.Assert.*;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import java.util.*;
import java.util.regex.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The whole experiment path with real storage: start a plan, collect 12 days of samples where the setting really cuts drain by 15%, let the analysis finish it, read the verdict. */
@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class TrialFlowTest {
    final Context ctx = ApplicationProvider.getApplicationContext();
    static final long SLOT = 30 * 60000L;

    /** 14 days ending now-ish; on days where the plan says "B" every rate is multiplied by `bFactor`. */
    static List<Db.S> world(Trial.Plan p, double bFactor, long seed) {
        Random rnd = new Random(seed); List<Db.S> out = new ArrayList<>(); long now = System.currentTimeMillis(), t = Trial.dayStart(p.start - 2), el = 1_000_000; double lvl = 90; TimeZone tz = TimeZone.getDefault();
        while (t < now - 2 * SLOT) {
            Calendar cal = Calendar.getInstance(); cal.setTimeInMillis(t); int hr = cal.get(Calendar.HOUR_OF_DAY); long day = (t + tz.getOffset(t)) / Insights.DAY; String arm = Trial.armOn(p, day);
            boolean night = hr >= 22 || hr < 7, evening = hr >= 18 && hr < 22, plugged = hr >= 22 || hr < 2, on = !night && (evening || rnd.nextInt(4) == 0);
            double f = "B".equals(arm) ? bFactor : 1, rate = plugged ? -25 : (on ? 12 + rnd.nextGaussian() : 0.7 + 0.1 * rnd.nextGaussian()) * f;
            lvl = Math.max(5, Math.min(100, lvl - rate * 0.5));
            Db.S s = new Db.S(); s.wall = t; s.el = el; s.boot = 1; s.mode = 0; s.lvl = Math.round(lvl); s.volt = 3900; s.temp = 300; s.cur = -300000; s.chg = Math.round(lvl * 50000);
            s.status = plugged ? 2 : 3; s.plug = plugged ? 1 : 0; s.scr = on ? 1 : 0; s.dt = out.isEmpty() ? Db.NA : SLOT; s.on = on ? SLOT : 0;
            out.add(s); t += SLOT; el += SLOT;
        }
        return out;
    }

    double run(double bFactor, long seed) {
        Db.reset(ctx); P.sp(ctx).edit().clear().commit();
        Trial.start(ctx, "dark", "Dark theme", "Turn dark theme ON all day", null, 6);
        Trial.Plan p = Trial.load(ctx); p.start = Trial.today() - 12; p.order = new String[]{"AB", "BA", "BA", "AB", "BA", "AB"};
        for (int i = 0; i < 6; i++) p.done.add(p.start + 2L * i + (p.order[i].equals("AB") ? 1 : 0)); Trial.save(ctx, p);
        CsvIO.Parsed c = new CsvIO.Parsed(); c.rows = world(p, bFactor, seed); c.curMax = 300000; c.chgMax = 5_000_000; assertTrue(Collector.restore(ctx, c) > 0);
        Insights.get(ctx);
        assertEquals("finished plans are cleared", "", P.s(ctx, "xp"));
        String h = P.s(ctx, "xpHist"); assertFalse("a verdict is stored", h.isEmpty());
        System.out.println("TRIALFLOW " + h.split("\n")[0]);
        Matcher m = Pattern.compile("drain ([+-]\\d+)%").matcher(h); assertTrue(h, m.find()); return Double.parseDouble(m.group(1));
    }

    @Test public void aRealFifteenPercentCutIsFoundEndToEnd() { double e = run(0.85, 1); assertEquals(-15, e, 6); assertTrue(P.s(ctx, "xpHist").contains("Statistically clear")); }
    @Test public void noEffectIsNotReportedAsOne() { double e = run(1.0, 2); assertEquals(0, e, 6); assertFalse(P.s(ctx, "xpHist").contains("Statistically clear")); }
}
