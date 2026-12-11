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
}
