package com.batter.inspector;

import android.content.Context;
import java.security.SecureRandom;
import java.util.*;

/**
 * Self-experiments: randomised crossover (N-of-1) trials of a setting the user toggles by hand.
 * Days come in pairs; within each pair the order of "usual" (A) and "setting on" (B) is randomised, so weather, weekday and habit drift cannot line up with the treatment.
 * Outcome per day = actual drain / drain expected from that day's screen-on/off mix (so a heavier-use day is not blamed on the setting).
 * Test = exact sign-flip (randomisation) test on the paired differences. No distributional assumptions; with n pairs the smallest possible p is 2/2^n.
 */
final class Trial {
    static final String[][] PRESETS = {
            {"dark", "Dark theme", "Turn dark theme ON all day"},
            {"saver", "Battery Saver", "Turn Battery Saver ON all day"},
            {"hz", "Lower refresh rate", "Set the display to its lowest refresh rate all day"},
            {"dim", "Dimmer screen", "Keep brightness at 40% or lower all day"},
            {"self", "Batter's own cost (Reliable mode)", "Batter switches Reliable mode on by itself today. Nothing for you to do."}};

    static final class Plan { String key, title, armB, pkg = ""; long start; int pairs; String[] order; Set<Long> done = new TreeSet<>(); boolean finished() { return today() >= start + 2L * pairs; } }
    static final class Result { int pairs; double effectPct = Double.NaN, p = Double.NaN; double minP; String title; }

    static long today() { return (System.currentTimeMillis() + TimeZone.getDefault().getOffset(System.currentTimeMillis())) / Insights.DAY; }
    static long dayStart(long d) { return d * Insights.DAY - TimeZone.getDefault().getOffset(d * Insights.DAY); }

    /** Fresh randomisation: one coin flip per pair decides the order. */
    static String[] randomOrder(int pairs, Random rnd) { String[] o = new String[pairs]; for (int i = 0; i < pairs; i++) o[i] = rnd.nextBoolean() ? "AB" : "BA"; return o; }

    static Plan load(Context c) {
        String s = P.s(c, "xp"); if (s.isEmpty()) return null;
        try {
            String[] f = s.split("\\|", -1); Plan p = new Plan(); p.key = f[0]; p.title = f[1]; p.armB = f[2]; p.start = Long.parseLong(f[3]); p.pairs = Integer.parseInt(f[4]); p.order = f[5].split(","); p.pkg = f[7];
            for (String d : f[6].split(",")) if (!d.isEmpty()) p.done.add(Long.parseLong(d)); return p;
        } catch (RuntimeException e) { return null; }
    }
    static void save(Context c, Plan p) {
        StringBuilder d = new StringBuilder(); for (long x : p.done) d.append(d.length() > 0 ? "," : "").append(x);
        P.put(c, "xp", p.key + "|" + p.title + "|" + p.armB + "|" + p.start + "|" + p.pairs + "|" + String.join(",", p.order) + "|" + d + "|" + p.pkg);
    }
    static void start(Context c, String key, String title, String armB, String pkg, int pairs) {
        Plan p = new Plan(); p.key = key; p.title = title; p.armB = armB; p.pkg = pkg == null ? "" : pkg; p.pairs = pairs; p.start = today(); p.order = randomOrder(pairs, new SecureRandom()); save(c, p);
    }
    static void cancel(Context c) { Plan p = load(c); if (p != null && p.key.equals("self")) restoreSelf(c); P.put(c, "xp", ""); }

    /** "self" experiments need no user action: Batter flips its own Reliable mode per the schedule and confirms the day only if the switch succeeded. */
    static void applySelf(Context c) {
        Plan p = load(c); if (p == null || !p.key.equals("self")) return;
        if (P.l(c, "xpRel0", -1) < 0) P.put(c, "xpRel0", P.b(c, "reliable", false) ? 1 : 0);
        String arm = armOn(p, today()); if (arm == null) { restoreSelf(c); return; }
        boolean want = arm.equals("B"); if (P.b(c, "reliable", false) != want) {
            try { P.put(c, "reliable", want); if (want) MonitorService.start(c, 0); else MonitorService.stop(c); } catch (RuntimeException e) { P.put(c, "reliable", !want); return; }
        }
        if (want && !p.done.contains(today())) { p.done.add(today()); save(c, p); }
    }
    static void restoreSelf(Context c) {
        long was = P.l(c, "xpRel0", -1); if (was < 0) return; boolean w = was == 1;
        if (P.b(c, "reliable", false) != w) { P.put(c, "reliable", w); try { if (w) MonitorService.start(c, 0); else MonitorService.stop(c); } catch (RuntimeException ignored) { } }
        P.put(c, "xpRel0", -1L);
    }

    /** "A" or "B" for today, or null when the plan is over. */
    static String armOn(Plan p, long day) { long k = day - p.start; if (k < 0 || k >= 2L * p.pairs) return null; return String.valueOf(p.order[(int) (k / 2)].charAt((int) (k % 2))); }
    static void confirmToday(Context c) { Plan p = load(c); if (p != null && armOn(p, today()) != null) { p.done.add(today()); save(c, p); } }

