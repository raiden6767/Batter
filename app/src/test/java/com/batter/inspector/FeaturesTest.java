package com.batter.inspector;

import static org.junit.Assert.*;
import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import java.io.File;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class FeaturesTest {
    final Context ctx = ApplicationProvider.getApplicationContext();

    @Test public void coverageCountsGapsInsideTheWindowOnly() {
        Db.reset(ctx); Db db = Db.get(ctx); long now = System.currentTimeMillis(), h = 3600000L;
        db.event("gap", now - 30 * h, 10 * h, "old"); // starts before the 7-day window? no: 30 h ago is inside; 10 h lost
        db.event("gap", now - 10 * 86400000L, 5 * h, "outside");
        List<Db.Ev> g = new ArrayList<>(); double c = db.coverage(now, 7, g);
        assertEquals(1 - 10.0 / (7 * 24), c, 1e-6); assertEquals(1, g.size());
        assertEquals(1.0, Db.get(ctx).coverage(now - 20 * 86400000L, 1, null), 1e-9);
    }

    @Test public void backupWritesRestorableCsvAndKeepsOnlyNewest() throws Exception {
        Db.reset(ctx); P.sp(ctx).edit().clear().commit();
        long now = System.currentTimeMillis(); List<Db.S> rows = PipelineTest.history(now, false, true);
        CsvIO.Parsed p = new CsvIO.Parsed(); p.rows = rows.subList(Math.max(0, rows.size() - 200), rows.size()); p.curMax = 900_000; p.chgMax = 4_000_000; Collector.restore(ctx, p);
        File dir = Backup.dir(ctx); for (File f : dir.listFiles()) f.delete();
        for (int i = 0; i < 6; i++) Backup.write(ctx, now + i * 86400000L);
        assertEquals(Backup.KEEP, dir.listFiles().length);
        File newest = Arrays.stream(dir.listFiles()).max(Comparator.naturalOrder()).get();
        CsvIO.Parsed back = CsvIO.parse(new String(java.nio.file.Files.readAllBytes(newest.toPath()), "UTF-8"));
        assertTrue(back.rows.size() > 50);
        P.put(ctx, "backup", true); P.put(ctx, "bkT", System.currentTimeMillis()); int n = dir.listFiles().length; Backup.maybe(ctx); assertEquals(n, dir.listFiles().length); // under a week old: no new file
    }

    @Test public void shareCardDrawsAtFixedSize() {
        Db.S s = new Db.S(); s.lvl = 61; s.wall = System.currentTimeMillis();
        android.graphics.Bitmap b = ShareCard.draw(android.graphics.Typeface.DEFAULT, s, "≈ 4 h left", 12, 0.7, 93, new ArrayList<>(Arrays.asList(s)));
        assertEquals(1080, b.getWidth()); assertEquals(1350, b.getHeight());
    }

    @Test public void dumpsysParsersAndUidMapping() {
        String bs = "Estimated power use (mAh):\n  Capacity: 5000, Computed drain: 900\n  Uid u0a123: 45.6 ( cpu=40 wake=5 )\n  Uid 1000: 80.2 ( cpu=60 )\n  Screen: 120\n\nOther:\n  Uid u0a9: 1.0\n";
        List<Object[]> p = Sys.parsePower(bs); assertEquals(2, p.size()); assertEquals("1000", p.get(0)[0]); assertEquals(80.2, (Double) p.get(0)[1], 1e-9);
        assertEquals(10123, Sys.uid("u0a123")); assertEquals(1000, Sys.uid("1000"));
        List<Object[]> a = Sys.parseAlarms("  Alarm Stats:\n  u0a54:com.example.app +1s6ms running, 36 wakeups:\n  com.other.app +2s running, 4 wakeups:\n");
        assertEquals("com.example.app", a.get(0)[0]); assertEquals(36L, a.get(0)[1]);
    }
    @Test public void notificationCountsRollOverAndNeverCountSelf() {
        Db.reset(ctx); P.sp(ctx).edit().clear().commit();
        Sys.countNotification(ctx, "a.b"); Sys.countNotification(ctx, "a.b"); Sys.countNotification(ctx, "c.d"); Sys.countNotification(ctx, ctx.getPackageName());
        Map<String, Long> m = Sys.parseCounts(P.s(ctx, "ntf")); assertEquals(2L, (long) m.get("a.b")); assertEquals(1L, (long) m.get("c.d")); assertFalse(m.containsKey(ctx.getPackageName()));
        P.put(ctx, "ntfDay", 1L); Sys.countNotification(ctx, "z.z"); assertEquals(1, Sys.parseCounts(P.s(ctx, "ntf")).size()); // new day starts fresh
    }
    @Test public void healthAndStateFailSoftOffDevice() {
        Sys.Health h = Sys.health(ctx); assertNotNull(h); assertNotNull(Sys.state(ctx)); Sys.logExits(ctx);
    }

    @Test public void powerSaverRule() {
        assertTrue(Profile.want(25, 0, 30, -1, -1, 12));   // low and unplugged
        assertFalse(Profile.want(25, 1, 30, -1, -1, 12));  // charging
        assertFalse(Profile.want(80, 0, 30, -1, -1, 12));
        assertTrue(Profile.want(80, 0, 0, 22, 7, 23));     // window wraps midnight
        assertTrue(Profile.want(80, 0, 0, 22, 7, 3));
        assertFalse(Profile.want(80, 0, 0, 22, 7, 12));
        assertFalse(Profile.want(80, 0, 0, -1, -1, 3));
    }

    @Test public void versionCompare() {
        assertTrue(Updater.newer("v2.38", "2.37")); assertTrue(Updater.newer("2.10", "2.9")); assertTrue(Updater.newer("3.0", "2.99"));
        assertFalse(Updater.newer("v2.37", "2.37")); assertFalse(Updater.newer("2.36", "2.37"));
    }

    @Test public void powerBreakdownNamesTheBiggestComponentsAndFailsSoft() {
        String bs = "Estimated power use (mAh):\n  Uid u0a54: 80.2 ( cpu=8.0 wifi=4.0 gps=48.0 mobile_radio=20.0 screen=0.2 )\n  Uid u0a60: 10.0\n\n";
        List<Object[]> p = Sys.parsePower(bs); assertEquals(2, p.size());
        assertEquals("GPS 60%, cellular radio 25%", p.get(0)[2]); assertEquals("", p.get(1)[2]);
        assertTrue(Sys.parsePower("nothing useful").isEmpty());
    }
    @Test public void chargePolicyAndDormantFailSoft() {
        assertNull(Sys.chargePolicy(-1)); assertTrue(Sys.chargePolicy(3).contains("Long-life")); assertEquals("Normal", Sys.chargePolicy(1));
        android.content.Context c = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        assertNotNull(Usage.dormant(c, 7)); assertNotNull(Usage.opens(c, 0, System.currentTimeMillis())); // no usage access in the test: empty, never a crash
    }
}
