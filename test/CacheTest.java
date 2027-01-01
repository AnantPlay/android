// The catalog's disk cache: one download for callers at the same time, an old copy at once and marked old, nothing from before KEEP.
// SDK=~/Library/Android/sdk; JSON=org.json jar; build.sh first (R.java in build/).
// javac -nowarn -cp "$JSON:$SDK/platforms/android-34/android.jar:$(ls libs/*.jar | tr '\n' ':')" -sourcepath src:build -d /tmp/cache src/me/champdev/weblock/Catalog.java test/CacheTest.java && java -cp "/tmp/cache:$JSON:$SDK/platforms/android-34/android.jar" me.champdev.weblock.CacheTest
package me.champdev.weblock;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

public class CacheTest {
    static int fails;

    static void check(String what, Object got, Object want) {
        boolean ok = String.valueOf(got).equals(String.valueOf(want));
        if (!ok) fails++;
        System.out.println((ok ? "ok    " : "FAIL  ") + what + (ok ? "" : ": got " + got + ", want " + want));
    }

    public static void main(String[] a) throws Exception {
        AtomicInteger runs = new AtomicInteger();
        Callable<String> slow = () -> { runs.incrementAndGet(); Thread.sleep(300); return "list"; };
        FutureTask<?>[] four = new FutureTask<?>[4];
        for (int i = 0; i < 4; i++) { four[i] = new FutureTask<>(() -> Catalog.once("a", slow)); new Thread(four[i]).start(); }
        for (FutureTask<?> f : four) check("each of four callers gets the list", f.get(), "list");
        check("they share one download", runs.get(), 1);
        check("a later call downloads again", Catalog.once("a", slow) + " " + runs.get(), "list 2");
        check("a failed download is null, not an error", Catalog.once("b", () -> { throw new java.io.IOException("down"); }), null);
        check("and leaves nothing behind", Catalog.flights.size(), 0);

        long hour = 3600_000L;
        check("an hour old: fresh", Catalog.state(hour), 0);
        check("seven hours old: shown, and fetched again", Catalog.state(7 * hour), 1);
        check("three weeks old: not shown", Catalog.state(21 * 24 * hour), 2);
        check("expired by hand (1970): not shown", Catalog.state(System.currentTimeMillis() - 1000), 2);
        System.out.println(fails == 0 ? "cache tests passed" : fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
