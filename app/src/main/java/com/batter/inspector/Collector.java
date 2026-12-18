package com.batter.inspector;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The single place that turns the platform's battery state into a stored, validated observation. */
final class Collector {
    static final int PASSIVE = 0, UI = 1, DIAG = 2, EVENT = 3;
    static final ExecutorService IO = Executors.newSingleThreadExecutor();

    /** Learn unit conventions from a raw reading (cheap: writes only when a new maximum is seen). vote=true also learns the current's sign. */
    static void learn(Context c, long cur, long chg, int status, int plug, boolean vote) {
        if (cur != Db.NA) {
            P.max(c, "curMax", Math.abs(cur));
            if (vote && status == BatteryManager.BATTERY_STATUS_CHARGING && plug != 0 && cur != 0) P.add(c, "sgn", cur > 0 ? 1 : -1);
        }
        if (chg != Db.NA && chg > 0) P.max(c, "chgMax", chg);
    }

    /** Take one observation. Returns the stored sample, or null if the platform gave nothing usable. */
    static synchronized Db.S sample(Context ctx, int mode) {
        ctx = ctx.getApplicationContext();
        long nano = System.nanoTime(), cpu = Process.getElapsedCpuTime();
        Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return null;
        int raw = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (raw < 0 || scale <= 0) return null;
        Db db = Db.get(ctx);
        long wall = System.currentTimeMillis(), el = SystemClock.elapsedRealtime();
        Db.S prev = db.last();
        if (mode == UI && prev != null && wall >= prev.wall && wall - prev.wall < 45000) return prev; // don't spam rows when the screen is just re-opened

        BatteryManager bm = ctx.getSystemService(BatteryManager.class);
        Db.S s = new Db.S();
        s.wall = wall; s.el = el; s.mode = mode; s.lvl = raw * 100.0 / scale;
        s.boot = Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        int v = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0); s.volt = v >= 2500 && v <= 5500 ? v : Db.NA;
        int t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE); s.temp = t > -200 && t < 900 ? t : Db.NA;
        s.status = b.getIntExtra(BatteryManager.EXTRA_STATUS, 1); s.plug = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int cr = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW); s.cur = cr == Integer.MIN_VALUE ? Db.NA : cr;
        int cc = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER); s.chg = cc == Integer.MIN_VALUE || cc <= 0 ? Db.NA : cc;
        s.scr = ctx.getSystemService(PowerManager.class).isInteractive() ? 1 : 0;
        learn(ctx, s.cur, s.chg, s.status, s.plug, true);
        try { // connection type only: 1 Wi-Fi, 2 mobile data, 3 other, 0 none
            android.net.ConnectivityManager cm = ctx.getSystemService(android.net.ConnectivityManager.class); android.net.Network nw = cm.getActiveNetwork();
            android.net.NetworkCapabilities nc = nw == null ? null : cm.getNetworkCapabilities(nw);
            s.net = nc == null ? 0 : nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ? 1 : nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) ? 2 : 3;
        } catch (Exception ignored) { }
        if (s.scr == 1) { // brightness only means something with the screen on, and only when set by hand (adaptive mode doesn't update the setting)
            try {
                android.content.ContentResolver cr2 = ctx.getContentResolver();
                if (Settings.System.getInt(cr2, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == 0) { int br = Settings.System.getInt(cr2, Settings.System.SCREEN_BRIGHTNESS, -1); if (br >= 0) { s.br = br; P.max(ctx, "brMax", br); } }
            } catch (Exception ignored) { }
        }

        s.dt = prev != null && prev.boot == s.boot && el >= prev.el ? el - prev.el : Db.NA;
        if (mode != DIAG && prev != null) {
            long gap = s.dt != Db.NA ? s.dt : wall - prev.wall;
            long exp = P.l(ctx, "nd", 30) * 60000L;
            if (gap > Math.max(2 * exp, exp + 30 * 60000L))
                db.event("gap", prev.wall, gap, s.dt == Db.NA ? "Device restarted" : "No sample for " + gap / 60000 + " min (Doze, battery restrictions or app not running)");
            if (s.dt != Db.NA && Usage.has(ctx) && Math.abs((wall - prev.wall) - s.dt) < 120000) {
                Usage.Iv u = Usage.interval(ctx, prev.wall, wall, prev.scr == 1);
                if (u != null) { s.on = u.on; s.top = u.top; s.topMs = u.topMs; s.apps = u.apps; }
            }
        }
        db.insert(s);
        db.saveApps(s.id, s.apps);
        track(db, s, prev);
        checkBuild(ctx, db, wall);

        if (mode == PASSIVE || mode == EVENT) {
            if (wall - P.l(ctx, "purge", 0) > 86400000L) { db.purge(wall); P.put(ctx, "purge", wall); }
            try { Insights.maybeAlert(ctx); } catch (Exception ignored) { }
            Backup.maybe(ctx); Sys.logExits(ctx);
            try { Insights.maybeSufficiency(ctx, s); } catch (Exception ignored) { }
            try { Trial.applySelf(ctx); Widget.update(ctx); } catch (Exception ignored) { }
            try { Extras.logSettings(ctx, wall); Extras.chargeReminder(ctx, s); Extras.hotLow(ctx, s); Hibernate.auto(ctx, s); Profile.apply(ctx, s); Updater.maybe(ctx); Extras.recal(ctx, s); Extras.motion(ctx, s); Extras.logHeat(ctx, s); Extras.deepSleep(ctx, s); Extras.wakelocks(ctx, s); Extras.signal(ctx, s); if (prev != null && prev.plug != 0 && s.plug == 0) Extras.onUnplug(ctx); } catch (Exception ignored) { }
        }
        P.add(ctx, "n" + mode, 1); P.add(ctx, "ms" + mode, (System.nanoTime() - nano) / 1000000);
        P.add(ctx, "cpu" + mode, Process.getElapsedCpuTime() - cpu);
        return s;
    }

    /** Maintain charging/discharging sessions incrementally so they outlive purged raw samples. */
    /** Restore an exported history into an empty database (sessions are rebuilt by replaying the normal tracker). Returns the number of rows restored, or -1 if the database already has data. */
    static synchronized int restore(Context ctx, CsvIO.Parsed p) {
        Db db = Db.get(ctx); if (db.count() >= 5 || p.rows.isEmpty()) return -1;
        P.put(ctx, "curMax", p.curMax); P.put(ctx, "chgMax", p.chgMax); P.put(ctx, "sgn", (long) p.sgn); Db.S prev = null;
        for (Db.S s : p.rows) { db.insert(s); db.saveApps(s.id, s.apps); track(db, s, prev); prev = s; }
        Insights.rev++; return p.rows.size();
    }

    private static void track(Db db, Db.S s, Db.S prev) {
        int type = s.plug != 0 ? 1 : 0;
        Db.Sess x = db.lastSess();
        if (x == null || x.type != type || x.boot != s.boot || s.wall - x.t1 > 6 * 3600000L) {
            boolean gap = x != null && x.type == type;
            x = new Db.Sess(); x.type = type; x.t0 = s.wall; x.e0 = s.el; x.boot = s.boot; x.l0 = s.lvl; x.c0 = s.chg; x.src = s.plug; x.gaps = gap ? 1 : 0;
        }
        x.t1 = s.wall; x.e1 = s.el; x.l1 = s.lvl; x.c1 = s.chg; x.n++;
        if (s.temp != Db.NA) { x.tmax = x.tmax == Db.NA ? s.temp : Math.max(x.tmax, s.temp); x.tmin = x.tmin == Db.NA ? s.temp : Math.min(x.tmin, s.temp); }
        if (s.cur != Db.NA) x.peak = x.peak == Db.NA ? Math.abs(s.cur) : Math.max(x.peak, Math.abs(s.cur));
        if (type == 1 && prev != null && s.dt != Db.NA && prev.lvl >= 98 && s.lvl >= 95) x.hi += Math.min(s.dt, 6 * 3600000L); // sparse sampling: credit the gap after a full-level sample
        db.saveSess(x);
    }

    private static void checkBuild(Context ctx, Db db, long wall) {
        String fp = Build.FINGERPRINT, old = P.s(ctx, "fp");
        if (!fp.equals(old)) {
            if (!old.isEmpty()) { db.event("os", wall, 0, "System build changed (Android " + Build.VERSION.RELEASE + ")"); P.put(ctx, "osEpoch", wall); }
            P.put(ctx, "fp", fp);
        }
    }

    /** Adaptive sampling: spend samples where they are informative. Returns minutes until the next passive sample. */
    static int nextMinutes(Context ctx) {
        List<Db.S> l = Db.get(ctx).lastN(3);
        int base = (int) P.l(ctx, "base", 30), m = base; String why = "Normal cadence";
        if (!l.isEmpty()) {
            Db.S a = l.get(0);
            boolean idle = l.size() == 3 && l.get(1).lvl == a.lvl && l.get(2).lvl == a.lvl && a.plug == 0 && a.scr == 0 && l.get(1).scr == 0;
            long lim = P.l(ctx, "remLvl", 0);
            if (a.plug != 0 && lim > 0 && a.lvl < lim && !P.b(ctx, "remDone", false)) { m = (int) Math.max(2, Math.min(15, (lim - a.lvl) * 0.7)); why = "Watching for your charge limit"; } // check often enough to catch the limit
            else if (a.plug != 0) { if (a.lvl >= 98) { m = 120; why = "Charged and stable"; } else why = "Charging"; }
            else if (a.lvl <= 15) { m = 15; why = "Low battery"; }
            else if (System.currentTimeMillis() - P.l(ctx, "alertT", 0) < 6 * 3600000L) { m = 15; why = "Following up a drain anomaly"; }
            else if (idle) { m = Math.max(base, 60); why = "Stable standby"; }
            else { // information rule: sample when about 2*s/kappa points of drop are expected (see Analytics.nextDelayMin)
                String[] rt = P.s(ctx, "rates").split(","), fo = P.s(ctx, "fon").split(",");
                if (rt.length == 2 && fo.length == 24) {
                    try {
                        double on = Double.parseDouble(rt[0]), off = Double.parseDouble(rt[1]), f = Double.parseDouble(fo[java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)]);
                        double rate = f * on + (1 - f) * off;
                        m = (int) Math.round(Math.max(15, Math.min(120, Analytics.nextDelayMin(rate, 0.25, 15, 120) * base / 30.0)));
                        why = String.format(java.util.Locale.US, "Information rule: next sample when ~3 points of drop are expected (about %.1f %%/h now)", rate);
                    } catch (NumberFormatException ignored) { }
                }
            }
        }
        P.put(ctx, "nd", m); P.put(ctx, "ndWhy", why);
        return m;
    }
}
