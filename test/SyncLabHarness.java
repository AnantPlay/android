package me.champdev.weblock;

import androidx.media3.common.audio.AudioProcessor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Rebuilt v2.32 lab harness (the owner's harness was not shipped with the evidence pack).
 * Methodology follows evidence/sync-design/design.md + measurements/: synthetic films with
 * piecewise cut pathologies, their audio run through the REAL SpeechMeter DSP (the shipped
 * class; media3 is only the plumbing), then the shipped sync logic — BEFORE = v2.31.0
 * syncCheck/synced (ported verbatim from upstream 434abc2), AFTER = the v2.32 engine tick /
 * synced (map gates, 2 s fit throttle) plus the rolling look-ahead — over the same evidence.
 *
 * Metrics (own method, documented): per video-second, |applied delay − ideal delay|;
 * over1s = share of seconds with error > 1 s; mean|err|; worst; applies with video position.
 *
 * Untracked test file: run it from the workspace; it is not part of the PR diff.
 */
public class SyncLabHarness {

    static final int BIN = SubSync.BIN_MS;
    static final long SCAN_AHEAD_MS = 130_000;   // shipped scan reach: from + 130 s (window starts at from − 20 s)
    static final long SCAN_DELAY_MS = 2_000;     // modelled scan duration before its data lands
    static final int SLOTS = 32;                 // look-ahead windows (initial + rolling)

    // ---------- film model ----------
    // Story time = file time (cues are story-linear). The VIDEO is an edit of the story:
    // tau(v) = story played at video position v = v + off (off jumps at cuts).
    // Ideal delay d(v) = v − tau(v) = −off. Skip (off up) and replay (off down) are both
    // physical edits; the file stays monotonic either way.
    static final class Seg {
        final long vFrom, vTo, off;
        Seg(long a, long b, long o) { vFrom = a; vTo = b; off = o; }
    }

    static long tauOff(long v, Seg[] segs) {
        for (Seg s : segs) if (v >= s.vFrom && v < s.vTo) return s.off;
        return segs[segs.length - 1].off;
    }

    static long idealDelay(long v, Seg[] segs) { return -tauOff(v, segs); }

    /** The file's cues (story time): dialogue lines, seeded so every run is identical. */
    static List<long[]> storyCues(long durMs, long seed) {
        List<long[]> out = new ArrayList<>();
        Random r = new Random(seed);
        long t = 500;
        while (t < durMs - 1500) {
            long len = 1200 + r.nextInt(2000);
            if (t + len > durMs) len = durMs - t;
            out.add(new long[]{t, t + len});
            t += len + 600 + r.nextInt(1600);
        }
        return out;
    }

    /** The speech the VIDEO plays: each cue through tau (its video stretches, per segment). */
    static List<long[]> videoSpeech(List<long[]> cues, Seg[] segs) {
        List<long[]> out = new ArrayList<>();
        for (long[] c : cues) {
            for (Seg s : segs) {   // v where tau(v) = story − off lands inside the cue
                long v0 = Math.max(s.vFrom, c[0] - s.off), v1 = Math.min(s.vTo, c[1] - s.off);
                if (v1 > v0) out.add(new long[]{v0, v1});
            }
        }
        out.sort((a, b) -> Long.compare(a[0], b[0]));
        return out;
    }

    /** PCM16 mono 16 kHz: voiced dialogue (harmonics in the voice band, pitch 80-400 Hz, syllable AM);
     *  when musicFrom >= 0, percussion + tones above the voice band there (SpeechMeter counts little). */
    static short[] audio(long durMs, List<long[]> speech, long musicFrom, long musicTo, long seed) {
        int hz = 16000, n = (int) (durMs / 1000) * hz;
        short[] pcm = new short[n];
        Random r = new Random(seed ^ 0x5EED);
        for (long[] s : speech) {
            int a = Math.max(0, (int) (s[0] * hz / 1000)), b = Math.min(n, (int) (s[1] * hz / 1000));
            if (b <= a) continue;
            double f0 = 105 + r.nextInt(40), dur = (b - a) / (double) hz;
            for (int i = a; i < b; i++) {
                double t = (i - a) / (double) hz, tt = i / (double) hz;
                double tail = Math.min(1, Math.max(0, (dur - t) / 0.05));
                double env = Math.min(1, t / 0.02) * tail * (0.65 + 0.35 * Math.sin(2 * Math.PI * 4.2 * tt));
                double f = f0 * (1 + 0.06 * Math.sin(2 * Math.PI * 0.7 * tt));
                double v = 0;
                for (int k = 1; k <= 14; k++) {
                    double fk = k * f;
                    if (fk > 3400) break;
                    double amp = fk < 700 ? 1.0 : fk < 1600 ? 0.65 : 0.35;
                    v += amp * Math.sin(2 * Math.PI * fk * tt) / k;
                }
                int j = i + (int) (r.nextGaussian() * 30);
                if (j >= 0 && j < n) pcm[j] += (short) (v * env * 9000);
            }
        }
        if (musicFrom >= 0) {
            int a = Math.max(0, (int) (musicFrom * hz / 1000)), b = Math.min(n, (int) (musicTo * hz / 1000));
            for (int i = a; i < b; i++) {
                double tt = i / (double) hz;
                double perc = ((long) (tt * 4) % 2 == 0 && (tt * 4 % 1) < 0.12) ? r.nextGaussian() * 0.25 : 0;
                double tone = 0.18 * Math.sin(2 * Math.PI * 5200 * tt) + 0.12 * Math.sin(2 * Math.PI * 6100 * tt);
                pcm[i] += (short) ((perc + tone) * 9000);
            }
        }
        for (int i = 0; i < n; i++) { int v = pcm[i]; pcm[i] = (short) Math.max(-32768, Math.min(32767, v)); }
        return pcm;
    }

    /** The real SpeechMeter DSP over the film's audio (media3 plumbing: configure + queueInput). */
    static float[] measure(short[] pcm) throws Exception {
        SpeechMeter m = new SpeechMeter();
        m.configure(new AudioProcessor.AudioFormat(16000, 1, androidx.media3.common.C.ENCODING_PCM_16BIT));
        m.flush();   // media3 stages the format in configure(); flush() activates it — without this
                     // inputAudioFormat stays NOT_SET (channelCount=-1) and queueInput spins forever
        int chunk = 16000 * 10;
        for (int off = 0; off < pcm.length; off += chunk) {
            int len = Math.min(chunk, pcm.length - off);
            ByteBuffer bb = ByteBuffer.allocate(len * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < len; i++) bb.putShort(pcm[off + i]);
            bb.flip();
            m.queueInput(bb);
        }
        return m.level;
    }

    /** AudioScan.densest, inlined (the class drags in the download stack). */
    static long densest(List<long[]> cues, long fromMs) {
        long best = fromMs, most = -1;
        for (long s = fromMs; s <= fromMs + 12 * 60_000; s += 15_000) {
            int c = 0;
            for (long[] q : cues) if (q[0] >= s && q[0] < s + 180_000) c++;
            if (c > most) { most = c; best = s; }
        }
        return best;
    }

    // ---------- evidence: live meter (played bins only) + look-ahead scan windows ----------
    static final class Evidence {
        final float[] truth;                 // the measured film (SpeechMeter output)
        final float[][] scan = new float[SLOTS][];
        final long[] scanAvailMs = new long[SLOTS];
        final int[] scanFromBin = new int[SLOTS], scanToBin = new int[SLOTS];

        Evidence(float[] truth) {
            this.truth = truth;
            java.util.Arrays.fill(scanAvailMs, -1);
        }

        void openWindow(int w, long fromMs, long toMs, long availMs) {
            scan[w] = new float[truth.length];
            scanFromBin[w] = Math.max(0, (int) (fromMs / BIN));
            scanToBin[w] = Math.min(truth.length - 1, (int) (toMs / BIN));
            for (int i = scanFromBin[w]; i <= scanToBin[w]; i++) scan[w][i] = truth[i];
            scanAvailMs[w] = availMs;
        }

        float[] at(long posMs) {
            float[] out = new float[truth.length];
            int played = (int) (posMs / BIN);
            for (int i = 0; i < out.length; i++) out[i] = i <= played ? truth[i] : -1;   // live: measured as it plays
            for (int w = 0; w < SLOTS; w++) {
                if (scanAvailMs[w] < 0 || scanAvailMs[w] > posMs || scan[w] == null) continue;
                for (int i = scanFromBin[w]; i <= scanToBin[w]; i++) if (out[i] < 0) out[i] = scan[w][i];
            }
            return out;
        }
    }

    static final class Apply {
        final String kind; final long valueMs, posMs, sharp;
        Apply(String k, long v, long p, long s) { kind = k; valueMs = v; posMs = p; sharp = s; }
    }

    static long heard(float[] level) {
        int h = 0;
        for (float v : level) if (v >= 0) h++;
        return h;
    }

    static void mask(float[] level, long posMs, long pastMs, long aheadMs) {
        int at = (int) (posMs / BIN);
        for (int i = 0; i < level.length; i++) if (i < at - pastMs / BIN || i > at + aheadMs / BIN) level[i] = -1;
    }

    // ---------- BEFORE: v2.31.0 syncCheck + synced, ported from upstream 434abc2 ----------
    static final class Before {
        long delayMs, nextCheckMs = 20_000;   // startSync: postDelayed(syncCheck, 20000)
        SubSync.Fit syncSeen;
        int syncAgree, syncFrom, syncTries;
        boolean syncFixed;
        final List<Apply> applies = new ArrayList<>();
        int checks, confirms;

        void run(long durMs, Evidence ev, List<long[]> cues, List<String> log) {
            long t = 0;
            boolean landed = false;
            while (t <= durMs) {
                if (!landed && t >= SCAN_DELAY_MS) {   // the one-shot scan lands → the shipped code re-posts the check at once
                    landed = true;
                    nextCheckMs = Math.min(nextCheckMs, t);
                }
                if (t >= nextCheckMs && nextCheckMs < Long.MAX_VALUE) {
                    checks++;
                    float[] level = ev.at(t);
                    mask(level, t, 600_000, 900_000);   // v2.31 window: 10 min past, 15 min ahead
                    long h = heard(level);
                    SubSync.Fit fit = null;
                    boolean halves = false;
                    try {
                        fit = SubSync.fit(level, cues);
                        halves = fit != null && SubSync.halvesAgree(level, cues, fit);
                    } catch (RuntimeException e) { log.add("fit threw " + e); }
                    int tries = ++syncTries;
                    int seconds = (int) (h / 10);
                    // ---- synced(), v2.31 verbatim ----
                    boolean more = syncFixed || tries < 60;
                    if (fit == null) {
                        syncSeen = null;
                        if (h == 0 && tries >= 3) nextCheckMs = Long.MAX_VALUE;          // "no sound": stops
                        else if (!more) nextCheckMs = Long.MAX_VALUE;
                        else nextCheckMs = t + (syncFixed ? 120_000 : 20_000);
                    } else {
                        boolean same = syncSeen != null && syncSeen.rate == fit.rate && Math.abs(syncSeen.offsetMs - fit.offsetMs) <= 500;
                        syncAgree = same ? syncAgree + 1 : 1;
                        if (!same) syncFrom = seconds;
                        boolean confirmed = halves || same && fit.sharp >= SubSync.SHARP + 1 || syncAgree >= 3 && seconds - syncFrom >= 30;
                        syncSeen = fit;
                        if (!confirmed) nextCheckMs = t + 10_000;
                        else {
                            confirms++;
                            if (Math.abs(fit.offsetMs - delayMs) >= (syncFixed ? 400 : 250)) {
                                delayMs = fit.offsetMs;
                                applies.add(new Apply("global", delayMs, t, Math.round(fit.sharp)));
                                log.add(String.format(Locale.ROOT, "   applied %d ms @%ds sharp=%.1f", delayMs, t / 1000, fit.sharp));
                            }
                            syncFixed = true;
                            syncSeen = null;
                            nextCheckMs = t + (more ? 120_000 : Long.MAX_VALUE);
                        }
                    }
                }
                live[(int) (t / 1000)] = delayMs;
                t += 1000;
            }
        }

        final long[] live = new long[8000];   // the delay in force at each second, as the viewer had it (not the one at the end of the film)

        long delayAt(long posMs) { return live[(int) (posMs / 1000)]; }
    }

    // ---------- AFTER: the v2.32 engine tick + synced + rolling look-ahead (F9), ported from the branch ----------
    static final class After {
        long delayMs, nextFitAt, lastFitPos = -1, lastMapApplyAt = Long.MIN_VALUE;
        long scanToMs = -1; boolean scanBusy; int scanIdx;
        SubSync.Fit syncSeen; SubSync.SyncMap syncSeenMap, warp;
        int syncAgree, syncFrom, syncTries;
        boolean syncFixed;
        final List<Apply> applies = new ArrayList<>();
        final List<long[]> completions = new ArrayList<>();   // {landAt, toMs, slot, fromMs}
        int checks, confirms, fits, scans;

        void run(long durMs, Evidence ev, List<long[]> cues, List<String> log) {
            long t = 0, nextTick = 20_000;   // startSync: postDelayed(syncCheck, 20000)
            boolean landed = false;
            while (t <= durMs) {
                if (!landed && t >= SCAN_DELAY_MS) {   // initial scan lands → immediate check (shipped)
                    landed = true;
                    long from = densest(cues, 0);
                    ev.openWindow(0, Math.max(0, from - 20_000), from + SCAN_AHEAD_MS, t);
                    scanToMs = from + SCAN_AHEAD_MS;
                    nextTick = Math.min(nextTick, t);
                    scans++;
                    log.add(String.format(Locale.ROOT, "   scan0 land @%ds window %ds-%ds", t / 1000, Math.max(0, from - 20_000) / 1000, (from + SCAN_AHEAD_MS) / 1000));
                }
                // rolling look-ahead (F9): playhead within 30 s of the measured window's end (one scan at a time)
                if (!scanBusy && scanToMs > 0 && t > scanToMs - 30_000 && t <= durMs) {
                    scanBusy = true;
                    long from = densest(cues, Math.max(0, t - 30_000)), to = from + SCAN_AHEAD_MS;
                    int w = ++scanIdx;
                    completions.add(new long[]{t + SCAN_DELAY_MS, to, w, Math.max(0, from - 20_000)});
                    scanToMs = -1;
                    log.add(String.format(Locale.ROOT, "   scan kick @%ds window %ds-%ds", t / 1000, Math.max(0, from - 20_000) / 1000, to / 1000));
                }
                while (!completions.isEmpty() && completions.get(0)[0] <= t) {
                    long[] c = completions.remove(0);
                    scanBusy = false;
                    scanToMs = c[1];
                    ev.openWindow((int) c[2], c[3], c[1], t);
                    nextTick = Math.min(nextTick, t);   // scan done → immediate check (shipped)
                    scans++;
                }
                if (t >= nextTick) {
                    checks++;
                    long pos = t;
                    float[] level = ev.at(pos);
                    mask(level, pos, 90_000, 150_000);   // v2.32 window: 90 s past, 150 s ahead
                    if (!(pos < nextFitAt && pos > lastFitPos - 5000)) {   // fit throttle (v2.32)
                        fits++;
                        long h = heard(level);
                        SubSync.Fit fit = null; SubSync.SyncMap map = null; boolean halves = false;
                        try {
                            fit = SubSync.fit(level, cues);
                            map = SubSync.fitMap(level, cues, fit);
                            halves = fit != null && SubSync.halvesAgree(level, cues, fit);
                        } catch (RuntimeException e) { log.add("fit threw " + e); }
                        nextFitAt = pos + Integer.getInteger("every", 2000);   // -Devery=10000: the slowest pace, on a TV whose fits take long
                        lastFitPos = pos;
                        int tries = ++syncTries, seconds = (int) (h / 10);
                        // ---- synced(), v2.32 verbatim (map path first, then the global path) ----
                        if (map != null && !map.isPlain()) {
                            boolean have = warp != null && !warp.isPlain();
                            long now = have ? warp.delayAt(pos) : 0;
                            long want = map.delayAt(pos);
                            boolean sameAsSeen = syncSeenMap != null && Math.abs(syncSeenMap.delayAt(pos) - want) <= 500;
                            boolean confirmedMap = halves || sameAsSeen && map.sharp >= SubSync.SHARP + 1;
                            boolean due3 = t - lastMapApplyAt > 3000;
                            if (confirmedMap && ((have && Math.abs(want - now) >= 250 && due3) || !have)) {
                                warp = map;
                                if (!have) delayMs = 0;
                                lastMapApplyAt = t;
                                confirms++;
                                applies.add(new Apply("map", map.delayAt(pos), t, Math.round(map.sharp)));
                                log.add(String.format(Locale.ROOT, "   map applied @%ds: %s", t / 1000, map.describe()));
                            }
                            syncSeenMap = map;
                        }
                        if (fit != null) {
                            boolean mapActive = warp != null && !warp.isPlain();
                            boolean same = syncSeen != null && syncSeen.rate == fit.rate && Math.abs(syncSeen.offsetMs - fit.offsetMs) <= 500;
                            syncAgree = same ? syncAgree + 1 : 1;
                            if (!same) syncFrom = seconds;
                            boolean confirmed = halves || same && fit.sharp >= SubSync.SHARP + 1 || syncAgree >= 3 && seconds - syncFrom >= 30;
                            syncSeen = fit;
                            if (confirmed) {
                                confirms++;
                                if (!mapActive && Math.abs(fit.offsetMs - delayMs) >= (syncFixed ? 400 : 250)) {
                                    delayMs = fit.offsetMs;
                                    applies.add(new Apply("global", delayMs, t, Math.round(fit.sharp)));
                                    log.add(String.format(Locale.ROOT, "   applied %d ms @%ds sharp=%.1f", delayMs, t / 1000, fit.sharp));
                                }
                                syncFixed = true;
                                syncSeen = null;
                            }
                        } else syncSeen = null;
                    }
                    nextTick = t + 1000;
                }
                live[(int) (t / 1000)] = warp != null && !warp.isPlain() ? warp.delayAt(t) + delayMs : delayMs;
                t += 1000;
            }
        }

        final long[] live = new long[8000];   // the delay in force at each second, as the viewer had it (not the one at the end of the film)

        long delayAt(long posMs) { return live[(int) (posMs / 1000)]; }
    }

    // ---------- metric ----------
    static void report(long durMs, Seg[] segs, long[] cuts, List<Apply> applies, java.util.function.LongUnaryOperator delayAt, List<String> log) {
        long n = 0, over1 = 0, over3 = 0, sum = 0, worst = 0;
        for (long t = 0; t < durMs; t += 1000) {
            long err = Math.abs(delayAt.applyAsLong(t) - idealDelay(t, segs));
            n++; sum += err;
            if (err > 1000) over1++;
            if (err > 3000) over3++;
            if (err > worst) worst = err;
        }
        System.out.println(String.format(Locale.ROOT, "mean|err|=%.2fs over1s=%d(%d%%) over3s=%d(%d%%) worst=%ds applies=%d",
            sum / 1000.0 / n, over1, over1 * 100 / n, over3, over3 * 100 / n, worst / 1000, applies.size()));
        for (long c : cuts) {
            Long best = null;
            for (Apply a : applies) if (a.posMs >= c - 2000 && (best == null || a.posMs < best)) best = a.posMs;
            System.out.println(String.format(Locale.ROOT, "  cut @%ds: first apply %s", c / 1000,
                best == null ? "NEVER" : String.format(Locale.ROOT, "%+ds (video position of apply)", (best - c) / 1000)));
        }
        for (Seg s : segs) {
            long sn = 0, so = 0, ss = 0;
            for (long t = s.vFrom; t < s.vTo; t += 10_000) {
                long err = Math.abs(delayAt.applyAsLong(t) - idealDelay(t, segs));
                sn++; ss += err; if (err > 1000) so++;
            }
            System.out.println(String.format(Locale.ROOT, "  segment %5ds-%5ds ideal=%+dms mean|err|=%.2fs over1s=%d/%d",
                s.vFrom / 1000, s.vTo / 1000, -s.off, ss / 1000.0 / sn, so, sn));
        }
        for (String l : log) System.out.println(l);
    }

    // ---------- films ----------
    static Seg[] ramayanaSegs() {
        return new Seg[]{new Seg(0, 1_080_000, 0), new Seg(1_080_000, 1_800_000, 40_000),
            new Seg(1_800_000, 2_640_000, -40_000), new Seg(2_640_000, 2_703_000, -30_000)};
    }

    static void runFilm(String name, long durMs, Seg[] segs, long musicFrom, long musicTo, List<long[]> cues) throws Exception {
        List<long[]> speech = videoSpeech(cues, segs);
        short[] pcm = audio(durMs, speech, musicFrom, musicTo, name.hashCode());
        float[] level = measure(pcm);
        System.out.println("FILM " + name + " dur=" + durMs / 1000 + "s cues=" + cues.size() + " speech=" + speech.size());
        System.out.flush();
        long[] cuts = new long[segs.length - 1];
        for (int i = 1; i < segs.length; i++) cuts[i - 1] = segs[i].vFrom;

        Evidence ev = new Evidence(level);
        List<String> blog = new ArrayList<>(), alog = new ArrayList<>();
        Before b = new Before();
        b.run(durMs, ev, cues, blog);
        System.out.println("== " + name + " (before) ==");
        System.out.println("BEFORE checks=" + b.checks + " confirms=" + b.confirms + " applies=" + b.applies.size() + " final=" + b.delayMs / 1000 + "s");
        report(durMs, segs, cuts, b.applies, b::delayAt, blog);

        After a = new After();
        a.run(durMs, ev, cues, alog);
        System.out.println("== " + name + " (after) ==");
        System.out.println("AFTER checks=" + a.checks + " fits=" + a.fits + " scans=" + a.scans + " confirms=" + a.confirms + " applies=" + a.applies.size());
        report(durMs, segs, cuts, a.applies, a::delayAt, alog);
        if (musicFrom >= 0) {
            long inside = a.applies.stream().filter(x -> x.posMs > musicFrom && x.posMs < musicTo).count();
            System.out.println("  applies inside music bed [" + musicFrom / 1000 + "s," + musicTo / 1000 + "s): " + inside + (inside == 0 ? "  PASS (frozen)" : "  FAIL"));
        }
        System.out.println();
    }

    public static void main(String[] args) throws Exception {
        SubSync.SHARP = 5;
        String only = args.length > 0 ? args[0] : "";
        long dur = 2_703_000;
        Seg[] segs = ramayanaSegs();
        List<long[]> cues = storyCues(dur, 42);

        // 1) the claim: Ramayana-twin piecewise +40/−40/−30
        if (only.isEmpty() || only.equals("ramayana")) runFilm("ramayana", dur, segs, -1, -1, cues);

        // 2) control: constant +2.3 s (the base case both must fix)
        if (only.isEmpty() || only.equals("control")) {
            Seg[] ctrl = new Seg[]{new Seg(0, dur, -2_300)};
            runFilm("control", dur, ctrl, -1, -1, cues);
        }

        // 3) wrong-movie file: another film's cue pattern — honest "not sure", never applied
        if (only.isEmpty() || only.equals("wrong-file")) {
            List<long[]> wrong = storyCues(dur, 99);
            for (long[] c : wrong) { c[0] += 90_000; c[1] += 90_000; }
            runFilm("wrong-file", dur, segs, -1, -1, wrong);
        }

        // 4) music over a cut: no apply from inside the music bed
        if (only.isEmpty() || only.equals("music-cut")) {
            Seg[] music = new Seg[]{new Seg(0, 600_000, 0), new Seg(600_000, dur, 40_000)};
            runFilm("music-cut", dur, music, 600_000, 1_200_000, cues);
        }
    }
}
