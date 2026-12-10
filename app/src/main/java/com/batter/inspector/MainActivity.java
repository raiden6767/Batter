package com.batter.inspector;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

public class MainActivity extends Activity {
    static final String[] TABS = {"Now", "History", "Apps", "Insights", "Device"};
    LinearLayout content, nav; ScrollView scroll; final Handler h = new Handler(Looper.getMainLooper());
    int tab = 0, gen = 0; BroadcastReceiver rx;
    Insights.Report rep; int histHours = 24;
    // live widgets (Now tab)
    Ui.Ring ring; TextView tStatus, tRun, tRunSub, tCur, tPow, tVolt, tTemp, tHealth; LinearLayout dyn;

    // ------------------------------------------------------------------ shell
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (P.l(this, "since", 0) == 0) P.put(this, "since", System.currentTimeMillis());
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Ui.BG);
        scroll = new ScrollView(this); content = new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 24));
        scroll.addView(content); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        nav = new LinearLayout(this); nav.setBackgroundColor(Ui.CARD);
        for (int i = 0; i < TABS.length; i++) {
            final int t = i; TextView v = Ui.tv(this, TABS[i], 13, Ui.DIM, true); v.setGravity(Gravity.CENTER); v.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
            v.setOnClickListener(x -> select(t, false)); nav.addView(v, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        root.addView(nav, new LinearLayout.LayoutParams(-1, -2));
        root.setOnApplyWindowInsetsListener((v, in) -> { v.setPadding(0, in.getSystemWindowInsetTop(), 0, in.getSystemWindowInsetBottom()); return in; });
        setContentView(root);
        tab = getIntent().getIntExtra("tab", 0);
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); select(i.getIntExtra("tab", tab), false); }
    @Override protected void onStart() {
        super.onStart();
        rx = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { if (tab == 0) liveUpdate(); } };
        IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED); else registerReceiver(rx, f);
    }
    @Override protected void onResume() {
        super.onResume();
        Collector.IO.execute(() -> { Collector.sample(this, Collector.UI); SampleJob.ensure(this); }); // queued ahead of any report build (single IO thread)
        if (P.b(this, "reliable", false)) MonitorService.start(this, 0);
        select(tab, true); h.postDelayed(liveTick, 3000);
    }
    @Override protected void onPause() { h.removeCallbacks(liveTick); super.onPause(); }
    @Override protected void onStop() { if (rx != null) { try { unregisterReceiver(rx); } catch (Exception ignored) { } rx = null; } super.onStop(); }
    // Live mode: refreshes only while visible on the Now tab; nothing runs once the user leaves.
    final Runnable liveTick = new Runnable() { @Override public void run() { if (tab == 0) liveUpdate(); h.postDelayed(this, 3000); } };

    void select(int t, boolean keep) {
        tab = t; gen++; int y = scroll.getScrollY();
        for (int i = 0; i < TABS.length; i++) { TextView v = (TextView) nav.getChildAt(i); v.setTextColor(i == t ? Ui.ACC : Ui.DIM); }
        content.removeAllViews(); ring = null;
        switch (t) { case 0: now(); break; case 1: history(); break; case 2: apps(); break; case 3: insights(); break; default: device(); }
        scroll.post(() -> scroll.scrollTo(0, keep ? y : 0));
    }

    <T> void bg(Callable<T> w, Consumer<T> done) {
        final int g = gen;
        Collector.IO.execute(() -> {
            T r = null; try { r = w.call(); } catch (Throwable e) { P.add(getApplicationContext(), "err", 1); }
            final T rr = r; runOnUiThread(() -> { if (g == gen && !isDestroyed() && rr != null) done.accept(rr); });
        });
    }
    /** Builds the full analysis off the UI thread. */
    void report(Consumer<Insights.Report> done) { bg(() -> Insights.get(this), r -> { rep = r; done.accept(r); }); }

    LinearLayout card(String t) { return Ui.card(this, content, t); }
    TextView line(LinearLayout c, CharSequence s, int col) { return Ui.line(this, c, s, 14, col, false, 6); }
    TextView small(LinearLayout c, CharSequence s) { return Ui.line(this, c, s, 12, Ui.DIM, false, 6); }
    void title(String s, String sub) {
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(Ui.dp(this, 18), Ui.dp(this, 8), Ui.dp(this, 18), Ui.dp(this, 4));
        l.addView(Ui.tv(this, s, 24, Ui.TXT, true)); if (sub != null) l.addView(Ui.tv(this, sub, 12, Ui.DIM, false)); content.addView(l);
    }
    void open(String action, String pkg) {
        try { Intent i = new Intent(action); if (pkg != null) i.setData(Uri.parse("package:" + pkg)); startActivity(i); }
        catch (Exception e) { try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) { } }
    }

    // ------------------------------------------------------------------ NOW
    TextView cell(LinearLayout row, String label) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Ui.tv(this, label, 11, Ui.DIM, false)); TextView v = Ui.tv(this, "—", 19, Ui.TXT, true); c.addView(v);
        row.addView(c, new LinearLayout.LayoutParams(0, -2, 1f)); return v;
    }
    void now() {
        String mode = P.b(this, "reliable", false) ? "Reliable mode · event-driven" : "Passive mode · no background process";
        title("Batter", mode);
        LinearLayout hero = card(null);
        ring = new Ui.Ring(this); LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(Ui.dp(this, 190), Ui.dp(this, 190)); rp.gravity = Gravity.CENTER_HORIZONTAL; hero.addView(ring, rp);
        tStatus = Ui.line(this, hero, "", 14, Ui.DIM, false, 4); tStatus.setGravity(Gravity.CENTER);
        tRun = Ui.line(this, hero, "", 26, Ui.TXT, true, 6); tRun.setGravity(Gravity.CENTER);
        tRunSub = Ui.line(this, hero, "", 12, Ui.DIM, false, 2); tRunSub.setGravity(Gravity.CENTER);
        LinearLayout live = card("Live · updates only while this screen is open");
        LinearLayout r1 = new LinearLayout(this), r2 = new LinearLayout(this); live.addView(r1, Ui.lp(this, -1, -2, 8)); live.addView(r2, Ui.lp(this, -1, -2, 12));
        tCur = cell(r1, "Current"); tPow = cell(r1, "Power"); tVolt = cell(r2, "Voltage"); tTemp = cell(r2, "Temperature");
        tHealth = small(live, "");
        dyn = new LinearLayout(this); dyn.setOrientation(LinearLayout.VERTICAL); content.addView(dyn, new LinearLayout.LayoutParams(-1, -2));
        liveUpdate();
        report(this::fillNow);
    }

    void liveUpdate() {
        if (ring == null) return;
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); if (b == null) return;
        int raw = b.getIntExtra("level", 0), scale = Math.max(1, b.getIntExtra("scale", 100)), plug = b.getIntExtra("plugged", 0), status = b.getIntExtra("status", 1);
        double lvl = raw * 100.0 / scale; boolean charging = plug != 0;
        BatteryManager bm = getSystemService(BatteryManager.class);
        int cr = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW), cc = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
        long cur = cr == Integer.MIN_VALUE ? Db.NA : cr, chg = cc == Integer.MIN_VALUE || cc <= 0 ? Db.NA : cc;
        Collector.learn(this, cur, chg, status, plug, false); Units u = new Units(this);
        double mA = u.mA(cur), mAh = u.mAh(chg), v = b.getIntExtra("voltage", 0), t = b.getIntExtra("temperature", Integer.MIN_VALUE);
        ring.set((float) lvl, charging);
        tCur.setText(Double.isNaN(mA) ? "n/a" : String.format(Locale.US, "%+d mA", Math.round(mA)));
        tPow.setText(Double.isNaN(mA) || v < 2500 ? "n/a" : String.format(Locale.US, "%+.2f W", mA * v / 1e6));
        tVolt.setText(v >= 2500 && v <= 5500 ? String.format(Locale.US, "%.2f V", v / 1000) : "n/a");
        tTemp.setText(t > -200 && t < 900 ? String.format(Locale.US, "%.1f °C", t / 10.0) : "n/a");
        tHealth.setText("+ charging / − discharging. Android battery health status: " + healthName(b.getIntExtra("health", 1)) + " (platform status, not a capacity measurement).");
        String[] src = {"", "AC", "USB", "", "wireless"};
        tStatus.setText(charging ? (status == BatteryManager.BATTERY_STATUS_FULL ? "Full" : "Charging") + " · " + (plug < src.length && !src[plug].isEmpty() ? src[plug] : "plugged in") : "On battery");
        if (charging) {
            long ct = Build.VERSION.SDK_INT >= 28 ? bm.computeChargeTimeRemaining() : -1;
            tRun.setText(status == BatteryManager.BATTERY_STATUS_FULL || lvl >= 99.5 ? "Fully charged" : ct > 0 ? "Full in " + Ui.dur(ct / 3.6e6) : "Charging");
            tRunSub.setText(ct > 0 ? "Estimate from the charger and battery controller" : "The phone did not report a charge-time estimate");
        } else {
            Insights.Eta e = rep == null ? null : rep.eta(lvl);
            boolean live = !Double.isNaN(mA) && mA < -5 && !Double.isNaN(mAh);
            if (e != null && !("typical".equals(e.basis) && live)) {
                tRun.setText("≈ " + Ui.dur(e.h) + " left");
                if ("typical".equals(e.basis)) tRunSub.setText(String.format(Locale.US, "Typical-phone estimate scaled to your battery (%s–%s). It sharpens as Batter learns you.", Ui.dur(e.lo), Ui.dur(e.hi)));
                else
                tRunSub.setText(String.format(Locale.US, "Likely %s–%s (80%%, %s) · confidence %s · from your own rhythm", Ui.dur(e.lo), Ui.dur(e.hi), e.basis, e.conf));
            } else if (!Double.isNaN(mA) && mA < -5 && !Double.isNaN(mAh)) {
                tRun.setText("≈ " + Ui.dur(mAh / -mA) + " at this draw");
                tRunSub.setText("Instant estimate from live current (low confidence). Batter is still learning your pattern.");
            } else { tRun.setText("Learning your usage…"); tRunSub.setText("A runtime estimate appears after a few hours of observation"); }
        }
    }
    static String healthName(int h) { switch (h) { case 2: return "Good"; case 3: return "Overheat"; case 4: return "Dead"; case 5: return "Over-voltage"; case 6: return "Failure"; case 7: return "Cold"; default: return "Unknown"; } }

    void fillNow(Insights.Report r) {
        dyn.removeAllViews(); liveUpdate();
        LinearLayout prev = content; content = dyn;
        if (!P.b(this, "onb", false)) {
            LinearLayout c = card("Welcome");
            line(c, "Batter watches your battery quietly and learns your habits. The first estimate is a typical-phone guess; it turns into yours after about a day of use, and the Insights tab opens up over the first few weeks.", Ui.TXT);
            small(c, "Nothing leaves your phone. For the best results, grant usage access (Device tab) and leave Batter's background restrictions off.");
            Ui.btnIn(this, c, "Got it", () -> { P.put(this, "onb", true); select(0, true); });
        }
        if (r.learnHave < r.learnNeed || r.runsHave < r.runsNeed) {
            LinearLayout c = card("Learning period");
            line(c, "Batter learns your normal charging and drain locally. Personal estimates and alerts only appear once there is enough evidence, so early numbers stay provisional.", Ui.TXT);
            Ui.bar(this, c, "Runtime model", String.format(Locale.US, "%.1f / %d h observed", Math.min(r.hours, r.learnNeed), r.learnNeed), Math.min(1, r.hours / r.learnNeed), Ui.BLUE);
            Ui.bar(this, c, "Standby baseline", r.runsHave + " / " + r.runsNeed + " screen-off runs", r.runsHave / (double) r.runsNeed, Ui.BLUE);
        }
        LinearLayout mon = card("Monitoring");
        line(mon, r.last == null ? "Waiting for the first sample. Passive mode takes one every 15–120 minutes." : "Active · last sample " + Ui.ago(System.currentTimeMillis() - r.last.wall) + " · " + r.nSamples + " samples · " + r.daysOfData + " day(s) of discharge data", Ui.TXT);
        if (r.plan != null) {
            LinearLayout c = card("Plan ahead");
            line(c, String.format(Locale.US, "≈ %.0f%% when you usually plug in (%02d:00)", r.plan.mid, r.plan.hour), Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
            small(c, String.format(Locale.US, "Likely %.0f–%.0f%% in %s, from your own rates and daily rhythm. Plug-in hour is your most common start time (%d charges).", r.plan.lo, r.plan.hi, Ui.dur(r.plan.hours), r.habits.n));
        }
        expToday();
        sufficiencyCard(r);
        explainCard(r);
        whatIfCard(r);
        if (r.sess != null && r.last != null) {
            LinearLayout c = card(r.sess.type == 1 ? "This charge" : "Since unplugged");
            if (r.sess.type == 0) {
                Ui.row(this, c, "Battery used", String.format(Locale.US, "%.0f%% in %s", Math.max(0, r.sinceDrop), Ui.dur(r.sinceHours)), Ui.TXT);
                if (r.sinceHours > 0.5 && r.sinceDrop > 0) Ui.row(this, c, "Average drain", String.format(Locale.US, "%.1f %%/h", r.sinceDrop / r.sinceHours), Ui.TXT);
            } else Ui.row(this, c, "Charged", String.format(Locale.US, "%.0f%% → %.0f%% in %s", r.sess.l0, r.last.lvl, Ui.dur(r.sinceHours)), Ui.TXT);
            if (!Double.isNaN(r.onToday)) Ui.row(this, c, "Screen on today (approx.)", Ui.dur(r.onToday), Ui.TXT);
            Ui.row(this, c, "Last recorded sample", Ui.ago(System.currentTimeMillis() - r.last.wall), Ui.TXT);
        }
        if (!r.recs.isEmpty()) {
            Insights.Rec x = r.recs.get(0); LinearLayout c = card("Worth a look");
            line(c, x.title, Ui.WARN).setTypeface(null, android.graphics.Typeface.BOLD); small(c, "Confidence: " + x.conf + " · tap for evidence");
            c.setOnClickListener(v -> select(3, false));
        } else if (r.anom != null && r.anom.state != null) { LinearLayout c = card("Standby drain"); line(c, r.anom.state, Ui.TXT); }
        if (!Usage.has(this) || Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            LinearLayout c = card("Optional setup");
            if (!Usage.has(this)) {
                line(c, "Usage access lets Batter see when the screen is on and which app is in front, so drain can be split by context and associated with apps. Without it, Batter still works with less detail. It never reads app content.", Ui.TXT);
                Ui.btnIn(this, c, "Grant usage access", () -> open(Settings.ACTION_USAGE_ACCESS_SETTINGS, null));
            }
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                line(c, "Notifications are only used for rare, evidence-backed drain alerts.", Ui.TXT);
                Ui.btnIn(this, c, "Allow notifications", () -> requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1));
            }
        }
        LinearLayout d = card("Diagnostic session");
        line(d, "Temporarily samples every 20 seconds to capture current, power, temperature and drain in detail. Shows a notification, uses more power while running, and stops by itself.", Ui.DIM);
        Ui.btnIn(this, d, "Start a diagnostic…", () -> new AlertDialog.Builder(this).setTitle("Diagnostic length")
                .setItems(new String[]{"15 minutes", "30 minutes", "60 minutes"}, (dlg, w) -> { MonitorService.start(this, new int[]{15, 30, 60}[w]); Toast.makeText(this, "Diagnostic started. Results appear under Insights.", Toast.LENGTH_LONG).show(); }).show());
        content = prev;
    }

    // ------------------------------------------------------------------ EXPERIMENTS / WHAT-IF / SENSORS / HEALTH
    void expToday() {
        Trial.Plan p = Trial.load(this); if (p == null) return;
        String arm = Trial.armOn(p, Trial.today()); if (arm == null) return;
        int day = (int) (Trial.today() - p.start) + 1; LinearLayout c = card("Experiment · day " + day + " of " + 2 * p.pairs);
        line(c, p.title, Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
        boolean b = arm.equals("B"), done = p.done.contains(Trial.today());
        line(c, b ? "Today: " + p.armB : "Today: leave everything as you normally do.", b ? Ui.WARN : Ui.TXT);
        small(c, "The order of days was drawn by coin flip, so habits and weekdays cannot line up with the setting. Batter compares drain after adjusting for how much you used the screen.");
        if (p.key.equals("self")) small(c, "Automatic: Batter flips its own mode by itself; there is nothing for you to do.");
        else if (b && !done) Ui.btnIn(this, c, "Done: I'm following it today", () -> { Trial.confirmToday(this); select(0, true); });
        else if (b) small(c, "Confirmed for today. Thank you.");
        Ui.btnIn(this, c, "Stop this experiment", () -> { Trial.cancel(this); select(0, true); });
    }

    void trialsCard(Insights.Report r) {
        LinearLayout c = card("Self-experiments"); Trial.Plan p = Trial.load(this);
        line(c, "Find out whether a setting really helps YOUR battery. Batter randomises which days you use it (6 pairs, 12 days), adjusts for screen time, and gives a result with an exact randomisation p-value. Nothing is changed for you.", Ui.DIM);
        if (p != null) line(c, "Running: " + p.title + " (" + Math.max(0, Math.min(2 * p.pairs, Trial.today() - p.start)) + " of " + 2 * p.pairs + " days done). Today's instruction is on the Now tab.", Ui.WARN);
        else {
            for (String[] x : Trial.PRESETS) Ui.btnIn(this, c, "Test: " + x[1], () -> { Trial.start(this, x[0], x[1], x[2], null, 6); Toast.makeText(this, "Started. Check the Now tab each morning.", Toast.LENGTH_LONG).show(); select(3, true); });
            for (Insights.AppA a : r.apps) { if (a.hours < 1.5) continue; final String lab = Usage.label(this, a.pkg); Ui.btnIn(this, c, "Test: restrict " + lab, () -> { Trial.start(this, "app", "Restrict " + lab, "Set " + lab + " to Restricted background usage all day (Android app settings → Battery)", a.pkg, 6); select(3, true); }); break; }
        }
        String h = P.s(this, "xpHist"); if (!h.isEmpty()) { small(c, "Past results"); for (String l : h.split("\n")) { if (!l.isEmpty()) line(c, l, Ui.TXT); } }
    }

    void whatIfCard(Insights.Report r) {
        if (r.last == null || r.eta(r.last.lvl) == null || r.last.plug != 0) return;
        final LinearLayout c = card("What if…"); final double lvl = r.last.lvl;
        final TextView out = Ui.line(this, c, "", 14, Ui.TXT, true, 6);
        final SeekBar scr = new SeekBar(this); scr.setMax(100); scr.setProgress(50); // 50%..150% of your screen-on time
        final TextView ls = small(c, ""); c.addView(scr);
        final SeekBar br = new SeekBar(this); br.setMax(40); final TextView lb = small(c, "");
        final boolean hasBr = r.bright != null && r.bright.ok; if (hasBr) c.addView(br);
        final Insights.AppA top = r.apps.isEmpty() || Double.isNaN(r.apps.get(0).lo) ? null : r.apps.get(0);
        final SeekBar cut = new SeekBar(this); cut.setMax(100); final TextView lc = small(c, ""); if (top != null) c.addView(cut);
        final Runnable upd = () -> {
            double sc = 0.5 + scr.getProgress() / 100.0, db = -br.getProgress() / 100.0, ct = cut.getProgress() / 100.0;
            ls.setText(String.format(Locale.US, "Screen-on time: %.0f%% of your usual", sc * 100)); lb.setText(hasBr ? String.format(Locale.US, "Brightness: %.0f points lower", -db * 100) : ""); lc.setText(top == null ? "" : String.format(Locale.US, "Use %s %.0f%% less", Usage.label(this, top.pkg), ct * 100));
            double[] w = Insights.whatIf(r, lvl, db, sc, top == null ? null : top.pkg, ct);
            out.setText(String.format(Locale.US, "%s left (now %s) · likely %s–%s", Ui.dur(w[1]), Ui.dur(w[0]), Ui.dur(w[2]), Ui.dur(w[3])));
        };
        SeekBar.OnSeekBarChangeListener l = new SeekBar.OnSeekBarChangeListener() { public void onProgressChanged(SeekBar b, int p, boolean u) { upd.run(); } public void onStartTrackingTouch(SeekBar b) { } public void onStopTrackingTouch(SeekBar b) { } };
        scr.setOnSeekBarChangeListener(l); br.setOnSeekBarChangeListener(l); cut.setOnSeekBarChangeListener(l); upd.run();
        small(c, "Counterfactual from your fitted model, not a promise. Ranges use the brightness and per-app uncertainty where available.");
    }

    void sensorCard(Insights.Report r) {
        LinearLayout c = card("Sensor check");
        Insights.Audit a = r.audit;
        if (a == null || Double.isNaN(a.ctrNoise)) small(c, "Charge counter: not enough paired data yet (or this phone has none). Batter then relies on the level alone.");
        else line(c, String.format(Locale.US, "Charge counter vs level: noise ≈ %.2f points (%s). Batter weights it accordingly when smoothing.", Math.sqrt(a.ctrNoise), a.ctrNoise < 0.3 ? "very consistent" : a.ctrNoise < 1.5 ? "usable" : "noisy, mostly ignored"), Ui.TXT);
        if (a != null && !Double.isNaN(a.curRatio)) line(c, String.format(Locale.US, "Current sensor vs charge counter: %.2f× (%d diagnostic run%s). %s", a.curRatio, a.curSessions, a.curSessions == 1 ? "" : "s", Math.abs(a.curRatio - 1) < 0.2 ? "They agree." : "They disagree; this phone's current reading is probably scaled or in different units, so power figures may be off."), Math.abs(a.curRatio - 1) < 0.2 ? Ui.TXT : Ui.WARN);
        else small(c, "Run a 30-minute diagnostic while unplugged to cross-check the current sensor against the charge counter.");
        small(c, "Three independent views of the same energy flow (level, counter, current) audit each other; no sensor is trusted blindly.");
    }

    void healthCard(Insights.Report r) {
        LinearLayout c = card("Health outlook"); Insights.Health h = r.health;
        if (h != null && !Double.isNaN(h.indexPct)) {
            line(c, String.format(Locale.US, "Charge delivered across your usual mid-range window is %.0f%% of what Batter first measured (%d partial charges).", h.indexPct, h.n), Ui.TXT);
            if (h.rulDays != null) line(c, String.format(Locale.US, "At the current fade (square-root-of-time law) it would be 10%% below that in about %s (likely %s–%s).", months(h.rulDays[0]), months(h.rulDays[1]), months(h.rulDays[2])), Ui.TXT);
            small(c, String.format(Locale.US, "Window %.2f–%.2f V%s, with the resistive drop removed. Needs no full charge. Relative to when Batter started, not to the factory rating.", h.v1, h.v2, r.ocv != null && r.ocv.bins > 0 ? " from this phone's learned open-circuit curve" : " (default; the curve is not learned yet)"));
        } else small(c, "Needs about 8 partial charges over 3+ weeks, with a working charge counter" + (h == null ? "." : " (" + h.n + " usable so far)."));
        if (Build.VERSION.SDK_INT >= 34) { int soh = getSystemService(BatteryManager.class).getIntProperty(10 /* BATTERY_PROPERTY_STATE_OF_HEALTH */); if (soh > 0 && soh <= 100) line(c, "Android reports this battery's state of health as " + soh + "%" + (h != null && !Double.isNaN(h.indexPct) ? String.format(Locale.US, " (Batter's own measure, relative to its first weeks: %.0f%%). The two use different baselines, so compare their direction, not their value.", h.indexPct) : "."), Ui.TXT); }
        Insights.Wear w = r.wear;
        if (w != null && w.fullHPerDay >= 2) line(c, String.format(Locale.US, "You spend about %.1f h a day plugged in at 97–100%%. Unplugging earlier, or a charge limit if your phone has one (many offer 80%% or an adaptive mode), reduces that wear.", w.fullHPerDay), Ui.WARN);
        if (w != null && w.perDay > 0) {
            line(c, String.format(Locale.US, "Ageing stress: %.1f× the gentlest case (50%% charge, 25 °C), last %.0f days.", w.perDay, w.days), Ui.TXT);
            small(c, String.format(Locale.US, "Sitting above 80%% accounts for about %.0f%% of it; heat above 30 °C about %.0f%%. Heuristic formula (charge level × Arrhenius-style heat factor), not measured for your cell.", Math.max(0, w.shareHighSoc) * 100, Math.max(0, w.shareHeat) * 100));
        }
    }
    static String months(double days) { return days < 60 ? Math.round(days) + " days" : String.format(Locale.US, "%.0f months", days / 30.4); }

    void sufficiencyCard(Insights.Report r) {
        if (r.last == null || r.last.plug == 0) return; Insights.Suff f = Insights.sufficiency(r); if (f == null) return;
        LinearLayout c = card("Unplug planner");
        if (f.impossible) line(c, String.format(Locale.US, "Your usual stretch until %02d:00 (%s) is too uncertain or heavy for less than a full charge.", f.hour, Ui.dur(f.horizonH)), Ui.TXT);
        else line(c, String.format(Locale.US, "%.0f%% is enough until %02d:00 (%s) with about 90%% confidence, keeping a 15%% reserve.%s", f.need, f.hour, Ui.dur(f.horizonH), r.last.lvl >= f.need ? " You are there: unplugging now avoids extra time at high charge." : ""), r.last.lvl >= f.need ? Ui.WARN : Ui.TXT);
        small(c, (f.calibrated ? "The margin is calibrated on your own past forecast errors." : "Provisional margin (+30%) until Batter has enough past forecasts to calibrate.") + " Batter cannot stop charging; this only tells you when it is safe to unplug.");
    }

    void explainCard(Insights.Report r) {
        Insights.Explain x = Insights.explain(r); if (x == null) return; double gap = x.obs - x.base;
        LinearLayout c = card("Why the last 24 h");
        line(c, String.format(Locale.US, "Used %.0f battery points over %.0f h; a typical day at the same hours costs about %.0f (%+.0f).", x.obs, x.hours, x.base, gap), Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
        String[] n = {"Screen time", "Brightness", "Heavier use while the screen was on", "Standby"}; double[] v = {x.screen, x.bright, x.onOther, x.off};
        Integer[] o = {0, 1, 2, 3}; Arrays.sort(o, (a, b) -> Double.compare(Math.abs(v[b]), Math.abs(v[a])));
        for (int i : o) if (Math.abs(v[i]) >= 0.7) line(c, String.format(Locale.US, "%s: %+.1f", n[i], v[i]), v[i] > 0 ? Ui.WARN : Ui.TXT);
        small(c, "A decomposition against your own fitted rates (parts add up exactly to the gap). It explains where the difference sits; it does not prove a cause.");
    }

    void contextCard(Insights.Report r) {
        if (r.net != null) {
            LinearLayout c = card("Mobile data");
            if (r.net.ok) { line(c, String.format(Locale.US, "Mobile data costs about +%.1f %%/h on screen (likely %.1f–%.1f) and +%.2f %%/h in standby (likely %.2f–%.2f) versus Wi-Fi/offline.", r.net.onExtra, r.net.onLo, r.net.onHi, r.net.offExtra, r.net.offLo, r.net.offHi), Ui.TXT); small(c, String.format(Locale.US, "%.0f%% of your discharge time was on mobile data. Connection type is sampled at the interval ends, so this is approximate.", r.net.mobileShare * 100)); }
            else small(c, r.net.why == null ? "Collecting data." : r.net.why);
        }
        for (Insights.Charger ch : r.chargers) {
            LinearLayout c = card("Charger · " + (ch.src == 1 ? "AC" : ch.src == 2 ? "USB" : ch.src == 4 ? "wireless" : "type " + ch.src));
            line(c, String.format(Locale.US, "Delivers ≈ %.1f W lately versus %.1f W earlier (%d charges).", ch.recentW, ch.refW, ch.n), ch.flag ? Ui.WARN : Ui.TXT);
            small(c, ch.flag ? String.format(Locale.US, "That is %.0f%% less, with a cool battery. A worn cable or charger is the usual cause; try another cable before blaming the battery.", ch.dropPct) : "Steady: no sign of a degrading cable or charger.");
        }
    }

    // ------------------------------------------------------------------ HISTORY
    void history() {
        title("History", "Everything here is computed on this phone");
        LinearLayout chips = new LinearLayout(this); chips.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        int[] hrs = {24, 72, 168}; String[] nm = {"24 h", "3 days", "7 days"};
        for (int i = 0; i < 3; i++) {
            final int hh = hrs[i]; Button b = Ui.btn(this, nm[i], () -> { histHours = hh; select(1, false); });
            if (hh == histHours) b.setBackground(Ui.round(0xFF2C5A4A, 12, this));
            chips.addView(b, new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f)); ((LinearLayout.LayoutParams) b.getLayoutParams()).setMargins(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        }
        content.addView(chips);
        final LinearLayout ph = card("Loading"); line(ph, "Reading your history…", Ui.DIM);
        final int hrsSel = histHours;
        bg(() -> { Insights.Report r = Insights.get(this); return new Object[]{r, Db.get(this).since(System.currentTimeMillis() - hrsSel * 3600000L, false)}; }, o -> {
            content.removeView(ph); fillHistory((Insights.Report) o[0], (List<Db.S>) o[1], hrsSel);
        });
    }
    @SuppressWarnings("unchecked") void fillHistory(Insights.Report r, List<Db.S> ss, int hrs) {
        long t1 = System.currentTimeMillis(), t0 = t1 - hrs * 3600000L;
        LinearLayout c = card("Battery level (shaded = plugged in, breaks = no data)");
        if (ss.size() < 2) small(c, "Not enough samples yet. Batter records a few per hour while passive.");
        else {
            int n = ss.size(); long[] t = new long[n]; float[] y = new float[n]; boolean[] brk = new boolean[n]; List<long[]> sh = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Db.S s = ss.get(i); t[i] = s.wall; y[i] = (float) s.lvl;
                if (i > 0) { Db.S p = ss.get(i - 1); brk[i] = s.boot != p.boot || s.wall - p.wall > 3 * 3600000L; if (p.plug != 0 && !brk[i]) sh.add(new long[]{p.wall, s.wall}); }
            }
            long[] sa = new long[sh.size()], sb = new long[sh.size()]; for (int i = 0; i < sa.length; i++) { sa[i] = sh.get(i)[0]; sb[i] = sh.get(i)[1]; }
            Ui.Chart ch = new Ui.Chart(this); ch.set(t0, t1, t, y, brk, sa, sb); c.addView(ch, Ui.lp(this, -1, Ui.dp(this, 190), 8));
        }
        c = card("Drain by context (last 14 days)");
        Analytics.Fit f = r.fit; double mx = Math.max(1, Math.max(Double.isNaN(f.on) ? 0 : f.on, Double.isNaN(f.off) ? 0 : f.off));
        if (Double.isNaN(f.on) && Double.isNaN(f.off)) line(c, "Not enough comparable intervals yet (" + String.format(Locale.US, "%.1f", r.hours) + " h observed).", Ui.DIM);
        if (!Double.isNaN(f.on)) Ui.bar(this, c, "Screen on", String.format(Locale.US, "%.1f %%/h", f.on), f.on / mx, Ui.WARN);
        if (!Double.isNaN(f.off)) Ui.bar(this, c, "Screen off (standby)", String.format(Locale.US, "%.2f %%/h", f.off), f.off / mx, Ui.ACC);
        small(c, String.format(Locale.US, "Percentage points of full charge per hour, fitted from %d intervals (%.1f h screen-on, %.1f h screen-off). Charging time is excluded.", f.n, f.hOn, f.hOff));
        if (!r.runs.isEmpty()) {
            c = card("Standby runs (screen off ≥ 1.5 h)");
            SimpleDateFormat sf = new SimpleDateFormat("EEE HH:mm", Locale.getDefault());
            for (int i = r.runs.size() - 1, k = 0; i >= 0 && k < 6; i--, k++) { Insights.Run x = r.runs.get(i); Ui.row(this, c, sf.format(new Date(x.s0)) + " · " + Ui.dur(x.dtH), String.format(Locale.US, "−%.1f%%  (%.2f %%/h)", x.drop, x.rate), Ui.TXT); }
        }
        c = card("Charging habits");
        Insights.Habits hb = r.habits;
        if (hb.n < 2) line(c, "Learning from your charges (" + hb.n + " so far).", Ui.DIM);
        else {
            Ui.row(this, c, "Typically plug in at", String.format(Locale.US, "%.0f%%", hb.startLvl), Ui.TXT);
            Ui.row(this, c, "Typically unplug at", String.format(Locale.US, "%.0f%%", hb.endLvl), Ui.TXT);
            if (hb.hour >= 0 && hb.hourShare >= 2) Ui.row(this, c, "Most common start", String.format(Locale.US, "around %02d:00 (%d of %d)", hb.hour, hb.hourShare, hb.n), Ui.TXT);
            Ui.row(this, c, "Charges reaching 95%+", Math.round(hb.toFull * 100) + "%", Ui.TXT); Ui.row(this, c, "Overnight charges", String.valueOf(hb.overnight), Ui.TXT);
        }
        List<Db.Sess> cs = Db.get(this).sessions(t1 - 30 * 86400000L, 1); Units u = new Units(this); SimpleDateFormat sf = new SimpleDateFormat("EEE HH:mm", Locale.getDefault());
        int k = 0;
        for (int i = cs.size() - 1; i >= 0 && k < 6; i--) {
            Db.Sess s = cs.get(i); if (s.t1 - s.t0 < 10 * 60000L) continue; k++;
            String det = String.format(Locale.US, "%.0f%% → %.0f%% in %s", s.l0, s.l1, Ui.dur((s.t1 - s.t0) / 3.6e6));
            Ui.row(this, c, sf.format(new Date(s.t0)), det, Ui.TXT);
            StringBuilder sb = new StringBuilder(); if (s.peak != Db.NA) sb.append(String.format(Locale.US, "peak %.0f mA", Math.abs(s.peak * u.sgn / u.curDiv)));
            if (s.tmax != Db.NA) sb.append(sb.length() > 0 ? " · " : "").append(String.format(Locale.US, "max %.1f °C", s.tmax / 10.0)); if (s.hi >= 600000) sb.append(" · ").append(Ui.dur(s.hi / 3.6e6)).append(" at ≥98%");
            if (sb.length() > 0) small(c, sb.toString());
        }
        c = card("Capacity estimate");
        if (r.cap.n >= 2 && !Double.isNaN(r.cap.med)) {
            line(c, String.format(Locale.US, "≈ %.0f mAh  (likely %.0f–%.0f)", r.cap.med, r.cap.lo, r.cap.hi), Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
            if (!Double.isNaN(r.rated)) line(c, String.format(Locale.US, "About %.0f%% of the %.0f mAh rating", Math.min(100, r.cap.med / r.rated * 100), r.rated), Ui.TXT);
            small(c, "From " + r.cap.n + " charge/discharge sessions spanning 25+ percentage points, using the charge counter. This is an estimate, not a manufacturer measurement, and varies with temperature.");
        } else small(c, "Needs charge or discharge sessions covering at least 25 percentage points with a working charge counter (" + r.cap.n + " so far). Many phones do not report a charge counter at all.");
        if (r.trend != null) small(c, String.format(Locale.US, "Trend: %+.1f%% per 30 days (Theil–Sen over %d sessions; robust to outliers, but noisy by nature).", r.trend.pctPer30d, r.trend.n));
        small(c, String.format(Locale.US, "Used about %.1f equivalent full cycles in the last 30 days (at least; gaps are not counted).", r.cycles));
        if (Double.isNaN(r.rated)) Ui.btnIn(this, c, "Enter rated capacity (mAh)…", this::askRated);
    }
    void askRated() {
        EditText e = new EditText(this); e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); e.setHint("e.g. 5000");
        new AlertDialog.Builder(this).setTitle("Rated battery capacity (mAh)").setView(e).setPositiveButton("Save", (d, w) -> {
            try { P.put(this, "rated", Long.parseLong(e.getText().toString().trim())); } catch (Exception ignored) { } select(tab, true);
        }).setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------------------------ APPS
    void apps() {
        title("Apps", "Foreground usage and associated drain");
        LinearLayout c = card("How to read this");
        line(c, "Usage time is not battery use. The per-app rate comes from fitting every interval together, so time with several apps is split between them. It is a statistical estimate, not a measurement or proof of cause. Star an app to mark it important, so Batter never suggests restricting it.", Ui.DIM);
        if (!Usage.has(this)) { line(c, "Usage access is off.", Ui.WARN); Ui.btnIn(this, c, "Grant usage access", () -> open(Settings.ACTION_USAGE_ACCESS_SETTINGS, null)); return; }
        final LinearLayout list = card("Last 24 hours"); line(list, "Loading…", Ui.DIM);
        bg(() -> new Object[]{Usage.top24h(this, 25), Db.get(this).important(), Insights.get(this)}, o -> {
            list.removeAllViews(); list.addView(Ui.tv(this, "LAST 24 HOURS", 11, Ui.DIM, true));
            List<Object[]> l = (List<Object[]>) o[0]; Set<String> imp = (Set<String>) o[1]; Insights.Report r = (Insights.Report) o[2]; rep = r;
            if (l.isEmpty()) line(list, "No app usage recorded yet.", Ui.DIM);
            for (Object[] x : l) appRow(list, (String) x[0], (Long) x[1], imp, r);
        });
    }
    void appRow(LinearLayout list, String pkg, long ms, Set<String> imp, Insights.Report r) {
        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout txt = new LinearLayout(this); txt.setOrientation(LinearLayout.VERTICAL);
        txt.addView(Ui.tv(this, Usage.label(this, pkg), 15, Ui.TXT, true));
        String sub = (ms / 60000 >= 60 ? ms / 3600000 + " h " + (ms / 60000 % 60) + " min" : ms / 60000 + " min") + " in front";
        for (Insights.AppA a : r.apps) if (a.pkg.equals(pkg)) sub += String.format(Locale.US, " · est. %.1f %%/h while in use%s (%d intervals%s)", a.rate, Double.isNaN(a.lo) ? "" : String.format(Locale.US, " (likely %.1f–%.1f)", a.lo, a.hi), a.n, Double.isNaN(a.ratio) ? "" : String.format(Locale.US, ", %.1f× typical", a.ratio));
        txt.addView(Ui.tv(this, sub, 12, Ui.DIM, false));
        row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1f));
        final boolean[] on = {imp.contains(pkg)};
        final TextView star = Ui.tv(this, on[0] ? "★" : "☆", 24, on[0] ? Ui.WARN : Ui.DIM, false); star.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
        star.setOnClickListener(v -> { on[0] = !on[0]; star.setText(on[0] ? "★" : "☆"); star.setTextColor(on[0] ? Ui.WARN : Ui.DIM); final boolean val = on[0]; Collector.IO.execute(() -> Db.get(this).setImportant(pkg, val)); });
        row.addView(star);
        row.setOnClickListener(v -> open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg));
        list.addView(row, Ui.lp(this, -1, -2, 12));
    }

    // ------------------------------------------------------------------ INSIGHTS
    void insights() {
        title("Insights", "Evidence first. Nothing is changed for you.");
        final LinearLayout ph = card("Loading"); line(ph, "Analysing…", Ui.DIM);
        report(r -> { content.removeView(ph); fillInsights(r); });
    }
    void fillInsights(Insights.Report r) {
        LinearLayout c = card("Status");
        if (r.anom != null && r.anom.state != null) line(c, r.anom.state, r.anom.flag ? Ui.WARN : Ui.TXT);
        if (r.anom != null && r.anom.run != null && r.anom.n >= 8) small(c, String.format(Locale.US, "Latest standby run %.2f %%/h · your median %.2f %%/h · robust z %.1f", r.anom.run.rate, r.anom.med, r.anom.z));
        if (r.postUpdate != null) line(c, r.postUpdate, Ui.TXT);
        if (r.cp != null && r.cpRuns > 0) line(c, String.format(Locale.US, "Baseline shift: %.0f%% probability that your typical standby drain changed from %.2f to %.2f %%/h about %d runs ago.", r.cp.pRecent * 100, r.cpBefore, r.cpAfter, r.cpRuns), Ui.WARN);
        if (r.anom != null && r.anom.n >= 8) small(c, String.format(Locale.US, "Alert rule: sequential evidence test (score %.1f of %.0f needed). By construction it raises a false alert at most about once per %.0f tested standby runs (roughly 8 weeks).", r.anom.sr, Insights.FA_RUNS, Insights.FA_RUNS));
        small(c, "Data: " + r.nSamples + " samples · " + r.ivs.size() + " usable intervals · " + String.format(Locale.US, "%.1f", r.hours) + " h of discharge in the last 14 days");
        c = card("Self-check");
        if (r.back == null) small(c, "Batter tests its own predictions against what actually happened once there are about 5 comparable 3-hour windows.");
        else {
            line(c, String.format(Locale.US, "Over %d past 3-hour windows (each predicted only from earlier data) the typical error was %.1f battery points, bias %+.1f. A flat-rate guess is off by %.1f, so the model is %s.", r.back.n, r.back.mae3, r.back.bias, r.back.naive, r.back.skill > 0.05 ? String.format(Locale.US, "%.0f%% better", r.back.skill * 100) : "not clearly better yet"), Ui.TXT);
            small(c, String.format(Locale.US, "What each ingredient buys (error in points): flat rate %.1f → on/off split %.1f → + hour-of-day rhythm %.1f → + weekday/weekend %.1f.", r.back.mae[0], r.back.mae[1], r.back.mae[2], r.back.mae[3]));
            if (!Double.isNaN(r.back.qHi) && r.back.nT >= 10) small(c, String.format(Locale.US, "The runtime range is calibrated on %d of your own past forecasts: the real time to drain was within %+.0f%% … %+.0f%% of predicted 80%% of the time. On the newest %d forecasts, held out from that calibration, it held %s.", r.back.nT, r.back.qLo * 100, r.back.qHi * 100, r.back.nTest, Double.isNaN(r.back.cover) ? "not enough data to check" : String.format(Locale.US, "%.0f%% of the time", r.back.cover * 100)));
            else small(c, "The runtime range uses a bootstrap until about 10 comparable forecasts exist; then it is calibrated on your own forecast errors.");
        }
        trialsCard(r); sensorCard(r); healthCard(r); contextCard(r);
        Insights.Bright br = r.bright;
        if (br != null) {
            c = card("Brightness");
            if (br.ok) {
                line(c, String.format(Locale.US, "Screen brightness costs about %.1f–%.1f %%/h from dim to full.", br.lo, br.hi), Ui.TXT);
                if (br.savePerH > 0.2) small(c, String.format(Locale.US, "You usually run at about %.0f%%. Dropping to 30%% would save at least %.1f %%/h while the screen is on.", br.med * 100, br.savePerH));
                small(c, "Fitted jointly with everything else, with a range from resampled days. Uses the manual brightness setting; it cannot see adaptive brightness.");
            } else small(c, br.why == null ? "Collecting data." : br.why);
        }
        if (r.res != null && r.res.n >= 5) {
            c = card("Battery resistance");
            line(c, String.format(Locale.US, "≈ %.0f mΩ effective DC resistance (middle half %.0f mΩ wide, %d measurements)", r.res.mOhm, r.res.iqr, r.res.n), Ui.TXT);
            small(c, "From the voltage jump when current changes sharply at the same charge level (mostly plugging in and unplugging). A rising trend is an ageing signal that does not depend on capacity; the number itself includes charger and chemistry effects.");
            if (!Double.isNaN(r.res.trend30)) small(c, String.format(Locale.US, "Trend: %+.0f mΩ per 30 days over %d days.", r.res.trend30, r.res.days));
        }
        if (r.therm != null && !Double.isNaN(r.therm.tau)) {
            c = card("Thermal behaviour");
            line(c, String.format(Locale.US, "Battery temperature settles with a time constant of ≈ %.0f min (±%.0f).", r.therm.tau, r.therm.seTau), Ui.TXT);
            if (r.therm.hasGain) small(c, String.format(Locale.US, "Heats ≈ %.1f °C per watt above its surroundings%s.", r.therm.gain, Double.isNaN(r.chargeW) ? "" : String.format(Locale.US, "; at your usual charging power (%.0f W) that is ≈ +%.0f °C", r.chargeW, r.therm.gain * r.chargeW)));
            if (r.therm.hasGain && !Double.isNaN(r.chargeW) && r.last != null && r.last.temp != Db.NA) { double t60 = Insights.chargeHeat(r.therm, r.chargeW, r.last.temp / 10.0, 60), tEq = Insights.chargeHeat(r.therm, r.chargeW, r.last.temp / 10.0, 1e6); line(c, String.format(Locale.US, "Charging at your usual %.0f W: ≈ %.0f °C after an hour, settling near %.0f °C.%s", r.chargeW, t60, tEq, tEq >= 40 ? " That is hot: charge with the screen off, out of a case or sun, or on a lower-power charger." : ""), tEq >= 40 ? Ui.WARN : Ui.TXT); }
            small(c, "Fitted from diagnostic sessions only (first-order model dT/dt = c − kT + hP).");
        } else if (r.therm != null) small(card("Thermal behaviour"), "Run a 30–60 minute diagnostic with some load to measure how fast your battery heats and cools.");
        if (r.recs.isEmpty()) { c = card("Recommendations"); line(c, "Nothing deserves attention right now. Batter stays quiet until the evidence supports a suggestion.", Ui.TXT); }
        for (Insights.Rec x : r.recs) recCard(x, r);
        if (!r.outcomes.isEmpty()) { c = card("Outcomes of changes you made"); for (String s : r.outcomes) line(c, s, Ui.TXT); }
        diagCard();
        c = card("Recent events"); SimpleDateFormat sf = new SimpleDateFormat("d MMM HH:mm", Locale.getDefault());
        List<Db.Ev> ev = Db.get(this).events(System.currentTimeMillis() - 14 * 86400000L, null, 10);
        if (ev.isEmpty()) small(c, "None."); for (Db.Ev e : ev) small(c, sf.format(new Date(e.t)) + " · " + (e.type.equals("gap") ? "Gap · " : e.type.equals("os") ? "Update · " : e.type.equals("alert") ? "Alert · " : e.type.equals("error") ? "Error · " : "Diagnostic · ") + (e.type.equals("diag") ? Ui.dur(e.dur / 3.6e6) : e.info));
        c = card("How much to trust a number");
        small(c, "1 Measured: read directly from the phone.\n2 Derived: calculated from valid measurements.\n3 Associated: statistical link, not proof of cause.\n4 Heuristic: rule-of-thumb inference.\n5 Unknown: shown as “n/a”, never replaced by zero.");
    }
    void recCard(Insights.Rec x, Insights.Report r) {
        LinearLayout c = card("Recommendation · confidence " + x.conf);
        line(c, x.title, Ui.WARN).setTypeface(null, android.graphics.Typeface.BOLD);
        line(c, "What we saw: " + x.evidence, Ui.TXT); line(c, "Before acting: " + x.risk, Ui.DIM);
        small(c, "Batter will compare similar periods before and after, and report whether there is evidence of change.");
        if (x.action != Insights.A_NONE) Ui.btnIn(this, c, x.action == Insights.A_APP ? "Open this app's settings" : x.action == Insights.A_USAGE ? "Open Android battery usage" : "Open battery optimisation settings", () -> {
            final double base = x.key.equals("anom") && r.anom != null && r.anom.run != null ? r.anom.run.rate : Double.NaN;
            Collector.IO.execute(() -> Db.get(this).saveRec(x.key, x.pkg, x.title, 1, base, System.currentTimeMillis()));
            open(x.action == Insights.A_APP ? Settings.ACTION_APPLICATION_DETAILS_SETTINGS : x.action == Insights.A_USAGE ? Intent.ACTION_POWER_USAGE_SUMMARY : Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, x.action == Insights.A_APP ? x.pkg : null);
        });
        Ui.btnIn(this, c, "Dismiss for 2 weeks", () -> { Collector.IO.execute(() -> Db.get(this).saveRec(x.key, x.pkg, x.title, 2, Double.NaN, System.currentTimeMillis())); select(3, true); });
    }
    void diagCard() {
        final LinearLayout c = card("Latest diagnostic"); small(c, "Loading…");
        bg(() -> {
            Db db = Db.get(this); List<Db.Ev> ev = db.events(System.currentTimeMillis() - 7 * 86400000L, "diag", 1);
            if (ev.isEmpty()) return "No diagnostic has been run in the last 7 days. Start one from the Now tab.";
            Db.Ev e = ev.get(0); List<Db.S> s = db.between(e.t - 1000, e.t + e.dur + 60000, 2); Units u = new Units(this);
            if (s.size() < 3) return "The last diagnostic recorded too few samples (" + s.size() + "). Android may have suspended Batter while the screen was off.";
            double cur = 0, scr = 0, pw = 0, tmax = -99; int nc = 0, np = 0; for (Db.S x : s) { double mA = u.mA(x.cur); if (!Double.isNaN(mA)) { cur += mA; nc++; if (x.volt != Db.NA) { pw += mA * x.volt / 1e6; np++; } } scr += x.scr; if (x.temp != Db.NA) tmax = Math.max(tmax, x.temp / 10.0); }
            Db.S a = s.get(0), z = s.get(s.size() - 1); double hrs = (z.wall - a.wall) / 3.6e6;
            StringBuilder sb = new StringBuilder(new SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(new Date(e.t))).append(" · ").append(Ui.dur(hrs)).append(" · ").append(s.size()).append(" samples (planned about ").append((int) (hrs * 180)).append(")\n");
            sb.append(String.format(Locale.US, "Battery %.0f%% → %.0f%%", a.lvl, z.lvl)); if (hrs > 0.1 && a.lvl >= z.lvl && a.plug == 0) sb.append(String.format(Locale.US, " (%.1f %%/h)", (a.lvl - z.lvl) / hrs));
            sb.append(String.format(Locale.US, "\nScreen on for %.0f%% of samples", scr * 100 / s.size()));
            if (nc > 0) sb.append(String.format(Locale.US, "\nAverage current %+.0f mA", cur / nc)); if (np > 0) sb.append(String.format(Locale.US, " · average power %+.2f W", pw / np));
            if (a.temp != Db.NA) sb.append(String.format(Locale.US, "\nTemperature %.1f → %.1f °C (max %.1f)", a.temp / 10.0, z.temp / 10.0, tmax));
            sb.append("\nLimits: whole-percent battery resolution over a short window is coarse; current is an instantaneous reading from the phone's fuel gauge.");
            return sb.toString();
        }, str -> { c.removeAllViews(); c.addView(Ui.tv(this, "LATEST DIAGNOSTIC", 11, Ui.DIM, true)); line(c, str, Ui.TXT); });
    }

    // ------------------------------------------------------------------ DEVICE
    void device() {
        title("Device", "Capabilities, reliability and Batter's own cost");
        final LinearLayout ph = card("Loading"); line(ph, "Reading…", Ui.DIM);
        report(r -> { content.removeView(ph); fillDevice(r); });
    }
    String yn(boolean b) { return b ? "available" : "not reported"; }
    void fillDevice(Insights.Report r) {
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); BatteryManager bm = getSystemService(BatteryManager.class); Units u = new Units(this);
        LinearLayout c = card("What this phone reports");
        Ui.row(this, c, "Device", Build.MANUFACTURER + " " + Build.MODEL, Ui.TXT); Ui.row(this, c, "Android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")", Ui.TXT);
        int cr = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW), cc = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER), avg = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE);
        Ui.row(this, c, "Battery level", "available", Ui.ACC);
        int v = b == null ? 0 : b.getIntExtra("voltage", 0), t = b == null ? Integer.MIN_VALUE : b.getIntExtra("temperature", Integer.MIN_VALUE);
        Ui.row(this, c, "Voltage", yn(v >= 2500), v >= 2500 ? Ui.ACC : Ui.WARN); Ui.row(this, c, "Temperature", yn(t > -200 && t < 900), t > -200 ? Ui.ACC : Ui.WARN);
        Ui.row(this, c, "Current now", cr == Integer.MIN_VALUE ? "not reported" : "available · " + u.curUnit(), cr == Integer.MIN_VALUE ? Ui.WARN : Ui.ACC);
        Ui.row(this, c, "Current average", avg == Integer.MIN_VALUE || avg == 0 ? "not reported" : "available", avg == Integer.MIN_VALUE || avg == 0 ? Ui.WARN : Ui.ACC);
        Ui.row(this, c, "Charge counter", cc == Integer.MIN_VALUE || cc <= 0 ? "not reported" : "available · " + u.chgUnit(), cc == Integer.MIN_VALUE || cc <= 0 ? Ui.WARN : Ui.ACC);
        if (Build.VERSION.SDK_INT >= 34 && b != null && b.getIntExtra("android.os.extra.CYCLE_COUNT", -1) > 0) Ui.row(this, c, "Cycle count", String.valueOf(b.getIntExtra("android.os.extra.CYCLE_COUNT", -1)), Ui.TXT);
        Ui.row(this, c, "Current sign convention", u.sgn > 0 ? "charging = +" : "inverted by this phone (corrected)", Ui.TXT);
        Ui.row(this, c, "Usage access", Usage.has(this) ? "granted" : "off", Usage.has(this) ? Ui.ACC : Ui.WARN);
        Ui.row(this, c, "Screen on/off events", Build.VERSION.SDK_INT >= 28 && Usage.has(this) ? "available" : "needs usage access", Ui.TXT);
        small(c, "Values are read from the phone's fuel gauge and are not laboratory-grade. Missing readings are shown as “not reported”, never as zero.");

        c = card("Monitoring");
        long now = System.currentTimeMillis(); PowerManager pm = getSystemService(PowerManager.class);
        Ui.row(this, c, "Passive sampling", "adaptive · every " + P.l(this, "nd", 30) + " min now", Ui.TXT); small(c, "Current policy: " + (P.s(this, "ndWhy").isEmpty() ? "Normal cadence" : P.s(this, "ndWhy")) + ". It samples faster when it matters (low battery, charging changes, anomalies) and slower when nothing changes.");
        Ui.row(this, c, "Last sample", r.last == null ? "none yet" : Ui.ago(now - r.last.wall), Ui.TXT);
        Ui.row(this, c, "Gaps in last 48 h", r.gaps48 == 0 ? "none" : r.gaps48 + " (" + String.format(Locale.US, "%.1f h", r.gapHours48) + ")", r.gaps48 >= 3 ? Ui.WARN : Ui.TXT);
        boolean restricted = Build.VERSION.SDK_INT >= 28 && getSystemService(ActivityManager.class).isBackgroundRestricted();
        boolean ignoring = pm.isIgnoringBatteryOptimizations(getPackageName());
        Ui.row(this, c, "Background restriction", restricted ? "RESTRICTED" : "not restricted", restricted ? Ui.BAD : Ui.ACC);
        Ui.row(this, c, "Battery optimisation", ignoring ? "exempt" : "default", Ui.TXT);
        final boolean rel = P.b(this, "reliable", false);
        Ui.row(this, c, "Reliable mode", rel ? "on" : "off", rel ? Ui.ACC : Ui.TXT);
        small(c, "Reliable mode keeps a minimal silent notification and records on screen on/off, plug changes and each percent drop. It uses no timers or polling, so it costs almost nothing, and it fixes most “monitoring stopped” cases. Use it if you see gaps.");
        Ui.btnIn(this, c, rel ? "Turn off Reliable mode" : "Turn on Reliable mode", () -> {
            P.put(this, "reliable", !rel); if (rel) MonitorService.stop(this); else MonitorService.start(this, 0); select(4, true);
        });
        String oem = Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        String tip = oem.contains("vivo") || oem.contains("iqoo") ? "On vivo/iQOO: Settings → Battery → Background power consumption management → Batter → Allow high background power consumption. Also lock Batter in the recents screen."
                : oem.contains("xiaomi") || oem.contains("redmi") || oem.contains("poco") ? "On Xiaomi: Settings → Apps → Batter → Battery saver → No restrictions, and enable Autostart."
                : oem.contains("oppo") || oem.contains("realme") || oem.contains("oneplus") ? "On this phone: Settings → Battery → Batter → Allow background activity, and allow auto-launch."
                : oem.contains("samsung") ? "On Samsung: Settings → Battery → Background usage limits → remove Batter from Sleeping/Deep sleeping apps."
                : oem.contains("huawei") || oem.contains("honor") ? "On this phone: Settings → Battery → App launch → Batter → manage manually, allow background activity." : null;
        if (tip != null) small(c, "Tip: " + tip);
        Ui.btnIn(this, c, "Open battery optimisation settings", () -> open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, null));
        Ui.btnIn(this, c, "Open Android battery usage", () -> open(Intent.ACTION_POWER_USAGE_SUMMARY, null));

        overheadCard(r);
        refCard();

        c = card("Settings");
        Ui.row(this, c, "Base sampling interval", P.l(this, "base", 30) + " min", Ui.TXT);
        Ui.btnIn(this, c, "Change interval (15 / 30 / 60)", () -> { long cur = P.l(this, "base", 30); P.put(this, "base", cur == 15 ? 30 : cur == 30 ? 60 : 15); Collector.IO.execute(() -> SampleJob.schedule(this, Collector.nextMinutes(this), true)); select(4, true); });
        final boolean al = P.b(this, "alerts", true);
        Ui.row(this, c, "Drain alerts", al ? "on" : "off", Ui.TXT);
        Ui.btnIn(this, c, al ? "Turn alerts off" : "Turn alerts on", () -> { P.put(this, "alerts", !al); select(4, true); });
        final boolean sf = P.b(this, "suff", true);
        Ui.row(this, c, "“You can unplug now” tips", sf ? "on" : "off", Ui.TXT);
        Ui.btnIn(this, c, sf ? "Turn unplug tips off" : "Turn unplug tips on", () -> { P.put(this, "suff", !sf); select(4, true); });
        Ui.row(this, c, "Rated capacity", Double.isNaN(r.rated) ? "unknown" : String.format(Locale.US, "%.0f mAh", r.rated), Ui.TXT);
        Ui.btnIn(this, c, "Set rated capacity…", this::askRated);

        c = card("Your data");
        line(c, "Everything stays on this phone. Batter has no internet permission, no accounts and no analytics. Raw samples are kept 45 days (diagnostics 7 days); sessions and your choices are kept until you reset.", Ui.TXT);
        Ui.btnIn(this, c, "Export last 30 days (CSV)", this::export);
        if (P.l(this, "errN", 0) > 0) line(c, "Internal errors caught: " + P.l(this, "errN", 0) + " (last: " + P.s(this, "errLast") + "). Batter kept working using the last good analysis.", Ui.WARN);
        Ui.btnIn(this, c, "Share anonymised research export", this::exportResearch);
        small(c, "For battery research: raw sensor values only, hours since the first row instead of dates, no app names, no brightness, no account. You see the file before anything leaves the phone.");
        Ui.btnIn(this, c, "Restore from a Batter CSV export…", () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 77));
        Ui.btnIn(this, c, "Reset all Batter data…", () -> new AlertDialog.Builder(this).setTitle("Reset everything?").setMessage("Deletes all samples, sessions, learned profiles, decisions and settings, and restarts learning from zero.")
                .setPositiveButton("Reset", (d, w) -> Collector.IO.execute(() -> {
                    MonitorService.stop(this); Db.reset(this); P.sp(this).edit().clear().apply(); P.put(this, "since", System.currentTimeMillis());
                    getSystemService(android.app.job.JobScheduler.class).cancelAll(); getSystemService(android.app.NotificationManager.class).cancelAll();
                    Collector.sample(this, Collector.EVENT); SampleJob.schedule(this, 30, true); runOnUiThread(() -> select(4, false));
                })).setNegativeButton("Cancel", null).show());
        c = card("Privacy");
        line(c, "Everything stays on this phone. Batter has no internet permission, no account, no ads and no analytics, so it cannot send data anywhere.", Ui.TXT);
        small(c, "Permissions: usage access (which app was in front, for per-app drain), notifications (alerts and tips), connection type (Wi-Fi vs mobile, never the network name), and an optional foreground service for Reliable mode. Export and Share only run when you press them.");
        Ui.btnIn(this, c, "Share a summary report", () -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Battery report").putExtra(Intent.EXTRA_TEXT, report(r)), "Share report")));
        small(this.card(null), "Batter 2.6 · passive-first battery intelligence");
    }

    /** Plain-text summary for a warranty claim, a sale, or a bug report. Only what Batter measured; no identifiers. */
    String report(Insights.Report r) {
        StringBuilder b = new StringBuilder("Battery report (" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ")\n");
        b.append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(", Android ").append(Build.VERSION.RELEASE).append("\n");
        b.append(String.format(Locale.US, "Observed %d days, %d samples.\n", r.daysOfData, r.nSamples));
        if (!Double.isNaN(r.cycles)) b.append(String.format(Locale.US, "Estimated charge cycles so far: %.0f\n", r.cycles));
        if (r.health != null && !Double.isNaN(r.health.indexPct)) b.append(String.format(Locale.US, "Capacity index (vs first weeks): %.0f%% from %d partial charges\n", r.health.indexPct, r.health.n));
        if (!Double.isNaN(r.cap.med)) b.append(String.format(Locale.US, "Measured capacity: %.0f mAh (likely %.0f-%.0f)%s\n", r.cap.med, r.cap.lo, r.cap.hi, Double.isNaN(r.rated) ? "" : String.format(Locale.US, " vs rated %.0f", r.rated)));
        if (r.res != null && r.res.mOhm > 0) b.append(String.format(Locale.US, "Internal resistance: about %.0f mOhm\n", r.res.mOhm));
        if (!Double.isNaN(r.fit.on) && !Double.isNaN(r.fit.off)) b.append(String.format(Locale.US, "Typical drain: %.1f %%/h screen on, %.2f %%/h screen off\n", r.fit.on, r.fit.off));
        if (r.wear != null && r.wear.days > 0) b.append(String.format(Locale.US, "Ageing stress: %.1fx the gentlest case; %.1f h/day at 97-100%% plugged in\n", r.wear.perDay, r.wear.fullHPerDay));
        return b.append("Measured by Batter from the phone's own fuel gauge; not laboratory data.").toString();
    }

    void overheadCard(Insights.Report r) {
        LinearLayout c = card("Batter's own cost");
        String[] nm = {"Passive job", "App opened", "Diagnostic", "Event (reliable/plug)"}; long totRuns = 0, totCpu = 0;
        for (int m = 0; m < 4; m++) {
            long n = P.l(this, "n" + m, 0); if (n == 0) continue; long ms = P.l(this, "ms" + m, 0), cpu = P.l(this, "cpu" + m, 0); totRuns += n; totCpu += cpu;
            Ui.row(this, c, nm[m] + " · " + n + " runs", String.format(Locale.US, "%.0f ms wall · %.0f ms CPU each", ms / (double) n, cpu / (double) n), Ui.TXT);
        }
        long nA = P.l(this, "nA", 0), cpuA = P.l(this, "cpuA", 0); totCpu += cpuA;
        if (nA > 0) Ui.row(this, c, "Analysis · " + nA + " runs", String.format(Locale.US, "%.0f ms wall · %.0f ms CPU each", P.l(this, "msA", 0) / (double) nA, cpuA / (double) nA), Ui.TXT);
        if (totRuns == 0) small(c, "No samples measured yet.");
        double days = Math.max(1 / 24.0, (System.currentTimeMillis() - P.l(this, "since", System.currentTimeMillis())) / 86400000.0);
        long db = 0; for (String s : new String[]{"", "-wal", "-shm"}) db += getDatabasePath(Db.FILE + s).length();
        Ui.row(this, c, "Total CPU used so far", String.format(Locale.US, "%.1f s (≈ %.1f s/day)", totCpu / 1000.0, totCpu / 1000.0 / days), Ui.TXT);
        double capMah = !Double.isNaN(r.rated) ? r.rated : !Double.isNaN(r.cap.med) ? r.cap.med : 4000, perDayS = totCpu / 1000.0 / days;
        Ui.row(this, c, "Energy, upper bound", String.format(Locale.US, "< %.2f mAh/day (< %.3f%% of the battery)", perDayS * 1.5 / 3.85 / 3.6, perDayS * 1.5 / 3.85 / 3.6 / capMah * 100), Ui.ACC);
        Ui.row(this, c, "Database", String.format(Locale.US, "%.0f KB · %d samples", db / 1024.0, r.nSamples), Ui.TXT);
        Ui.row(this, c, "Resident process in passive mode", "none", Ui.ACC);
        small(c, "Measured directly: CPU time per run and storage. The energy line assumes every CPU second drew 1.5 W (a busy performance core), so it is a ceiling for the CPU part only; it excludes radio or wake-up overhead, which an app cannot measure. The 'Batter's own cost (Reliable mode)' experiment measures the real difference from battery drain.");
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data); if (req != 77 || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        bg(() -> { try (java.io.InputStream in = getContentResolver().openInputStream(u)) { String csv = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); CsvIO.Parsed p = CsvIO.parse(csv); int n = Collector.restore(this, p); return n < 0 ? "Not restored: Batter already has data (or the file has no usable rows)." : "Restored " + n + " samples" + (p.skipped > 0 ? " (" + p.skipped + " lines skipped; older exports lack raw columns)" : "") + "."; } catch (Exception e) { return "Could not read that file."; } },
           msg -> { Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); select(tab, true); });
    }

    void exportResearch() {
        bg(() -> {
            Units u = new Units(this); List<Db.S> rows = new ArrayList<>(); for (Db.S s : Db.get(this).since(System.currentTimeMillis() - 30 * 86400000L, true)) rows.add(s);
            return CsvIO.research(rows, "device: " + Build.MANUFACTURER + " " + Build.MODEL + "\nandroid_sdk: " + Build.VERSION.SDK_INT + "\nbatter: 2.6\nunits: cur_div=" + u.curDiv + " sign=" + u.sgn + " chg_div=" + u.chgDiv + "\nrated_mah: " + (Double.isNaN(Insights.get(this).rated) ? "" : (long) Insights.get(this).rated));
        }, csv -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Batter research export").putExtra(Intent.EXTRA_TEXT, csv), "Share research export")));
    }

    /** Cross-check the charge counter against a USB power meter's Wh for one charge. */
    void refCard() {
        LinearLayout c = card("Check against a USB power meter");
        small(c, "Optional. Plug in through a USB meter (reset to 0), charge for at least 15 percentage points, then enter the Wh it shows. Batter compares that with what its own charge counter says went into the battery.");
        final Db.Sess s = Db.get(this).lastSess() != null && Db.get(this).lastSess().type == 1 ? Db.get(this).lastSess() : null; List<Db.Sess> cs = Db.get(this).sessions(System.currentTimeMillis() - 7 * 86400000L, 1);
        final Db.Sess ch = cs.isEmpty() ? null : cs.get(cs.size() - 1);
        if (ch == null || ch.c0 == Db.NA || ch.c1 == Db.NA || ch.l1 - ch.l0 < 15) { small(c, "No suitable charge in the last 7 days yet (needs a charge counter and 15+ points)."); }
        else {
            line(c, String.format(Locale.US, "Latest charge: %.0f%% → %.0f%%, %s.", ch.l0, ch.l1, Ui.ago(System.currentTimeMillis() - ch.t1)), Ui.TXT);
            Ui.btnIn(this, c, "Enter meter reading (Wh)…", () -> {
                EditText e = new EditText(this); e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL); e.setHint("e.g. 14.2");
                new AlertDialog.Builder(this).setTitle("Meter energy for that charge (Wh)").setView(e).setPositiveButton("Check", (d, w) -> {
                    try {
                        double wh = Double.parseDouble(e.getText().toString().trim()); Units u = new Units(this); double mAh = u.mAh(ch.c1) - u.mAh(ch.c0), v = 0; int n = 0;
                        for (Db.S x : Db.get(this).since(ch.t0, true)) if (x.wall <= ch.t1 && x.volt != Db.NA) { v += x.volt / 1000.0; n++; }
                        Insights.Ref r = Insights.refCheck(mAh, n > 0 ? v / n : 3.85, wh); P.put(this, "refTxt", r.verdict); P.put(this, "refOk", r.ok);
                    } catch (Exception ex) { P.put(this, "refTxt", "Could not read that number."); }
                    select(tab, true);
                }).setNegativeButton("Cancel", null).show();
            });
        }
        if (!P.s(this, "refTxt").isEmpty()) line(c, P.s(this, "refTxt"), P.b(this, "refOk", false) ? Ui.ACC : Ui.WARN);
    }

    void export() {
        bg(() -> {
            Units u = new Units(this); StringBuilder sb = new StringBuilder("time,level_pct,temp_c,voltage_v,current_ma,charge_mah,status,plugged,screen_on,mode,elapsed_ms,boot,dt_ms,on_ms,top,top_ms,brightness,cur_raw,chg_raw,net\n");
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            for (Db.S s : Db.get(this).since(System.currentTimeMillis() - 30 * 86400000L, true)) {
                double mA = u.mA(s.cur), mAh = u.mAh(s.chg);
                sb.append(f.format(new Date(s.wall))).append(',').append(String.format(Locale.US, "%.1f", s.lvl)).append(',').append(s.temp == Db.NA ? "" : String.format(Locale.US, "%.1f", s.temp / 10.0)).append(',')
                  .append(s.volt == Db.NA ? "" : String.format(Locale.US, "%.3f", s.volt / 1000.0)).append(',').append(Double.isNaN(mA) ? "" : String.format(Locale.US, "%.0f", mA)).append(',').append(Double.isNaN(mAh) ? "" : String.format(Locale.US, "%.0f", mAh))
                  .append(',').append(s.status).append(',').append(s.plug).append(',').append(s.scr).append(',').append(s.mode).append(',').append(s.el).append(',').append(s.boot).append(',').append(s.dt == Db.NA ? "" : s.dt).append(',').append(s.on == Db.NA ? "" : s.on)
                  .append(',').append(s.top == null ? "" : s.top).append(',').append(s.topMs == Db.NA ? "" : s.topMs).append(',').append(s.br == Db.NA ? "" : s.br).append(',').append(s.cur == Db.NA ? "" : s.cur).append(',').append(s.chg == Db.NA ? "" : s.chg).append(',').append(s.net == Db.NA ? "" : s.net).append('\n');
            }
            return sb.toString();
        }, csv -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Batter export").putExtra(Intent.EXTRA_TEXT, csv), "Export")));
    }
}
