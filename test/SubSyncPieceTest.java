// javac -d /tmp/subsync src/me/champdev/weblock/SubSync.java test/SubSyncPieceTest.java && java -cp /tmp/subsync me.champdev.weblock.SubSyncPieceTest
// v2.32 piecewise-core regression suite. Runs on JVM (plain Java): the exact shipped code.
package me.champdev.weblock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public class SubSyncPieceTest {
    static int fails, runs;

    static void check(String name, Object got, Object want) {
        runs++;
        if (!String.valueOf(got).equals(String.valueOf(want))) { fails++; System.out.println("FAIL " + name + ": got " + got + " want " + want); }
        else System.out.println("ok   " + name + ": " + got);
    }

    /** Levels for a film whose dialogue is at `truth` cues; the file shown is `truth` moved by `piecewise`. */
    static float[] film(List<long[]> truth, List<long[]> file, long playedBins, Random r) {
        float[] l = new float[45 * 60 * 10 + 100];
        Arrays.fill(l, -1);
        // measured silence (0.002-0.008) wherever heard, speech (0.06-0.13) at truth cue times
        for (int i = 0; i < playedBins; i++) l[i] = 0.003f + r.nextFloat() * 0.006f;
        for (long[] c : truth) for (long t = c[0] / 100; t <= c[1] / 100; t++) if (t >= 0 && t < playedBins) l[(int) t] = 0.07f + r.nextFloat() * 0.06f;
        for (int i = 0; i < 200 && i < playedBins; i++) l[r.nextInt((int) playedBins)] = 0.2f;   // bangs/music
        return l;
    }

    static List<long[]> script(int seed, int minutes, int gapMin, int gapMax) {
        Random r = new Random(seed);
        List<long[]> out = new ArrayList<>();
        long t = 2000;
        while (t < minutes * 60_000L) {
            long len = 900 + r.nextInt(2600);
            out.add(new long[]{t, t + len});
            t += len + gapMin + r.nextInt(gapMax - gapMin);
            if (r.nextInt(18) == 0) t += 3000 + r.nextInt(8000);
        }
        return out;
    }

    static List<long[]> piecewise(List<long[]> cues, long[][] points) {
        List<long[]> out = new ArrayList<>();
        for (long[] c : cues) {
            long off = 0;
            for (long[] p : points) if (c[0] >= p[0]) off = p[1];
            out.add(new long[]{c[0] + off, c[1] + off});
        }
        return out;
    }

    static SubSync.SyncMap fitMap(float[] level, List<long[]> cues) { return SubSync.fitMap(level, cues, SubSync.fit(level, cues)); }

    public static void main(String[] a) {
        Random r = new Random(11);

        // 1. SyncMap JSON round-trip
        SubSync.SyncMap m = fitMap(film(script(11, 45, 400, 2600), script(11, 45, 400, 2600), 27000, r), script(11, 45, 400, 2600));
        check("fitMap plain film returns a map", m != null, true);
        if (m != null) {
            String json = m.toJson();
            SubSync.SyncMap back = SubSync.SyncMap.fromJson(json);
            check("json round-trip at(60s)", back.at(60_000), m.at(60_000));
            check("json round-trip at(20min)", back.at(20 * 60_000L), m.at(20 * 60_000L));
            check("inv(at(t)) == t (+/-2ms)", Math.abs(back.inv(back.at(123_456)) - 123_456L) <= 2, true);
            check("delayAt inside a piece", Math.abs(back.delayAt(10 * 60_000L) - (back.at(10 * 60_000L) - 10 * 60_000L)) < 2, true);
        }

        // 2. fitMap finds the piecewise offset of a film with a +40s cut at 18 min
        List<long[]> truth = script(21, 45, 400, 2600);
        List<long[]> file40 = piecewise(truth, new long[][]{{18 * 60_000L, 40_000L}});
        // window centered past the cut, like the engine sees it
        float[] lv = film(truth, file40, 26000, r);   // 43 min measured
        // engine windows it: keep [15min, 22min]
        float[] w = new float[lv.length];
        for (int i = 0; i < w.length; i++) w[i] = i >= 9000 && i <= 13200 ? lv[i] : -1;
        SubSync.SyncMap m2 = fitMap(w, file40);
        check("fitMap on +40s-cut window returns a map", m2 != null, true);
        if (m2 != null) {
            // file times after the cut are 40 s late: shown 40 s earlier there (delay -40 s), untouched before it
            check("cut +40s: delay after it ~ -40 s", Math.abs(m2.delayAt(20 * 60_000L) + 40_000) <= 500, true);
            check("cut +40s: delay before it ~ 0", Math.abs(m2.delayAt(17 * 60_000L)) <= 500, true);
        }
        // 2b. the other way: a file 30 s early after a cut at 30 min (a missing scene in the file's cut)
        List<long[]> fileM30 = piecewise(truth, new long[][]{{30 * 60_000L, -30_000L}});
        float[] lvb = film(truth, fileM30, 26000, r);
        float[] wb = new float[lvb.length];
        for (int i = 0; i < wb.length; i++) wb[i] = i >= 16800 && i <= 21000 ? lvb[i] : -1;   // 28-35 min
        SubSync.SyncMap mb = fitMap(wb, fileM30);
        check("cut -30s returns a map", mb != null, true);
        if (mb != null) {
            check("cut -30s: delay after it ~ +30 s", Math.abs(mb.delayAt(33 * 60_000L) - 30_000) <= 500, true);
            check("cut -30s: delay before it ~ 0", Math.abs(mb.delayAt(29 * 60_000L)) <= 500, true);
        }

        // 3. rate=1 constraint: a piece never carries a non-1 rate (fps goes through stretch)
        if (m2 != null) for (long[] p : m2.pieces) check("piece rate is 1", p[1] / 1e6d == 1.0, true);

        // 4. fromJson of legacy (no map) entries: null map -> the app falls back to delay/rate as before
        check("fromJson garbage -> null", SubSync.SyncMap.fromJson("not json {"), (Object) null);

        // 5. fitMap refuses too-thin evidence (honest no-answer)
        float[] thin = new float[3000];
        Arrays.fill(thin, -1);
        for (int i = 0; i < 400; i++) thin[i] = 0.1f;
        check("fitMap thin evidence -> null", fitMap(thin, truth), (Object) null);

        // 6. support gate: a file with NO relation to the film's speech must not produce a confident map
        List<long[]> other = script(99, 45, 400, 2600);
        float[] w6 = new float[lv.length];
        for (int i = 0; i < w6.length; i++) w6[i] = i >= 9000 && i <= 13200 ? lv[i] : -1;
        SubSync.SyncMap wrong = fitMap(w6, other);   // truth21's speech, truth99's file
        // wrong-movie file: either null (not sure — honest) or a map whose support is low
        if (wrong != null) check("wrong-file map has weak support", wrong.support < 0.35 || wrong.sharp < SubSync.SHARP + 1, true);
        else check("wrong-file -> honest null", true, true);

        System.out.println();
        System.out.println(runs + " checks, " + fails + " FAIL");
        if (fails > 0) System.exit(1);
    }
}
