// JSON=~/.gradle/caches/modules-2/files-2.1/org.json/json/20240303/*/json-20240303.jar
// javac -nowarn -implicit:none -cp "$JSON:$SDK/platforms/android-34/android.jar:$(ls libs/*.jar | tr '\n' ':')" -sourcepath src:build -d /tmp/sources src/me/champdev/weblock/Sources.java src/me/champdev/weblock/Sites.java src/me/champdev/weblock/Cats.java test/SourcesTest.java && javac -d /tmp/sources test/stubs/android/net/Uri.java && java -cp "/tmp/sources:$JSON:$SDK/platforms/android-34/android.jar" me.champdev.weblock.SourcesTest
package me.champdev.weblock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class SourcesTest {
    static int fails;
    static void check(String name, Object got, Object want) {
        if (!String.valueOf(got).equals(String.valueOf(want))) { fails++; System.out.println("FAIL " + name + ": got " + got + " want " + want); }
    }

    /** Hosts in, hosts out; "host=mirror" gives a listed site a mirror. */
    static String merged(String favs, String row) {
        StringBuilder out = new StringBuilder();
        for (Sites.Site s : Sites.merged(sites(favs), sites(row))) out.append(Sites.hostOf(s.url)).append(' ');
        return out.toString().trim();
    }

    static List<Sites.Site> sites(String hosts) {
        List<Sites.Site> out = new ArrayList<>();
        for (String h : hosts.isEmpty() ? new String[0] : hosts.split(" ")) {
            Sites.Site s = new Sites.Site();
            s.url = "https://" + h.split("=")[0] + "/";
            if (h.contains("=")) s.mirrors.add("https://" + h.split("=")[1] + "/");
            out.add(s);
        }
        return out;
    }

    public static void main(String[] a) {
        String json = "{\"name\":\"x\",\"sources\":["
            + "{\"id\":\"sites\",\"name\":\"Sites\",\"type\":\"sites\",\"url\":\"https://e.example/sites.json\",\"default\":true},"
            + "{\"id\":\"tv\",\"name\":\"TV\",\"type\":\"playlist\",\"url\":\"https://e.example/tv.m3u\",\"languages\":\"https://e.example/lang.m3u\"},"
            + "{\"id\":\"x\",\"name\":\"X\",\"type\":\"playlist\",\"url\":\"https://e.example/x.m3u\",\"adult\":true,\"default\":true},"
            + "{\"id\":\"dup\",\"name\":\"Dup\",\"type\":\"playlist\",\"url\":\"https://e.example/tv.m3u\"},"
            + "{\"id\":\"bad\",\"name\":\"Bad\",\"type\":\"playlist\",\"url\":\"ftp://e.example/a\"},"
            + "{\"id\":\"future\",\"name\":\"Future\",\"type\":\"addon\",\"url\":\"https://e.example/addon\"}]}";
        List<Sources.Source> s = Sources.parseIndex(json, "https://e.example/index.json");
        check("json count (duplicate and non-http dropped)", s.size(), 4);
        check("json sites", s.get(0).type + " " + s.get(0).isDefault + " " + s.get(0).index, "sites true https://e.example/index.json");
        check("json languages", s.get(1).languages, "https://e.example/lang.m3u");
        check("json adult", s.get(2).adult, true);
        check("unknown type kept but not readable", s.get(3).known(), false);
        check("broken json", Sources.parseIndex("{\"sources\": [", "i").size(), 0);

        String legacy = "# notes\n@deeplinks|https://e.example/deeplinks.json\nVerified|https://e.example/v.m3u|18\nPlain|https://e.example/p.m3u\n@other|https://e.example/o\nbroken line\n";
        List<Sources.Source> l = Sources.parseIndex(legacy, "https://e.example/sources.txt");
        check("legacy count", l.size(), 3);
        check("legacy deeplinks", l.get(0).type + " '" + l.get(0).name + "'", "deeplinks ''");
        check("legacy adult", l.get(1).type + " " + l.get(1).name + " " + l.get(1).adult, "playlist Verified true");
        check("legacy plain", l.get(2).adult + " " + l.get(2).isDefault, "false true");

        Map<String, List<Sites.Site>> rows = new LinkedHashMap<>(), langs = new LinkedHashMap<>();
        for (String c : Cats.ORDER) rows.put(c, new ArrayList<>());
        Sites.parse("{\"rows\":{\"movies\":[{\"name\":\"A\",\"url\":\"https://a.example\",\"mirrors\":[\"https://a2.example\",\"bad\"],\"tags\":[\"4K\",\"Dual Audio\"],\"group\":\"Multi\",\"pick\":true},"
            + "{\"name\":\"\",\"url\":\"https://noname.example\"},{\"name\":\"B\",\"url\":\"javascript:x\"}],\"live\":[{\"name\":\"L\",\"url\":\"https://l.example\"}]},"
            + "\"languages\":{\"Spanish\":[{\"name\":\"Es\",\"url\":\"https://es.example\"}]}}", rows, langs, false);
        Sites.parse("{\"rows\":{\"movies\":[{\"name\":\"A again\",\"url\":\"https://a.example\"},{\"name\":\"C\",\"url\":\"https://c.example\"}]}}", rows, langs, false);
        Sites.parse("not json", rows, langs, false);
        List<Sites.Site> movies = rows.get(Cats.MOVIES);
        check("movies merged, first source wins", movies.size() + " " + movies.get(0).name + " " + movies.get(1).name, "2 A C");
        check("site fields", movies.get(0).tags + " | " + movies.get(0).mirrors + " | " + movies.get(0).group + " " + movies.get(0).pick, "4K · Dual Audio | [https://a2.example] | Multi true");
        check("live row by key", rows.get(Cats.LIVE).size(), 1);
        check("languages", langs.get("Spanish").get(0).name, "Es");

        // Favourites and the list together: each site once (a favourite that moved was listed, and tried, twice)
        check("nothing starred", merged("", "a.to b.to"), "a.to b.to");
        check("starred, same address", merged("b.to", "a.to b.to"), "b.to a.to");
        check("starred, then it moved: the list's address, in the favourite's place", merged("movy.sx", "a.to movy.sc"), "movy.sc a.to");
        check("starred at a mirror: that address", merged("snug.one", "a.to bingr.st=snug.one"), "snug.one a.to");
        check("starred at a mirror and at its own address", merged("snug.one bingr.st", "a.to bingr.st=snug.one"), "snug.one a.to");
        check("starred at two old addresses", merged("movy.sx movy.cc", "a.to movy.sc"), "movy.sc a.to");
        check("your own site stays", merged("mine.tv", "a.to"), "mine.tv a.to");
        check("two sites of one name in the list stay two", merged("moon.com", "moon.site moon.com"), "moon.com moon.site");

        // Added sources follow their index: dropped ones go, a new 18+ list joins the 18+ ones already added
        String idx = "https://e.example/index.json";
        List<Sources.Source> before = Sources.parseIndex("{\"sources\":["
            + "{\"id\":\"tv\",\"type\":\"playlist\",\"url\":\"https://e.example/tv.m3u\"},"
            + "{\"id\":\"dead\",\"type\":\"playlist\",\"url\":\"https://e.example/dead.m3u\",\"adult\":true},"
            + "{\"id\":\"kept\",\"type\":\"playlist\",\"url\":\"https://e.example/kept.m3u\",\"adult\":true}]}", idx);
        List<Sources.Source> now = Sources.parseIndex("{\"sources\":["
            + "{\"id\":\"tv\",\"type\":\"playlist\",\"url\":\"https://e.example/tv2.m3u\"},"
            + "{\"id\":\"kept\",\"type\":\"playlist\",\"url\":\"https://e.example/kept.m3u\",\"adult\":true},"
            + "{\"id\":\"new18\",\"type\":\"sites\",\"url\":\"https://e.example/adult-sites.json\",\"adult\":true},"
            + "{\"id\":\"other\",\"type\":\"playlist\",\"url\":\"https://e.example/other.m3u\"}]}", idx);
        List<Sources.Source> all = new ArrayList<>(before), gone = new ArrayList<>();
        boolean moved = Sources.follow(all, now, idx, gone);
        StringBuilder ids = new StringBuilder(), goneIds = new StringBuilder();
        for (Sources.Source x : all) ids.append(x.id).append(' ');
        for (Sources.Source x : gone) goneIds.append(x.id).append(' ');
        check("follow: moved, dropped gone, new 18+ joins, other not added", moved + " | " + ids + "| " + goneIds, "true | tv kept new18 | tv dead ");
        check("follow: moved list has its new address", all.get(0).url, "https://e.example/tv2.m3u");
        List<Sources.Source> plain = new ArrayList<>(before.subList(0, 1));
        Sources.follow(plain, now, idx, new ArrayList<>());
        check("follow: no 18+ added, none joins", plain.size(), 1);

        String day = "{\"at\": 1000, \"sites\": {\"a\": {\"movie\": 0}}}";
        check("site check: read", Sites.checked(day, 2000).length(), 1);
        check("site check: over a week old", Sites.checked(day, 1000 + 7 * 86400).length(), 0);
        check("site check: no file", Sites.checked("", 2000).length(), 0);

        System.out.println(fails == 0 ? "all source expectations pass" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
