package com.batter.inspector;

import static org.junit.Assert.*;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.os.BatteryManager;
import androidx.test.core.app.ApplicationProvider;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** Runs the real Android code (SQLite, sticky battery broadcast, widget text) under Robolectric. */
@RunWith(RobolectricTestRunner.class) @Config(sdk = 34)
public class AndroidTest {
    final Context ctx = ApplicationProvider.getApplicationContext();
    @org.junit.Before public void fresh() { Db.reset(ctx); P.sp(ctx).edit().clear().commit(); } // Db is a process-wide singleton

    @Test public void sampleReadsTheBatteryBroadcastAndStoresIt() {
        Intent b = new Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 63).putExtra(BatteryManager.EXTRA_SCALE, 100)
            .putExtra(BatteryManager.EXTRA_TEMPERATURE, 301).putExtra(BatteryManager.EXTRA_VOLTAGE, 3900).putExtra(BatteryManager.EXTRA_PLUGGED, 0).putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_DISCHARGING);
        ctx.sendStickyBroadcast(b);
        Db.S s = Collector.sample(ctx, 0);
        assertNotNull(s); assertEquals(63, s.lvl, 0.6); Db.S back = Db.get(ctx).last(); assertEquals(s.id, back.id); assertEquals(301, back.temp);
        assertEquals(1, Db.get(ctx).lastN(5).size());
    }

    @Test public void csvExportRestoresIntoAnEmptyDatabaseAndNotIntoAFullOne() {
        StringBuilder sb = new StringBuilder("time,level_pct,temp_c,voltage_v,current_ma,charge_mah,status,plugged,screen_on,mode,elapsed_ms,boot,dt_ms,on_ms,top,top_ms,brightness,cur_raw,chg_raw,net\n");
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US); long t0 = 1_700_000_000_000L;
        for (int i = 0; i < 12; i++) sb.append(f.format(new java.util.Date(t0 + i * 900_000L))).append(",").append(90 - i).append(",30.1,3.9,-300,2500,3,0,0,0,").append(i * 900_000L).append(",1,").append(i == 0 ? "" : "900000").append(",0,,,,-300000,2500000,1\n");
        CsvIO.Parsed p = CsvIO.parse(sb.toString()); assertEquals(12, p.rows.size()); assertEquals(0, p.skipped); assertEquals(1, p.rows.get(3).net);
        assertEquals(12, Collector.restore(ctx, p)); assertEquals(12, Db.get(ctx).since(0, true).size());
        assertEquals("a second restore must refuse, not duplicate", -1, Collector.restore(ctx, p));
    }

    /** An install from before v2 (no sa table, no br/net columns) must open and keep its rows. */
    @Test public void upgradeFromTheFirstSchemaKeepsDataAndAddsColumns() {
        SQLiteDatabase d = ctx.openOrCreateDatabase(Db.FILE, Context.MODE_PRIVATE, null);
        d.execSQL("CREATE TABLE s(id INTEGER PRIMARY KEY,wall INTEGER,el INTEGER,boot INTEGER,mode INTEGER,lvl REAL,volt INTEGER,temp INTEGER,cur INTEGER,chg INTEGER,status INTEGER,plug INTEGER,scr INTEGER,dt INTEGER,on_ms INTEGER,top TEXT,top_ms INTEGER)");
        d.execSQL("CREATE TABLE sess(id INTEGER PRIMARY KEY,type INTEGER,t0 INTEGER,t1 INTEGER,e0 INTEGER,e1 INTEGER,boot INTEGER,l0 REAL,l1 REAL,c0 INTEGER,c1 INTEGER,tmin INTEGER,tmax INTEGER,peak INTEGER,src INTEGER,gaps INTEGER,n INTEGER,hi_ms INTEGER)");
        d.execSQL("CREATE TABLE ev(id INTEGER PRIMARY KEY,t INTEGER,type TEXT,dur INTEGER,info TEXT)"); d.execSQL("CREATE TABLE app(pkg TEXT PRIMARY KEY,imp INTEGER)"); d.execSQL("CREATE TABLE rec(id INTEGER PRIMARY KEY,k TEXT,pkg TEXT,title TEXT,t INTEGER,dec INTEGER,base REAL)");
        ContentValues v = new ContentValues(); v.put("wall", 1_700_000_000_000L); v.put("el", 5); v.put("boot", 1); v.put("lvl", 77.0); v.put("status", 3); v.put("plug", 0); v.put("scr", 0); d.insert("s", null, v);
        d.setVersion(1); d.close();
        Db.S s = Db.get(ctx).last(); assertNotNull("old row survives the upgrade", s); assertEquals(77, s.lvl, 1e-9); assertEquals(Db.NA, s.net); assertEquals(Db.NA, s.br);
        Db.S n = new Db.S(); n.wall = 1_700_000_900_000L; n.el = 9; n.boot = 1; n.lvl = 76; n.net = 2; Db.get(ctx).insert(n); assertEquals(2, Db.get(ctx).last().net);
    }

    @Test public void widgetTextIsSafeWithNoDataAndWithOneSample() {
        assertEquals("Waiting for the first sample", Widget.summary(ctx)[1]);
        ctx.sendStickyBroadcast(new Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 50).putExtra(BatteryManager.EXTRA_SCALE, 100).putExtra(BatteryManager.EXTRA_STATUS, 3));
        Collector.sample(ctx, 0); String[] t = Widget.summary(ctx); assertTrue("cold start shows the typical-phone estimate: " + t[0], t[0].contains("left")); Widget.update(ctx);
    }
}
