package com.batter.inspector;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Free, system-delivered triggers: plug/unplug, low battery, boot, app update. Costs nothing between events. */
public class PowerReceiver extends BroadcastReceiver {
    static final String WD = "com.batter.inspector.WATCHDOG", HIB = "com.batter.inspector.HIBERNATE";
    /** Backup heartbeat: an inexact, Doze-tolerant alarm every ~30 min that re-arms the job and restarts the service if the phone's battery manager killed them. */
    static void arm(Context c) {
        try {
            android.app.AlarmManager am = c.getSystemService(android.app.AlarmManager.class);
            am.setAndAllowWhileIdle(android.app.AlarmManager.RTC, System.currentTimeMillis() + 30 * 60000L,
                    android.app.PendingIntent.getBroadcast(c, 7, new Intent(c, PowerReceiver.class).setAction(WD), android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
        } catch (Exception e) { P.add(c, "err", 1); }
    }

    @Override public void onReceive(Context c, Intent i) {
        final Context app = c.getApplicationContext();
        if (HIB.equals(i.getAction())) { int n = Hibernate.kill(app); android.widget.Toast.makeText(app, n + " apps asked to stop in the background", android.widget.Toast.LENGTH_SHORT).show(); return; } // widget button
        arm(app);
        final BroadcastReceiver.PendingResult r = goAsync();
        final String a = i.getAction() == null ? "" : i.getAction();
        Collector.IO.execute(() -> {
            try {
                Db.S l = Db.get(app).last();
                boolean wd = a.equals(WD);
                if (!wd || l == null || System.currentTimeMillis() - l.wall > 25 * 60000L) Collector.sample(app, Collector.EVENT);
                if (wd) SampleJob.ensure(app); else SampleJob.schedule(app, Collector.nextMinutes(app), true);
                if (P.b(app, "reliable", false)) MonitorService.start(app, 0); // no-op if running; Android may refuse from background, then the next event/app-open retries
            } catch (Exception e) { P.add(app, "err", 1); }
            finally { r.finish(); }
        });
    }
}
