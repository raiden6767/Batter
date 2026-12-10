package com.batter.inspector;

import static org.junit.Assume.assumeTrue;

import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
import org.junit.Test;

/**
 * Offline replay of a real export through the exact app pipeline, for reproducible evaluation:
 *   BATTER_CSV=/path/to/export.csv gradle testDebugUnitTest --tests '*ReplayTest*' -i
 * Skipped when BATTER_CSV is unset. Prints the metrics the in-app Self-check shows, plus the ablation.
 */
public class ReplayTest {
    @Test public void replay() throws Exception {
        String path = System.getenv("BATTER_CSV"); assumeTrue(path != null);
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US); List<Db.S> ss = new ArrayList<>(), all = new ArrayList<>();
        List<String> lines = Files.readAllLines(Paths.get(path));
        for (String ln : lines.subList(1, lines.size())) {
            String[] c = ln.split(",", -1); if (c.length < 17) continue;
            Db.S s = new Db.S(); s.wall = f.parse(c[0]).getTime(); s.lvl = Double.parseDouble(c[1]);
            s.temp = c[2].isEmpty() ? Db.NA : Math.round(Double.parseDouble(c[2]) * 10); s.volt = c[3].isEmpty() ? Db.NA : Math.round(Double.parseDouble(c[3]) * 1000);
            s.cur = c[4].isEmpty() ? Db.NA : Math.round(Double.parseDouble(c[4])); s.chg = c[5].isEmpty() ? Db.NA : Math.round(Double.parseDouble(c[5]));
            s.status = Integer.parseInt(c[6]); s.plug = Integer.parseInt(c[7]); s.scr = Integer.parseInt(c[8]); s.mode = Integer.parseInt(c[9]);
            s.el = Long.parseLong(c[10]); s.boot = Long.parseLong(c[11]); s.dt = c[12].isEmpty() ? Db.NA : Long.parseLong(c[12]); s.on = c[13].isEmpty() ? Db.NA : Long.parseLong(c[13]);
            s.top = c[14].isEmpty() ? null : c[14]; s.topMs = c[15].isEmpty() ? Db.NA : Long.parseLong(c[15]); s.br = c[16].isEmpty() ? Db.NA : Long.parseLong(c[16]);
            all.add(s); if (s.mode != 2) ss.add(s);
        }
        Units u = new Units(1, 1, 1); long now = ss.get(ss.size() - 1).wall;
        Insights.Report r = Insights.analyze(now, ss, u, 0);
        System.out.printf("REPLAY samples=%d intervals=%d hours=%.1f fit on=%.2f off=%.2f %%/h%n", ss.size(), r.ivs.size(), r.hours, r.fit.on, r.fit.off);
        if (r.back != null) System.out.printf("REPLAY backtest n=%d MAE flat/onoff/+hour/+weekday = %s skill=%.2f bias=%+.2f%n", r.back.n, Arrays.toString(r.back.mae), r.back.skill, r.back.bias);
        if (r.back != null) System.out.printf("REPLAY conformal band(time) = [%+.2f, %+.2f] nT=%d heldOutCoverage=%.2f (n=%d)%n", r.back.qLo, r.back.qHi, r.back.nT, r.back.cover, r.back.nTest);
        Insights.Res res = Insights.resistance(all, u); System.out.printf("REPLAY resistance %.0f mOhm n=%d%n", res.mOhm, res.n);
        Insights.Bright b = Insights.bright(r.ivs, now); System.out.printf("REPLAY brightness ok=%s slope=%.2f [%.2f,%.2f] %s%n", b.ok, b.slope, b.lo, b.hi, b.why);
    }
}
