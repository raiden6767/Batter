package com.batter.inspector;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Structured local store. NA (= Long.MIN_VALUE) means "unavailable/invalid"; zero is never substituted. */
final class Db extends SQLiteOpenHelper {
    static final long NA = Long.MIN_VALUE;
    static final String FILE = "batter.db";
    private static Db inst;

    static synchronized Db get(Context c) { if (inst == null) inst = new Db(c.getApplicationContext()); return inst; }
    static synchronized void reset(Context c) {
        if (inst != null) { inst.close(); inst = null; }
        c.getApplicationContext().deleteDatabase(FILE); Insights.rev++;
    }
    private Db(Context c) { super(c, FILE, null, 4); }

    @Override public void onConfigure(SQLiteDatabase d) { setWriteAheadLoggingEnabled(true); }
    @Override public void onCreate(SQLiteDatabase d) {
        // s: one battery observation. wall = calendar time, el = monotonic (elapsedRealtime), boot = boot count.
        // dt = monotonic ms since previous sample (same boot only). on/top* = screen-on ms and dominant foreground app in (prev,this].
        d.execSQL("CREATE TABLE s(id INTEGER PRIMARY KEY,wall INTEGER,el INTEGER,boot INTEGER,mode INTEGER,lvl REAL,volt INTEGER,temp INTEGER,cur INTEGER,chg INTEGER,status INTEGER,plug INTEGER,scr INTEGER,dt INTEGER,on_ms INTEGER,top TEXT,top_ms INTEGER,br INTEGER,net INTEGER)");
        d.execSQL("CREATE INDEX s_wall ON s(wall)");
        // sess: charging (type 1) / discharging (type 0) sessions, kept long after raw samples are purged.
        d.execSQL("CREATE TABLE sess(id INTEGER PRIMARY KEY,type INTEGER,t0 INTEGER,t1 INTEGER,e0 INTEGER,e1 INTEGER,boot INTEGER,l0 REAL,l1 REAL,c0 INTEGER,c1 INTEGER,tmin INTEGER,tmax INTEGER,peak INTEGER,src INTEGER,gaps INTEGER,n INTEGER,hi_ms INTEGER)");
        d.execSQL("CREATE TABLE ev(id INTEGER PRIMARY KEY,t INTEGER,type TEXT,dur INTEGER,info TEXT)");
        d.execSQL("CREATE TABLE app(pkg TEXT PRIMARY KEY,imp INTEGER)");
        createApps(d);
        d.execSQL("CREATE TABLE rec(id INTEGER PRIMARY KEY,k TEXT,pkg TEXT,title TEXT,t INTEGER,dec INTEGER,base REAL)");
    }
    @Override public void onUpgrade(SQLiteDatabase d, int o, int n) { if (o < 2) createApps(d); if (o < 3) d.execSQL("ALTER TABLE s ADD COLUMN br INTEGER"); if (o < 4) d.execSQL("ALTER TABLE s ADD COLUMN net INTEGER"); }
    // sa: foreground ms per app inside the interval that ended at sample sid (top 5), for the multi-app regression.
    private static void createApps(SQLiteDatabase d) { d.execSQL("CREATE TABLE IF NOT EXISTS sa(sid INTEGER,pkg TEXT,ms INTEGER)"); d.execSQL("CREATE INDEX IF NOT EXISTS sa_sid ON sa(sid)"); }

    // ---------- samples ----------
    static final class S {
        long id, wall, el, boot, dt = NA, on = NA, topMs = NA, volt = NA, temp = NA, cur = NA, chg = NA, br = NA, net = NA; // br: manual screen-brightness setting (NA when adaptive/unknown)
        int mode, status, plug, scr; double lvl; String top; java.util.Map<String, Long> apps;
    }
    private static final String COLS = "id,wall,el,boot,mode,lvl,volt,temp,cur,chg,status,plug,scr,dt,on_ms,top,top_ms,br,net";
    private static long L(Cursor c, int i) { return c.isNull(i) ? NA : c.getLong(i); }
    private static S s(Cursor c) {
        S s = new S(); s.id = c.getLong(0); s.wall = c.getLong(1); s.el = c.getLong(2); s.boot = c.getLong(3); s.mode = c.getInt(4); s.lvl = c.getDouble(5);
        s.volt = L(c, 6); s.temp = L(c, 7); s.cur = L(c, 8); s.chg = L(c, 9); s.status = c.getInt(10); s.plug = c.getInt(11); s.scr = c.getInt(12);
        s.dt = L(c, 13); s.on = L(c, 14); s.top = c.isNull(15) ? null : c.getString(15); s.topMs = L(c, 16); s.br = L(c, 17); s.net = L(c, 18); return s;
    }
    private static void put(ContentValues v, String k, long x) { if (x == NA) v.putNull(k); else v.put(k, x); }

