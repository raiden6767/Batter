package com.batter.inspector;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.*;

/** Optional. Only acts while a Force stop run started from Batter's Apps tab is in progress: opens each listed app's App info, taps Force stop, confirms. English labels only. Reads nothing else. */
public class HibService extends AccessibilityService {
    static boolean enabled(Context c) { String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES); return s != null && s.contains(c.getPackageName() + "/"); }
    /** Opens the next app in the queue, or ends the run. */
    static void next(Context c) {
        List<String> q = new ArrayList<>(Arrays.asList(P.s(c, "hibQ").split(","))); q.remove(""); 
        if (q.isEmpty()) { P.put(c, "hibRun", false); return; }
        P.put(c, "hibRun", true); P.put(c, "hibStage", 0L); P.put(c, "hibQ", String.join(",", q.subList(1, q.size())));
        try { c.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + q.get(0))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception e) { next(c); }
    }
    private static AccessibilityNodeInfo click(AccessibilityNodeInfo root, String text) {
        for (AccessibilityNodeInfo n : root.findAccessibilityNodeInfosByText(text)) {
            AccessibilityNodeInfo t = n; while (t != null && !t.isClickable()) t = t.getParent();
            if (t != null && "Force stop".equals(text) == t.isEnabled() || t != null && !"Force stop".equals(text)) return t;
        }
        return null;
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        try {
            if (!P.b(this, "hibRun", false)) return;
            AccessibilityNodeInfo root = getRootInActiveWindow(); if (root == null) return;
            long stage = P.l(this, "hibStage", 0);
            if (stage == 0) {
                if (root.findAccessibilityNodeInfosByText("Force stop").isEmpty()) return; // not the App info page yet
                AccessibilityNodeInfo b = click(root, "Force stop");
                if (b != null) { P.put(this, "hibStage", 1L); b.performAction(AccessibilityNodeInfo.ACTION_CLICK); } else { performGlobalAction(GLOBAL_ACTION_BACK); next(this); } // greyed out: already stopped
            } else {
                List<AccessibilityNodeInfo> ok = root.findAccessibilityNodeInfosByViewId("android:id/button1");
                if (ok.isEmpty()) return;
                ok.get(0).performAction(AccessibilityNodeInfo.ACTION_CLICK); P.put(this, "hibStage", 0L); next(this);
            }
        } catch (Throwable t) { P.put(this, "hibRun", false); Sys.recordCrash(this, "HibService", t); }
    }
    @Override public void onInterrupt() { }
}
