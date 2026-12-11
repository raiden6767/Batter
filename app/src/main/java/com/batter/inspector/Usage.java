package com.batter.inspector;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Process;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** UsageStats access. Foreground time is usage, NOT energy; callers must word results as association only. */
final class Usage {
    static boolean has(Context c) {
        try {
            AppOpsManager a = c.getSystemService(AppOpsManager.class);
            return a.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName()) == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) { return false; }
    }

    private static String home;
    static boolean ignored(Context c, String pkg) {
        if (home == null) {
            home = "";
            try { ResolveInfo r = c.getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY); if (r != null) home = r.activityInfo.packageName; } catch (Exception ignored) { }
        }
        return pkg.equals(c.getPackageName()) || pkg.equals(home) || pkg.equals("com.android.systemui") || pkg.equals("android");
    }

    static String label(Context c, String pkg) {
        try { PackageManager pm = c.getPackageManager(); return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString(); } catch (Exception e) { return pkg; }
    }

    static final class Iv { long on = Db.NA, topMs = Db.NA; String top; Map<String, Long> apps = new HashMap<>(); }

    /** Screen-on time and dominant foreground app between two wall-clock instants. Null if the events can't be read. */
    static Iv interval(Context c, long from, long to, boolean scrAtStart) {
        try {
            UsageStatsManager u = c.getSystemService(UsageStatsManager.class);
            UsageEvents ev = u.queryEvents(from, to);
            if (ev == null) return null;
            UsageEvents.Event e = new UsageEvents.Event();
            boolean scr = scrAtStart, saw = false; long scrT = from, on = 0;
            HashMap<String, Long> start = new HashMap<>(), tot = new HashMap<>();
            // An app that stayed in front across the whole previous window emits no events now: carry it over.
            String seed = P.s(c, "fg");
            if (scrAtStart && !seed.isEmpty() && P.l(c, "fgT", 0) == from) start.put(seed, from);
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                int t = e.getEventType(); long ts = e.getTimeStamp(); String p = e.getPackageName();
                if (t == 15) { if (!scr) { scr = true; scrT = ts; } saw = true; }            // SCREEN_INTERACTIVE (API 28)
                else if (t == 16) { if (scr) { on += ts - scrT; scr = false; } close(start, tot, ts); saw = true; } // SCREEN_NON_INTERACTIVE
                else if (t == 1) start.put(p, ts);                                             // ACTIVITY_RESUMED
                else if (t == 2) { Long st = start.remove(p); if (st == null && scrAtStart) st = from; if (st != null) tot.merge(p, Math.max(0, ts - st), Long::sum); } // ACTIVITY_PAUSED
            }
            Iv r = new Iv();
            if (Build.VERSION.SDK_INT >= 28 && (saw || !scrAtStart)) { // without screen events we only trust "was off all along"
                if (scr) on += to - scrT;
                r.on = Math.min(on, to - from);
            } else if (Build.VERSION.SDK_INT >= 28) r.on = to - from; // screen on at start and no toggle seen
            String fg = ""; long fgS = -1;
            if (scr) for (Map.Entry<String, Long> x : start.entrySet()) if (x.getValue() > fgS && !ignored(c, x.getKey())) { fg = x.getKey(); fgS = x.getValue(); }
            P.put(c, "fg", fg); P.put(c, "fgT", to);
            if (scr || !start.isEmpty()) close(start, tot, to);
            List<Map.Entry<String, Long>> ranked = new ArrayList<>();
            for (Map.Entry<String, Long> x : tot.entrySet()) if (!ignored(c, x.getKey()) && x.getValue() >= 30000) ranked.add(x);
            ranked.sort((p, q) -> Long.compare(q.getValue(), p.getValue()));
            for (int i = 0; i < ranked.size() && i < 5; i++) r.apps.put(ranked.get(i).getKey(), ranked.get(i).getValue());
            if (!ranked.isEmpty()) { r.top = ranked.get(0).getKey(); r.topMs = ranked.get(0).getValue(); }
            return r;
        } catch (Exception ex) { return null; }
    }
    private static void close(HashMap<String, Long> start, HashMap<String, Long> tot, long ts) {
        for (Map.Entry<String, Long> x : start.entrySet()) tot.merge(x.getKey(), Math.max(0, ts - x.getValue()), Long::sum);
        start.clear();
    }

    /** Foreground minutes per app, last 24 h, biggest first (UI-thread callers must not use this). */
    /** Time an app ran a foreground service (music, navigation, calls): the only background activity Android reports to ordinary apps (API 29+). */
    static long bgSvc(UsageStats x) { return android.os.Build.VERSION.SDK_INT >= 29 ? x.getTotalTimeForegroundServiceUsed() : 0; }
    static long total(UsageStats x) { return x.getTotalTimeInForeground() + bgSvc(x); }
    /** {package, ms in front, ms foreground-service} for the busiest apps. */
    static List<Object[]> top24h(Context c, int max) {
        List<Object[]> out = new ArrayList<>();
        try {
            long now = System.currentTimeMillis();
            Map<String, UsageStats> m = c.getSystemService(UsageStatsManager.class).queryAndAggregateUsageStats(now - 86400000L, now);
            List<UsageStats> l = new ArrayList<>(m.values());
            l.sort((a, b) -> Long.compare(total(b), total(a)));
            for (UsageStats x : l) {
                if (total(x) < 60000 || out.size() >= max) break;
                if (!ignored(c, x.getPackageName())) out.add(new Object[]{x.getPackageName(), x.getTotalTimeInForeground(), bgSvc(x)});
            }
        } catch (Exception ignored) { }
        return out;
    }
}
