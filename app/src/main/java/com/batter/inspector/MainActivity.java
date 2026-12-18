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
    static final String[] TABS = {"Now", "History", "Apps", "Insights", "Settings"};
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
            final int t = i; TextView v = Ui.dtv(this, TABS[i], 16, Ui.DIM); v.setGravity(Gravity.CENTER); v.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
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
        Collector.IO.execute(() -> { Collector.sample(this, Collector.UI); SampleJob.ensure(this); Trial.applySelf(this); }); // queued ahead of any report build (single IO thread)
        Collector.IO.execute(() -> { try { Updater.maybe(this, 600000L); } catch (Throwable ignored) { } runOnUiThread(this::updatePopup); }); // own task so nothing before it can skip the popup; at most one GitHub request per 10 min
        PowerReceiver.arm(this);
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
            final T rr = r; runOnUiThread(() -> { if (g == gen && !isDestroyed() && rr != null) { try { done.accept(rr); } catch (Throwable t) { fail("screen", t); } } });
        });
    }
    /** Builds the full analysis off the UI thread. */
    void report(Consumer<Insights.Report> done) { bg(() -> Insights.get(this), r -> { rep = r; done.accept(r); }); }

    /** A card that throws is skipped and reported on screen; it never closes the app. */
    void safe(String where, Runnable r) { try { r.run(); } catch (Throwable t) { fail(where, t); } }
    void fail(String where, Throwable t) {
        StackTraceElement[] st = t.getStackTrace(); String loc = st.length > 0 ? st[0].getFileName() + ":" + st[0].getLineNumber() : "?";
        String msg = where + ": " + t.getClass().getSimpleName() + " at " + loc; P.add(this, "errN", 1); P.put(this, "errLast", msg);
        LinearLayout c = card("Something went wrong here"); line(c, msg, Ui.WARN); small(c, "The rest of Batter still works. Send this line to the developer.");
    }
    LinearLayout card(String t) { return Ui.card(this, content, t); }
    final Set<String> opened = new HashSet<>();
    /** A card that shows a title and one-line summary and expands on tap; returns the body to fill. */
    LinearLayout fold(String title, String summary) {
        LinearLayout c = card(null); LinearLayout head = new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout t = new LinearLayout(this); t.setOrientation(LinearLayout.VERTICAL); t.addView(Ui.dtv(this, title, 20, Ui.TXT)); if (summary != null) t.addView(Ui.tv(this, summary, 12, Ui.DIM, false));
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f)); final TextView chev = Ui.tv(this, opened.contains(title) ? "▴" : "▾", 18, Ui.DIM, false); head.addView(chev); c.addView(head);
        final LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL); body.setPadding(0, Ui.dp(this, 6), 0, 0); body.setVisibility(opened.contains(title) ? View.VISIBLE : View.GONE); c.addView(body);
        head.setOnClickListener(v -> { boolean o = body.getVisibility() == View.GONE; body.setVisibility(o ? View.VISIBLE : View.GONE); chev.setText(o ? "▴" : "▾"); if (o) opened.add(title); else opened.remove(title); });
        return body;
    }
    TextView line(LinearLayout c, CharSequence s, int col) { return Ui.line(this, c, s, 14, col, false, 6); }
    TextView small(LinearLayout c, CharSequence s) { return Ui.line(this, c, s, 12, Ui.DIM, false, 6); }
    void title(String s, String sub) {
        LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(Ui.dp(this, 18), Ui.dp(this, 8), Ui.dp(this, 18), Ui.dp(this, 4));
        l.addView(Ui.dtv(this, s, 38, Ui.TXT)); if (sub != null) l.addView(Ui.tv(this, sub, 12, Ui.DIM, false)); content.addView(l);
    }
    void open(String action, String pkg) {
        try { Intent i = new Intent(action); if (pkg != null) i.setData(Uri.parse("package:" + pkg)); startActivity(i); }
        catch (Exception e) { try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) { } }
    }

    // ------------------------------------------------------------------ NOW
    TextView cell(LinearLayout row, String label) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.addView(Ui.tv(this, label, 11, Ui.DIM, false)); TextView v = Ui.dtv(this, "—", 26, Ui.TXT); c.addView(v);
        row.addView(c, new LinearLayout.LayoutParams(0, -2, 1f)); return v;
    }
    /** Shows (once) the trace of the last crash, with a way to copy it. */
    void crashCard() {
        final String cr = P.s(this, "crash"); if (cr.isEmpty()) return;
        LinearLayout c = card("Batter closed unexpectedly"); line(c, "Last crash, saved on this phone only:", Ui.WARN); small(c, cr);
        Ui.btnIn(this, c, "Copy the crash details", () -> { ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("Batter crash", cr)); Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show(); });
        Ui.btnIn(this, c, "Dismiss", () -> { P.sp(this).edit().remove("crash").commit(); select(tab, true); });
    }
    void now() {
        title("Batter", null); crashCard();
        LinearLayout hero = card(null);
        ring = new Ui.Ring(this); LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 120)); hero.addView(ring, rp);
        tStatus = Ui.line(this, hero, "", 14, Ui.DIM, false, 8); 
        tRun = Ui.line(this, hero, "", 32, Ui.TXT, false, 10); tRun.setTypeface(Ui.disp(this));
        tRunSub = Ui.line(this, hero, "", 12, Ui.DIM, false, 2);
        LinearLayout live = card("Live");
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
        tHealth.setText("Health: " + healthName(b.getIntExtra("health", 1)) + "  ·  + charging / − discharging");
        String[] src = {"", "AC", "USB", "", "wireless"};
        tStatus.setText(charging ? (status == BatteryManager.BATTERY_STATUS_FULL ? "Full" : "Charging") + " · " + (plug < src.length && !src[plug].isEmpty() ? src[plug] : "plugged in") : "On battery");
        if (charging) {
            long ct = Build.VERSION.SDK_INT >= 28 ? bm.computeChargeTimeRemaining() : -1;
            tRun.setText(status == BatteryManager.BATTERY_STATUS_FULL || lvl >= 99.5 ? "Fully charged" : ct > 0 ? "Full in " + Ui.dur(ct / 3.6e6) : "Charging");
            tRunSub.setText(ct > 0 ? "Estimated by the phone" : "");
        } else {
            Insights.Eta e = rep == null ? null : rep.eta(lvl);
            boolean live = !Double.isNaN(mA) && mA < -5 && !Double.isNaN(mAh);
            if (e != null && !("typical".equals(e.basis) && live)) {
                tRun.setText("≈ " + Ui.dur(e.h) + " left");
                if ("typical".equals(e.basis)) tRunSub.setText("Typical for your battery size. Becomes personal as Batter learns you.");
                else
                tRunSub.setText(String.format(Locale.US, "Likely %s to %s", Ui.dur(e.lo), Ui.dur(e.hi)) + (e.note == null ? "" : " · " + e.note));
            } else if (!Double.isNaN(mA) && mA < -5 && !Double.isNaN(mAh)) {
                tRun.setText("≈ " + Ui.dur(mAh / -mA) + " at this draw");
                tRunSub.setText("Based on what the phone is drawing right now");
            } else { tRun.setText("Learning your usage…"); tRunSub.setText("Ready after a few hours of use"); }
        }
    }
    static String healthName(int h) { switch (h) { case 2: return "Good"; case 3: return "Overheat"; case 4: return "Dead"; case 5: return "Over-voltage"; case 6: return "Failure"; case 7: return "Cold"; default: return "Unknown"; } }

    void fillNow(Insights.Report r) {
        dyn.removeAllViews(); liveUpdate();
        LinearLayout prev = content; content = dyn;
        if (!P.b(this, "onb", false)) {
            LinearLayout c = card("Welcome");
            line(c, "Batter learns how you use your battery. Estimates start out typical and become yours within a day or two.", Ui.TXT);
            Ui.btnIn(this, c, "Got it", () -> { P.put(this, "onb", true); select(0, true); });
        }
        if (r.hours < r.learnNeed || r.runsHave < r.runsNeed) {
            boolean est = r.hours < r.learnNeed; // estimates need only the hours; standby alerts also need screen-off stretches
            LinearLayout c = card(est ? "Learning you" : "Learning your standby");
            line(c, est ? "Time-left estimates become personal once the hours bar is full. Until then they use a typical phone." : "Time-left estimates are already personal. Standby-drain alerts switch on once this fills.", Ui.TXT);
            if (est) Ui.bar(this, c, "Hours observed", String.format(Locale.US, "%.1f / %d h", Math.floor(Math.min(r.hours, r.learnNeed) * 10) / 10, r.learnNeed), Math.min(1, r.hours / r.learnNeed), Ui.BLUE);
            Ui.bar(this, c, "Screen-off stretches seen", r.runsHave + " / " + r.runsNeed, Math.min(1.0, r.runsHave / (double) r.runsNeed), Ui.BLUE);
            small(c, "A stretch is the screen staying off while unplugged for 1.5 hours or more. They fill as you use the phone normally.");
        }
        String st = Extras.status(r); if (st != null) line(card(null), st, Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
        safe("makeit", () -> makeItCard(r));
        safe("shifts", () -> { if (!r.shifts.isEmpty()) { LinearLayout sc = card("Something changed"); for (String x : r.shifts) line(sc, x, Ui.WARN); small(sc, "Found by a change-point test on your own history."); } });
        safe("tomorrow", () -> { String tm = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) >= 17 ? Extras.tomorrow(r.days, System.currentTimeMillis()) : null; if (tm != null) line(card("Tomorrow"), tm, Ui.TXT); });
        safe("leak", () -> { if (!r.leak.isEmpty()) { LinearLayout lc = card("Possible causes of the standby drain"); for (String x : r.leak) line(lc, x, Ui.TXT); small(lc, "Things that changed in the 24 h before. Timing, not proof."); } });
        safe("bedtime", () -> { String bt = Extras.bedtime(r, Calendar.getInstance()); if (bt != null) line(card("Tonight"), bt, Ui.TXT); });
        safe("night", () -> nightCard(r));
        safe("budget", () -> budgetCard(r));
        if (r.plan != null) {
            LinearLayout c = card("Plan ahead");
            line(c, String.format(Locale.US, "≈ %.0f%% when you usually plug in (%02d:00), between %.0f%% and %.0f%%", r.plan.mid, r.plan.hour, r.plan.lo, r.plan.hi), Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
        }
        safe("experiment", this::expToday);
        safe("unplug", () -> sufficiencyCard(r));
        safe("explain", () -> explainCard(r));
        if (r.sess != null && r.last != null) {
            LinearLayout c = card(r.sess.type == 1 ? "This charge" : "Since unplugged");
            if (r.sess.type == 0) {
                Ui.row(this, c, "Battery used", String.format(Locale.US, "%.0f%% in %s", Math.max(0, r.sinceDrop), Ui.dur(r.sinceHours)), Ui.TXT);
                if (r.sinceHours > 0.5 && r.sinceDrop > 0) Ui.row(this, c, "Average drain", String.format(Locale.US, "%.1f %%/h", r.sinceDrop / r.sinceHours), Ui.TXT);
            } else Ui.row(this, c, "Charged", String.format(Locale.US, "%.0f%% → %.0f%% in %s", r.sess.l0, r.last.lvl, Ui.dur(r.sinceHours)), Ui.TXT);
            if (!Double.isNaN(r.onToday)) Ui.row(this, c, "Screen on today (approx.)", Ui.dur(r.onToday), Ui.TXT);
        }
        if (!r.recs.isEmpty()) {
            Insights.Rec x = r.recs.get(0); LinearLayout c = card("Worth a look");
            line(c, x.title, Ui.WARN).setTypeface(null, android.graphics.Typeface.BOLD); small(c, "Tap for details");
            c.setOnClickListener(v -> select(3, false));
        } else if (r.anom != null && r.anom.state != null) { LinearLayout c = card("Standby drain"); line(c, r.anom.state, Ui.TXT); }
        if (!Usage.has(this) || Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            LinearLayout c = card("Optional setup");
            if (!Usage.has(this)) {
                line(c, "Allow usage access so Batter can see screen time and which apps you use.", Ui.TXT);
                Ui.btnIn(this, c, "Grant usage access", () -> open(Settings.ACTION_USAGE_ACCESS_SETTINGS, null));
            }
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                line(c, "Allow notifications for rare drain alerts and tips.", Ui.TXT);
                Ui.btnIn(this, c, "Allow notifications", () -> requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1));
            }
        }
        LinearLayout d = card("Diagnostic");
        line(d, "Samples every 20 seconds for a while to capture detail. Uses a little more power while it runs, then stops by itself.", Ui.DIM);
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
        if (p.key.equals("self")) small(c, "Automatic: Batter flips its own mode by itself; there is nothing for you to do.");
        else if (b && !done) Ui.btnIn(this, c, "I'm following it today", () -> { Trial.confirmToday(this); select(0, true); });
        else if (b) small(c, "Confirmed for today. Thank you.");
        Ui.btnIn(this, c, "Stop this experiment", () -> { Trial.cancel(this); select(0, true); });
    }

    void trialsCard(Insights.Report r) {
        LinearLayout c = card("Self-experiments"); Trial.Plan p = Trial.load(this);
        line(c, "Test whether a setting really helps your battery. Batter alternates days with and without it for 12 days, then compares the drain.", Ui.DIM);
        if (p != null) line(c, "Running: " + p.title + " (" + Math.max(0, Math.min(2 * p.pairs, Trial.today() - p.start)) + " of " + 2 * p.pairs + " days done). Today's instruction is on the Now tab.", Ui.WARN);
        else {
            for (String[] x : Trial.PRESETS) Ui.btnIn(this, c, "Test " + x[1], () -> { Trial.start(this, x[0], x[1], x[2], null, 6); Toast.makeText(this, "Started. Check the Now tab each morning.", Toast.LENGTH_LONG).show(); select(3, true); });
            for (Insights.AppA a : r.apps) { if (a.hours < 1.5) continue; final String lab = Usage.label(this, a.pkg); Ui.btnIn(this, c, "Test restricting " + lab, () -> { Trial.start(this, "app", "Restrict " + lab, "Set " + lab + " to Restricted background usage all day (Android app settings → Battery)", a.pkg, 6); select(3, true); }); break; }
        }
        String h = P.s(this, "xpHist"); if (!h.isEmpty()) { small(c, "Past results"); for (String l : h.split("\n")) { if (!l.isEmpty()) line(c, l, Ui.TXT); } }
    }

    void whatIfCard(Insights.Report r) {
        if (r.last == null || r.eta(r.last.lvl) == null || r.last.plug != 0 || r.usingPrior || r.hours < r.learnNeed) return;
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
            out.setText(String.format(Locale.US, "%s left (now %s)", Ui.dur(w[1]), Ui.dur(w[0])));
        };
        SeekBar.OnSeekBarChangeListener l = new SeekBar.OnSeekBarChangeListener() { public void onProgressChanged(SeekBar b, int p, boolean u) { upd.run(); } public void onStartTrackingTouch(SeekBar b) { } public void onStopTrackingTouch(SeekBar b) { } };
        scr.setOnSeekBarChangeListener(l); br.setOnSeekBarChangeListener(l); cut.setOnSeekBarChangeListener(l); upd.run();
    }

    void sensorCard(Insights.Report r) {
        Insights.Audit a = r.audit; boolean ctr = a != null && !Double.isNaN(a.ctrNoise), cur = a != null && !Double.isNaN(a.curRatio); if (!ctr && !cur) return;
        LinearLayout c = card("Sensors");
        if (ctr) line(c, "Charge counter: " + (a.ctrNoise < 0.3 ? "very consistent" : a.ctrNoise < 1.5 ? "usable" : "noisy, mostly ignored"), Ui.TXT);
        if (cur) line(c, Math.abs(a.curRatio - 1) < 0.2 ? "Current sensor agrees with the charge counter." : "Current sensor disagrees with the charge counter; Batter no longer uses it for live drain on this phone.", Math.abs(a.curRatio - 1) < 0.2 ? Ui.TXT : Ui.WARN);
    }

    void healthCard(Insights.Report r) {
        LinearLayout c = card("Battery health"); Insights.Health h = r.health; boolean any = false;
        if (h != null && !Double.isNaN(h.indexPct)) {
            any = true; line(c, String.format(Locale.US, "Capacity index: %.0f%% of when Batter started", h.indexPct), Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
            if (h.rulDays != null) line(c, String.format(Locale.US, "On this trend, 10%% lower in about %s", months(h.rulDays[0])), Ui.TXT);
            if (h.rul80 != null) { SimpleDateFormat mf = new SimpleDateFormat("MMM yyyy", Locale.getDefault()); long t = System.currentTimeMillis();
                line(c, String.format(Locale.US, "On this trend, 80%% of the original around %s (%s to %s)", mf.format(new Date(t + (long) (h.rul80[0] * 86400000L))), mf.format(new Date(t + (long) (h.rul80[1] * 86400000L))), mf.format(new Date(t + (long) (h.rul80[2] * 86400000L)))), Ui.TXT); }
        }
        if (Build.VERSION.SDK_INT >= 34) {
            int soh = Integer.MIN_VALUE; try { soh = getSystemService(BatteryManager.class).getIntProperty(10 /* BATTERY_PROPERTY_STATE_OF_HEALTH */); } catch (Throwable ignored) { } // some vendors' health services throw here
            if (soh > 0 && soh <= 100) { any = true; line(c, "Android reports state of health: " + soh + "%", Ui.TXT); }
        }
        Insights.Wear w = r.wear;
        if (w != null && w.fullHPerDay >= 2) { any = true; line(c, String.format(Locale.US, "About %.1f h a day plugged in at 97–100%%. Unplugging earlier, or using a charge limit if your phone has one, reduces wear.", w.fullHPerDay), Ui.WARN); }
        if (w != null && w.perDay > 0) { any = true; line(c, String.format(Locale.US, "Ageing stress: %.1f× the gentlest case", w.perDay), Ui.TXT); }
        if (r.cap.n >= 2 && !Double.isNaN(r.cap.med)) small(c, String.format(Locale.US, "Method: capacity from %d charge windows (%.0f–%.0f mAh, middle 60%%), taken from the phone's charge counter between two voltage points, not from the 80%% mark.", r.cap.n, r.cap.lo, r.cap.hi));
        if (!any) line(c, "Builds up over a few weeks of charging.", Ui.DIM);
    }
    static String months(double days) { return days < 60 ? Math.round(days) + " days" : String.format(Locale.US, "%.0f months", days / 30.4); }

    void sufficiencyCard(Insights.Report r) {
        if (r.last == null || r.last.plug == 0) return; Insights.Suff f = Insights.sufficiency(r); if (f == null) return;
        LinearLayout c = card("Unplug planner");
        if (f.impossible) line(c, String.format(Locale.US, "Your usual stretch until %02d:00 (%s) is too uncertain or heavy for less than a full charge.", f.hour, Ui.dur(f.horizonH)), Ui.TXT);
        else line(c, String.format(Locale.US, "%.0f%% is enough until %02d:00 (%s), keeping a 15%% reserve.%s", f.need, f.hour, Ui.dur(f.horizonH), r.last.lvl >= f.need ? " You are there: unplugging now avoids extra time at high charge." : ""), r.last.lvl >= f.need ? Ui.WARN : Ui.TXT);
    }

    void explainCard(Insights.Report r) {
        Insights.Explain x = Insights.explain(r); if (x == null) return; double gap = x.obs - x.base;
        LinearLayout c = card("Why the last 24 h");
        line(c, String.format(Locale.US, "Used %.0f battery points over %.0f h; a typical day at the same hours costs about %.0f (%+.0f).", x.obs, x.hours, x.base, gap), Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
        String[] n = {"Screen time", "Brightness", "Heavier use while the screen was on", "Standby"}; double[] v = {x.screen, x.bright, x.onOther, x.off};
        Integer[] o = {0, 1, 2, 3}; Arrays.sort(o, (a, b) -> Double.compare(Math.abs(v[b]), Math.abs(v[a])));
        for (int i : o) if (Math.abs(v[i]) >= 0.7) line(c, String.format(Locale.US, "%s: %+.1f", n[i], v[i]), v[i] > 0 ? Ui.WARN : Ui.TXT);
    }

    void contextCard(Insights.Report r) {
        if (r.net != null && r.net.ok) {
            LinearLayout c = card("Mobile data");
            line(c, String.format(Locale.US, "Costs about +%.1f %%/h with the screen on and +%.2f %%/h in standby, compared with Wi-Fi.", r.net.onExtra, r.net.offExtra), Ui.TXT);
        }
        for (Insights.Charger ch : r.chargers) {
            LinearLayout c = card("Charger · " + (ch.src == 1 ? "AC" : ch.src == 2 ? "USB" : ch.src == 4 ? "wireless" : "type " + ch.src));
            line(c, String.format(Locale.US, "Delivers about %.1f W now, %.1f W earlier.", ch.recentW, ch.refW), ch.flag ? Ui.WARN : Ui.TXT);
            if (ch.flag) line(c, String.format(Locale.US, "%.0f%% less than before. Try another cable first.", ch.dropPct), Ui.WARN);
        }
    }

    // ------------------------------------------------------------------ HISTORY
    void history() {
        title("History", null);
        LinearLayout chips = new LinearLayout(this); chips.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        int[] hrs = {24, 72, 168}; String[] nm = {"24 h", "3 days", "7 days"};
        for (int i = 0; i < 3; i++) {
            final int hh = hrs[i]; Button b = Ui.btn(this, nm[i], () -> { histHours = hh; select(1, false); });
            if (hh == histHours) b.setBackground(Ui.round(0xFF3D4A14, 6, this));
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
        LinearLayout c = card("Battery level");
        if (ss.size() < 2) small(c, "Not enough samples yet. Batter records a few per hour while passive.");
        else {
            int n = ss.size(); long[] t = new long[n]; float[] y = new float[n]; boolean[] brk = new boolean[n]; List<long[]> sh = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Db.S s = ss.get(i); t[i] = s.wall; y[i] = (float) s.lvl;
                if (i > 0) { Db.S p = ss.get(i - 1); brk[i] = s.boot != p.boot || s.wall - p.wall > 3 * 3600000L; if (p.plug != 0 && !brk[i]) sh.add(new long[]{p.wall, s.wall}); }
            }
            long[] sa = new long[sh.size()], sb = new long[sh.size()]; for (int i = 0; i < sa.length; i++) { sa[i] = sh.get(i)[0]; sb[i] = sh.get(i)[1]; }
            Ui.Chart ch = new Ui.Chart(this); ch.set(t0, t1, t, y, brk, sa, sb); c.addView(ch, Ui.lp(this, -1, Math.max(Ui.dp(this, 190), (int) (getResources().getDisplayMetrics().heightPixels * 0.31f)), 8)); // sized to the screen so the cards below still fit
        }
        c = card("Drain rate");
        Analytics.Fit f = r.fit; double mx = Math.max(1, Math.max(Double.isNaN(f.on) ? 0 : f.on, Double.isNaN(f.off) ? 0 : f.off));
        if (Double.isNaN(f.on) && Double.isNaN(f.off)) line(c, "Not enough comparable intervals yet (" + String.format(Locale.US, "%.1f", r.hours) + " h observed).", Ui.DIM);
        if (!Double.isNaN(f.on)) Ui.bar(this, c, "Screen on", String.format(Locale.US, "%.1f %%/h", f.on), f.on / mx, Ui.WARN);
        if (!Double.isNaN(f.off)) Ui.bar(this, c, "Screen off (standby)", String.format(Locale.US, "%.2f %%/h", f.off), f.off / mx, Ui.ACC);
        if (!r.runs.isEmpty()) {
            c = card("Standby");
            SimpleDateFormat sf = new SimpleDateFormat("EEE HH:mm", Locale.getDefault());
            for (int i = r.runs.size() - 1, k = 0; i >= 0 && k < 6; i--, k++) { Insights.Run x = r.runs.get(i); Ui.row(this, c, sf.format(new Date(x.s0)) + " · " + Ui.dur(x.dtH), String.format(Locale.US, "−%.1f%%  (%.2f %%/h)", x.drop, x.rate), Ui.TXT); }
        }
        safe("month", () -> monthCard(r));
        List<Object[]> se = Extras.sessions(r.ivs);
        if (!se.isEmpty()) {
            c = card("Recent sessions"); SimpleDateFormat sf2 = new SimpleDateFormat("EEE HH:mm", Locale.getDefault());
            for (int i = se.size() - 1; i >= 0; i--) { Object[] o = se.get(i); Ui.row(this, c, sf2.format(new Date((Long) o[0])) + (o[3] == null ? "" : " · " + Usage.label(this, (String) o[3])), String.format(Locale.US, "%s · %.0f%%", Ui.dur((Double) o[1] / 60), (Double) o[2]), Ui.TXT); }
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
            sb.append(sb.length() > 0 ? " · " : "").append(Extras.stress(s)[1]);
            if (sb.length() > 0) small(c, sb.toString());
        }
        List<Object[]> chs = Extras.chargers(Db.get(this).sessions(t1 - 90 * 86400000L, 1), u);
        if (!chs.isEmpty()) { c = card("Your chargers"); for (Object[] o : chs) Ui.row(this, c, (String) o[0], String.format(Locale.US, "+%.0f %%/h · %d charges%s", (Double) o[2], (Integer) o[1], Double.isNaN((Double) o[3]) ? "" : String.format(Locale.US, " · %.0f °C", (Double) o[3])), Ui.TXT); small(c, "Grouped by plug type and the peak current seen, a stand-in for adapter and cable."); }
        c = card("Capacity estimate");
        if (r.cap.n >= 2 && !Double.isNaN(r.cap.med)) {
            line(c, String.format(Locale.US, "≈ %.0f mAh", r.cap.med), Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
            if (!Double.isNaN(r.rated)) line(c, String.format(Locale.US, "About %.0f%% of the %.0f mAh rating", Math.min(100, r.cap.med / r.rated * 100), r.rated), Ui.TXT);
        } else line(c, "Needs a couple of longer charges, and a phone that reports its charge counter.", Ui.DIM);
        if (r.trend != null) line(c, String.format(Locale.US, "Trend: %+.1f%% per 30 days", r.trend.pctPer30d), Ui.TXT);
        line(c, String.format(Locale.US, "About %.1f full charge cycles in the last 30 days", r.cycles), Ui.TXT);
        if (Double.isNaN(r.rated)) Ui.btnIn(this, c, "Enter rated capacity (mAh)…", this::askRated);
    }
    void askLimit() {
        EditText e = new EditText(this); e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); e.setHint("e.g. 80 (anything from 30 to 100)");
        long cur = P.l(this, "remLvl", 0); if (cur > 0) e.setText(String.valueOf(cur));
        new AlertDialog.Builder(this).setTitle("Notify me when charging reaches…").setMessage("Batter can't stop charging; your phone's own limit does that. This tells you to unplug.").setView(e)
            .setPositiveButton("Save", (d, w) -> { try { long v = Long.parseLong(e.getText().toString().trim()); if (v >= 30 && v <= 100) P.put(this, "remLvl", v); } catch (Exception ignored) { } select(tab, true); })
            .setNeutralButton("Turn off", (d, w) -> { P.put(this, "remLvl", 0L); select(tab, true); }).setNegativeButton("Cancel", null).show();
    }
    void askRated() {
        EditText e = new EditText(this); e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); e.setHint("e.g. 5000");
        new AlertDialog.Builder(this).setTitle("Rated battery capacity (mAh)").setView(e).setPositiveButton("Save", (d, w) -> {
            try { P.put(this, "rated", Long.parseLong(e.getText().toString().trim())); } catch (Exception ignored) { } select(tab, true);
        }).setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------------------------ APPS
    void apps() {
        title("Apps", "Last 24 hours");
        if (!Usage.has(this)) { LinearLayout c = card("Usage access is off"); line(c, "Turn it on to see which apps you use.", Ui.TXT); Ui.btnIn(this, c, "Grant usage access", () -> open(Settings.ACTION_USAGE_ACCESS_SETTINGS, null)); return; }
        LinearLayout nc = card("Who wakes your screen");
        if (!Sys.listening(this)) { line(nc, "Optional: let Batter count notifications per app (the number only; it never reads what they say). Frequent ones keep waking the screen.", Ui.TXT); Ui.btnIn(this, nc, "Allow notification counts", () -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))); }
        else {
            Map<String, Long> m = Sys.parseCounts(P.s(this, "ntf")); if (m.isEmpty()) line(nc, "Counting from now. Check back later today.", Ui.DIM);
            Calendar d0 = Calendar.getInstance(); d0.set(Calendar.HOUR_OF_DAY, 0); d0.set(Calendar.MINUTE, 0); d0.set(Calendar.SECOND, 0); Map<String, Long> op = Usage.opens(this, d0.getTimeInMillis(), System.currentTimeMillis()); int k = 0, muted = 0;
            for (Map.Entry<String, Long> e : Sys.parseCounts(Sys.join(m)).entrySet()) {
                if (k++ >= 6) break; final String pk = e.getKey(); long n = e.getValue(), o = op.containsKey(pk) ? op.get(pk) : 0; boolean ignored = n >= 10 && n >= 5 * Math.max(1, o); if (ignored) muted++;
                LinearLayout rw = Ui.row(this, nc, Usage.label(this, pk), n + " notifications · opened " + o + (o == 1 ? " time" : " times"), ignored ? Ui.WARN : Ui.TXT);
                rw.setOnClickListener(v -> { try { startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pk)); } catch (Exception x) { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pk); } });
            }
            small(nc, muted > 0 ? "Orange: many notifications, almost never opened. Tap one to mute it." : "Tap an app to change its notifications.");
        }
        final LinearLayout dc = card("Unused but busy"); line(dc, "Looking…", Ui.DIM);
        bg(() -> Usage.dormant(this, 7), dl -> {
            dc.removeAllViews(); dc.addView(Ui.dtv(this, "Unused but busy", 20, Ui.TXT));
            if (dl.isEmpty()) { line(dc, "No app you have not opened for a week is moving data in the background.", Ui.DIM); return; }
            for (int i = 0; i < Math.min(6, dl.size()); i++) { final String pk = (String) dl.get(i)[0]; long dd = (Long) dl.get(i)[1], by = (Long) dl.get(i)[2];
                Ui.row(this, dc, Usage.label(this, pk), (dd < 0 ? "not opened in 45+ days" : "not opened in " + dd + " days") + " · " + (by >= 1_000_000_000L ? String.format(Locale.US, "%.1f GB", by / 1e9) : by / 1_000_000 + " MB") + " today", Ui.WARN).setOnClickListener(v -> open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pk)); }
            small(dc, "Tap one, then Battery, then Restricted, or uninstall it if you do not need it.");
        });
        hibCard();
        if (Extras.canDump(this)) {
            final LinearLayout pc = card("Per-app power and alarms"); line(pc, "Reading…", Ui.DIM);
            bg(() -> new Object[]{Sys.parsePower(Sys.dump("batterystats")), Sys.parseAlarms(Sys.dump("alarm"))}, o -> {
                pc.removeAllViews(); pc.addView(Ui.dtv(this, "Per-app power and alarms", 20, Ui.TXT));
                @SuppressWarnings("unchecked") List<Object[]> pw = (List<Object[]>) o[0], al = (List<Object[]>) o[1]; android.content.pm.PackageManager pm = getPackageManager();
                if (pw.isEmpty()) line(pc, "Your phone did not share per-app power. That is normal on some phones.", Ui.DIM);
                for (int i = 0; i < Math.min(6, pw.size()); i++) { String u = (String) pw.get(i)[0], nm = u; try { String[] pk = pm.getPackagesForUid(Sys.uid(u)); if (pk != null && pk.length > 0) nm = Usage.label(this, pk[0]); } catch (Exception ignored) { } Ui.row(this, pc, nm, String.format(Locale.US, "%.0f mAh", (Double) pw.get(i)[1]) + (pw.get(i).length > 2 && !((String) pw.get(i)[2]).isEmpty() ? " · " + pw.get(i)[2] : ""), Ui.TXT); }
                if (!al.isEmpty()) { small(pc, "Most alarm wake-ups since boot:"); for (int i = 0; i < Math.min(5, al.size()); i++) Ui.row(this, pc, Usage.label(this, (String) al.get(i)[0]), al.get(i)[1] + " wake-ups", Ui.TXT); }
                small(pc, "Experimental: parsed from `dumpsys`, whose format varies by phone.");
            });
        }
        final LinearLayout list = card(null); line(list, "Loading… Tap an app for its Force stop screen. Hold to hibernate it.", Ui.DIM);
        final Extras.Live live = Extras.loadLive(this);
        bg(() -> Usage.top24h(this, 30), l -> {
            list.removeAllViews(); if (l.isEmpty()) { line(list, "No app usage recorded yet.", Ui.DIM); return; }
            long max = 1, maxN = 1; for (Object[] x : l) { max = Math.max(max, Math.max((Long) x[1], (Long) x[2])); maxN = Math.max(maxN, (Long) x[3]); }
            for (Object[] x : l) {
                final String pkg = (String) x[0]; long fg = (Long) x[1], bgd = (Long) x[2], net = (Long) x[3];
                LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
                Double ar = live.app.get(pkg); double est = ar == null ? 0 : ar * fg / 3.6e6;
                box.addView(Ui.tv(this, Usage.label(this, pkg) + (est >= 1 ? String.format(Locale.US, "  ≈ %.0f%% of battery", est) : ""), 15, Ui.TXT, true));
                thinBar(box, "In front", fg, max, Ui.ACC); if (Build.VERSION.SDK_INT >= 29) thinBar(box, "Background", bgd, max, Ui.BLUE);
                thinBar(box, "Data, unseen", net, maxN, Ui.WARN, net < 1_000_000 ? "–" : net >= 1_000_000_000L ? String.format(Locale.US, "%.1f GB", net / 1e9) : net / 1_000_000 + " MB");
                box.setOnClickListener(v -> open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg));
                box.setOnLongClickListener(v -> { boolean on = Hibernate.toggle(this, pkg); Toast.makeText(this, Usage.label(this, pkg) + (on ? " added to hibernate" : " removed from hibernate"), Toast.LENGTH_SHORT).show(); select(1, true); return true; }); list.addView(box);
            }
        });
    }
    /** Plain-English checkup: health, heat, tracking coverage, and one thing to do. Also the charge log. */
    void checkup(Insights.Report r) {
        Sys.Health h = Sys.health(this); double hp = h.pct();
        List<Db.Ev> gp = new ArrayList<>(); double cov = Db.get(this).coverage(System.currentTimeMillis(), 7, gp);
        int hot = 0; for (String x : P.s(this, "heatlog").split(";")) if (x.length() > 0) hot++;
        String tip = hot >= 10 ? "Heat is your biggest risk. Check the hot-moment causes under Insights." : !Double.isNaN(hp) && hp < 80 ? "Capacity is below 80%. Expect shorter days; avoid charging to 100% and heat." : cov < 0.9 ? "Batter missed data. Allow unrestricted battery use so estimates stay accurate." : "Nothing to fix. Avoid long stays at 100% and keep it cool.";
        LinearLayout c = fold("Battery checkup", (Double.isNaN(hp) ? "" : String.format(Locale.US, "%.0f%% health · ", hp)) + hot + " hot moments");
        if (!Double.isNaN(hp)) Ui.row(this, c, "Health", String.format(Locale.US, "%.0f%% of design", hp), hp < 80 ? Ui.WARN : Ui.TXT);
        Ui.row(this, c, "Hot moments logged", String.valueOf(hot), hot >= 10 ? Ui.WARN : Ui.TXT);
        Ui.row(this, c, "Tracked, last 7 days", String.format(Locale.US, "%.0f%%", cov * 100), cov < 0.9 ? Ui.WARN : Ui.TXT);
        line(c, tip, Ui.TXT);
        List<Db.Sess> cs = Db.get(this).sessions(System.currentTimeMillis() - 30 * 86400000L, 1); java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("d MMM HH:mm", Locale.getDefault());
        if (!cs.isEmpty()) small(c, "Charging log, newest first:");
        for (int i = cs.size() - 1, k = 0; i >= 0 && k < 10; i--, k++) { Db.Sess x = cs.get(i); if (x.t1 <= x.t0) { k--; continue; }
            Ui.row(this, c, f.format(new Date(x.t0)), String.format(Locale.US, "%.0f→%.0f%% · %s%s", x.l0, x.l1, Ui.dur((x.t1 - x.t0) / 3.6e6), x.tmax != Db.NA ? String.format(Locale.US, " · %.0f °C", x.tmax / 10.0) : ""), Ui.TXT); }
    }
    boolean popped;
    /** Asks once per app open (and not again for a day after "Later") when a newer GitHub release is known. */
    void updatePopup() {
        String[] u = P.s(this, "upd").split("\\|"); if (u.length != 2 || popped || isFinishing()) return;
        try { if (!Updater.newer(u[0], getPackageManager().getPackageInfo(getPackageName(), 0).versionName)) return; } catch (Exception e) { return; }
        if (System.currentTimeMillis() - P.l(this, "updSnooze", 0) < 86400000L) return;
        popped = true; final String url = u[1];
        new AlertDialog.Builder(this).setTitle("Update available").setMessage("Batter " + u[0].replaceAll("^v", "") + " is out. Update now? Android will ask you to confirm, and your data stays.")
            .setPositiveButton("Update", (d, w) -> { Toast.makeText(this, "Downloading…", Toast.LENGTH_SHORT).show(); bg(() -> Updater.install(this, url), err -> { if (err != null) Toast.makeText(this, "Update failed: " + err, Toast.LENGTH_LONG).show(); }); })
            .setNegativeButton("Later", (d, w) -> P.put(this, "updSnooze", System.currentTimeMillis())).show();
    }
    void updateCard() {
        String[] u = P.s(this, "upd").split("\\|"); final boolean on = P.b(this, "updCheck", true);
        LinearLayout c = fold("Updates", u.length == 2 ? u[0] + " available" : on ? "Checks GitHub daily" : "Check is off");
        if (u.length == 2) {
            final String url = u[1]; line(c, "A newer version is on GitHub: " + u[0], Ui.TXT);
            Ui.btnIn(this, c, "Download and install", () -> { Toast.makeText(this, "Downloading…", Toast.LENGTH_SHORT).show(); bg(() -> Updater.install(this, url), err -> { if (err != null) Toast.makeText(this, "Update failed: " + err, Toast.LENGTH_LONG).show(); }); });
            small(c, "Android asks you to confirm. The first time it also asks you to allow installs from Batter.");
        }
        Ui.btnIn(this, c, "Check for updates daily: " + (on ? "on" : "off"), () -> { P.put(this, "updCheck", !on); select(4, true); });
        Ui.btnIn(this, c, "Check now", () -> { P.put(this, "updT", 0L); bg(() -> { Updater.maybe(this); return 0; }, x -> select(4, true)); });
        small(c, "Only a request to GitHub's public release page, nothing about you. Updates keep your data because they are signed the same way.");
    }
    void profileFold() {
        final long lim = P.l(this, "profLvl", 0), from = P.l(this, "profFrom", -1), to = P.l(this, "profTo", -1); final boolean can = Profile.can(this);
        LinearLayout c = fold("Power saver profile", !can ? "Needs one-time setup" : lim <= 0 && from < 0 ? "Off" : (lim > 0 ? "≤ " + lim + "%" : "") + (lim > 0 && from >= 0 ? " · " : "") + (from >= 0 ? String.format(Locale.US, "%02d:00–%02d:00", from, to) : ""));
        if (!can) {
            line(c, "For Power saver: Android only lets Batter switch it after a one-time permission from a computer. Connect the phone with USB debugging on and run:", Ui.TXT); small(c, Profile.ADB);
            Ui.btnIn(this, c, "Copy the command", () -> { ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("adb", Profile.ADB)); Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show(); });
        }
        final long[] lv = {0, 15, 20, 30, 40}, st = {-1, 22, 23, 0, 1}, en = {-1, 6, 7, 8};
        Ui.btnIn(this, c, "Turn on at low battery: " + (lim <= 0 ? "off" : "≤ " + lim + "%") + " · change", () -> { int i = 0; for (int k = 0; k < lv.length; k++) if (lv[k] == lim) i = k; P.put(this, "profLvl", lv[(i + 1) % lv.length]); select(4, true); });
        Ui.btnIn(this, c, "Night window start: " + (from < 0 ? "off" : String.format(Locale.US, "%02d:00", from)) + " · change", () -> { int i = 0; for (int k = 0; k < st.length; k++) if (st[k] == from) i = k; long n = st[(i + 1) % st.length]; P.put(this, "profFrom", n); if (n >= 0 && to < 0) P.put(this, "profTo", 7L); select(4, true); });
        if (from >= 0) Ui.btnIn(this, c, "Night window end: " + String.format(Locale.US, "%02d:00", to) + " · change", () -> { int i = 0; for (int k = 0; k < en.length; k++) if (en[k] == to) i = k; P.put(this, "profTo", en[(i + 1) % en.length < 1 ? 1 : (i + 1) % en.length]); select(4, true); });
        if (!Profile.canSys(this)) Ui.btnIn(this, c, "Allow changing brightness and refresh rate", () -> startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName()))));
        else {
            final long br = P.l(this, "profBr", 0); final boolean hz = P.b(this, "profHz", false); final long[] bo = {0, 20, 30, 50};
            Ui.btnIn(this, c, "Cap brightness at: " + (br <= 0 ? "off" : br + "%") + " · change", () -> { int i = 0; for (int k = 0; k < bo.length; k++) if (bo[k] == br) i = k; P.put(this, "profBr", bo[(i + 1) % bo.length]); select(4, true); });
            Ui.btnIn(this, c, "Lock refresh rate to 60 Hz: " + (hz ? "on" : "off"), () -> { P.put(this, "profHz", !hz); select(4, true); });
            small(c, "Brightness only changes if it is on manual (adaptive brightness ignores it) and only lowers it; Batter restores your level after. The 60 Hz setting works on phones that use the standard Android refresh-rate setting; Samsung and some others ignore it.");
        }
        small(c, "Checked each time Batter samples (every 15 to 60 min), so a window can start late. Batter only turns Power saver off again if it turned it on, and never while charging.");
    }
    void hibCard() {
        LinearLayout c = card("Hibernate"); List<String> l = Hibernate.list(this);
        if (l.isEmpty()) { line(c, "Hold an app in the list below to hibernate it: Batter ends its background activity while the screen is off.", Ui.TXT); return; }
        StringBuilder b = new StringBuilder(); for (String p : l) b.append(b.length() > 0 ? ", " : "").append(Usage.label(this, p)); line(c, b.toString(), Ui.TXT);
        final boolean au = P.b(this, "hibAuto", false);
        Ui.btnIn(this, c, "Hibernate when screen is off: " + (au ? "on" : "off"), () -> { P.put(this, "hibAuto", !au); select(1, true); });
        Ui.btnIn(this, c, "Hibernate now", () -> Toast.makeText(this, Hibernate.kill(this) + " apps asked to stop in the background", Toast.LENGTH_SHORT).show());
        if (HibService.enabled(this)) Ui.btnIn(this, c, "Force stop all now", () -> { if (!Hibernate.forceAll(this)) Toast.makeText(this, "Nothing to stop", Toast.LENGTH_SHORT).show(); });
        else Ui.btnIn(this, c, "Enable true Force stop (accessibility)", () -> open(Settings.ACTION_ACCESSIBILITY_SETTINGS, null));
        small(c, "Hibernate ends background processes; an app can restart on its own alarms or pushes. Force stop blocks that until you open the app. It needs the accessibility service, taps only on App info screens, and works with English Settings only.");
    }
    void budgetCard(Insights.Report r) {
        long bh = Insights.budgetHour(this, r); if (bh < 0 || r.last == null || r.last.plug != 0) return;
        Calendar c0 = Calendar.getInstance(); double nowH = c0.get(Calendar.HOUR_OF_DAY) + c0.get(Calendar.MINUTE) / 60.0, dh = bh - nowH; if (dh <= 0.25) dh += 24;
        Insights.Plan p = Insights.plan2(r, dh, 1); if (p == null) return;
        LinearLayout c = card(String.format(Locale.US, "Make it to %02d:00", bh));
        line(c, String.format(Locale.US, "Expect about %.0f%% then (%.0f–%.0f%%).", p.mid, p.lo, p.hi), Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
        double perMin = (r.fit.on - r.fit.off) / 60;
        if (p.mid < 10 && perMin > 0.01) line(c, String.format(Locale.US, "That's low. About %.0f fewer minutes of screen before then keeps you above 10%%.", Math.ceil((10 - p.mid) / perMin)), Ui.WARN);
        else if (p.lo < 10 && perMin > 0.01) line(c, "Probably fine, but a heavy stretch could push you under 10%.", Ui.TXT);
        else line(c, String.format(Locale.US, "On track, about %.0f points spare over 10%%.", p.mid - 10), Ui.ACC);
    }
    void monthCard(Insights.Report r) {
        if (r.days.size() < 3 || Double.isNaN(r.fit.on) || Double.isNaN(r.fit.off)) return;
        LinearLayout c = card("Last 5 weeks"); Calendar cal = Calendar.getInstance(); cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
        Map<Long, double[]> by = new HashMap<>(); for (double[] d : r.days) by.put((long) d[0], d);
        cal.add(Calendar.DAY_OF_YEAR, -34);
        for (int row = 0; row < 5; row++) {
            LinearLayout rw = new LinearLayout(this);
            for (int col = 0; col < 7; col++) {
                double[] d = by.get(cal.getTimeInMillis()); int colr = Ui.CHIP;
                if (d != null) { double ex = d[2] * r.fit.on + (d[1] - d[2]) * r.fit.off, q = d[3] / Math.max(0.5, ex); colr = q > 1.25 ? Ui.BAD : q < 0.8 ? Ui.ACC : Ui.BLUE; }
                TextView t = Ui.tv(this, String.valueOf(cal.get(Calendar.DAY_OF_MONTH)), 11, d == null ? Ui.DIM : 0xFF0E1620, false); t.setGravity(Gravity.CENTER); t.setBackground(Ui.round(colr, 5, this));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 34), 1f); lp.setMargins(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2)); rw.addView(t, lp);
                cal.add(Calendar.DAY_OF_YEAR, 1);
            }
            c.addView(rw);
        }
        small(c, "Red: drained more than your usual for that much screen time. Green: less. Blue: as expected. Grey: not enough data.");
    }
    void moreCards(Insights.Report r) {
        Extras.Dwell d = r.dw7, m = r.dw30;
        double[] ds = Extras.dsStats(P.s(this, "ds"), System.currentTimeMillis(), 7);
        if (ds != null) { LinearLayout c = card("Deep sleep"); line(c, String.format(Locale.US, "Asleep %.0f%% of the last 7 days on battery (%.0f h watched).", ds[1] * 100, ds[0]), Ui.TXT);
            if (ds[2] >= 6 && !Double.isNaN(ds[3])) line(c, String.format(Locale.US, "With the screen off: asleep %.0f%% of the time.%s", ds[3] * 100, ds[3] < 0.85 ? " Something keeps waking the phone. Check the standby and apps cards." : ""), ds[3] < 0.85 ? Ui.WARN : Ui.ACC); }
        List<Object[]> wl = Extras.wlTop(P.s(this, "wlc"), 5);
        if (!wl.isEmpty()) { LinearLayout c = card("Wake locks (screen off)"); for (Object[] o : wl) { String[] f = ((String) o[0]).split("\\|", 2); Ui.row(this, c, f[0].equals("android") ? "Android system" : Usage.label(this, f[0]), String.format(Locale.US, "%s · held in %.0f%% of checks", f.length > 1 ? f[1] : "", 100 * (Double) o[1]), Ui.TXT); } small(c, "Sampled every 10 minutes while the screen is off. A sample, not a total."); }
        String cmp = Extras.compare(r.days); if (cmp != null) line(card("Versus last week"), cmp, Ui.TXT);
        if (r.sig != null) { LinearLayout c = card("Signal strength"); line(c, String.format(Locale.US, "Screen-off drain: %.2f %%/h on weak signal (%.0f h) vs %.2f %%/h on good signal (%.0f h).", r.sig[0], r.sig[2], r.sig[1], r.sig[3]), Ui.TXT); small(c, "Experimental and observational. Weak signal makes the radio work harder, but other things differ between those hours too."); }
        List<Object[]> hw = Extras.heatWhy(P.s(this, "heatlog"), p -> Usage.label(this, p));
        if (hw != null) { LinearLayout c = card("What heats your phone"); int tot = 0; for (Object[] o : hw) tot += (Integer) o[1]; for (int i = 0; i < hw.size() && i < 4; i++) Ui.row(this, c, (String) hw.get(i)[0], String.format(Locale.US, "%.0f%% of %d hot moments", 100.0 * (Integer) hw.get(i)[1] / tot, tot), Ui.TXT); small(c, "Moments at 40 °C or more, logged at most every 20 minutes."); }
        if (r.mot != null) { LinearLayout c = card("Carried vs still"); line(c, String.format(Locale.US, "Screen-off drain: %.2f %%/h while carried (%.0f h) vs %.2f %%/h while still (%.0f h).", r.mot[0], r.mot[2], r.mot[1], r.mot[3]), Ui.TXT); small(c, "Experimental: the phone checks movement for under a second at some screen-off samples. A pattern, not proof."); }
        if (d != null && !Double.isNaN(d.score())) {
            LinearLayout c = card("Battery care"); line(c, String.format(Locale.US, "%.0f / 100 this week", d.score()), Ui.TXT).setTypeface(null, android.graphics.Typeface.BOLD);
            if (d.hLow / d.hours > 0.005) line(c, String.format(Locale.US, "%.1f h under 20%% (deep discharge wears the cell)", d.hLow), Ui.TXT);
            if (d.hHigh / d.hours > 0.02) line(c, String.format(Locale.US, "%.1f h above 90%% (sitting full is hard on it)", d.hHigh), Ui.TXT);
            if (d.hHot / d.hours > 0.005) line(c, String.format(Locale.US, "%.1f h above 40 °C", d.hHot), Ui.TXT);
            if (d.score() >= 95) line(c, "Nothing costing you points.", Ui.ACC);
            if (r.streak >= 2) line(c, r.streak + " good days in a row (no deep discharge, long full, or heat).", Ui.ACC);
            long rc = P.l(this, "recalT", 0);
            if (rc == 1) line(c, "Recalibration: use the phone down to 5%, then charge to 100% without unplugging.", Ui.WARN);
            else if (rc == 2) line(c, "Recalibration: now charge to 100% without unplugging.", Ui.WARN);
            if (rc != 0) Ui.btnIn(this, c, "Cancel recalibration", () -> { P.put(this, "recalT", 0L); select(3, true); });
            if (m != null && m.gaugeJumps >= 2) line(c, "The percentage jumped by 5+ points within 15 minutes " + m.gaugeJumps + " times this month. That usually means the battery gauge is out of calibration. One full discharge to 0 and an uninterrupted full charge often fixes it.", Ui.WARN);
            if (m != null && m.gaugeJumps >= 2 && P.l(this, "recalT", 0) == 0) Ui.btnIn(this, c, "Guided recalibration", () -> { P.put(this, "recalT", 1L); Toast.makeText(this, "Use the phone down to 5%, then charge to 100% without unplugging. Batter will tell you each step.", Toast.LENGTH_LONG).show(); select(3, true); });
        }
        if (m != null && m.hours >= 12 && !Double.isNaN(m.hottest) && m.hottest >= 38) {
            LinearLayout c = card("Heat"); line(c, String.format(Locale.US, "Hottest: %.1f °C on %s", m.hottest, new SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(new Date(m.hottestAt))), Ui.TXT);
            line(c, String.format(Locale.US, "%.1f h above 40 °C in 30 days, %.1f h of it while charging.", m.hHot, m.hHotCharging), Ui.TXT);
        }
        if (m != null && m.kwh > 0.05 && m.spanDays >= 3) { LinearLayout c = card("Charging energy"); line(c, String.format(Locale.US, "About %.1f kWh in %.0f days, roughly %.0f kWh a year from the wall.", m.kwh, m.spanDays, m.kwh * 365 / m.spanDays), Ui.TXT); }
        Extras.Types t = r.types;
        if (t != null) {
            LinearLayout c = card("Your days");
            Ui.row(this, c, String.format(Locale.US, "Light days (%.0f%%)", t.lightShare * 100), String.format(Locale.US, "%.1f h screen · %.0f%% drain", t.on[0], t.drain[0]), Ui.TXT);
            Ui.row(this, c, String.format(Locale.US, "Heavy days (%.0f%%)", (1 - t.lightShare) * 100), String.format(Locale.US, "%.1f h screen · %.0f%% drain", t.on[1], t.drain[1]), Ui.TXT);
        }
        for (Extras.Nat n : r.nat) {
            LinearLayout c = card("Your settings: " + n.key);
            line(c, String.format(Locale.US, "Screen-on drain was %.1f %%/h %s with it %s than %s (%d vs %d days).", Math.abs(n.effect), n.effect > 0 ? "higher" : "lower", n.a, n.b, n.daysA, n.daysB), Ui.TXT);
            line(c, n.p < 0.05 ? "Probably a real difference." : "Not clear yet.", n.p < 0.05 ? Ui.ACC : Ui.DIM);
            for (String[] x : Trial.PRESETS) if (Trial.load(this) == null && (x[0].equals("dark") && n.key.equals("dark mode") || x[0].equals("saver") && n.key.equals("battery saver") || x[0].equals("hz") && n.key.equals("refresh rate")))
                Ui.btnIn(this, c, "Test it properly (12 days)", () -> { Trial.start(this, x[0], x[1], x[2], null, 6); Toast.makeText(this, "Started. Check the Now tab each morning.", Toast.LENGTH_LONG).show(); select(0, true); });
            small(c, "From your own changes, not a controlled test. Use an experiment for proof.");
        }
        tripCard(r);
        if (Usage.has(this)) {
            final LinearLayout q = card("Quick glances"); line(q, "Loading…", Ui.DIM);
            bg(() -> Usage.quickWakes(this, System.currentTimeMillis() - 86400000L, System.currentTimeMillis()), w -> {
                q.removeAllViews(); if (w[0] < 10) { ((android.view.ViewGroup) q.getParent()).removeView(q); return; }
                line(q, String.format(Locale.US, "The screen lit for under 8 seconds %d times in the last 24 hours (%.1f min in total).", w[0], w[1] / 60000.0), Ui.TXT);
                small(q, "Mostly checking notifications. Each one is cheap; the habit is what adds up.");
            });
        }
        LinearLayout c = card("Battery report"); line(c, "A plain-text summary of capacity, wear and heat, for example to show a buyer.", Ui.TXT);
        Ui.btnIn(this, c, "Share report", () -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Insights.summary(r)), "Share battery report")));
        Ui.btnIn(this, c, "Share weekly card (image)", () -> bg(() -> { try { return ShareCard.make(this, r); } catch (Exception e) { return null; } }, u -> {
            if (u == null) { Toast.makeText(this, "Could not draw the card", Toast.LENGTH_SHORT).show(); return; }
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share weekly card"));
        }));
    }
    /** Three quick targets (a few hours ahead): expected level, the chance of staying above 10%, and the screen cut needed when short. */
    void makeItCard(Insights.Report r) {
        if (r.last == null || r.last.plug != 0 || Insights.budgetHour(this, r) >= 0) return; Calendar c0 = Calendar.getInstance(); double nowH = c0.get(Calendar.HOUR_OF_DAY) + c0.get(Calendar.MINUTE) / 60.0;
        LinearLayout c = null; double perMin = (r.fit.on - r.fit.off) / 60;
        for (int add : new int[]{3, 6, 10}) {
            int tgt = (int) Math.ceil(nowH) + add; double dh = tgt - nowH; Insights.Plan p = Insights.plan2(r, dh, 1); if (p == null) return; if (c == null) c = card("Can I make it?");
            double ch = r.chance(dh); String chs = Double.isNaN(ch) ? "" : String.format(Locale.US, "%.0f%% chance of staying above 10%%", 100 * ch);
            String cut = p.mid < 10 && perMin > 0.01 ? String.format(Locale.US, "cut ~%.0f min of screen", Math.ceil((10 - p.mid) / perMin)) : "";
            int col = p.mid < 10 ? Ui.WARN : p.lo < 10 ? Ui.TXT : Ui.ACC;
            Ui.row(this, c, String.format(Locale.US, "Until %02d:00", tgt % 24), String.format(Locale.US, "≈ %.0f%%", p.mid), col);
            String sub = chs + (chs.isEmpty() || cut.isEmpty() ? "" : " · ") + cut; if (!sub.isEmpty()) small(c, sub).setPadding(0, 0, 0, Ui.dp(this, 10));
        }
    }
    void tripCard(Insights.Report r) {
        if (r.last == null || r.last.plug != 0) return;
        final int[] hs = {4, 8, 12, 16, 24}; final long ti = P.l(this, "tripH", 1), tu = P.l(this, "tripU", 1); final String[] un = {"light", "normal", "heavy"}; final double[] sc = {0.6, 1, 1.5};
        Insights.Plan p = Insights.plan2(r, hs[(int) ti], sc[(int) tu]); if (p == null) return;
        LinearLayout c = card("Trip check");
        line(c, String.format(Locale.US, "Away %d h, %s use: about %.0f%% left (%.0f–%.0f%%).", hs[(int) ti], un[(int) tu], p.mid, p.lo, p.hi), p.lo < 10 ? Ui.WARN : Ui.TXT);
        Ui.btnIn(this, c, "Away: " + hs[(int) ti] + " h", () -> { P.put(this, "tripH", (ti + 1) % hs.length); select(3, true); });
        Ui.btnIn(this, c, "Use: " + un[(int) tu], () -> { P.put(this, "tripU", (tu + 1) % 3); select(3, true); });
    }
    void forecastCard(Insights.Report r) {
        Insights.Backtest b = r.back; if (b == null || b.log.size() < 5) return;
        LinearLayout c = card("Forecast record");
        int n = b.log.size(); double abs = 0; for (double[] x : b.log) abs += Math.abs(x[2] - x[1]) / Math.max(0.1, x[1]) / n;
        line(c, String.format(Locale.US, "%d forecasts of \"time to lose 15%%\" checked against what happened. Typical miss: %.0f%%.", n, abs * 100), Ui.TXT);
        if (!Double.isNaN(b.cover)) line(c, String.format(Locale.US, "The stated range held the real answer %.0f%% of the time (aimed at 80%%).", b.cover * 100), Ui.TXT);
        if (!Double.isNaN(b.errEarly) && n >= 12) line(c, String.format(Locale.US, "Miss size: %.0f%% in the first half, %.0f%% in the second. %s", b.errEarly * 100, b.errLate * 100, b.errLate < b.errEarly ? "It is learning from its own misses." : "No improvement yet."), Ui.TXT);
        if (!Double.isNaN(b.gain)) small(c, String.format(Locale.US, "Self-tuned on your history: model memory %.0f days, error-band memory %s, correction gain %.2f, band growth with horizon ^%.2f.", r.hl, b.half > 1e6 ? "all" : String.format(Locale.US, "%.0f forecasts", b.half), b.gain, b.gam));
        if (Math.abs(b.learnB) >= 0.03) line(c, String.format(Locale.US, "Current self-correction: forecasts nudged %+.0f%%.", b.learnB * 100), Ui.TXT);
        java.text.DateFormat f = new java.text.SimpleDateFormat("EEE HH:mm", Locale.getDefault());
        for (int i = n - 1; i >= Math.max(0, n - 5); i--) { double[] x = b.log.get(i); Ui.row(this, c, f.format(new java.util.Date((long) x[0])), String.format(Locale.US, "said %s, was %s %s", Ui.dur(x[1]), Ui.dur(x[2]), x[3] == 1 ? "✓" : ""), Ui.TXT); }
    }
    void nightCard(Insights.Report r) {
        Insights.Night n = r.night; if (n == null) return;
        LinearLayout c = card("Last night");
        line(c, String.format(Locale.US, "Screen off for %s: lost %.0f%% (%.2f %%/h).", Ui.dur(n.hours), n.drop, n.rate), Ui.TXT);
        if (!Double.isNaN(n.usual)) {
            double d = n.rate / Math.max(0.05, n.usual);
            line(c, String.format(Locale.US, "Your usual night is %.2f %%/h. %s", n.usual, d > 1.5 ? "Higher than usual, so something ran overnight." : d < 0.67 ? "Quieter than usual." : "A normal night."), d > 1.5 ? Ui.WARN : Ui.TXT);
        }
    }
    void thinBar(LinearLayout c, String label, long ms, long max, int col) { thinBar(c, label, ms, max, col, ms < 60000 ? "–" : ms >= 3600000 ? ms / 3600000 + " h " + (ms / 60000 % 60) + " min" : ms / 60000 + " min"); }
    void thinBar(LinearLayout c, String label, long ms, long max, int col, String text) {
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(Ui.tv(this, label, 11, Ui.DIM, false), new LinearLayout.LayoutParams(Ui.dp(this, 70), -2));
        LinearLayout track = new LinearLayout(this); track.setBackground(Ui.round(Ui.CHIP, 4, this)); float f = (float) Math.min(1, ms / (double) max);
        View fill = new View(this); fill.setBackground(Ui.round(col, 4, this)); track.addView(fill, new LinearLayout.LayoutParams(0, -1, Math.max(0.001f, f))); track.addView(new View(this), new LinearLayout.LayoutParams(0, -1, Math.max(0.001f, 1 - f)));
        r.addView(track, new LinearLayout.LayoutParams(0, Ui.dp(this, 7), 1f));
        TextView t = Ui.tv(this, text, 11, Ui.DIM, false); t.setGravity(Gravity.END); r.addView(t, new LinearLayout.LayoutParams(Ui.dp(this, 70), -2));
        c.addView(r, Ui.lp(this, -1, -2, 5));
    }

    // ------------------------------------------------------------------ INSIGHTS
    void insights() {
        title("Insights", null);
        final LinearLayout ph = card("Loading"); line(ph, "Analysing…", Ui.DIM);
        report(r -> { content.removeView(ph); fillInsights(r); });
    }
    void fillInsights(Insights.Report r) {
        safe("status", () -> {
            LinearLayout c = card("Status"); boolean any = false;
            if (r.anom != null && r.anom.state != null) { line(c, r.anom.state, r.anom.flag ? Ui.WARN : Ui.TXT); any = true; }
            if (r.postUpdate != null) { line(c, r.postUpdate, Ui.TXT); any = true; }
            if (r.cp != null && r.cpRuns > 0) { line(c, String.format(Locale.US, "Your standby drain probably changed from %.2f to %.2f %%/h about %d runs ago.", r.cpBefore, r.cpAfter, r.cpRuns), Ui.WARN); any = true;
                if (!r.cpCause.isEmpty()) { line(c, "Around then: " + android.text.TextUtils.join(", ", r.cpCause) + ". That's a lead, not proof. A Batter experiment can test it.", Ui.TXT); } }
            if (r.back != null) { line(c, String.format(Locale.US, "Forecasts have been off by about %.1f battery points over the last %d windows.", r.back.mae3, r.back.n), Ui.TXT); any = true; }
            if (!any) line(c, "Nothing unusual. Insights fill in as Batter learns.", Ui.TXT);
        });
        safe("forecasts", () -> forecastCard(r));
        safe("more", () -> moreCards(r));
        safe("what-if", () -> whatIfCard(r));
        safe("health", () -> healthCard(r));
        safe("context", () -> contextCard(r));
        safe("brightness", () -> { Insights.Bright br = r.bright;
            if (br != null && br.ok) { LinearLayout c = card("Brightness"); line(c, String.format(Locale.US, "Full brightness costs about %.1f %%/h more than dim.", br.hi), Ui.TXT);
                if (br.savePerH > 0.2) line(c, String.format(Locale.US, "You usually run at about %.0f%%. Dropping to 30%% saves around %.1f %%/h.", br.med * 100, br.savePerH), Ui.TXT); } });
        safe("resistance", () -> { if (r.res != null && r.res.n >= 5) { LinearLayout c = card("Internal resistance"); line(c, String.format(Locale.US, "≈ %.0f mΩ", r.res.mOhm), Ui.TXT);
            if (!Double.isNaN(r.res.trend30)) line(c, String.format(Locale.US, "%+.0f mΩ per 30 days", r.res.trend30), Ui.TXT); } });
        safe("thermal", () -> { if (r.therm != null && !Double.isNaN(r.therm.tau)) { LinearLayout c = card("Heat");
            if (r.therm.hasGain && !Double.isNaN(r.chargeW) && r.last != null && r.last.temp != Db.NA) { double t60 = Insights.chargeHeat(r.therm, r.chargeW, r.last.temp / 10.0, 60), tEq = Insights.chargeHeat(r.therm, r.chargeW, r.last.temp / 10.0, 1e6);
                line(c, String.format(Locale.US, "Charging at your usual %.0f W warms the battery to about %.0f °C%s", r.chargeW, tEq, tEq >= 40 ? ". That is hot: charge with the screen off, out of a case or sun, or on a lower-power charger." : "."), tEq >= 40 ? Ui.WARN : Ui.TXT); }
            else line(c, String.format(Locale.US, "Cools or warms with a time constant of about %.0f min.", r.therm.tau), Ui.TXT); } });
        safe("experiments", () -> { trialsCard(r); });
        safe("recommendations", () -> {
            if (r.recs.isEmpty()) { LinearLayout c = card("Recommendations"); line(c, "Nothing needs attention right now.", Ui.TXT); }
            for (Insights.Rec x : r.recs) recCard(x, r);
            if (!r.outcomes.isEmpty()) { LinearLayout c = card("Results of changes you made"); for (String s : r.outcomes) line(c, s, Ui.TXT); }
        });
        safe("events", () -> {
            List<Db.Ev> ev = Db.get(this).events(System.currentTimeMillis() - 14 * 86400000L, null, 10); if (ev.isEmpty()) return;
            LinearLayout c = card("Recent events"); SimpleDateFormat sf = new SimpleDateFormat("d MMM HH:mm", Locale.getDefault());
            for (Db.Ev e : ev) small(c, sf.format(new Date(e.t)) + " · " + (e.type.equals("gap") ? "Gap · " : e.type.equals("os") ? "Update · " : e.type.equals("alert") ? "Alert · " : e.type.equals("error") ? "Error · " : "Diagnostic · ") + (e.type.equals("diag") ? Ui.dur(e.dur / 3.6e6) : e.info == null ? "" : e.info));
        });
    }
    void recCard(Insights.Rec x, Insights.Report r) {
        LinearLayout c = card("Recommendation");
        line(c, x.title, Ui.WARN).setTypeface(null, android.graphics.Typeface.BOLD);
        line(c, "What we saw: " + x.evidence, Ui.TXT); line(c, "Before acting: " + x.risk, Ui.DIM);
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
        title("Settings", null);
        final LinearLayout ph = card("Loading"); line(ph, "Reading…", Ui.DIM);
        report(r -> { content.removeView(ph); fillDevice(r); });
    }
    String yn(boolean b) { return b ? "available" : "not reported"; }
    void fillDevice(Insights.Report r) {
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); BatteryManager bm = getSystemService(BatteryManager.class); Units u = new Units(this);
        long now = System.currentTimeMillis(); PowerManager pm = getSystemService(PowerManager.class); final boolean rel = P.b(this, "reliable", false);
        boolean restricted = Build.VERSION.SDK_INT >= 28 && getSystemService(ActivityManager.class).isBackgroundRestricted();

        LinearLayout c = card("Settings");
        Ui.btnIn(this, c, "Sampling interval: " + P.l(this, "base", 30) + " min", () -> { long cur = P.l(this, "base", 30); P.put(this, "base", cur == 15 ? 30 : cur == 30 ? 60 : 15); Collector.IO.execute(() -> SampleJob.schedule(this, Collector.nextMinutes(this), true)); select(4, true); });
        final boolean al = P.b(this, "alerts", true), sf = P.b(this, "suff", true);
        Ui.btnIn(this, c, "Drain alerts: " + (al ? "on" : "off"), () -> { P.put(this, "alerts", !al); select(4, true); });
        Ui.btnIn(this, c, "“You can unplug now” tips: " + (sf ? "on" : "off"), () -> { P.put(this, "suff", !sf); select(4, true); });
        Ui.btnIn(this, c, "Rated capacity: " + (Double.isNaN(r.rated) ? "not set" : String.format(Locale.US, "%.0f mAh", r.rated)) + " · change", this::askRated);
        final int[] bo = {-1, -2, 20, 22, 23, 0}; final long bh = P.l(this, "budgetH", -1), bhr = Insights.budgetHour(this, r);
        Ui.btnIn(this, c, "Battery budget: " + (bh == -2 ? (bhr < 0 ? "auto (still learning your bedtime)" : String.format(Locale.US, "auto, last until %02d:00", bhr)) : bh < 0 ? "off" : String.format(Locale.US, "last until %02d:00", bh)) + " · change", () -> { int i = 0; for (int k = 0; k < bo.length; k++) if (bo[k] == bh) i = k; P.put(this, "budgetH", (long) bo[(i + 1) % bo.length]); select(4, true); });
        final long rl = P.l(this, "remLvl", 0);
        Ui.btnIn(this, c, "Charge limit alert: " + (rl <= 0 ? "off" : "at " + rl + "%") + " · change", this::askLimit);
        if (rl > 0) { final boolean ld = P.b(this, "chgLoud", false); Ui.btnIn(this, c, "Alert style: " + (ld ? "loud alarm" : "quiet notification"), () -> { P.put(this, "chgLoud", !ld); select(4, true); }); }
        Ui.btnIn(this, c, "Reliable mode: " + (rel ? "on" : "off"), () -> { P.put(this, "reliable", !rel); if (rel) MonitorService.stop(this); else MonitorService.start(this, 0); select(4, true); });

        profileFold(); updateCard();
        c = fold("Alerts", "Choose which alerts you get");
        for (String[] a : Extras.ALERTS) { final boolean on = P.b(this, "al_" + a[0], true); Ui.btnIn(this, c, a[1] + ": " + (on ? "on" : "off"), () -> { P.put(this, "al_" + a[0], !on); select(4, true); }); }
        final boolean qh = P.b(this, "quiet", false);
        Ui.btnIn(this, c, "Quiet hours 22:00–07:00: " + (qh ? "on" : "off"), () -> { P.put(this, "quiet", !qh); select(4, true); });

        c = fold("Advanced: wake locks", Extras.canDump(this) ? "On" : "Off, optional");
        line(c, Extras.canDump(this) ? "Batter can read the phone's held wake locks while the screen is off. Results show under Insights → Wake locks." : "Optional. Android only lets an app read wake locks after you allow it once from a computer. Run this command with the phone connected by USB debugging. Nothing else changes, and nothing is sent anywhere.", Ui.TXT);
        if (!Extras.canDump(this)) Ui.btnIn(this, c, "Copy the command", () -> { ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("adb", "adb shell pm grant " + getPackageName() + " android.permission.DUMP")); Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show(); });
        small(c, "Experimental: it samples `dumpsys power`, whose format varies by phone. If nothing appears after a day, your phone doesn't allow it.");

        Sys.logExits(this);
        final List<Db.Ev> gl = new ArrayList<>(); final double cov = Db.get(this).coverage(now, 7, gl);
        if (restricted || cov < 0.9) opened.add("Monitoring");
        c = fold("Monitoring", (r.last == null ? "No sample yet" : "Last sample " + Ui.ago(now - r.last.wall)) + (rel ? " · Reliable mode" : " · Passive") + (restricted ? " · RESTRICTED" : r.gaps48 > 0 ? " · " + r.gaps48 + " gap" + (r.gaps48 == 1 ? "" : "s") + " in 48 h" : ""));
        Ui.row(this, c, "Sampling", "adaptive · every " + P.l(this, "nd", 30) + " min now", Ui.TXT);
        Ui.bar(this, c, "Tracked in the last 7 days", String.format(Locale.US, "%.0f%%", cov * 100), cov, cov >= 0.9 ? Ui.ACC : cov >= 0.7 ? Ui.WARN : Ui.BAD);
        SimpleDateFormat gf = new SimpleDateFormat("EEE HH:mm", Locale.getDefault());
        for (int i = 0; i < Math.min(4, gl.size()); i++) { Db.Ev g = gl.get(i); small(c, gf.format(new Date(g.t)) + " · " + (g.dur >= 3600000L ? String.format(Locale.US, "%.1f h", g.dur / 3.6e6) : g.dur / 60000 + " min") + " · " + g.info); }
        List<Db.Ev> xl = Db.get(this).events(now - 7 * 86400000L, "exit", 5);
        if (!xl.isEmpty()) { small(c, "Why Batter stopped (from Android's own record):"); for (Db.Ev g : xl) small(c, gf.format(new Date(g.t)) + " · " + g.info); }
        Ui.row(this, c, "Gaps in last 48 h", r.gaps48 == 0 ? "none" : r.gaps48 + " (" + String.format(Locale.US, "%.1f h", r.gapHours48) + ")", r.gaps48 >= 3 ? Ui.WARN : Ui.TXT);
        Ui.row(this, c, "Background restriction", restricted ? "RESTRICTED" : "not restricted", restricted ? Ui.BAD : Ui.ACC);
        final boolean ex = pm.isIgnoringBatteryOptimizations(getPackageName());
        Ui.row(this, c, "Battery optimisation", ex ? "exempt" : "default", ex ? Ui.ACC : Ui.WARN);
        if (!ex) Ui.btnIn(this, c, "Stop Android pausing Batter", () -> { try { startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + getPackageName()))); } catch (Exception e) { startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } });
        small(c, "Reliable mode keeps a small notification and records screen, plug and each percent drop. It costs almost nothing and fixes most “monitoring stopped” cases.");
        String oem = Build.MANUFACTURER.toLowerCase(Locale.ROOT);
        String tip = oem.contains("vivo") || oem.contains("iqoo") ? "On vivo/iQOO: Settings → Battery → Background power consumption management → Batter → Allow high background power consumption. Also lock Batter in the recents screen."
                : oem.contains("xiaomi") || oem.contains("redmi") || oem.contains("poco") ? "On Xiaomi: Settings → Apps → Batter → Battery saver → No restrictions, and enable Autostart."
                : oem.contains("oppo") || oem.contains("realme") || oem.contains("oneplus") ? "On this phone: Settings → Battery → Batter → Allow background activity, and allow auto-launch."
                : oem.contains("samsung") ? "On Samsung: Settings → Battery → Background usage limits → remove Batter from Sleeping/Deep sleeping apps."
                : oem.contains("huawei") || oem.contains("honor") ? "On this phone: Settings → Battery → App launch → Batter → manage manually, allow background activity." : null;
        if (tip != null) small(c, tip);
        Ui.btnIn(this, c, "Open battery optimisation settings", () -> open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, null));
        Ui.btnIn(this, c, "Open Android battery usage", () -> open(Intent.ACTION_POWER_USAGE_SUMMARY, null));

        int cr = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW), cc = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER), avg = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE);
        int v = b == null ? 0 : b.getIntExtra("voltage", 0), t = b == null ? Integer.MIN_VALUE : b.getIntExtra("temperature", Integer.MIN_VALUE);
        boolean noCur = cr == Integer.MIN_VALUE, noAvg = avg == Integer.MIN_VALUE || avg == 0, noChg = cc == Integer.MIN_VALUE || cc <= 0; int missing = (noCur ? 1 : 0) + (noAvg ? 1 : 0) + (noChg ? 1 : 0) + (v < 2500 ? 1 : 0) + (t > -200 && t < 900 ? 0 : 1);
        List<String[]> st = Sys.state(this); c = fold("System state", st.isEmpty() ? "Not reported" : "Heat, power saver, Doze and standby");
        for (String[] x : st) Ui.row(this, c, x[0], x[1], Ui.TXT);
        small(c, "Read live from Android when you open this. Nothing is stored.");
        Sys.Health sh = Sys.health(this); double sp = sh.pct();
        checkup(r);
        c = fold("Battery health sources", Double.isNaN(sp) && sh.cycles < 0 ? "Not reported by this phone" : (Double.isNaN(sp) ? "" : String.format(Locale.US, "%.0f%% of design", sp)) + (sh.cycles > 0 ? (Double.isNaN(sp) ? "" : " · ") + sh.cycles + " cycles" : ""));
        if (sh.soh > 0) Ui.row(this, c, "State of health (Android)", sh.soh + "%", Ui.TXT);
        if (!Double.isNaN(sh.designMah)) { Ui.row(this, c, "Design capacity", String.format(Locale.US, "%.0f mAh", sh.designMah), Ui.TXT); Ui.row(this, c, "Full-charge capacity", String.format(Locale.US, "%.0f mAh", sh.fullMah), Ui.TXT); }
        if (sh.cycles > 0) Ui.row(this, c, "Charge cycles", String.valueOf(sh.cycles), Ui.TXT);
        if (sh.sysHealth != null) Ui.row(this, c, "Reported condition", sh.sysHealth, Ui.TXT);
        small(c, "These come straight from the phone's own battery gauge when it shares them. Batter's measured capacity (Insights) is separate; if both exist, trust the one that agrees with how the battery feels.");
        c = fold("This phone", Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE + (missing == 0 ? " · all sensors reported" : " · " + missing + " not reported"));
        Ui.row(this, c, "Voltage", yn(v >= 2500), v >= 2500 ? Ui.ACC : Ui.WARN); Ui.row(this, c, "Temperature", yn(t > -200 && t < 900), t > -200 ? Ui.ACC : Ui.WARN);
        Ui.row(this, c, "Current now", noCur ? "not reported" : "available · " + u.curUnit(), noCur ? Ui.WARN : Ui.ACC);
        Ui.row(this, c, "Current average", noAvg ? "not reported" : "available", noAvg ? Ui.WARN : Ui.ACC);
        Ui.row(this, c, "Charge counter", noChg ? "not reported" : "available · " + u.chgUnit(), noChg ? Ui.WARN : Ui.ACC);
        if (Build.VERSION.SDK_INT >= 34 && b != null && b.getIntExtra("android.os.extra.CYCLE_COUNT", -1) > 0) Ui.row(this, c, "Cycle count", String.valueOf(b.getIntExtra("android.os.extra.CYCLE_COUNT", -1)), Ui.TXT);
        Ui.row(this, c, "Current sign", u.sgn > 0 ? "charging = +" : "inverted (corrected)", Ui.TXT);
        Ui.row(this, c, "Usage access", Usage.has(this) ? "granted" : "off", Usage.has(this) ? Ui.ACC : Ui.WARN);
        safe("sensors", () -> sensorCard(r));
        safe("own cost", () -> overheadCard(r));
        safe("meter check", this::refCard);

        long errs = P.l(this, "errN", 0); if (errs > 0) opened.add("Data and privacy");
        c = fold("Data and privacy", "Stays on this phone" + (errs > 0 ? " · " + errs + " internal error" + (errs == 1 ? "" : "s") + " caught" : ""));
        line(c, "The only thing Batter sends is one request a day to GitHub\u2019s public release page to see if a new version exists (you can turn it off in Settings). No account, no ads, no analytics. Samples are kept 45 days; sessions and your choices until you reset.", Ui.TXT);
        if (errs > 0) line(c, "Last internal error: " + P.s(this, "errLast"), Ui.WARN);
        Ui.btnIn(this, c, "Export last 30 days (CSV)", this::export);
        final boolean bk = P.b(this, "backup", true), bkOk = P.l(this, "bkT", 0) > 0;
        Ui.btnIn(this, c, "Weekly backup on this phone: " + (bk ? "on" : "off"), () -> { P.put(this, "backup", !bk); select(4, true); });
        small(c, bkOk ? "Last backup " + Ui.ago(System.currentTimeMillis() - P.l(this, "bkT", 0)) + ". Newest " + Backup.KEEP + " are kept in Batter's own folder (Android/data/" + getPackageName() + "/files/backup). Use “Restore” with one after a reinstall." : "Saves a restorable CSV every week into Batter's own folder. Nothing leaves the phone.");
        Ui.btnIn(this, c, "Share anonymised research export", this::exportResearch);
        Ui.btnIn(this, c, "Share a summary report", () -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Battery report").putExtra(Intent.EXTRA_TEXT, report(r)), "Share report")));
        Ui.btnIn(this, c, "Restore from a Batter CSV export…", () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 77));
        Ui.btnIn(this, c, "Reset all Batter data…", () -> new AlertDialog.Builder(this).setTitle("Reset everything?").setMessage("Deletes all samples, sessions, learned profiles, decisions and settings, and restarts learning from zero.")
                .setPositiveButton("Reset", (d, w) -> Collector.IO.execute(() -> {
                    MonitorService.stop(this); Db.reset(this); P.sp(this).edit().clear().apply(); P.put(this, "since", System.currentTimeMillis());
                    getSystemService(android.app.job.JobScheduler.class).cancelAll(); getSystemService(android.app.NotificationManager.class).cancelAll();
                    Collector.sample(this, Collector.EVENT); SampleJob.schedule(this, 30, true); runOnUiThread(() -> select(4, false));
                })).setNegativeButton("Cancel", null).show());
        small(this.card(null), "Batter 2.53");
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
        String[] nm = {"Passive job", "App opened", "Diagnostic", "Event (reliable/plug)"}; long totRuns = 0, totCpu = 0;
        for (int m = 0; m < 4; m++) { totRuns += P.l(this, "n" + m, 0); totCpu += P.l(this, "cpu" + m, 0); }
        long nA = P.l(this, "nA", 0), cpuA = P.l(this, "cpuA", 0); totCpu += cpuA;
        double days = Math.max(1 / 24.0, (System.currentTimeMillis() - P.l(this, "since", System.currentTimeMillis())) / 86400000.0), perDayS = totCpu / 1000.0 / days;
        double capMah = !Double.isNaN(r.rated) ? r.rated : !Double.isNaN(r.cap.med) ? r.cap.med : 4000, pct = perDayS * 1.5 / 3.85 / 3.6 / capMah * 100;
        LinearLayout c = fold("Batter's own cost", totRuns == 0 ? "Measuring…" : String.format(Locale.US, "%.1f s of CPU a day · under %.3f%% of the battery", perDayS, pct));
        for (int m = 0; m < 4; m++) {
            long n = P.l(this, "n" + m, 0); if (n == 0) continue; long ms = P.l(this, "ms" + m, 0), cpu = P.l(this, "cpu" + m, 0);
            Ui.row(this, c, nm[m] + " · " + n + " runs", String.format(Locale.US, "%.0f ms wall · %.0f ms CPU each", ms / (double) n, cpu / (double) n), Ui.TXT);
        }
        if (nA > 0) Ui.row(this, c, "Analysis · " + nA + " runs", String.format(Locale.US, "%.0f ms wall · %.0f ms CPU each", P.l(this, "msA", 0) / (double) nA, cpuA / (double) nA), Ui.TXT);
        long db = 0; for (String s : new String[]{"", "-wal", "-shm"}) db += getDatabasePath(Db.FILE + s).length();
        Ui.row(this, c, "Energy, upper bound", String.format(Locale.US, "< %.2f mAh/day", perDayS * 1.5 / 3.85 / 3.6), Ui.ACC);
        Ui.row(this, c, "Database", String.format(Locale.US, "%.0f KB · %d samples", db / 1024.0, r.nSamples), Ui.TXT);
        small(c, "CPU time is measured. The energy line assumes 1.5 W for every CPU second, so it is a ceiling for the CPU part only.");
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
            return CsvIO.research(rows, "device: " + Build.MANUFACTURER + " " + Build.MODEL + "\nandroid_sdk: " + Build.VERSION.SDK_INT + "\nbatter: 2.8\nunits: cur_div=" + u.curDiv + " sign=" + u.sgn + " chg_div=" + u.chgDiv + "\nrated_mah: " + (Double.isNaN(Insights.get(this).rated) ? "" : (long) Insights.get(this).rated));
        }, csv -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Batter research export").putExtra(Intent.EXTRA_TEXT, csv), "Share research export")));
    }

    /** Cross-check the charge counter against a USB power meter's Wh for one charge. */
    void refCard() {
        LinearLayout c = fold("USB power meter check", "Optional · verify the charge counter");
        small(c, "Charge through a USB meter (reset to 0) by at least 15 points, then enter its Wh to check the phone's charge counter.");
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
        bg(() -> CsvIO.full(this, 30), csv -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Batter export").putExtra(Intent.EXTRA_TEXT, csv), "Export")));
    }
}
