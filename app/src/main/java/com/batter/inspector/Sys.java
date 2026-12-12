package com.batter.inspector;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import java.io.File;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extra platform facts: why Batter was stopped, real health sources, thermal and power state, and the optional adb-granted dumps. Every read is fail-soft: null/empty means "not reported". */
final class Sys {
    static String ver(Context c) { try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception e) { return "?"; } }
    /** Saves a crash for the in-app "Batter closed unexpectedly" card. commit() so it survives the process dying right now. Never throws. */
    static void recordCrash(Context c, String where, Throwable e) {
        try {
            java.io.StringWriter w = new java.io.StringWriter(); e.printStackTrace(new java.io.PrintWriter(w)); String t = w.toString();
            P.sp(c).edit().putString("crash", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + " · " + where + " · v" + ver(c) + "\n" + t.substring(0, Math.min(2500, t.length()))).commit();
        } catch (Throwable ignored) { }
    }

    // ---------- why was Batter stopped ----------
    static String reason(int r) {
        switch (r) {
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "killed for memory";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "force-stopped by you";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "stopped by you";
            case ApplicationExitInfo.REASON_CRASH: case ApplicationExitInfo.REASON_CRASH_NATIVE: return "crashed";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "stopped for using too many resources";
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "a dependency died";
            case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "permission changed";
            case ApplicationExitInfo.REASON_SIGNALED: return "killed by the system";
            case ApplicationExitInfo.REASON_ANR: return "not responding";
            case ApplicationExitInfo.REASON_EXIT_SELF: return "exited normally";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "failed to start";
            default: return "ended (code " + r + ")";
        }
    }
    /** Copies new process exits from the system's history into the event log (once each). Normal exits are skipped: they are not why tracking stopped. */
    static void logExits(Context c) {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            long last = P.l(c, "exitT", 0), newest = last; Db db = Db.get(c);
            for (ApplicationExitInfo e : c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(c.getPackageName(), 0, 10)) {
                if (e.getTimestamp() <= last) continue; newest = Math.max(newest, e.getTimestamp());
                if (e.getReason() == ApplicationExitInfo.REASON_EXIT_SELF) continue;
                String d = e.getDescription(); db.event("exit", e.getTimestamp(), 0, "Batter was " + reason(e.getReason()) + (d == null || d.isEmpty() ? "" : " (" + d + ")"));
            }
            P.put(c, "exitT", newest);
        } catch (Exception ignored) { }
    }
    /** JobParameters.STOP_REASON_* (API 31+). */
    static String stopReason(int r) {
        switch (r) {
            case 1: return "cancelled by Batter"; case 2: return "preempted by a higher-priority job"; case 3: return "ran past its time limit"; case 4: return "stopped for the device's state (Doze)";
            case 5: case 6: case 7: case 8: case 9: return "stopped: a job requirement was no longer met"; case 10: return "stopped: out of background quota";
            case 11: return "stopped by your background restriction"; case 12: return "stopped by app standby"; case 13: return "stopped by you"; default: return "stopped by the system";
        }
    }

    // ---------- real health sources ----------
    static final class Health { int soh = -1, cycles = -1; double designMah = Double.NaN, fullMah = Double.NaN; String sysHealth; double pct() { return Double.isNaN(designMah) || Double.isNaN(fullMah) ? (soh > 0 ? soh : Double.NaN) : 100 * fullMah / designMah; } }
    static String sys(String name) { try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(new File("/sys/class/power_supply/battery/" + name)))) { String s = r.readLine(); return s == null ? null : s.trim(); } catch (Exception e) { return null; } }
    static double mah(String v) { try { double x = Double.parseDouble(v); return x > 100000 ? x / 1000 : x; } catch (Exception e) { return Double.NaN; } } // sysfs charge_* is usually microamp-hours
    static Health health(Context c) {
        Health h = new Health();
        if (Build.VERSION.SDK_INT >= 34) {
            try { int v = c.getSystemService(BatteryManager.class).getIntProperty(10 /* BATTERY_PROPERTY_STATE_OF_HEALTH */); if (v > 0 && v <= 100) h.soh = v; } catch (Exception ignored) { }
            Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); if (b != null) { int cy = b.getIntExtra("android.os.extra.CYCLE_COUNT", -1); if (cy > 0) h.cycles = cy; }
        }
        String cy = sys("cycle_count"); if (h.cycles < 0 && cy != null) try { int v = Integer.parseInt(cy); if (v > 0 && v < 10000) h.cycles = v; } catch (NumberFormatException ignored) { }
        double d = mah(sys("charge_full_design")), f = mah(sys("charge_full"));
        if (d > 500 && d < 30000 && f > 0.3 * d && f < 1.3 * d) { h.designMah = d; h.fullMah = f; }
        h.sysHealth = sys("health");
        return h;
    }

    // ---------- live system state ----------
    static String thermalName(int s) { String[] n = {"none", "light", "moderate", "severe", "critical", "emergency", "shutdown"}; return s >= 0 && s < n.length ? n[s] : String.valueOf(s); }
    static String bucketName(int b) { return b <= 5 ? "exempted" : b <= 10 ? "active" : b <= 20 ? "working set" : b <= 30 ? "frequent" : b <= 40 ? "rare" : b <= 45 ? "restricted" : "never"; }
    /** {label, value} rows; absent facts are left out. */
    /** Android 14+ charging status extra: what the phone is doing to protect the battery while charging. Null when unknown or plain. */
    static String chargePolicy(int p) { return p == 2 ? "Adaptive: slowing down to finish by wake-up time" : p == 3 ? "Long-life: holding the battery near a lower limit on purpose" : p == 1 ? "Normal" : null; }
    static List<String[]> state(Context c) {
        List<String[]> o = new ArrayList<>(); PowerManager pm = c.getSystemService(PowerManager.class);
        try { if (Build.VERSION.SDK_INT >= 29) o.add(new String[]{"Thermal throttling", thermalName(pm.getCurrentThermalStatus())}); } catch (Exception ignored) { }
        try { if (Build.VERSION.SDK_INT >= 30) { float h = pm.getThermalHeadroom(10); if (!Float.isNaN(h)) o.add(new String[]{"Thermal headroom (10 s)", String.format(Locale.US, "%.0f%% of the limit", h * 100)}); } } catch (Exception ignored) { }
        try { o.add(new String[]{"Battery saver", pm.isPowerSaveMode() ? "on" : "off"}); o.add(new String[]{"Doze", pm.isDeviceIdleMode() ? "deep sleep now" : "awake"}); } catch (Exception ignored) { }
        try { if (Build.VERSION.SDK_INT >= 28) o.add(new String[]{"Batter's standby bucket", bucketName(c.getSystemService(android.app.usage.UsageStatsManager.class).getAppStandbyBucket())}); } catch (Exception ignored) { }
        try { if (Build.VERSION.SDK_INT >= 34) { android.content.Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); int pol = b == null ? -1 : b.getIntExtra("android.os.extra.CHARGING_STATUS", -1), plug = b == null ? 0 : b.getIntExtra("plugged", 0); String n = chargePolicy(pol); if (n != null && plug != 0) o.add(new String[]{"Charging policy", n}); } } catch (Exception ignored) { }
        try { float hz = c.getSystemService(android.hardware.display.DisplayManager.class).getDisplay(0).getRefreshRate(); o.add(new String[]{"Screen refresh rate", String.format(Locale.US, "%.0f Hz", hz)}); } catch (Exception ignored) { }
        try { if (Build.VERSION.SDK_INT >= 28) o.add(new String[]{"Background restricted", c.getSystemService(ActivityManager.class).isBackgroundRestricted() ? "yes" : "no"}); } catch (Exception ignored) { }
        return o;
    }

    // ---------- notification counts (counts per app only; never content) ----------
    static boolean listening(Context c) { String s = android.provider.Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners"); return s != null && s.contains(c.getPackageName()); }
    static synchronized void countNotification(Context c, String pkg) {
        if (pkg.equals(c.getPackageName())) return;
        long day = System.currentTimeMillis() / 86400000L; if (P.l(c, "ntfDay", 0) != day) { P.put(c, "ntfY", P.s(c, "ntf")); P.put(c, "ntf", ""); P.put(c, "ntfDay", day); }
        Map<String, Long> m = parseCounts(P.s(c, "ntf")); m.merge(pkg, 1L, Long::sum); P.put(c, "ntf", join(m));
    }
    static Map<String, Long> parseCounts(String s) { Map<String, Long> m = new LinkedHashMap<>(); for (String x : s.split(";")) { int i = x.lastIndexOf('='); if (i > 0) try { m.put(x.substring(0, i), Long.parseLong(x.substring(i + 1))); } catch (NumberFormatException ignored) { } } return m; }
    static String join(Map<String, Long> m) { List<Map.Entry<String, Long>> l = new ArrayList<>(m.entrySet()); l.sort((a, b) -> Long.compare(b.getValue(), a.getValue())); StringBuilder b = new StringBuilder(); for (int i = 0; i < l.size() && i < 40; i++) b.append(l.get(i).getKey()).append('=').append(l.get(i).getValue()).append(';'); return b.toString(); }

    // ---------- optional: dumps allowed by the one-time adb DUMP grant ----------
    static String dump(String svc) {
        try {
            final Process p = new ProcessBuilder("dumpsys", svc).redirectErrorStream(true).start(); final StringBuilder b = new StringBuilder();
            Thread t = new Thread(() -> { try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) { String ln; while ((ln = r.readLine()) != null && b.length() < 1500000) synchronized (b) { b.append(ln).append('\n'); } } catch (Exception ignored) { } });
            t.start(); t.join(6000); if (t.isAlive()) { p.destroy(); }
            synchronized (b) { String s = b.toString(); return s.contains("Permission Denial") ? "" : s; }
        } catch (Exception e) { return ""; }
    }
    /** "u0a123" -> 10123 (user 0); a plain number is returned as is. */
    static int uid(String u) { Matcher m = Pattern.compile("u(\\d+)a(\\d+)").matcher(u); if (m.matches()) return Integer.parseInt(m.group(1)) * 100000 + 10000 + Integer.parseInt(m.group(2)); return Integer.parseInt(u.replaceAll("\\D", "")); }
    static final Pattern UID = Pattern.compile("^\\s*Uid (u\\d+a\\d+|\\d+|[a-z]+\\d*):\\s+([0-9.]+)");
    /** {uid label, mAh} from the "Estimated power use" section of `dumpsys batterystats`, biggest first. */
    static final Pattern COMP = Pattern.compile("(\\w+)=([0-9.]+)");
    static String compName(String k) { switch (k) { case "mobile_radio": case "radio": case "cell": return "cellular radio"; case "wifi": return "Wi\u2011Fi"; case "gps": return "GPS"; case "cpu": return "CPU"; case "wakelock": return "wake locks"; case "bluetooth": return "Bluetooth"; default: return k; } }
    /** {uid, mAh, "GPS 60%, cellular radio 25%"} from the "Estimated power use" section, biggest first. The breakdown text is empty when the phone does not list components. */
    static List<Object[]> parsePower(String d) {
        List<Object[]> o = new ArrayList<>(); boolean in = false;
        for (String ln : d.split("\n")) {
            if (ln.contains("Estimated power use")) { in = true; continue; }
            if (in && ln.trim().isEmpty() && !o.isEmpty()) break;
            Matcher m = UID.matcher(ln); if (in && m.find()) try {
                double tot = Double.parseDouble(m.group(2)); String comps = ""; int pa = ln.indexOf('(');
                if (pa > 0 && tot > 0) {
                    List<Object[]> cs = new ArrayList<>(); Matcher k = COMP.matcher(ln.substring(pa));
                    while (k.find()) { double v = Double.parseDouble(k.group(2)); if (v / tot >= 0.15 && !k.group(1).equals("screen")) cs.add(new Object[]{compName(k.group(1)), v}); }
                    cs.sort((x, y) -> Double.compare((Double) y[1], (Double) x[1])); StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < cs.size() && i < 2; i++) sb.append(i > 0 ? ", " : "").append(cs.get(i)[0]).append(' ').append(Math.round(100 * (Double) cs.get(i)[1] / tot)).append('%');
                    comps = sb.toString();
                }
                o.add(new Object[]{m.group(1), tot, comps});
            } catch (NumberFormatException ignored) { }
        }
        o.sort((a, b) -> Double.compare((Double) b[1], (Double) a[1])); return o;
    }
    static final Pattern ALARM = Pattern.compile("^\\s*(?:u\\d+(?:a\\d+)?:)?([A-Za-z0-9_.]+)\\s+\\+.*?(\\d+) wakeups");
    /** {package, wakeups} from the "Alarm Stats" section of `dumpsys alarm`, biggest first. */
    static List<Object[]> parseAlarms(String d) {
        List<Object[]> o = new ArrayList<>(); boolean in = false;
        for (String ln : d.split("\n")) { if (ln.contains("Alarm Stats")) { in = true; continue; } Matcher m = ALARM.matcher(ln); if (in && m.find()) o.add(new Object[]{m.group(1), Long.parseLong(m.group(2))}); }
        o.sort((a, b) -> Long.compare((Long) b[1], (Long) a[1])); return o;
    }
}
