package com.batter.inspector;

/** Counts notifications per app (never reads their content) so Batter can show who wakes the screen. Opt-in: Android only binds it after the user enables it. */
public class NotifyListener extends android.service.notification.NotificationListenerService {
    @Override public void onNotificationPosted(android.service.notification.StatusBarNotification n) {
        try { if (!n.isOngoing()) Sys.countNotification(getApplicationContext(), n.getPackageName()); }
        catch (Throwable t) { Sys.recordCrash(this, "NotifyListener", t); try { requestUnbind(); } catch (Throwable ignored) { } } // never let counting take the app down: log it and stop listening
    }
}
