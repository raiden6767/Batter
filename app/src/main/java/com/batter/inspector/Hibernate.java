package com.batter.inspector;

import android.app.ActivityManager;
import android.content.Context;
import java.util.*;

/** Hibernate list: apps you picked. Background kill needs no privilege; real Force stop is automated by HibService (optional accessibility). */
final class Hibernate {
    static List<String> list(Context c) { List<String> l = new ArrayList<>(); for (String x : P.s(c, "hib").split(",")) if (!x.isEmpty()) l.add(x); return l; }
    static boolean toggle(Context c, String pkg) { List<String> l = list(c); boolean on = !l.remove(pkg); if (on) l.add(pkg); P.put(c, "hib", String.join(",", l)); return on; }
    /** Ends background processes of the listed apps. Not a Force stop: apps may restart on their own alarms or pushes. Returns how many were asked. */
    static int kill(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class); int n = 0;
        for (String p : list(c)) try { am.killBackgroundProcesses(p); n++; } catch (Exception ignored) { }
        return n;
    }
    /** Sampler hook: screen off, unplugged, at most every 30 min. */
    static void auto(Context c, Db.S s) {
        if (s == null || s.scr != 0 || s.plug != 0 || !P.b(c, "hibAuto", false) || s.wall - P.l(c, "hibT", 0) < 30 * 60000L) return;
        P.put(c, "hibT", s.wall); kill(c);
    }
    /** Starts the Force stop run through the accessibility service. */
    static boolean forceAll(Context c) {
        if (!HibService.enabled(c) || list(c).isEmpty()) return false;
        P.put(c, "hibQ", String.join(",", list(c))); P.put(c, "hibStage", 0L); HibService.next(c); return true;
    }
}
