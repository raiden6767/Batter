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
    static boolean canSys(Context c) { return Settings.System.canWrite(c); }
    /** Engages when the rule says so (saving what it changes), restores on release. Power saver needs the adb grant; brightness and refresh rate need "modify system settings". Each part is skipped when not allowed. */
    static void apply(Context c, Db.S s) {
        if (s == null) return;
        try {
            boolean w = want(s.lvl, s.plug, P.l(c, "profLvl", 0), P.l(c, "profFrom", -1), P.l(c, "profTo", -1), Calendar.getInstance().get(Calendar.HOUR_OF_DAY)), eng = P.b(c, "profMine", false);
            if (w == eng) return; P.put(c, "profMine", w);
            android.content.ContentResolver r = c.getContentResolver();
            if (can(c)) { // Power saver: only switch off what we switched on
                if (w) { if (Settings.Global.getInt(r, "low_power", 0) == 0) { Settings.Global.putInt(r, "low_power", 1); P.put(c, "profPs", true); } }
                else if (P.b(c, "profPs", false)) { Settings.Global.putInt(r, "low_power", 0); P.put(c, "profPs", false); }
            }
            if (!canSys(c)) return;
            long cap = P.l(c, "profBr", 0); boolean hz = P.b(c, "profHz", false);
            if (w) {
                P.put(c, "profBr0", -1L); P.put(c, "profHz0", "");
                if (cap > 0 && Settings.System.getInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 0) { // manual mode only: adaptive brightness ignores the number
                    int cur = Settings.System.getInt(r, Settings.System.SCREEN_BRIGHTNESS, 128), lim = (int) (255 * cap / 100);
                    if (cur > lim) { P.put(c, "profBr0", (long) cur); Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS, lim); }
                }
                if (hz) { String old = Settings.System.getString(r, "peak_refresh_rate"); P.put(c, "profHz0", old == null ? "unset" : old); Settings.System.putFloat(r, "peak_refresh_rate", 60f); }
            } else {
                long b0 = P.l(c, "profBr0", -1); if (b0 >= 0) Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS, (int) b0);
                String h0 = P.s(c, "profHz0"); if (!h0.isEmpty()) { float f = 0; try { f = h0.equals("unset") ? 0 : Float.parseFloat(h0); } catch (Exception ignored) { } Settings.System.putFloat(r, "peak_refresh_rate", f); }
                P.put(c, "profBr0", -1L); P.put(c, "profHz0", "");
            }
        } catch (Throwable t) { Sys.recordCrash(c, "Profile", t); }
    }
}
