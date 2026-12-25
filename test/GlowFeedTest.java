// javac -implicit:none -cp "$SDK/platforms/android-34/android.jar:$(ls libs/*.jar | tr '\n' ':')" -sourcepath src:build -d /tmp/gf src/me/champdev/weblock/GlowFeed.java test/GlowFeedTest.java
package me.champdev.weblock;

import java.nio.ByteBuffer;

public class GlowFeedTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static boolean near(int p, int r, int g, int b) { return Math.abs((p >> 16 & 255) - r) < 6 && Math.abs((p >> 8 & 255) - g) < 6 && Math.abs((p & 255) - b) < 6; }

    public static void main(String[] a) {
        int w = 640, h = 360, row = 672;   // rows padded, u and v interleaved, as decoders hand them over: left half red, right half white
        ByteBuffer y = ByteBuffer.allocate(row * h), u = ByteBuffer.allocate(row * h / 2), v = ByteBuffer.allocate(row * h / 2);
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) y.put(j * row + i, (byte) (i < w / 2 ? 63 : 235));
        for (int j = 0; j < h / 2; j++) for (int i = 0; i < w / 2; i++) {
            u.put(j * row + i * 2, (byte) (i < w / 4 ? 102 : 128));
            v.put(j * row + i * 2, (byte) (i < w / 4 ? 240 : 128));
        }
        int[] px = new int[GlowFeed.W * GlowFeed.H];
        GlowFeed.rgb(y, u, v, row, 1, row, 2, 0, 0, w, h, px);
        check(near(px[0], 255, 0, 0) && near(px[(GlowFeed.H - 1) * GlowFeed.W], 255, 0, 0), "red on the left: " + Integer.toHexString(px[0]));
        check(near(px[GlowFeed.W - 1], 255, 255, 255), "white on the right");
        check(GlowFeed.speed(0) == 1 && GlowFeed.speed(50) > 1 && GlowFeed.speed(-50) < 1 && GlowFeed.speed(250) == 1.5f && GlowFeed.speed(2900) == 2 && GlowFeed.speed(-2900) == 0.5f, "faster when behind, slower when ahead");
        float slip = 0;
        for (int i = 0; i < 200; i++) slip = GlowFeed.slip(slip, i % 2 == 0 ? 400 : 200);   // 50 s of frames 0.2 to 0.4 s late
        check(Math.abs(slip - 300) < 10 && GlowFeed.extra(slip) > 240 && GlowFeed.extra(slip) < 260, "a late film holds the light back, steadily: " + slip);
        check(GlowFeed.slip(300, 5000) == 300 && GlowFeed.extra(40) == 0 && GlowFeed.extra(-60) == 0, "a jump or a film on time changes nothing");
        System.out.println("all passed");
    }
}
