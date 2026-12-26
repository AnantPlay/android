package me.champdev.weblock;

/** The playlist with the quality the player will pick moved to the front. Run like the other tests. */
public class WarmTest {
    public static void main(String[] x) {
        String head = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"O\",URI=\"a.m3u8\"\n";
        String hi = "#EXT-X-STREAM-INF:BANDWIDTH=6000\nhi.m3u8\n", mid = "#EXT-X-STREAM-INF:BANDWIDTH=3000\n\nmid.m3u8\n", low = "#EXT-X-STREAM-INF:BANDWIDTH=1000\nlow.m3u8\n";
        same(Warm.first(head + hi + mid + low, 2), head + low + hi + mid);
        same(Warm.first(head + hi + mid + low, 1), head + mid + hi + low);
        same(Warm.first(head + hi + mid + low, 0), head + hi + mid + low);
        same(Warm.first((head + hi + low).replace("\n", "\r\n"), 1), head + low + hi);
        same(Warm.first(head + hi, 3), head + hi);   // no such one: as it was
        same(Warm.first(head + "#EXT-X-STREAM-INF:BANDWIDTH=1\n", 0), head + "#EXT-X-STREAM-INF:BANDWIDTH=1\n");
        System.out.println("warm tests passed");
    }

    static void same(String got, String want) {
        if (!got.equals(want)) throw new AssertionError("got\n" + got + "\nwanted\n" + want);
    }
}
