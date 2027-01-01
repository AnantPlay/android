// JSON=~/.gradle/caches/modules-2/files-2.1/org.json/json/20240303/*/json-20240303.jar
// javac -nowarn -implicit:none -cp "$JSON:$SDK/platforms/android-34/android.jar:$(ls libs/*.jar | tr '\n' ':')" -sourcepath src:build -d /tmp/arrange src/me/champdev/weblock/{Arrange,Mdb}.java test/ArrangeTest.java && java -cp "/tmp/arrange:$JSON:$SDK/platforms/android-34/android.jar" me.champdev.weblock.ArrangeTest
package me.champdev.weblock;

import java.util.Map;

/** The saved order of Home's rows and the menu, and MDBList's answer. */
public class ArrangeTest {
    static int fails;
    static void check(String name, Object got, Object want) {
        if (!String.valueOf(got).equals(String.valueOf(want))) { fails++; System.out.println("FAIL " + name + ": got " + got + " want " + want); }
    }

    public static void main(String[] a) throws Exception {
        String[] ids = {"home", "movies", "tv", "kids"};
        check("nothing saved", Arrange.all("", ids), "[home, movies, tv, kids]");
        check("saved order and a hidden one", Arrange.all("tv,-movies,home,kids", ids), "[tv, -movies, home, kids]");
        check("shown", Arrange.shown("tv,-movies,home,kids", ids), "[tv, home, kids]");
        check("a newer version's row goes after the one before it", Arrange.all("kids,home,-movies", ids), "[kids, home, -movies, tv]");
        check("a new first one", Arrange.all("kids,tv,movies", ids), "[home, kids, tv, movies]");
        check("gone and repeated ones are dropped", Arrange.all("old,tv,-tv,,home,movies,kids", ids), "[tv, home, movies, kids]");

        Map<String, String[]> r = Mdb.parse("[{\"ids\":{\"imdb\":\"tt1375666\",\"tmdb\":27205},\"ratings\":[{\"source\":\"imdb\",\"value\":8.8,\"score\":88,\"url\":null},"
            + "{\"source\":\"metacritic\",\"value\":74},{\"source\":\"tomatoes\",\"value\":87,\"url\":\"/m/inception\"}]},"
            + "{\"imdb_id\":\"tt2\",\"ratings\":[{\"source\":\"imdb\",\"value\":7},{\"source\":\"tomatoes\",\"value\":null}]},{\"ids\":{\"imdb\":null},\"ratings\":[]},null]");
        check("titles", r.size(), 2);
        check("ratings and the page", String.join(" ", r.get("tt1375666")), "8.8 87% https://www.rottentomatoes.com/m/inception");
        check("no Rotten Tomatoes rating", String.join("|", r.get("tt2")), "7.0||");
        check("page: whole address", Mdb.page("https://www.rottentomatoes.com/tv/game_of_thrones"), "https://www.rottentomatoes.com/tv/game_of_thrones");
        check("page: elsewhere", Mdb.page("https://evil.example/m/inception") + Mdb.page("javascript:alert(1)"), "");
        System.out.println(fails == 0 ? "arrange tests passed" : fails + " failed");
        if (fails > 0) System.exit(1);
    }
}
