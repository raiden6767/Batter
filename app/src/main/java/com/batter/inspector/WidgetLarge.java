package com.batter.inspector;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;

/** Larger widget with the 24 h chart; shares Widget.update. */
public class WidgetLarge extends AppWidgetProvider {
    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { Collector.IO.execute(() -> Widget.update(c)); }
}
