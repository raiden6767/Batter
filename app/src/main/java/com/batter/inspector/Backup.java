package com.batter.inspector;

import android.content.Context;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/** Weekly on-device CSV backup (the same file Restore reads) into the app's own folder; the newest few are kept. Nothing leaves the phone. */
final class Backup {
    static final int KEEP = 4;
    static File dir(Context c) { File d = c.getExternalFilesDir("backup"); if (d == null) d = new File(c.getFilesDir(), "backup"); d.mkdirs(); return d; }

    /** Called from the sampler. Cheap check first; the write happens at most once a week. */
    static void maybe(Context c) {
        long now = System.currentTimeMillis();
        if (!P.b(c, "backup", true) || now - P.l(c, "bkT", 0) < 7 * 86400000L) return;
        try { write(c, now); } catch (Exception e) { P.add(c, "err", 1); }
    }

    static File write(Context c, long now) throws Exception {
        File d = dir(c), f = new File(d, "batter-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(now)) + ".csv");
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) { o.write(CsvIO.full(c, 45).getBytes("UTF-8")); }
        P.put(c, "bkT", now); prune(d); return f;
    }

    static void prune(File d) {
        File[] fs = d.listFiles((x, n) -> n.startsWith("batter-") && n.endsWith(".csv")); if (fs == null) return;
        Arrays.sort(fs); for (int i = 0; i < fs.length - KEEP; i++) fs[i].delete(); // dated names sort oldest first
    }
}
