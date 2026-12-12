package com.batter.inspector;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The only network code in Batter: asks GitHub's public releases page for the newest version once a day and, only when you tap, downloads that APK and hands it to Android's installer. Sends nothing about you. */
public class Updater extends BroadcastReceiver {
    static final String API = "https://api.github.com/repos/raiden6767/Batter/releases/latest";

    /** True when version string a (like "2.38") is newer than b. Numeric per dot part. */
    static boolean newer(String a, String b) {
        String[] x = a.replaceAll("[^0-9.]", "").split("\\."), y = b.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) { int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0, q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0; if (p != q) return p > q; }
        return false;
    }
    /** Daily check from the sampler. Stores "tag|apkUrl|notes" in prefs "upd" when newer. Never throws. */
    static void maybe(Context c) { maybe(c, 86400000L); }
    static void maybe(Context c, long gap) {
        long now = System.currentTimeMillis();
        if (!P.b(c, "updCheck", true) || now - P.l(c, "updT", 0) < gap) return;
        P.put(c, "updT", now);
        try {
            String j = get(API); Matcher t = Pattern.compile("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").matcher(j), u = Pattern.compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+\\.apk)\"").matcher(j);
            if (!t.find() || !u.find()) { P.put(c, "upd", ""); return; }
            String cur = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            if (!newer(t.group(1), cur)) { P.put(c, "upd", ""); return; }
            boolean fresh = !P.s(c, "upd").startsWith(t.group(1) + "|");
            P.put(c, "upd", t.group(1) + "|" + u.group(1));
            if (fresh) Extras.note(c, 13, "Batter " + t.group(1).replaceAll("^v", "") + " is available", "Open Batter → Settings to update.");
        } catch (Throwable ignored) { } // offline, rate limited, odd JSON: try again tomorrow
    }
    private static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection(); h.setConnectTimeout(10000); h.setReadTimeout(15000); h.setRequestProperty("Accept", "application/vnd.github+json");
        try (InputStream in = h.getInputStream()) { return new String(in.readAllBytes(), "UTF-8"); } finally { h.disconnect(); }
    }
    /** Downloads the APK into an installer session; Android then asks you to confirm. Run off the main thread. Returns an error text or null. */
    static String install(Context c, String apkUrl) {
        if (!apkUrl.startsWith("https://github.com/raiden6767/Batter/")) return "Unexpected download address";
        try {
            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            int id = pi.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
            try (PackageInstaller.Session s = pi.openSession(id)) {
                HttpURLConnection h = (HttpURLConnection) new URL(apkUrl).openConnection(); h.setConnectTimeout(10000); h.setReadTimeout(30000); // follows GitHub's redirect to its CDN
                try (InputStream in = h.getInputStream(); OutputStream out = s.openWrite("batter.apk", 0, -1)) { in.transferTo(out); s.fsync(out); }
                s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, Updater.class).setPackage(c.getPackageName()), PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
            }
            return null;
        } catch (Throwable t) { return t.getClass().getSimpleName() + ": " + t.getMessage(); }
    }
    /** Installer result: if it needs your confirmation, show that screen. */
    @Override public void onReceive(Context c, Intent i) {
        if (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1) == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent a = i.getParcelableExtra(Intent.EXTRA_INTENT); if (a != null) c.startActivity(a.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }
}
