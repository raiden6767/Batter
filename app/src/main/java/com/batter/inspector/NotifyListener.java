package com.batter.inspector;

/** Counts notifications per app (never reads their content) so Batter can show who wakes the screen. Opt-in: Android only binds it after the user enables it. */
public class NotifyListener extends android.service.notification.NotificationListenerService {
    @Override public void onNotificationPosted(android.service.notification.StatusBarNotification n) { if (!n.isOngoing()) Sys.countNotification(getApplicationContext(), n.getPackageName()); }
}
