// javac -d /tmp/subsync src/me/champdev/weblock/SubSync.java test/SubSyncTest.java && java -cp /tmp/subsync me.champdev.weblock.SubSyncTest
// Real-film check: see SubSync's header (bench with a film's sound and several subtitle releases).
package me.champdev.weblock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public class SubSyncTest {
    static int fails;

    static void check(String name, Object got, Object want) {
        if (!String.valueOf(got).equals(String.valueOf(want))) { fails++; System.out.println("FAIL " + name + ": got " + got + " want " + want); }
    }

    /** Speech where the lines are, shifted by `shift` ms (the file is late by -shift), plus noise and some loud music. */
    static float[] level(List<long[]> cues, long shift, long playedMs, Random r) {
        float[] l = new float[30 * 60 * 10];
        Arrays.fill(l, -1);
        for (int i = 0; i < playedMs / 100; i++) l[i] = 0.002f + r.nextFloat() * 0.01f;
        for (long[] c : cues) for (long t = (c[0] + shift) / 100; t <= (c[1] + shift) / 100; t++) if (t >= 0 && t < playedMs / 100) l[(int) t] = 0.05f + r.nextFloat() * 0.08f;
        for (int i = 0; i < 600 && i < playedMs / 100; i++) l[(int) (r.nextInt((int) (playedMs / 100)))] = 0.2f;   // bangs and music
        return l;
    }

    static float[] played(float[] film, int at) {
        float[] l = film.clone();
        for (int i = at; i < l.length; i++) l[i] = -1;
        return l;
    }

    public static void main(String[] a) {
        String srt = "1\n00:00:01,120 --> 00:00:04,189\nhello\n\n2\n01:02:03,5 --> 01:02:04,250\nbye\n";
        List<long[]> c = SubSync.cues(srt);
        check("srt lines", c.size(), 2);
        check("srt times", c.get(1)[0] + "-" + c.get(1)[1], "3723500-3724250");
        check("vtt short times", SubSync.cues("WEBVTT\n\n01:02.500 --> 01:04.000\nx\n").get(0)[0], 62500);
        check("ass times", SubSync.cues("[Events]\nDialogue: 0,0:00:05.12,0:00:07.00,Default,,0,0,0,,Hi\n").get(0)[0], 5120);

        Random r = new Random(7);
        List<long[]> cues = new ArrayList<>();
        for (long t = 150_000; t < 40 * 60_000; ) { long len = 800 + r.nextInt(3500); cues.add(new long[]{t, t + len}); t += len + 300 + r.nextInt(6000); }
        // the file is 1:52 late (its release had a recap): the lines must come 112 s earlier
        SubSync.Fit d = SubSync.fit(level(cues, -112_000, 6 * 60_000, r), cues);
        check("finds -112 s", d == null ? null : Math.abs(d.offsetMs + 112_000) <= 200 && d.rate == 1, true);
        SubSync.Fit e = SubSync.fit(level(cues, 2_300, 5 * 60_000, r), cues);
        check("finds +2.3 s", e == null ? null : Math.abs(e.offsetMs - 2_300) <= 200 && e.rate == 1, true);
        check("too little measured", SubSync.fit(level(cues, 0, 40_000, r), cues), null);
        // a file made for 25 fps against a 23.976 video: its lines come ever earlier; 20 minutes heard tell the rate apart
        double pal = 25 / 23.976;
        List<long[]> early = new ArrayList<>();
        for (long[] q : cues) early.add(new long[]{Math.round(q[0] / pal), Math.round(q[1] / pal)});
        SubSync.Fit p = SubSync.fit(level(cues, 0, 20 * 60_000, r), early);
        check("finds the 25 fps file", p == null ? null : p.rate == pal && Math.abs(p.at(early.get(100)[0]) - cues.get(100)[0]) <= 200, true);
        float[] noise = new float[3 * 60 * 10];
        for (int i = 0; i < noise.length; i++) noise[i] = r.nextFloat();
        check("no speech pattern, no guess", SubSync.fit(noise, cues), null);
        check("rescale srt", SubSync.rescale("1\n00:59:59,000 --> 01:00:01,500\nAt 10:00, the 3.50 bus\n", 2),
            "1\n01:59:58,000 --> 02:00:03,000\nAt 10:00, the 3.50 bus\n");
        check("rescale vtt", SubSync.rescale("WEBVTT\n\n59:00.250 --> 59:59.000 line:90%\nx", 2), "WEBVTT\n\n1:58:00.500 --> 1:59:58.000 line:90%\nx".replace("1:5", "01:5"));
        check("rescale ass", SubSync.rescale("Dialogue: 0,0:00:05.12,0:00:07.00,Default,,0,0,0,,At 0:00:09.00", 0.5), "Dialogue: 0,0:00:02.56,0:00:03.50,Default,,0,0,0,,At 0:00:09.00");
        // followed through 28 minutes: lined up once, then left alone; another film's lines are never lined up
        float[] film = level(cues, 12_000, 28 * 60_000, r);
        SubSync.Tracker k = new SubSync.Tracker(cues);
        int moves = 0;
        for (int at = 0; at < film.length; at += 200) if (k.check(played(film, at), at) != null) moves++;
        check("lined up once, right", k.held == null ? null : Math.abs(k.held.offsetMs - 12_000) <= 200 && moves == 1, true);
        // a minute of the film is missing from minute 14 on
        float[] cut = new float[film.length];
        Arrays.fill(cut, -1);
        System.arraycopy(film, 0, cut, 0, 8400);
        System.arraycopy(film, 9000, cut, 8400, film.length - 9000);
        k = new SubSync.Tracker(cues);
        for (int at = 0; at < 13_800; at += 200) k.check(played(cut, at), at);
        check("a cut is followed", k.held == null ? null : Math.abs(k.held.offsetMs + 48_000) <= 300, true);
        List<long[]> another = new ArrayList<>();
        for (long t = 20_000; t < 40 * 60_000; ) { long len = 800 + r.nextInt(3500); another.add(new long[]{t, t + len}); t += len + 300 + r.nextInt(6000); }
        k = new SubSync.Tracker(another);
        for (int at = 0; at < film.length; at += 200) k.check(played(film, at), at);
        check("another film's file is left alone", k.held, null);
        System.out.println(fails == 0 ? "all passed" : fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
