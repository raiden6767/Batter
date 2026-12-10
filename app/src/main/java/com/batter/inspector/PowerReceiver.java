package com.batter.inspector;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Free, system-delivered triggers: plug/unplug, low battery, boot, app update. Costs nothing between events. */
public class PowerReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        final Context app = c.getApplicationContext();
        final BroadcastReceiver.PendingResult r = goAsync();
        final String a = i.getAction() == null ? "" : i.getAction();
        Collector.IO.execute(() -> {
            try {
                Collector.sample(app, Collector.EVENT);
                SampleJob.schedule(app, Collector.nextMinutes(app), true);
                if (P.b(app, "reliable", false) && (a.equals(Intent.ACTION_BOOT_COMPLETED) || a.equals(Intent.ACTION_MY_PACKAGE_REPLACED))) MonitorService.start(app, 0);
            } catch (Exception e) { P.add(app, "err", 1); }
            finally { r.finish(); }
        });
    }
}
