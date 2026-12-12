package com.batter.inspector;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

/**
 * Passive mode: no resident process. One pending job at a time, re-armed with an adaptive delay after every run.
 * Two alternating job ids are used because scheduling an id that is currently running would stop it.
 */
public class SampleJob extends JobService {
    static synchronized void schedule(Context c, int minutes, boolean cancelCurrent) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        int cur = (int) P.l(c, "jobId", 1), nxt = cur == 1 ? 2 : 1;
        js.schedule(new JobInfo.Builder(nxt, new ComponentName(c, SampleJob.class)).setMinimumLatency(minutes * 60000L).setPersisted(true).build());
        if (cancelCurrent) js.cancel(cur);
        P.put(c, "jobId", nxt);
    }
    static void ensure(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(1) == null && js.getPendingJob(2) == null) schedule(c, (int) P.l(c, "nd", 30), true);
    }

    @Override public boolean onStartJob(JobParameters p) {
        final Context c = getApplicationContext();
        PowerReceiver.arm(c);
        schedule(c, 45, false); // safety net in case this run dies; replaced below
        Collector.IO.execute(() -> {
            try {
                Collector.sample(c, Collector.PASSIVE);
                if (P.b(c, "reliable", false)) MonitorService.start(c, 0); // watchdog: restart the event-driven service if it was killed
            } catch (Exception e) { P.add(c, "err", 1); }
            finally { schedule(c, Collector.nextMinutes(c), true); jobFinished(p, false); }
        });
        return true;
    }
    @Override public boolean onStopJob(JobParameters p) {
        if (android.os.Build.VERSION.SDK_INT >= 31) try { Db.get(this).event("exit", System.currentTimeMillis(), 0, "Sampling job " + Sys.stopReason(p.getStopReason())); } catch (Exception ignored) { }
        return false;
    }
}
