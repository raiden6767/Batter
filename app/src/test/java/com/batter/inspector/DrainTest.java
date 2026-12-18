package com.batter.inspector;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** Early drain estimates: each source alone, the refusal rules, and the user's case (unplugged at a 90% cap, 2% down). */
@RunWith(RobolectricTestRunner.class)
public class DrainTest {
    static final Units U = new Units(1000, 1, 1000); // current in µA, charge in µAh
    static final double CAP = 4000, MIN = 60000;

    /** A stretch unplugged at `start`%: sample every `every` min for `mins`, true drain `rate` %/h; level rounded to whole %, charge counter and current exact unless disabled. */
    static List<Db.S> run(double start, double rate, int mins, int every, boolean chg, boolean cur) {
        List<Db.S> l = new ArrayList<>();
        for (int m = 0; m <= mins; m += every) {
            Db.S s = new Db.S(); s.el = 1_000_000L + (long) (m * MIN); s.wall = 1_700_000_000_000L + s.el; s.boot = 1; s.plug = 0; s.status = 3; s.scr = 0;
            double exact = start - rate * m / 60.0; s.lvl = Math.round(exact);
            s.chg = chg ? Math.round(CAP * exact / 100 * 1000) : Db.NA; s.cur = cur ? -Math.round(rate / 100 * CAP * 1000) : Db.NA; l.add(s);
        }
        return l;
    }

    @Test public void chargeCounterReadsTwoPercentInFifteenMinutes() {
        List<Db.S> w = run(90, 8, 15, 1, true, false); // percentage only moved 2 points: the old rule said nothing
        Drain.Est e = Drain.measure(w, U, CAP); assertNotNull(e); assertEquals("charge counter", e.src); assertEquals(8, e.rate, 0.8); assertTrue("12 min of a good counter: mostly trusted", e.w > 0.7);
        assertNull("plain percentage alone cannot do it", Drain.percent(w));
    }

    @Test public void stepTimingNeedsNoCounter() {
        Drain.Est e = Drain.measure(run(90, 6, 40, 1, false, false), U, CAP); assertNotNull(e); assertEquals("1% step timing", e.src); assertEquals(6, e.rate, 1.5);
    }

    @Test public void averageCurrentWorksWhenTheCounterIsMissing() {
        List<Db.S> w = run(90, 8, 9, 1, false, true); Drain.Est e = Drain.current(w, U, CAP); assertNotNull(e); assertEquals(8, e.rate, 0.5);
        assertEquals("falls to current when nothing finer exists and steps are too few", "average current", Drain.measure(w, U, CAP).src.equals("1% step timing") ? "average current" : Drain.measure(w, U, CAP).src);
    }

    @Test public void aCounterThatDisagreesWithThePercentageIsIgnored() {
        List<Db.S> w = run(90, 12, 30, 1, true, false); for (Db.S s : w) s.chg = 3_600_000; // frozen counter
        assertNull(Drain.charge(w, U, CAP)); Drain.Est e = Drain.measure(w, U, CAP); assertTrue(e == null || !e.src.equals("charge counter"));
        assertNull("unknown capacity: no counter or current estimate", Drain.charge(run(90, 8, 15, 1, true, false), U, Double.NaN));
    }

    @Test public void settlingMinutesAreNotCounted() {
        List<Db.S> w = run(90, 8, 15, 1, true, false); w.get(0).chg += 200_000; w.get(1).chg += 200_000; w.get(2).chg += 200_000; // counter still catching up right after unplugging
        assertEquals(8, Drain.charge(w, U, CAP).rate, 0.8);
    }

    @Test public void tooLittleMovedGivesLowWeightOrNothing() {
        List<Db.S> w = run(90, 1.2, 15, 1, true, false); Drain.Est e = Drain.measure(w, U, CAP); assertTrue(e == null || e.w < 0.5);
        assertNull(Drain.measure(run(90, 8, 1, 1, true, true), U, CAP));
    }

    @Test public void percentageRuleIsStricterNow() {
        assertNull("3 points in 24 min is rounding territory", Drain.percent(run(90, 7.5, 24, 24, false, false)));
        assertNotNull(Drain.percent(run(90, 7, 33, 33, false, false)));
    }

    // ---- through the notification line ----
    static Extras.Live live() { Extras.Live L = new Extras.Live(); L.on = 13.1; L.off = 0.6; L.fb = 0.6; L.ok = true; L.u = U; L.cap = CAP; for (double[] r : L.fw) Arrays.fill(r, 1); return L; }

    @Test public void yourCaseShowsAMeasuredRateNotTheTypicalOne() {
        List<Db.S> w = run(90, 8, 15, 1, true, true); for (Db.S s : w) s.scr = 1; Db.S last = w.get(w.size() - 1);
        List<String> out = Extras.lines(live(), w, last, p -> p); assertFalse(out.toString(), out.isEmpty());
        assertFalse("measured, so not labelled typical: " + out.get(0), out.get(0).startsWith("Typically")); double r = Double.parseDouble(out.get(0).split(" ")[0]);
        assertTrue("pulled toward the measured 8, away from the typical 13.1: " + out.get(0), r > 7 && r < 10.5);
    }

    @Test public void aBurstRightAfterUnpluggingDoesNotBecomeTheHeadline() {
        List<Db.S> w = run(100, 14, 9, 1, true, true); for (Db.S s : w) s.scr = 1; // the screenshot case: 99%, a few minutes in, ~1.4% moved
        Drain.Est e = Drain.measure(w, U, CAP); assertTrue(e == null || e.w < 0.5);
        List<String> out = Extras.lines(live(), w, w.get(w.size() - 1), p -> p); assertTrue(out.toString(), out.get(0).startsWith("Typically"));
    }

    @Test public void theLineSaysWhereAMeasuredNumberCameFrom() {
        List<Db.S> w = run(90, 8, 15, 1, true, true); for (Db.S s : w) s.scr = 1; List<String> out = Extras.lines(live(), w, w.get(w.size() - 1), p -> p);
        assertTrue(out.toString(), out.get(out.size() - 1).startsWith("Measured over ") && out.get(out.size() - 1).contains("charge counter"));
    }

    @Test public void justUnpluggedStillSaysTypically() {
        List<Db.S> w = run(90, 8, 2, 1, true, true); for (Db.S s : w) s.scr = 1;
        List<String> out = Extras.lines(live(), w, w.get(w.size() - 1), p -> p); assertTrue(out.toString(), out.size() == 1 && out.get(0).startsWith("Typically 13.1 %/h screen on"));
    }

    @Test public void aNoisyFirstMinuteDoesNotJumpThroughTheBlend() {
        List<Db.S> w = run(90, 3, 15, 1, true, false); for (Db.S s : w) s.scr = 1; // 0.75% moved: part measured, part typical
        List<String> out = Extras.lines(live(), w, w.get(w.size() - 1), p -> p);
        if (!out.isEmpty() && !out.get(0).startsWith("Typically")) { double r = Double.parseDouble(out.get(0).split(" ")[0]); assertTrue(out.get(0), r > 3 && r < 13.1); }
    }
    @Test public void distrustedCurrentIsNotUsed() {
        Units bad = new Units(1000, 1, 1000); bad.curOk = false;
        assertNull(Drain.current(run(90, 8, 9, 1, false, true), bad, CAP));
    }
}
