package com.batter.inspector;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.Locale;

/** Small programmatic view kit: no layout XML, no libraries. */
final class Ui {
    // Warm ink ground, paper-cream text, one acid-lime signal. Display voice is Barlow Condensed (timetable / instrument-label feel).
    static final int BG = 0xFF100E0C, CARD = 0xFF181613, CHIP = 0xFF25221E, LINE = 0xFF302C27, TXT = 0xFFF2ECE1, DIM = 0xFF9C9387, ACC = 0xFFC9F23A, WARN = 0xFFFFA43A, BAD = 0xFFFF5C4A, BLUE = 0xFF7CC4FF;
    static Typeface disp;
    static Typeface disp(Context c) { if (disp == null) try { disp = c.getResources().getFont(R.font.barlow_cond_semibold); } catch (Exception e) { disp = Typeface.create("sans-serif-condensed", Typeface.BOLD); } return disp; }
    static TextView dtv(Context c, CharSequence s, float sp, int col) { TextView t = tv(c, s, sp, col, false); t.setTypeface(disp(c)); return t; }

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
    static GradientDrawable round(int col, float r, Context c) { GradientDrawable g = new GradientDrawable(); g.setColor(col); g.setCornerRadius(dp(c, r)); return g; }

    static TextView tv(Context c, CharSequence s, float sp, int col, boolean bold) {
        TextView t = new TextView(c); t.setText(s); t.setTextSize(sp); t.setTextColor(col); if (bold) t.setTypeface(Typeface.DEFAULT_BOLD); return t;
    }
    static LinearLayout.LayoutParams lp(Context c, int w, int h, int top) { LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, h); l.topMargin = dp(c, top); return l; }

    static LinearLayout card(Context c, ViewGroup into, String title) {
        LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 16)); { GradientDrawable g = round(CARD, 6, c); g.setStroke(dp(c, 1), LINE); l.setBackground(g); }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.setMargins(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6)); into.addView(l, p);
        if (title != null) l.addView(dtv(c, title, 20, TXT));
        return l;
    }
    static TextView line(Context c, LinearLayout card, CharSequence s, float sp, int col, boolean bold, int top) {
        TextView t = tv(c, s, sp, col, bold); t.setLineSpacing(0, 1.12f); card.addView(t, lp(c, -1, -2, top)); return t;
    }
    static Button btn(Context c, String s, Runnable r) {
        Button b = new Button(c); b.setText(s); b.setAllCaps(false); b.setTextColor(ACC); b.setTextSize(14); b.setBackground(round(CHIP, 6, c)); b.setStateListAnimator(null);
        b.setOnClickListener(v -> r.run()); return b;
    }
    /** A tappable settings row: label on the left, current value on the right ("Reliable mode: off", "Sampling every 30 min · change"). Plain action text stays a button. */
    static View btnIn(Context c, LinearLayout card, String s, Runnable r) {
        int i = s.indexOf(": "), j = s.lastIndexOf(" · change");
        if (i < 0 && j < 0) { Button b = btn(c, s, r); card.addView(b, lp(c, -1, dp(c, 46), 10)); return b; }
        String k = i >= 0 ? s.substring(0, i) : s.substring(0, j), v = i >= 0 ? s.substring(i + 2) : "Change";
        if (i >= 0 && v.endsWith(" · change")) v = v.substring(0, v.length() - 9);
        boolean dim = v.equals("off") || v.equals("not set") || v.equals("Change");
        LinearLayout row = new LinearLayout(c); row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL); row.setMinimumHeight(dp(c, 52));
        row.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8)); row.setContentDescription(s);
        row.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33C9F23A), round(CHIP, 6, c), null));
        TextView a = tv(c, k, 15, TXT, false), b = tv(c, v, 14, dim ? DIM : ACC, !dim); b.setGravity(Gravity.END);
        row.addView(a, new LinearLayout.LayoutParams(0, -2, 1f)); row.addView(b, new LinearLayout.LayoutParams(-2, -2)); ((LinearLayout.LayoutParams) b.getLayoutParams()).leftMargin = dp(c, 12);
        row.setClickable(true); row.setOnClickListener(x -> r.run()); card.addView(row, lp(c, -1, -2, 8)); return row;
    }
    static LinearLayout row(Context c, LinearLayout card, String k, String v, int vcol) {
        LinearLayout r = new LinearLayout(c); r.setOrientation(LinearLayout.HORIZONTAL);
        TextView a = tv(c, k, 14, DIM, false), b = tv(c, v, 14, vcol, true); b.setGravity(Gravity.END);
        r.addView(a, new LinearLayout.LayoutParams(0, -2, 1f)); LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2); bl.leftMargin = dp(c, 12); r.addView(b, bl); // value keeps its width, the label gives way
        card.addView(r, lp(c, -1, -2, 8)); return r;
    }
    static void bar(Context c, LinearLayout card, String label, String value, double frac, int col) {
        LinearLayout r = new LinearLayout(c); r.setOrientation(LinearLayout.HORIZONTAL);
        r.addView(tv(c, label, 14, TXT, false), new LinearLayout.LayoutParams(0, -2, 1f)); r.addView(tv(c, value, 14, col, true));
        card.addView(r, lp(c, -1, -2, 10));
        FrameLayout f = new FrameLayout(c); f.setBackground(round(CHIP, 4, c));
        View v = new View(c); v.setBackground(round(col, 4, c));
        f.addView(v, new FrameLayout.LayoutParams((int) (c.getResources().getDisplayMetrics().widthPixels * 0.8 * Math.max(0.03, Math.min(1, frac))), -1));
        card.addView(f, lp(c, -1, dp(c, 6), 4));
    }

    // ---------- formatting ----------
    static String dur(double h) {
        if (Double.isNaN(h)) return "—";
        int m = (int) Math.round(h * 60);
        if (m < 60) return m + " min";
        if (h >= 10) return Math.round(h) + " h";
        m = (int) (Math.round(h * 12) * 5); // nearest 5 min
        return (m / 60) + " h" + (m % 60 == 0 ? "" : " " + (m % 60) + " min");
    }
    static String ago(long ms) {
        long m = Math.max(0, ms) / 60000;
        return m < 1 ? "just now" : m < 60 ? m + " min ago" : m < 2880 ? (m / 60) + " h ago" : (m / 1440) + " d ago";
    }

    // ---------- battery ring ----------
    static final class Ring extends View { // kept name: a big display numeral over a 25-cell strip, like an instrument readout
        float pct; boolean charging; final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Ring(Context c) { super(c); }
        void set(float pct, boolean ch) { this.pct = pct; charging = ch; invalidate(); }
        @Override protected void onDraw(Canvas cv) {
            Context c = getContext(); float w = getWidth(), h = getHeight(), sh = dp(c, 14), gap = dp(c, 3); int n = 25;
            int col = charging ? BLUE : pct <= 15 ? BAD : pct <= 30 ? WARN : ACC;
            p.setStyle(Paint.Style.FILL); p.setTypeface(disp(c)); p.setColor(TXT); p.setTextAlign(Paint.Align.LEFT); p.setTextSize(h * 0.9f);
            String num = String.valueOf(Math.round(pct)); cv.drawText(num, 0, h - sh - dp(c, 14), p);
            float nw = p.measureText(num); p.setTextSize(h * 0.3f); p.setColor(DIM); cv.drawText("%", nw + dp(c, 4), h - sh - dp(c, 14), p);
            float cw = (w - gap * (n - 1)) / n, top = h - sh;
            for (int i = 0; i < n; i++) {
                float f = Math.max(0, Math.min(1, pct / 100f * n - i)); float x = i * (cw + gap);
                p.setColor(LINE); cv.drawRect(x, top, x + cw, top + sh, p);
                if (f > 0) { p.setColor(col); p.setAlpha(f < 1 ? 90 : 255); cv.drawRect(x, top, x + cw, top + sh, p); p.setAlpha(255); }
            }
        }
    }

    // ---------- level history chart (gaps are shown as breaks, never interpolated) ----------
    static final class Chart extends View {
        long t0, t1; long[] t = new long[0]; float[] y = new float[0]; boolean[] brk = new boolean[0]; long[] sa = new long[0], sb = new long[0];
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Chart(Context c) { super(c); }
        void set(long t0, long t1, long[] t, float[] y, boolean[] brk, long[] sa, long[] sb) { this.t0 = t0; this.t1 = t1; this.t = t; this.y = y; this.brk = brk; this.sa = sa; this.sb = sb; invalidate(); }
        float x(long v, float l, float w) { return l + w * (v - t0) / (float) Math.max(1, t1 - t0); }
        @Override protected void onDraw(Canvas c) {
            float l = dp(getContext(), 30), r = dp(getContext(), 6), tp = dp(getContext(), 6), bt = dp(getContext(), 20), w = getWidth() - l - r, h = getHeight() - tp - bt;
            p.setTextSize(dp(getContext(), 10)); p.setStrokeWidth(dp(getContext(), 1));
            for (int g = 0; g <= 100; g += 25) {
                float yy = tp + h * (1 - g / 100f); p.setColor(LINE); p.setStyle(Paint.Style.STROKE); c.drawLine(l, yy, l + w, yy, p);
                p.setStyle(Paint.Style.FILL); p.setColor(DIM); p.setTextAlign(Paint.Align.RIGHT); c.drawText(String.valueOf(g), l - dp(getContext(), 4), yy + dp(getContext(), 3), p);
            }
            p.setStyle(Paint.Style.FILL); p.setColor(0x287CC4FF);
            for (int i = 0; i < sa.length; i++) c.drawRect(x(Math.max(sa[i], t0), l, w), tp, x(Math.min(sb[i], t1), l, w), tp + h, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(getContext(), 2.2f)); p.setStrokeJoin(Paint.Join.ROUND); p.setColor(ACC);
            Path path = new Path(); boolean open = false;
            for (int i = 0; i < t.length; i++) {
                float xx = x(t[i], l, w), yy = tp + h * (1 - y[i] / 100f);
                if (!open || brk[i]) path.moveTo(xx, yy); else path.lineTo(xx, yy);
                open = true;
                if ((i + 1 == t.length || brk[i + 1]) && (i == 0 || brk[i])) { p.setStyle(Paint.Style.FILL); c.drawCircle(xx, yy, dp(getContext(), 2), p); p.setStyle(Paint.Style.STROKE); }
            }
            c.drawPath(path, p);
            p.setStyle(Paint.Style.FILL); p.setColor(DIM); p.setStrokeWidth(0);
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(t1 - t0 > 2 * 86400000L ? "EEE d" : "HH:mm", Locale.getDefault());
            p.setTextAlign(Paint.Align.LEFT); c.drawText(f.format(new java.util.Date(t0)), l, getHeight() - dp(getContext(), 4), p);
            p.setTextAlign(Paint.Align.RIGHT); c.drawText(f.format(new java.util.Date(t1)), l + w, getHeight() - dp(getContext(), 4), p);
        }
    }
}
