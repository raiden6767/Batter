package com.batter.inspector;

import android.app.Application;

/** Records the stack trace of any crash so the next launch can show it (instead of Batter silently crash-looping with no clue why). */
public class App extends Application {
    @Override public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> { Sys.recordCrash(this, t.getName(), e); if (old != null) old.uncaughtException(t, e); });
    }
}
