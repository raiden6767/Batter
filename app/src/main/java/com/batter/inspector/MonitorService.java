package com.batter.inspector;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * Foreground service used for exactly two things, both opt-in:
 *  - "Reliable mode": event-driven (screen on/off, level change, plug) sampling. No timers, no polling.
 *  - Diagnostic session: user-started, bounded, 20 s sampling that stops itself.
 */
public class MonitorService extends Service {
    static final String CH = "monitor";
    final Handler h = new Handler(Looper.getMainLooper());
    BroadcastReceiver rx;
    long diagEndWall, diagStartWall; int lastLevel = -1, lastPlug = -1; long lastEvent;
    String lastText = "";

    static void start(Context c, int diagMinutes) {
        Intent i = new Intent(c, MonitorService.class).putExtra("diag", diagMinutes);
        try { c.startForegroundService(i); } catch (Exception e) { P.add(c, "err", 1); } // Android 12+ may refuse from background; app-open/boot retry
    }
    static void stop(Context c) { c.stopService(new Intent(c, MonitorService.class)); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        PowerReceiver.arm(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "Monitoring", NotificationManager.IMPORTANCE_MIN));
        int min = i == null ? 0 : i.getIntExtra("diag", 0);
        if (min > 0) {
            diagStartWall = System.currentTimeMillis(); diagEndWall = diagStartWall + min * 60000L;
            P.put(this, "diagStart", diagStartWall); P.put(this, "diagEnd", diagEndWall);
        } else if (diagEndWall == 0) { // restarted by the system: resume a session that was still running
            diagStartWall = P.l(this, "diagStart", 0); diagEndWall = P.l(this, "diagEnd", 0);
            if (diagEndWall < System.currentTimeMillis()) diagEndWall = 0;
        }
        // Always satisfy startForegroundService() first; only then decide whether there is anything to do.
        Notification n = note();
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE); else startForeground(1, n);
        if (diagEndWall == 0 && !P.b(this, "reliable", false)) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY; }
        if (rx == null) {
            rx = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent in) { onEvent(in); }
            };
            IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED); f.addAction(Intent.ACTION_SCREEN_ON); f.addAction(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED); else registerReceiver(rx, f);
        }
        h.removeCallbacks(tick);
        if (diagEndWall > 0) h.post(tick);
        return START_STICKY;
    }

    final Runnable tick = new Runnable() {
        @Override public void run() {
            Collector.IO.execute(() -> Collector.sample(MonitorService.this, Collector.DIAG));
            if (System.currentTimeMillis() >= diagEndWall) { endDiag(); return; }
            update();
            h.postDelayed(this, 20000);
        }
    };

    void endDiag() {
        final long st = diagStartWall, dur = System.currentTimeMillis() - diagStartWall;
        Collector.IO.execute(() -> Db.get(this).event("diag", st, dur, "Diagnostic session")); // after the last queued sample
        diagEndWall = 0; P.put(this, "diagEnd", 0);
        if (!P.b(this, "reliable", false)) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); } else update();
    }

    void onEvent(Intent in) {
        String a = in.getAction();
        long now = System.currentTimeMillis();
        if (Intent.ACTION_BATTERY_CHANGED.equals(a)) {
            int l = in.getIntExtra("level", -1), p = in.getIntExtra("plugged", 0);
            if (l == lastLevel && p == lastPlug) return;           // only whole-percent or plug changes are worth a row
            boolean first = lastLevel < 0; lastLevel = l; lastPlug = p;
            if (first || now - lastEvent < 60000) return;
        } else if (now - lastEvent < 5000) return;                  // screen flaps
        lastEvent = now;
        Collector.IO.execute(() -> { Collector.sample(this, diagEndWall > 0 ? Collector.DIAG : Collector.EVENT); h.post(this::update); });
    }

    Notification note() {
        String t; long now = System.currentTimeMillis();
        if (diagEndWall > now) t = "Diagnostic · every 20 s · " + Math.max(1, (diagEndWall - now) / 60000) + " min left";
        else t = "Event-driven · updates each 1%";
        Db.S s = Db.get(this).last();
        String head = s == null ? "Starting…" : Math.round(s.lvl) + "%" + (s.temp != Db.NA ? " · " + String.format(java.util.Locale.US, "%.1f °C", s.temp / 10.0) : "");
        String text = head, big = t;
        try {
            java.util.List<String> ex = Extras.lines(Extras.loadLive(this), Db.get(this).since(now - 3 * 3600000L, false), s, p -> Usage.label(this, p));
            if (!ex.isEmpty()) { text = pretty(ex.get(0)); big = String.join("\n", ex) + "\n" + t; }
        } catch (Exception ignored) { }
        lastText = head + text + big;
        // Short title so lockscreens never truncate the useful part; mode and extra lines go in the body / expanded view.
        return new Notification.Builder(this, CH).setSmallIcon(R.drawable.ic_stat).setContentTitle(head).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(big)).setOngoing(true).setOnlyAlertOnce(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build();
    }
    /** First insight line, made readable on one line: "13.1 %/h · 3 h 5 min at this rate" -> "Draining 13.1 %/h · ~3 h 5 min left". */
    static String pretty(String l) {
        if (l.startsWith("+")) return "Charging " + l;
        if (!l.isEmpty() && Character.isDigit(l.charAt(0))) { l = "Draining " + l; if (l.endsWith(" at this rate")) l = l.replace(" · ", " · ~").replace(" at this rate", " left"); }
        return l;
    }
    void update() {
        String old = lastText; Notification n = note();
        if (!lastText.equals(old)) getSystemService(NotificationManager.class).notify(1, n); // avoid redundant notification churn
    }

    @Override public void onTaskRemoved(Intent i) { PowerReceiver.arm(this); super.onTaskRemoved(i); }

    @Override public void onDestroy() {
        h.removeCallbacks(tick);
        if (rx != null) { try { unregisterReceiver(rx); } catch (Exception ignored) { } rx = null; }
        super.onDestroy();
    }
}