    /** Drain relative to what the day's screen mix predicts (1.0 = as expected). NaN if under 6 h of clean discharge intervals that day. */
    static double dayIndex(List<Insights.Iv> ivs, Analytics.Fit f, long day) {
        long a = dayStart(day), b = a + Insights.DAY; double drop = 0, exp = 0, h = 0;
        for (Insights.Iv v : ivs) if (v.end >= a && v.end < b) { drop += v.drop; exp += v.dtH * (v.on * f.on + (1 - v.on) * f.off); h += v.dtH; }
        return h >= 6 && exp > 0 ? drop / exp : Double.NaN;
    }

    /** Paired design: a[i], b[i] are the day indices of pair i; pairs with a missing day are dropped. */
    static Result test(double[] a, double[] b) {
        List<Double> d = new ArrayList<>(); double sa = 0;
        for (int i = 0; i < a.length; i++) if (!Double.isNaN(a[i]) && !Double.isNaN(b[i])) { d.add(b[i] - a[i]); sa += a[i]; }
        Result r = new Result(); r.pairs = d.size(); if (r.pairs < 3 || r.pairs > 16) return r;
        double obs = 0; for (double x : d) obs += x; r.effectPct = obs / r.pairs / (sa / r.pairs) * 100; r.minP = 2.0 / (1 << r.pairs);
        int ge = 0, tot = 1 << r.pairs;
        for (int m = 0; m < tot; m++) { double s = 0; for (int i = 0; i < r.pairs; i++) s += ((m >> i & 1) == 0 ? 1 : -1) * d.get(i); if (Math.abs(s) >= Math.abs(obs) - 1e-12) ge++; }
        r.p = ge / (double) tot; return r;
    }

    /** Evaluate a finished plan against the interval history. */
    static Result evaluate(Plan p, List<Insights.Iv> ivs, Analytics.Fit f) {
        double[] a = new double[p.pairs], b = new double[p.pairs];
        for (int i = 0; i < p.pairs; i++) {
            long d0 = p.start + 2L * i, d1 = d0 + 1; boolean ab = p.order[i].equals("AB"); long dA = ab ? d0 : d1, dB = ab ? d1 : d0;
            boolean ok = p.done.contains(dB); // arm B must have been followed; arm A is "do nothing" so needs no confirmation
            a[i] = dayIndex(ivs, f, dA); b[i] = ok ? dayIndex(ivs, f, dB) : Double.NaN;
        }
        Result r = test(a, b); r.title = p.title; return r;
    }

    /** One gentle morning notification while an experiment runs and today's arm is not yet confirmed. */
    static void remind(Context c) {
        Plan p = load(c); if (p == null) return; long t = today(); String arm = armOn(p, t); if (arm == null || P.l(c, "xpNote", -1) == t) return;
        int hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY); if (hr < 8 || hr > 12 || (arm.equals("B") && p.done.contains(t))) return;
        P.put(c, "xpNote", t);
        android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
        nm.createNotificationChannel(new android.app.NotificationChannel("alerts", "Drain alerts", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        String txt = arm.equals("B") ? "Today: " + p.armB + ". Open Batter and tap Done when you have." : "Today: leave everything as you normally do.";
        android.content.Intent i = new android.content.Intent(c, MainActivity.class).setFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP);
        nm.notify(3, new android.app.Notification.Builder(c, "alerts").setSmallIcon(R.drawable.ic_stat).setContentTitle("Battery experiment: " + p.title).setContentText(txt).setAutoCancel(true)
                .setContentIntent(android.app.PendingIntent.getActivity(c, 3, i, android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT)).build());
    }

    /** Finish a plan whose days are over: store a one-line verdict and clear it. Called from the analysis pass. */
    static void maybeFinish(Context c, List<Insights.Iv> ivs, Analytics.Fit f) {
        Plan p = load(c); if (p == null || !p.finished() || Double.isNaN(f.on) || Double.isNaN(f.off)) return;
        Result r = evaluate(p, ivs, f); String line;
        if (r.pairs < 3) line = p.title + ": not enough complete days to judge (" + r.pairs + " usable pairs). Nothing concluded.";
        else line = String.format(Locale.US, "%s: drain %+.0f%% with the setting on (%d pairs, randomisation p = %.3f). %s", p.title, r.effectPct, r.pairs, r.p,
                r.p < 0.05 ? "Statistically clear." : "Not statistically clear" + (r.minP > 0.05 ? " (too few pairs to ever reach p < 0.05)." : "."));
        if (p.key.equals("self") && r.pairs >= 3) line += " That is Batter's own marginal cost of Reliable mode over Passive mode.";
        String h = P.s(c, "xpHist"); P.put(c, "xpHist", (line + "\n" + h).trim()); cancel(c);
    }
}
