package com.batter.inspector;

import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import java.util.Calendar;

/** Turns Android's Power saver on by rule (low level while unplugged, or a daily window) and off again, but only if Batter turned it on. Needs a one-time adb grant. */
final class Profile {
    static final String ADB = "adb shell pm grant com.batter.inspector android.permission.WRITE_SECURE_SETTINGS";
    static boolean can(Context c) { return c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED; }
    static boolean inWindow(int from, int to, int h) { return from >= 0 && to >= 0 && from != to && (from < to ? h >= from && h < to : h >= from || h < to); }
    /** Pure rule: should Power saver be on now? lvl: level %, lim: level limit (0 = off). */
    static boolean want(double lvl, int plug, long lim, long from, long to, int hour) { return (lim > 0 && plug == 0 && lvl <= lim) || (plug == 0 && inWindow((int) from, (int) to, hour)); }
    static void apply(Context c, Db.S s) {
        if (s == null || !can(c)) return;
        try {
            boolean w = want(s.lvl, s.plug, P.l(c, "profLvl", 0), P.l(c, "profFrom", -1), P.l(c, "profTo", -1), Calendar.getInstance().get(Calendar.HOUR_OF_DAY)), mine = P.b(c, "profMine", false);
            boolean on = Settings.Global.getInt(c.getContentResolver(), "low_power", 0) == 1;
            if (w && !on) { Settings.Global.putInt(c.getContentResolver(), "low_power", 1); P.put(c, "profMine", true); }
            else if (!w && mine) { if (on) Settings.Global.putInt(c.getContentResolver(), "low_power", 0); P.put(c, "profMine", false); }
        } catch (Throwable t) { Sys.recordCrash(c, "Profile", t); }
    }
}
