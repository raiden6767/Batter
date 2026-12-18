package com.batter.inspector;

import android.content.Context;
import android.content.SharedPreferences;

/** Tiny settings/state store (SharedPreferences) + unit normalisation learned from the device. */
final class P {
    static SharedPreferences sp(Context c) { return c.getApplicationContext().getSharedPreferences("batter", 0); }
    static long l(Context c, String k, long d) { return sp(c).getLong(k, d); }
    static void put(Context c, String k, long v) { sp(c).edit().putLong(k, v).apply(); }
    static synchronized void add(Context c, String k, long d) { put(c, k, l(c, k, 0) + d); }
    static synchronized void max(Context c, String k, long v) { if (v > l(c, k, 0)) put(c, k, v); }
    static String s(Context c, String k) { return sp(c).getString(k, ""); }
    static void put(Context c, String k, String v) { sp(c).edit().putString(k, v).apply(); }
    static boolean b(Context c, String k, boolean d) { return sp(c).getBoolean(k, d); }
    static void put(Context c, String k, boolean v) { sp(c).edit().putBoolean(k, v).apply(); }
}

/**
 * Raw platform values are stored untouched; units are resolved at read time so a wrong early guess self-heals.
 * current_now: µA on most devices, mA on some (a real phone never draws >12 A, so any |raw|>=12000 proves µA).
 * charge_counter: µAh on most devices, mAh on some (>=20000 can only be µAh).
 * Sign: Android says charging is positive, some OEMs invert it; learned from samples taken while status==CHARGING.
 */
final class Units {
    final double curDiv, sgn, chgDiv; boolean curOk = true;
    Units(double curDiv, double sgn, double chgDiv) { this.curDiv = curDiv; this.sgn = sgn; this.chgDiv = chgDiv; }
    Units(Context c) {
        this(P.l(c, "curMax", 0) >= 12000 ? 1000 : 1, P.l(c, "sgn", 0) < 0 ? -1 : 1, P.l(c, "chgMax", 0) >= 20000 ? 1000 : 1);
        curOk = !P.b(c, "curBad", false);
    }
    /** mA, positive = charging. NaN when unavailable. */
    double mA(long raw) { return raw == Db.NA ? Double.NaN : raw * sgn / curDiv; }
    /** mAh. NaN when unavailable. */
    double mAh(long raw) { return raw == Db.NA || raw <= 0 ? Double.NaN : raw / chgDiv; }
    String curUnit() { return curDiv == 1000 ? "µA (converted to mA)" : "mA"; }
    String chgUnit() { return chgDiv == 1000 ? "µAh (converted to mAh)" : "mAh"; }
}
