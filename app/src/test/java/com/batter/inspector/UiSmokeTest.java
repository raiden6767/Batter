package com.batter.inspector;

import static org.junit.Assert.*;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Builds every screen of the real activity from real database rows, for a brand-new install and for a month of history. A crash in any card fails the test. */
@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class UiSmokeTest {
    final Context ctx = ApplicationProvider.getApplicationContext();

    void seed(int keepLast) {
        Db.reset(ctx); P.sp(ctx).edit().clear().commit();
        long now = System.currentTimeMillis(); List<Db.S> h = PipelineTest.history(now, false, true);
        CsvIO.Parsed p = new CsvIO.Parsed(); p.rows = new ArrayList<>(h.subList(Math.max(0, h.size() - keepLast), h.size())); p.curMax = 900_000; p.chgMax = 4_000_000;
        assertTrue(Collector.restore(ctx, p) > 0);
    }

    void allScreens(String what) { allScreens(what, null); }
    void allScreens(String what, Insights.Report forced) {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get(); Insights.Report r = forced != null ? forced : Insights.get(ctx);
        for (int t = 0; t < 5; t++) {
            try {
                a.select(t, false);
                switch (t) { case 0: a.fillNow(r); break; case 1: a.fillHistory(r, Db.get(ctx).since(0, false), 24); break; case 3: a.fillInsights(r); break; case 4: a.fillDevice(r); break; default: break; }
            } catch (Throwable e) { throw new AssertionError(what + ": tab " + t + " crashed: " + e, e); }
        }
    }

    /** What the screens receive when the analysis itself failed (Insights.get falls back to an empty report). */
    @Test public void emptyReportAfterAnalysisFailure() { seed(9); Insights.Report e = new Insights.Report(); e.now = System.currentTimeMillis(); e.last = Db.get(ctx).last(); allScreens("empty report", e); }
    @Test public void noDataAtAll() { Db.reset(ctx); P.sp(ctx).edit().clear().commit(); allScreens("no data"); }
    @Test public void aCardThatThrowsIsReportedAndTheScreenSurvives() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get(); a.select(3, false); long before = P.l(ctx, "errN", 0);
        a.safe("broken card", () -> { throw new IllegalStateException("boom"); });
        assertEquals(before + 1, P.l(ctx, "errN", 0)); assertTrue(P.s(ctx, "errLast").startsWith("broken card: IllegalStateException"));
    }
    @Test public void foldedCardsOpenOnTapAndAppBarsBuild() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get(); a.select(4, false);
        android.widget.LinearLayout body = a.fold("Probe", "summary"); assertEquals(android.view.View.GONE, body.getVisibility());
        ((android.view.View) ((android.widget.LinearLayout) body.getParent()).getChildAt(0)).performClick(); assertEquals(android.view.View.VISIBLE, body.getVisibility());
        ((android.view.View) ((android.widget.LinearLayout) body.getParent()).getChildAt(0)).performClick(); assertEquals(android.view.View.GONE, body.getVisibility());
        android.widget.LinearLayout box = new android.widget.LinearLayout(a); a.thinBar(box, "In front", 0, 1, 0xFF00FF00); a.thinBar(box, "Background", 7_200_000L, 7_200_000L, 0xFF0000FF); assertEquals(2, box.getChildCount());
        assertNotNull(Usage.top24h(ctx, 30));
    }
    @Test public void freshInstallWithNineSamples() { seed(9); allScreens("9 samples"); }
    @Test public void monthOfHistory() { seed(100000); allScreens("30 days"); }
}
