package com.batter.inspector;

import android.app.PendingIntent;
import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile: shows time left when the shade is opened. */
public class BatterTile extends TileService {
    @Override public void onStartListening() {
        Tile t = getQsTile(); if (t == null) return;
        Collector.IO.execute(() -> { String[] s = Widget.summary(this); t.setLabel(s[0]); t.setSubtitle(s[1]); t.setState(Tile.STATE_ACTIVE); t.updateTile(); });
    }
    @Override public void onClick() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (android.os.Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 6, i, PendingIntent.FLAG_IMMUTABLE)); else startActivityAndCollapse(i);
    }
}