    void insert(S s) {
        ContentValues v = new ContentValues();
        v.put("wall", s.wall); v.put("el", s.el); v.put("boot", s.boot); v.put("mode", s.mode); v.put("lvl", s.lvl);
        put(v, "volt", s.volt); put(v, "temp", s.temp); put(v, "cur", s.cur); put(v, "chg", s.chg);
        v.put("status", s.status); v.put("plug", s.plug); v.put("scr", s.scr);
        put(v, "dt", s.dt); put(v, "on_ms", s.on); if (s.top == null) v.putNull("top"); else v.put("top", s.top); put(v, "top_ms", s.topMs); put(v, "br", s.br); put(v, "net", s.net);
        s.id = getWritableDatabase().insert("s", null, v);
    }
    /** Newest first. */
    List<S> lastN(int n) {
        List<S> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + COLS + " FROM s ORDER BY id DESC LIMIT " + n, null)) { while (c.moveToNext()) out.add(s(c)); }
        return out;
    }
    S last() { List<S> l = lastN(1); return l.isEmpty() ? null : l.get(0); }
    /** Ascending; diag=false excludes high-rate diagnostic rows. */
    List<S> since(long wall, boolean diag) {
        List<S> out = new ArrayList<>();
        java.util.HashMap<Long, S> byId = new java.util.HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + COLS + " FROM s WHERE wall>=?" + (diag ? "" : " AND mode<>2") + " ORDER BY wall,id", new String[]{"" + wall})) { while (c.moveToNext()) { S x = s(c); out.add(x); byId.put(x.id, x); } }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT sid,pkg,ms FROM sa WHERE sid IN (SELECT id FROM s WHERE wall>=?)", new String[]{"" + wall})) {
            while (c.moveToNext()) { S x = byId.get(c.getLong(0)); if (x != null) { if (x.apps == null) x.apps = new java.util.HashMap<>(); x.apps.put(c.getString(1), c.getLong(2)); } }
        }
        return out;
    }
    List<S> between(long a, long b, int mode) {
        List<S> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + COLS + " FROM s WHERE wall BETWEEN ? AND ? AND mode=? ORDER BY wall,id", new String[]{"" + a, "" + b, "" + mode})) { while (c.moveToNext()) out.add(s(c)); }
        return out;
    }
    void saveApps(long sid, java.util.Map<String, Long> apps) {
        if (apps == null || apps.isEmpty() || sid <= 0) return;
        SQLiteDatabase d = getWritableDatabase(); d.beginTransaction();
        try { for (java.util.Map.Entry<String, Long> e : apps.entrySet()) { ContentValues v = new ContentValues(); v.put("sid", sid); v.put("pkg", e.getKey()); v.put("ms", e.getValue()); d.insert("sa", null, v); } d.setTransactionSuccessful(); }
        finally { d.endTransaction(); }
    }
    long count() { try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM s", null)) { return c.moveToFirst() ? c.getLong(0) : 0; } }
    void purge(long now) {
        SQLiteDatabase d = getWritableDatabase();
        d.delete("s", "(mode=2 AND wall<?) OR wall<?", new String[]{"" + (now - 7 * 86400000L), "" + (now - 45 * 86400000L)});
        d.execSQL("DELETE FROM sa WHERE sid NOT IN (SELECT id FROM s)");
        d.delete("ev", "t<?", new String[]{"" + (now - 120 * 86400000L)});
    }

    // ---------- sessions ----------
    static final class Sess {
        long id, t0, t1, e0, e1, boot, c0 = NA, c1 = NA, tmin = NA, tmax = NA, peak = NA, gaps, n, hi; int type, src; double l0, l1;
    }
    private static final String SC = "id,type,t0,t1,e0,e1,boot,l0,l1,c0,c1,tmin,tmax,peak,src,gaps,n,hi_ms";
    private static Sess sess(Cursor c) {
        Sess s = new Sess(); s.id = c.getLong(0); s.type = c.getInt(1); s.t0 = c.getLong(2); s.t1 = c.getLong(3); s.e0 = c.getLong(4); s.e1 = c.getLong(5); s.boot = c.getLong(6);
        s.l0 = c.getDouble(7); s.l1 = c.getDouble(8); s.c0 = L(c, 9); s.c1 = L(c, 10); s.tmin = L(c, 11); s.tmax = L(c, 12); s.peak = L(c, 13); s.src = c.getInt(14);
        s.gaps = c.getLong(15); s.n = c.getLong(16); s.hi = c.getLong(17); return s;
    }
    Sess lastSess() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + SC + " FROM sess ORDER BY id DESC LIMIT 1", null)) { return c.moveToFirst() ? sess(c) : null; }
    }
    List<Sess> sessions(long since, int type) {
        List<Sess> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + SC + " FROM sess WHERE t1>=?" + (type < 0 ? "" : " AND type=" + type) + " ORDER BY id", new String[]{"" + since})) { while (c.moveToNext()) out.add(sess(c)); }
        return out;
    }
    void saveSess(Sess s) {
        ContentValues v = new ContentValues();
        v.put("type", s.type); v.put("t0", s.t0); v.put("t1", s.t1); v.put("e0", s.e0); v.put("e1", s.e1); v.put("boot", s.boot); v.put("l0", s.l0); v.put("l1", s.l1);
        put(v, "c0", s.c0); put(v, "c1", s.c1); put(v, "tmin", s.tmin); put(v, "tmax", s.tmax); put(v, "peak", s.peak);
        v.put("src", s.src); v.put("gaps", s.gaps); v.put("n", s.n); v.put("hi_ms", s.hi);
        if (s.id == 0) s.id = getWritableDatabase().insert("sess", null, v); else getWritableDatabase().update("sess", v, "id=?", new String[]{"" + s.id});
    }

    // ---------- events (gaps, OS updates, diagnostics, alerts) ----------
    static final class Ev { long t, dur; String type, info; }
    void event(String type, long t, long dur, String info) {
        ContentValues v = new ContentValues(); v.put("t", t); v.put("type", type); v.put("dur", dur); v.put("info", info);
        getWritableDatabase().insert("ev", null, v);
    }
    /** Share (0-1) of the last `days` days not inside a recorded gap, and the gaps themselves (newest first). */
    double coverage(long now, int days, List<Ev> gapsOut) {
        long from = now - days * 86400000L, lost = 0;
        for (Ev e : events(from - 86400000L, "gap", 200)) { long a = Math.max(e.t, from), b = Math.min(e.t + e.dur, now); if (b > a) { lost += b - a; if (gapsOut != null) gapsOut.add(e); } }
        return Math.max(0, 1 - lost / (double) (now - from));
    }
    List<Ev> events(long since, String type, int limit) {
        List<Ev> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT t,type,dur,info FROM ev WHERE t>=?" + (type == null ? "" : " AND type='" + type + "'") + " ORDER BY t DESC LIMIT " + limit, new String[]{"" + since})) {
            while (c.moveToNext()) { Ev e = new Ev(); e.t = c.getLong(0); e.type = c.getString(1); e.dur = c.getLong(2); e.info = c.getString(3); out.add(e); }
        }
        return out;
    }

    // ---------- app importance ----------
    Set<String> important() {
        Set<String> s = new HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT pkg FROM app WHERE imp=1", null)) { while (c.moveToNext()) s.add(c.getString(0)); }
        return s;
    }
    void setImportant(String pkg, boolean on) {
        Insights.rev++;
        ContentValues v = new ContentValues(); v.put("pkg", pkg); v.put("imp", on ? 1 : 0);
        getWritableDatabase().insertWithOnConflict("app", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    // ---------- recommendation decisions (dec: 1 = acted/opened settings, 2 = dismissed) ----------
    static final class Rec { long id, t; String k, pkg, title; int dec; double base; }
    void saveRec(String k, String pkg, String title, int dec, double base, long now) {
        Insights.rev++;
        ContentValues v = new ContentValues(); v.put("k", k); v.put("pkg", pkg); v.put("title", title); v.put("t", now); v.put("dec", dec); v.put("base", base);
        getWritableDatabase().insert("rec", null, v);
    }
    List<Rec> recs() {
        List<Rec> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id,k,pkg,title,t,dec,base FROM rec ORDER BY id DESC LIMIT 60", null)) {
            while (c.moveToNext()) { Rec r = new Rec(); r.id = c.getLong(0); r.k = c.getString(1); r.pkg = c.getString(2); r.title = c.getString(3); r.t = c.getLong(4); r.dec = c.getInt(5); r.base = c.getDouble(6); out.add(r); }
        }
        return out;
    }
}
