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
        final double rate, sharp;   // sharp: how far the winner stood above every other place, in standard deviations

        Fit(long offsetMs, double rate, double sharp) { this.offsetMs = offsetMs; this.rate = rate; this.sharp = sharp; }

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

    /**
     * Where the lines sit on the speech, or null when unsure: too little measured, too few lines in it, or no clear winner.
     * level[i] = loudness of the dialogue band in 0.1 s bin i of the video, negative = not measured (not played yet).
     * Every rate in RATES is tried at every shift up to 4 minutes either way; another rate than 1 must clearly beat 1 (over a
     * short stretch they all fit the same, and most files are right).
     */
    static Fit fit(float[] level, List<long[]> cues) {
        int n = level.length, measured = 0, first = -1, last = 0;
        double sum, sq;
        for (int i = 0; i < n; i++) if (level[i] >= 0) {
            measured++;
            if (first < 0) first = i;
            last = i;
        }
        if (measured < 900) return null;                       // 90 s of sound at least
        // Loudness against the 2 s around it: speech stands out from its pauses, while a loud scene (a fight, music) is not
        // "more speech" (on raw loudness the lines were drawn to the loudest stretch of the film, not to the talking)
        double[] lg = new double[n], ls = new double[n + 1];
        int[] lc = new int[n + 1];
        for (int i = 0; i < n; i++) {
            boolean m = level[i] >= 0;
            lg[i] = m ? Math.log(level[i] + 1e-9) : 0;
            ls[i + 1] = ls[i] + lg[i];
            lc[i + 1] = lc[i] + (m ? 1 : 0);
        }
        sum = 0; sq = 0;
        for (int i = 0; i < n; i++) if (level[i] >= 0) {
            int a = Math.max(0, i - LOCAL), b = Math.min(n, i + LOCAL + 1);
            lg[i] -= (ls[b] - ls[a]) / (lc[b] - lc[a]);
            sum += lg[i]; sq += lg[i] * lg[i];
        }
        double mean = sum / measured, sd = Math.sqrt(Math.max(1e-12, sq / measured - mean * mean));
        // prefix sums over the video's bins: z (speech score, 0 where not measured) and how many were measured
        double[] zs = new double[n + 1];
        int[] cs = new int[n + 1];
        for (int i = 0; i < n; i++) {
            boolean m = level[i] >= 0;
            zs[i + 1] = zs[i] + (m ? (lg[i] - mean) / sd : 0);
            cs[i + 1] = cs[i] + (m ? 1 : 0);
        }
        int range = RANGE_MS / BIN_MS;
        Fit best = null;
        double bestSharp = 0, bestOne = 0;
        why = "";
        for (double rate : RATES) {
            List<int[]> on = spans(cues, rate, first - range, last + range);
            double[] score = new double[2 * range + 1];
            int[] count = new int[2 * range + 1];
            for (int d = -range; d <= range; d++) {
                double s = 0;
                int c = 0;
                for (int[] sp : on) {   // with the lines moved d later, the line at bins [a, b] shows at [a + d, b + d]
                    int a = Math.max(0, Math.min(n, sp[0] + d)), b = Math.max(0, Math.min(n, sp[1] + d + 1));
                    s += zs[b] - zs[a];
                    c += cs[b] - cs[a];
                }
                score[d + range] = c > 0 ? s / Math.sqrt(c) : 0;
                count[d + range] = c;
            }
            int top = 0;
            double all = 0, all2 = 0;
            for (int i = 0; i < score.length; i++) { if (score[i] > score[top]) top = i; all += score[i]; all2 += score[i] * score[i]; }
            double second = 0;
            for (int i = 0; i < score.length; i++) if (Math.abs(i - top) > 20 && score[i] > second) second = score[i];   // 2 s away
            // how far the winner stands above every other shift, in standard deviations of them all (a wrong file or noise: about 4)
            double m = all / score.length, sharp = (score[top] - m) / Math.sqrt(Math.max(1e-12, all2 / score.length - m * m));
            if (rate == 1 || sharp > SHARP) why += String.format(java.util.Locale.ROOT, "x%.4f %+.1fs sharp %.1f ratio %.2f lines %ds; ",
                rate, (top - range) * BIN_MS / 1000.0, sharp, second > 0 ? score[top] / second : 99, count[top] / 10);
            boolean odd = rate != 1 && !isPair(rate);   // a stretch off the frame-rate pairs must stand out more (more of them to fit by luck)
            if (count[top] < 150 || score[top] <= 0 || sharp < (odd ? SHARP + 0.5 : SHARP) || score[top] < 1.25 * second) continue;   // 15 s of lines at least
            if (rate == 1) bestOne = sharp;
            if (sharp > (rate == 1 ? bestSharp : Math.max(bestSharp, bestOne + 1))) {
                bestSharp = sharp;
                best = new Fit((long) (top - range) * BIN_MS, rate, sharp);
            }
        }
        return best;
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

    // ── v2.32: the continuous piecewise engine's core ───────────────────────
    //
    // One global (offset, rate) cannot follow a film whose cut differs from the file's by
    // scenes (a CAM print, a recap, another edit): the true mapping file-time -> video-time
    // is piecewise. This block fits a SEGMENTED map from the same SpeechMeter evidence the
    // global fit uses, with the same sharpness discipline. All of it is plain static math
    // so test/SubSyncTest.java and the lab drive the exact shipped code.

    static final int PIECE_MIN_BINS = 300;      // 30 s of measured evidence at least per piece
    static volatile boolean TRACE = false;      // lab diagnostic only
    /** The last fitMap's global seed (the engine's rate/stretch decision; null when the seed was unsure). */
    static Fit lastSeed;
    static final double PIECE_SUPPORT = 0.25;   // of the measured bins in a piece's span under a line (dialogue files cover 30-50% of the timeline; music/silence the rest)
    static final long JOINT_GRID_MS = 30_000;   // candidate joints every 30 s of video time
    static final long FITLOCAL_RADIUS_MS = 240_000;   // as wide as fit()'s own search
    static final int FITLOCAL_COARSE = 500;     // ms between coarse positions
    static final int FITLOCAL_FINE = 100;       // ms between refined positions

    /**
     * A piecewise map file-time -> video-time: on [from_i, from_{i+1}) the file's cue
     * timed t (ms, original file time) shows at video time t*rate_i + off_i. The first
     * piece starts at 0 and covers backward; the last covers to the end. A joint where
     * the offset steps is a different cut of the film (a missing scene); a joint where
     * only the rate changes stays value-continuous (a frame-rate change).
     */
    static final class SyncMap {
        static final int MAX_PIECES = 8;
        /** {fromMs, rateMicro = rate * 1e6, offMs}: videoT = fileT*rate + off on [from, next.from). */
        final long[][] pieces;
        final double sharp;     // the weakest piece's sharpness (the chain is as strong as that)
        final double support;   // the weakest piece's support
        final long coveredFromMs, coveredToMs;   // the video range the map was measured on
        final int steps;        // how many joints are steps (missing-scene cuts)

        SyncMap(long[][] pieces, double sharp, double support, long from, long to, int steps) {
            this.pieces = pieces; this.sharp = sharp; this.support = support; this.coveredFromMs = from; this.coveredToMs = to; this.steps = steps;
        }

        public static final SyncMap PLAIN = new SyncMap(new long[][]{{0, 1_000_000, 0}}, 0, 0, 0, 0, 0);

        /** Video time the file's cue timed fileMs shows at. */
        long at(long fileMs) {
            long[] p = pieces[0];
            for (long[] q : pieces) if (q[0] <= fileMs) p = q;   // the last piece starting at or before t
            return Math.round(fileMs * (p[1] / 1e6d)) + p[2];
        }

        /** File time the renderer queries at video time videoMs: the SMALLEST file time whose at()
         *  reaches videoMs. at() rises inside a piece and steps down at a cut, so the pieces are
         *  walked in order — a whole-range binary search over the stepped at() lands on either
         *  side of the step, and on the file's gap side it queries a stretch with no cues at all
         *  (a blank subtitle in the seconds before every cut). */
        long inv(long videoMs) {
            for (int i = 0; i < pieces.length; i++) {
                long[] p = pieces[i];
                long end = i + 1 < pieces.length ? pieces[i + 1][0] : Long.MAX_VALUE;
                long f = (long) Math.ceil((videoMs - p[2]) / (p[1] / 1e6d));
                if (f < p[0]) f = p[0];
                if (f < end) return f;   // this piece reaches videoMs inside its own range
            }
            return 0;   // below the first piece
        }

        /** Only the PLAIN sentinel (never a fitted map, even one that happens to measure identity). */
        boolean isPlain() { return this == PLAIN; }

        /** Effective delay at playhead videoMs (what a constant-offset renderer would need to match this map). */
        long delayAt(long videoMs) { long f = inv(videoMs); return videoMs - f; }

        String describe() {
            StringBuilder sb = new StringBuilder(pieces.length + "pc");
            for (long[] p : pieces) sb.append(String.format(java.util.Locale.ROOT, " [%ds:%+ds x%.4f]", p[0] / 1000, p[2] / 1000, p[1] / 1e6d));
            return sb.append(String.format(java.util.Locale.ROOT, " sharp=%.1f sup=%.2f cover=%ds-%ds steps=%d", sharp, support, coveredFromMs / 1000, coveredToMs / 1000, steps)).toString();
        }

        String toJson() {
            StringBuilder sb = new StringBuilder("[");
            for (long[] p : pieces) {
                if (sb.length() > 1) sb.append(',');
                sb.append(String.format(java.util.Locale.ROOT, "{\"from\":%d,\"rate\":%.6f,\"off\":%d}", p[0], p[1] / 1e6d, p[2]));
            }
            return sb.append(']').toString();
        }

        static SyncMap fromJson(String s) {
            try {
                java.util.List<long[]> ps = new java.util.ArrayList<>();
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{\"from\":(-?\\d+),\"rate\":([0-9.eE+-]+),\"off\":(-?\\d+)\\}").matcher(s);
                while (m.find()) ps.add(new long[]{Long.parseLong(m.group(1)), Math.round(Double.parseDouble(m.group(2)) * 1e6d), Long.parseLong(m.group(3))});
                if (ps.isEmpty()) return null;
                return new SyncMap(ps.toArray(new long[0][]), 0, 0, 0, 0, 0);
            } catch (RuntimeException e) { return null; }
        }
    }

    /**
     * The position the subtitle renderer is handed for video position posUs (both in µs): the file
     * time the map puts at this video time (the warp), then the manual Timing on top. delayAt() is
     * the renderer's own quantity — it is what a constant-offset shift of posUs must subtract to
     * land on that file time; feeding inv() (a file time) into the same slot instead would pass a
     * near-constant position and freeze the cue list. An absent or plain map keeps the v2.31
     * behaviour: the video time itself, moved only by the manual Timing.
     */
    static long shift(long posUs, long delayMs, SyncMap map) {
        if (map == null || map.isPlain()) return posUs - delayMs * 1000;
        return posUs - map.delayAt(posUs / 1000) * 1000 - delayMs * 1000;
    }

    /**
     * The evidence of one fit, with fit()'s own normalization (identical math, kept
     * separate so the shipped fit() stays byte-for-byte what it was): every measured
     * bin's log loudness against the 2 s around it, standardized, plus prefix sums so
     * any placement scores in O(1) per span.
     */
    static final class Evidence {
        final float[] level;
        final List<long[]> cues;
        final double[] zs;    // zs[i+1] - zs[i] = z of bin i (0 where not measured)
        final int[] cs;       // cs[i+1] - cs[i] = 1 where measured
        final int n;

        Evidence(float[] level, List<long[]> cues) {
            this.level = level; this.cues = cues; this.n = level.length;
            double[] lg = new double[n], ls = new double[n + 1];
            int[] lc = new int[n + 1];
            int measured = 0;
            for (int i = 0; i < n; i++) {
                boolean m = level[i] >= 0;
                if (m) measured++;
                lg[i] = m ? Math.log(level[i] + 1e-9) : 0;
                ls[i + 1] = ls[i] + lg[i];
                lc[i + 1] = lc[i] + (m ? 1 : 0);
            }
            double sum = 0, sq = 0;
            for (int i = 0; i < n; i++) if (level[i] >= 0) {
                int a = Math.max(0, i - LOCAL), b = Math.min(n, i + LOCAL + 1);
                lg[i] -= (ls[b] - ls[a]) / (lc[b] - lc[a]);
                sum += lg[i]; sq += lg[i] * lg[i];
            }
            double mean = sum / Math.max(1, measured), sd = Math.sqrt(Math.max(1e-12, sq / Math.max(1, measured) - mean * mean));
            zs = new double[n + 1];
            cs = new int[n + 1];
            for (int i = 0; i < n; i++) {
                boolean m = level[i] >= 0;
                zs[i + 1] = zs[i] + (m ? (lg[i] - mean) / sd : 0);
                cs[i + 1] = cs[i] + (m ? 1 : 0);
            }
        }

        int measured() { return cs[n]; }

        int measured(long fromMs, long toMs) {
            int a = Math.max(0, (int) (fromMs / BIN_MS)), b = Math.min(n, (int) (toMs / BIN_MS + 1));
            if (b <= a) return 0;
            return cs[b] - cs[a];
        }

        long firstMs() { for (int i = 0; i < n; i++) if (level[i] >= 0) return i * 100L; return 0; }
        long lastMs() { for (int i = n - 1; i >= 0; i--) if (level[i] >= 0) return (i + 1) * 100L; return 0; }
    }

    /**
     * One local (offset at a fixed rate) fit over [fromMs, toMs] of video time, searched
     * +/- FITLOCAL_RADIUS_MS around aroundMs: a 500 ms coarse scan (the sharpness is
     * measured on this grid, as fit() measures it on its own), then a 100 ms refine around
     * the peak. The accept discipline is fit()'s: sharp >= SHARP, the winner 1.25x over
     * the best 2 s away, at least 15 s of lines under it. Returns null when not sure.
     */
    static Fit fitLocal(Evidence ev, double rate, long fromMs, long toMs, long aroundMs) {
        int n = ev.n;
        int lo = Math.max(0, (int) (fromMs / BIN_MS)), hi = Math.min(n - 1, (int) (toMs / BIN_MS));
        if (hi - lo < 60) return null;
        // spans at this rate that can land in the searched range
        List<int[]> on = new ArrayList<>();
        long landFrom = (long) (lo - FITLOCAL_RADIUS_MS / BIN_MS) * 1, landTo = hi + FITLOCAL_RADIUS_MS / BIN_MS;
        for (long[] c : ev.cues) {
            int a = (int) Math.round(c[0] * rate / BIN_MS), b = (int) Math.round(c[1] * rate / BIN_MS);
            if (b >= a && b >= landFrom && a <= landTo) on.add(new int[]{a, b});
        }
        if (on.isEmpty()) return null;
        on.sort(java.util.Comparator.comparingInt(x -> x[0]));
        List<int[]> spans = new ArrayList<>();
        for (int[] sp : on) {
            int[] prev = spans.isEmpty() ? null : spans.get(spans.size() - 1);
            if (prev != null && sp[0] <= prev[1] + 1) prev[1] = Math.max(prev[1], sp[1]);
            else spans.add(sp);
        }
        // coarse grid around `around`
        long aroundBins = aroundMs / BIN_MS;
        int radius = (int) (FITLOCAL_RADIUS_MS / BIN_MS);
        int step = FITLOCAL_COARSE / BIN_MS;
        int count = 2 * radius / step + 1;
        double[] score = new double[count];
        int[] lines = new int[count];
        for (int k = 0; k < count; k++) {
            int d = (int) (aroundBins - radius + k * step);
            double s = 0; int c = 0;
            for (int[] sp : spans) {
                int a = Math.max(0, Math.min(n, sp[0] + d)), b = Math.max(0, Math.min(n, sp[1] + d + 1));
                if (b > a) { s += ev.zs[b] - ev.zs[a]; c += ev.cs[b] - ev.cs[a]; }
            }
            score[k] = c > 0 ? s / Math.sqrt(c) : 0;
            lines[k] = c;
        }
        int top = 0;
        double all = 0, all2 = 0;
        for (int k = 0; k < count; k++) { if (score[k] > score[top]) top = k; all += score[k]; all2 += score[k] * score[k]; }
        double second = 0;
        for (int k = 0; k < count; k++) if (Math.abs(k - top) > 4 && score[k] > second) second = score[k];
        double mean = all / count, sharp = (score[top] - mean) / Math.sqrt(Math.max(1e-12, all2 / count - mean * mean));
        if (lines[top] < 150 || score[top] <= 0 || sharp < SHARP || second > 0 && score[top] < 1.25 * second) return null;
        // refine around the coarse peak
        int bestD = (int) (aroundBins - radius + top * step);
        double best = score[top];
        for (int d = bestD - 300 / BIN_MS; d <= bestD + 300 / BIN_MS; d += FITLOCAL_FINE / BIN_MS) {
            if (d == bestD) continue;
            double s = 0; int c = 0;
            for (int[] sp : spans) {
                int a = Math.max(0, Math.min(n, sp[0] + d)), b = Math.max(0, Math.min(n, sp[1] + d + 1));
                if (b > a) { s += ev.zs[b] - ev.zs[a]; c += ev.cs[b] - ev.cs[a]; }
            }
            double sc = c > 0 ? s / Math.sqrt(c) : 0;
            if (sc > best) { best = sc; bestD = d; }
        }
        return new Fit(bestD * BIN_MS, rate, sharp);
    }

    /**
     * The continuous engine's map fit over all the evidence it has (the player merges the
     * live meter with the look-ahead scan before calling). Steps:
     *  1. seed: the shipped global fit() (excellent on homogeneous stretches, and the
     *     only place frame rates are searched);
     *  2. joints: breadth-first over sub-ranges; in each, every 30 s candidate is judged
     *     by fitting the two sides at the seed's rate — a joint stands when both sides
     *     are sure on their own and say different things (a cut), or the same thing at a
     *     different rate (a frame-rate change);
     *  3. pieces: the leaves are fitted and joined — a step for a cut, value-continuous
     *     for a rate change; pieces under 30 s of evidence or PIECE_SUPPORT are dropped
     *     (the neighbour's model covers their stretch);
     *  4. the map's sharp/support are the weakest piece's (the chain is as strong as that).
     */
    static SyncMap fitMap(float[] level, List<long[]> cues) {
        Evidence ev = new Evidence(level, cues);
        if (ev.measured() < 900) return null;          // 90 s at least, as fit()
        Fit seed = fit(level, cues);                    // once: rate search lives here (the stretch path handles it)
        lastSeed = seed;   // the engine's stretch decision reads this (a rate fix goes through the file rescale, not the map)
        // A map's pieces are always rate=1: a frame-rate fix goes through the file
        // rescale (stretchSubtitle), never a per-tick map (a changing slope applied
        // per-render would drift the whole file's cues, not just this window).
        double rate = 1;
        long base = seed != null ? seed.offsetMs : 0;

        // joint scan: BFS over ranges (video time), in order
        List<long[]> queue = new ArrayList<>();
        List<long[]> leaves = new ArrayList<>();        // {fromMs, toMs, offMs(from the parent split), fitAlready?}
        List<long[]> joints = new ArrayList<>();        // {videoMs, offBefore, offAfter}
        queue.add(new long[]{ev.firstMs(), ev.lastMs(), base});
        while (!queue.isEmpty()) {
            long[] r = queue.remove(0);
            long a = r[0], b = r[1], inherited = r[2];
            if (ev.measured(a, b) < PIECE_MIN_BINS) continue;                     // too little: the neighbour covers it
            if (leaves.size() + queue.size() + 1 > SyncMap.MAX_PIECES) { leaves.add(new long[]{a, b, inherited}); continue; }
            long bestT = -1; Fit bestA = null, bestB = null; double bestS = 0;
            // absolute grid (multiples of JOINT_GRID_MS in video time): the same true joint
            // is probed at the same T whatever the window is, so a map found one tick is
            // found again the next (no flapping as the window slides)
            for (long T = (a / JOINT_GRID_MS + 1) * JOINT_GRID_MS; T <= b - JOINT_GRID_MS; T += JOINT_GRID_MS) {
                if (ev.measured(a, T) < PIECE_MIN_BINS || ev.measured(T, b) < PIECE_MIN_BINS) continue;
                Fit fa = fitLocal(ev, rate, a, T, inherited);
                Fit fb = fitLocal(ev, rate, T, b, inherited);
                if (fa == null || fb == null) continue;
                if (Math.abs(fa.offsetMs - fb.offsetMs) < 2000 && Math.abs(fa.rate - fb.rate) < 0.001) continue;   // one model: no joint
                double s = Math.min(fa.sharp, fb.sharp);
                if (s < SHARP) continue;
                if (s > bestS) { bestS = s; bestT = T; bestA = fa; bestB = fb; }
            }
            if (TRACE) {
                StringBuilder tb = new StringBuilder("jointscan [" + a / 1000 + "s," + b / 1000 + "s] inherited=" + inherited / 1000 + "s:");
                for (long T = (a / JOINT_GRID_MS + 1) * JOINT_GRID_MS; T <= b - JOINT_GRID_MS; T += JOINT_GRID_MS) {
                    Fit fa2 = fitLocal(ev, rate, a, T, inherited);
                    Fit fb2 = fitLocal(ev, rate, T, b, inherited);
                    tb.append(" T").append(T / 1000).append(":A=").append(fa2 == null ? "null" : fa2.offsetMs / 1000 + "s").append("/B=").append(fb2 == null ? "null" : fb2.offsetMs / 1000 + "s").append(" mA=").append(ev.measured(a, T)).append(" mB=").append(ev.measured(T, b)).append(";");
                }
                System.out.println(tb);
            }
            if (bestT < 0) { leaves.add(new long[]{a, b, inherited}); continue; }
            joints.add(new long[]{bestT, bestA.offsetMs, bestB.offsetMs});
            queue.add(0, new long[]{bestT, b, bestB.offsetMs});   // front: keep video order
            queue.add(0, new long[]{a, bestT, bestA.offsetMs});
        }
        if (leaves.isEmpty()) return null;

        // pieces from the leaves (video order), value-continuous across rate changes,
        // a step across offset changes (a cut)
        java.util.Collections.sort(leaves, java.util.Comparator.comparingLong(x -> x[0]));
        List<long[]> pieces = new ArrayList<>();
        double weakSharp = Double.MAX_VALUE, weakSupport = Double.MAX_VALUE;
        int steps = 0;
        long coverFrom = Long.MAX_VALUE, coverTo = 0;
        for (int i = 0; i < leaves.size(); i++) {
            long[] leaf = leaves.get(i);
            Fit f = fitLocal(ev, rate, leaf[0], leaf[1], leaf[2]);
            if (f == null) continue;
            double sup = supportOfRange(ev, f, leaf[0], leaf[1]);
            if (sup < PIECE_SUPPORT) continue;    // measured, but the lines do not sit on the speech: no piece here
            long fromFile = 0;
            if (!pieces.isEmpty()) {
                long[] prev = pieces.get(pieces.size() - 1);
                long jointVideo = leaf[0];                                   // this leaf starts where the joint was
                long fromPrev = Math.round((jointVideo - prev[2]) / (prev[1] / 1e6d));   // the file time the previous model puts there
                long fromNew = Math.round((jointVideo - f.offsetMs) / (f.rate));          // ... and the new model
                fromFile = fromPrev;                                        // the boundary in file time: entering at the joint
                long atJointPrev = Math.round(fromFile * (prev[1] / 1e6d)) + prev[2];
                long atJointNew = Math.round(fromFile * (f.rate * 1e6d / 1e6d)) + f.offsetMs;   // == fromFile*f.rate + off
                atJointNew = Math.round(fromFile * f.rate) + f.offsetMs;
                if (Math.abs(f.rate - prev[1] / 1e6d) >= 0.001) {
                    // a rate change: stay continuous (the curves meet at the joint)
                    f = new Fit(atJointPrev - Math.round(fromFile * f.rate), f.rate, f.sharp);
                    steps++;   // counted as a joint; not an offset step
                } else if (Math.abs(f.offsetMs - prev[2]) >= 2000) steps++;
            }
            pieces.add(new long[]{fromFile, Math.round(f.rate * 1e6d), f.offsetMs});
            if (f.sharp < weakSharp) weakSharp = f.sharp;
            if (sup < weakSupport) weakSupport = sup;
            coverFrom = Math.min(coverFrom, leaf[0]);
            coverTo = Math.max(coverTo, leaf[1]);
        }
        if (pieces.size() < 1 || weakSharp == Double.MAX_VALUE) return null;
        why = why + String.format(java.util.Locale.ROOT, " | map %dp sharp %.1f sup %.2f", pieces.size(), weakSharp, weakSupport);
        return new SyncMap(pieces.toArray(new long[0][]), weakSharp, weakSupport == Double.MAX_VALUE ? 0 : weakSupport, coverFrom == Long.MAX_VALUE ? 0 : coverFrom, coverTo, steps);
    }

    /** Of the measured bins in [from,to], the fraction under this fit's lines. */
    static double supportOfRange(Evidence ev, Fit f, long fromMs, long toMs) {
        int lo = Math.max(0, (int) (fromMs / BIN_MS)), hi = Math.min(ev.n - 1, (int) (toMs / BIN_MS));
        List<int[]> spans = new ArrayList<>();
        for (long[] c : ev.cues) {
            int a = (int) Math.round((c[0] * f.rate + f.offsetMs) / BIN_MS), b = (int) Math.round((c[1] * f.rate + f.offsetMs) / BIN_MS);
            if (b >= a && b >= lo - 10 && a <= hi + 10) spans.add(new int[]{a, b});
        }
        spans.sort(java.util.Comparator.comparingInt(x -> x[0]));
        int under = 0;
        int measured = ev.measured(fromMs, toMs);
        if (measured == 0) return 0;
        boolean[] covered = new boolean[hi + 2];
        for (int[] sp : spans) {
            int a = Math.max(0, sp[0]), b = Math.min(hi, sp[1]);
            for (int i = a; i <= b; i++) covered[i] = true;
        }
        for (int i = lo; i <= hi; i++) if (covered[i] && ev.level[i] >= 0) under++;
        return (double) under / measured;
    }

    /**
     * How a map already applied holds up on a fresh slice of evidence (the per-tick check):
     * the fraction of the slice's measured bins under the map's lines, and the z-score lift
     * the placement still carries (the same number fit() maximizes, without a search).
     */
    static double[] scoreMap(Evidence ev, SyncMap map, long fromMs, long toMs) {
        int lo = Math.max(0, (int) (fromMs / BIN_MS)), hi = Math.min(ev.n - 1, (int) (toMs / BIN_MS));
        if (hi <= lo) return new double[]{0, 0};
        List<int[]> spans = new ArrayList<>();
        for (long[] c : ev.cues) {
            long a0 = map.at(c[0]), b0 = map.at(c[1]);
            int a = (int) (a0 / BIN_MS), b = (int) (b0 / BIN_MS);
            if (b >= a && b >= lo - 10 && a <= hi + 10) spans.add(new int[]{a, b});
        }
        spans.sort(java.util.Comparator.comparingInt(x -> x[0]));
        List<int[]> merged = new ArrayList<>();
        for (int[] sp : spans) {
            int[] prev = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (prev != null && sp[0] <= prev[1] + 1) prev[1] = Math.max(prev[1], sp[1]);
            else merged.add(sp);
        }
        int under = 0, measured = 0;
        double z = 0;
        boolean[] covered = new boolean[hi + 2];
        for (int[] sp : merged) { int a = Math.max(0, sp[0]), b = Math.min(hi, sp[1]); for (int i = a; i <= b; i++) covered[i] = true; }
        for (int i = lo; i <= hi; i++) {
            if (ev.level[i] < 0) continue;
            measured++;
            if (covered[i]) { under++; z += ev.zs[i + 1] - ev.zs[i]; }
        }
        double support = measured == 0 ? 0 : (double) under / measured;
        double score = under > 0 ? z / Math.sqrt(under) : 0;
        return new double[]{support, score};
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
