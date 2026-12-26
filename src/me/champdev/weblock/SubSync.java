package me.champdev.weblock;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lines a subtitle file up with the video's speech (ffsubsync's idea, small): the player measures how much voiced speech
 * is every 0.1 s (SpeechMeter); each bin is taken against the 2 s around it, so pauses stand out and a loud scene doesn't pull
 * the lines to it. The file's lines are tried at every shift up to 4 minutes either way and at the frame-rate stretches; the
 * place where the lines sit on the louder bins wins when it stands well clear of every other. Plain Java (test/SubSyncTest.java).
 * Checked against real films (2026-11): the sound of Tears of Steel and His Girl Friday run through SpeechMeter, their
 * subtitle releases shifted and stretched; with SpeechMeter's voiced speech band, at SHARP 5 no wrong answer in 150 tries
 * (raw loudness: wrong almost always). A change is still made only when two checks agree (or both halves of what was heard).
 */
final class SubSync {
    static final int BIN_MS = 100, RANGE_MS = 240_000;
    static final int LOCAL = 20;   // bins either side a bin's loudness is measured against
    static double SHARP = 5;
    /** What the last fit saw, per rate (for the log). */
    static String why = "";

    /** Start and end (ms) of every line in an .srt, .vtt or .ass file. */
    static List<long[]> cues(File f) throws IOException {
        return cues(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    }

    static final Pattern ARROW = Pattern.compile("(\\d+):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d+):(\\d{2}):(\\d{2})[,.](\\d{1,3})");
    static final Pattern SHORT_ARROW = Pattern.compile("(?m)^(\\d{2}):(\\d{2})[.](\\d{3})\\s*-->\\s*(\\d{2}):(\\d{2})[.](\\d{3})");   // WebVTT mm:ss.ttt
    static final Pattern ASS = Pattern.compile("(?m)^Dialogue:\\s*[^,]*,(\\d+):(\\d{2}):(\\d{2})\\.(\\d{2}),(\\d+):(\\d{2}):(\\d{2})\\.(\\d{2}),");

    static List<long[]> cues(String text) {
        List<long[]> out = new ArrayList<>();
        Matcher m = ARROW.matcher(text);
        while (m.find()) out.add(new long[]{ms(m, 1), ms(m, 5)});
        if (out.isEmpty()) {
            Matcher v = SHORT_ARROW.matcher(text);
            while (v.find()) out.add(new long[]{(Long.parseLong(v.group(1)) * 60 + Long.parseLong(v.group(2))) * 1000 + Long.parseLong(v.group(3)),
                (Long.parseLong(v.group(4)) * 60 + Long.parseLong(v.group(5))) * 1000 + Long.parseLong(v.group(6))});
        }
        Matcher a = ASS.matcher(text);
        while (a.find()) out.add(new long[]{ms(a, 1), ms(a, 5)});
        return out;
    }

    private static long ms(Matcher m, int g) {
        String frac = m.group(g + 3);
        long f = Long.parseLong(frac) * (frac.length() == 1 ? 100 : frac.length() == 2 ? 10 : 1);
        return ((Long.parseLong(m.group(g)) * 60 + Long.parseLong(m.group(g + 1))) * 60 + Long.parseLong(m.group(g + 2))) * 1000 + f;
    }

    /** Where a file's lines belong: a line timed t (ms) shows at t * rate + offsetMs of the video. */
    static final class Fit {
        final long offsetMs;
        final double rate, sharp, ratio;   // sharp: how far the winner stood above every other place, in standard deviations; ratio: against the next best one

        Fit(long offsetMs, double rate, double sharp, double ratio) { this.offsetMs = offsetMs; this.rate = rate; this.sharp = sharp; this.ratio = ratio; }

        long at(long t) { return Math.round(t * rate) + offsetMs; }
    }

    /** Whether the first and the second half of what was measured, each fitted on its own, land on the same place (a check that needs no waiting). */
    static boolean halvesAgree(float[] level, List<long[]> cues, Fit fit) {
        int measured = 0;
        for (float v : level) if (v >= 0) measured++;
        float[] a = level.clone(), b = level.clone();
        for (int i = 0, k = 0; i < level.length; i++) if (level[i] >= 0) { if (k++ < measured / 2) b[i] = -1; else a[i] = -1; }
        for (float[] half : new float[][]{a, b}) {
            Fit h = fit(half, cues);
            if (h == null || h.rate != fit.rate || Math.abs(h.offsetMs - fit.offsetMs) > 500) return false;
        }
        return true;
    }

    /** A file made for another frame rate drifts: 25 fps (PAL) against 23.976 (film and web) is 3.7 minutes over 90. */
    static final double[] RATES = rates();

    /** The frame-rate pairs, then every 0.25 % from -3 % to +3 % (an old print or a sped-up copy drifts by an odd amount). */
    private static double[] rates() {
        double[] fixed = {1, 25 / 23.976, 23.976 / 25, 24 / 23.976, 23.976 / 24, 25 / 24.0, 24 / 25.0};
        double[] out = java.util.Arrays.copyOf(fixed, fixed.length + 24);
        for (int i = 0, k = fixed.length; i <= 24; i++) if (i != 12) out[k++] = 0.97 + i * 0.0025;
        return out;
    }

    /** The measured sound, ready to score lines on: prefix sums of how much each bin stands out as speech, and of how many bins were measured. */
    private static final class Sound {
        final int n;
        int measured, first = -1, last;
        final double[] zs;
        final int[] cs;

        Sound(float[] level) {
            n = level.length;
            // Loudness against the 2 s around it: speech stands out from its pauses, while a loud scene (a fight, music) is not
            // "more speech" (on raw loudness the lines were drawn to the loudest stretch of the film, not to the talking)
            double[] lg = new double[n], ls = new double[n + 1];
            cs = new int[n + 1];
            for (int i = 0; i < n; i++) {
                boolean m = level[i] >= 0;
                if (m) { measured++; if (first < 0) first = i; last = i; }
                lg[i] = m ? Math.log(level[i] + 1e-9) : 0;
                ls[i + 1] = ls[i] + lg[i];
                cs[i + 1] = cs[i] + (m ? 1 : 0);
            }
            double sum = 0, sq = 0;
            for (int i = 0; i < n; i++) if (level[i] >= 0) {
                int a = Math.max(0, i - LOCAL), b = Math.min(n, i + LOCAL + 1);
                lg[i] -= (ls[b] - ls[a]) / (cs[b] - cs[a]);
                sum += lg[i]; sq += lg[i] * lg[i];
            }
            double mean = sum / Math.max(1, measured), sd = Math.sqrt(Math.max(1e-12, sq / Math.max(1, measured) - mean * mean));
            zs = new double[n + 1];
            for (int i = 0; i < n; i++) zs[i + 1] = zs[i] + (level[i] >= 0 ? (lg[i] - mean) / sd : 0);
        }
    }

    /** The lines at one rate, scored at every shift up to 4 minutes either way. */
    private static final class Row {
        static final int RANGE = RANGE_MS / BIN_MS;
        final double[] score = new double[2 * RANGE + 1];
        final int[] counts = new int[2 * RANGE + 1];   // measured bins under the lines at each place
        final double mean, sd, sharp, ratio;   // sharp: how far the best place stands above them all, in standard deviations (a wrong file or noise: about 4); ratio: against the next best one
        final int top, count;                  // count: measured bins under the lines at the best place

        Row(Sound s, List<long[]> cues, double rate) {
            List<int[]> on = spans(cues, rate, s.first - RANGE, s.last + RANGE);
            int t = 0;
            double all = 0, all2 = 0, second = 0;
            for (int i = 0; i < score.length; i++) {
                double z = 0;
                int c = 0, d = i - RANGE;
                for (int[] sp : on) {   // with the lines moved d later, the line at bins [a, b] shows at [a + d, b + d]
                    int a = Math.max(0, Math.min(s.n, sp[0] + d)), b = Math.max(0, Math.min(s.n, sp[1] + d + 1));
                    z += s.zs[b] - s.zs[a];
                    c += s.cs[b] - s.cs[a];
                }
                score[i] = c >= 150 ? z / Math.sqrt(c) : 0;   // 15 s of lines at least: one line on one loud word is no place
                counts[i] = c;
                if (score[i] > score[t]) t = i;
                all += score[i];
                all2 += score[i] * score[i];
            }
            for (int i = 0; i < score.length; i++) if (Math.abs(i - t) > 20 && score[i] > second) second = score[i];   // 2 s away
            top = t;
            count = counts[t];
            mean = all / score.length;
            sd = Math.sqrt(Math.max(1e-12, all2 / score.length - mean * mean));
            sharp = (score[t] - mean) / sd;
            ratio = second > 0 ? score[t] / second : 99;
        }

        long offsetMs() { return (long) (top - RANGE) * BIN_MS; }

        /** Whether enough lines sit on measured sound at this place to say anything about it. */
        boolean judged(long offsetMs) {
            int i = (int) (offsetMs / BIN_MS) + RANGE;
            return i >= 0 && i < counts.length && counts[i] >= 150;
        }

        /** How far a place (within 1 s) stands above them all. */
        double sharpAt(long offsetMs) {
            double best = -99;
            for (int i = (int) (offsetMs / BIN_MS) + RANGE - 10, k = 0; k <= 20; i++, k++) if (i >= 0 && i < score.length) best = Math.max(best, score[i]);
            return (best - mean) / sd;
        }
    }

    /**
     * Where the lines sit on the speech, or null when unsure: too little measured, too few lines in it, or no clear winner.
     * level[i] = loudness of the dialogue band in 0.1 s bin i of the video, negative = not measured (not played yet).
     * Every rate in RATES is tried at every shift up to 4 minutes either way; another rate than 1 must clearly beat 1 (over a
     * short stretch they all fit the same, and most files are right).
     */
    static Fit fit(float[] level, List<long[]> cues) {
        Sound s = new Sound(level);
        if (s.measured < 900) return null;                       // 90 s of sound at least
        Fit best = null;
        double bestSharp = 0, bestOne = 0;
        String said = "";
        for (double rate : RATES) {
            boolean odd = rate != 1 && !isPair(rate);   // a stretch off the frame-rate pairs must stand out more (more of them to fit by luck)
            if (odd && s.last - s.first < 6000) continue;   // ... and over 10 minutes: 0.75 % is a second in two
            Row r = new Row(s, cues, rate);
            if (rate == 1 || r.sharp > SHARP) said += String.format(java.util.Locale.ROOT, "x%.4f %+.1fs sharp %.1f ratio %.2f lines %ds; ", rate, r.offsetMs() / 1000.0, r.sharp, r.ratio, r.count / 10);
            if (r.count < 150 || r.score[r.top] <= 0 || r.sharp < (odd ? SHARP + 0.5 : SHARP) || r.ratio < 1.25) continue;   // 15 s of lines at least
            if (rate == 1) bestOne = r.sharp;
            if (r.sharp > (rate == 1 ? bestSharp : Math.max(bestSharp, bestOne + 1))) {
                bestSharp = r.sharp;
                best = new Fit(r.offsetMs(), rate, r.sharp, r.ratio);
            }
        }
        why = said;
        return best;
    }

    /**
     * Follows one file through one video: when to line it up, and when to leave it alone. Measured on eight films (2026-12): the
     * best place in 2 minutes of sound is the right one 4 times in 10, in 4 minutes 3 in 4, in 8 minutes 97 in 100, and a wrong one
     * can look as clear as "sharp 6". So the first answer needs a winner no wrong one came near (or two halves that agree), and
     * lines that sit right move far only when another place clearly wins the last minutes over theirs, and still does a minute later.
     * (No false move in 32 runs of whole films; a scene cut or added is followed 3 to 9 minutes later, later where few people talk.)
     */
    static final class Tracker {
        static final double SURE_SHARP = 6.5, SURE_RATIO = 1.6, MOVE_SHARP = 5.5, MOVE_RATIO = 1.4, DEAD = 3.5;
        static final int TRIES = 75;   // 25 minutes: a file that fits no better by then is another film's, and one day fits by luck
        final List<long[]> cues;
        Fit held;                // where the lines are now; null = not lined up yet
        private Fit seen;        // another place, seen since seenAt (bins)
        private int seenAt, tries;

        Tracker(List<long[]> cues) { this.cues = cues; }

        /** Everything measured so far and where the video is (bins): the new place when the lines must move, else null. */
        Fit check(float[] level, int at) {
            if (held == null) {
                if (++tries > TRIES) return null;
                float[] l = window(level, at - 6000, at + 9000);
                Fit f = fit(l, cues);
                if (f == null || !(f.sharp >= SURE_SHARP && f.ratio >= SURE_RATIO || halvesAgree(l, cues, f))) return null;
                return held = f;
            }
            Sound s = new Sound(window(level, at - 2400, at + 600));   // the last minutes only: after a cut the rest of the film sits elsewhere
            if (s.measured < 1500) return null;
            Row r = new Row(s, cues, held.rate);
            long to = r.offsetMs(), off = Math.abs(to - held.offsetMs);
            double now = r.sharpAt(held.offsetMs);
            why = String.format(java.util.Locale.ROOT, "at %+.1fs %.1f, best %+.1fs sharp %.1f ratio %.2f", held.offsetMs / 1000.0, now, to / 1000.0, r.sharp, r.ratio);
            boolean clear = r.count >= 150 && r.sharp >= MOVE_SHARP && r.ratio >= MOVE_RATIO;
            if (off < 400 || !clear || off > 2000 && (!r.judged(held.offsetMs) || now > DEAD && r.sharp - now < 3)) { seen = null; return null; }
            if (seen == null || Math.abs(seen.offsetMs - to) > 500) { seen = new Fit(to, held.rate, r.sharp, r.ratio); seenAt = at; return null; }
            if (Math.abs(at - seenAt) < 600) return null;
            seen = null;
            return held = new Fit(to, held.rate, r.sharp, r.ratio);
        }

        /** It gave up: not lined up in TRIES checks. */
        boolean over() { return held == null && tries > TRIES; }

        private static float[] window(float[] level, int from, int to) {
            float[] l = level.clone();
            for (int i = 0; i < l.length; i++) if (i < from || i > to) l[i] = -1;
            return l;
        }
    }

    private static boolean isPair(double rate) {
        for (int i = 1; i < 7; i++) if (RATES[i] == rate) return true;
        return false;
    }

    /** The lines' bins at this rate, overlaps merged, only those that can land in [from, to]. */
    private static List<int[]> spans(List<long[]> cues, double rate, int from, int to) {
        List<int[]> all = new ArrayList<>();
        for (long[] c : cues) {
            int a = (int) (c[0] * rate / BIN_MS), b = (int) (c[1] * rate / BIN_MS);
            if (b >= a && b >= from && a <= to) all.add(new int[]{a, b});
        }
        all.sort((x, y) -> Integer.compare(x[0], y[0]));
        List<int[]> out = new ArrayList<>();
        for (int[] sp : all) {
            int[] prev = out.isEmpty() ? null : out.get(out.size() - 1);
            if (prev != null && sp[0] <= prev[1] + 1) prev[1] = Math.max(prev[1], sp[1]); else out.add(sp);
        }
        return out;
    }

    /** The file's text with every cue time t moved to t * rate (SubRip and WebVTT timing lines, ASS Dialogue lines), for a file made for another frame rate. */
    static String rescale(String text, double rate) {
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            boolean ass = line.startsWith("Dialogue:");
            if (ass || line.contains("-->")) {
                Matcher m = TIME.matcher(line);
                StringBuffer b = new StringBuffer();
                for (int left = 2; left > 0 && m.find(); left--) m.appendReplacement(b, Matcher.quoteReplacement(scaled(m, rate)));
                m.appendTail(b);
                line = b.toString();
            }
            out.append(line).append('\n');
        }
        return out.substring(0, out.length() - 1);
    }

    static final Pattern TIME = Pattern.compile("(?:(\\d+):)?(\\d{2}):(\\d{2})([,.])(\\d{1,3})");

    /** One time, scaled, written the way it was (hours or not and their width, separator, centiseconds or milliseconds). */
    private static String scaled(Matcher m, double rate) {
        String h = m.group(1), frac = m.group(5);
        long ms = ((h == null ? 0 : Long.parseLong(h)) * 3600 + Long.parseLong(m.group(2)) * 60 + Long.parseLong(m.group(3))) * 1000
            + Long.parseLong(frac) * (frac.length() == 1 ? 100 : frac.length() == 2 ? 10 : 1);
        long t = Math.round(ms * rate), hours = t / 3600000;
        String head = h == null && hours == 0 ? "" : String.format(java.util.Locale.ROOT, h != null && h.length() == 1 ? "%d:" : "%02d:", hours);
        String tail = frac.length() == 2 ? String.format(java.util.Locale.ROOT, "%02d", t % 1000 / 10) : String.format(java.util.Locale.ROOT, "%03d", t % 1000);
        return head + String.format(java.util.Locale.ROOT, "%02d:%02d", t / 60000 % 60, t / 1000 % 60) + m.group(4) + tail;
    }
}
