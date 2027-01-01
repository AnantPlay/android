// Tests Iptv's category folding. From the project folder, after build.sh (R.java in build/):
// javac -cp $SDK/platforms/android-34/android.jar:$(ls libs/*.jar | tr "\n" :)json.jar -sourcepath src:build -d /tmp/iptv src/me/champdev/weblock/Iptv.java test/IptvTest.java && java -cp /tmp/iptv:json.jar:$SDK/platforms/android-34/android.jar me.champdev.weblock.IptvTest
package me.champdev.weblock;

public class IptvTest {
    public static void main(String[] a) {
        String got = String.join(",", Iptv.merged(new String[]{"Animation", "Kids", "Family"})) + "|" + String.join(",", Iptv.merged(new String[]{"General", "Entertainment"}))
            + "|" + String.join(",", Iptv.merged(new String[]{"Undefined"})) + "|" + String.join(",", Iptv.merged(new String[]{"Sports", "news"})) + "|" + String.join(",", Iptv.merged(new String[]{" "}));
        String want = "Kids|Entertainment|Other|Sports,News|Other";
        // A channel that is a web page; the 18+ tab's live / video split and row names
        StringBuilder g = new StringBuilder();
        for (String u : new String[]{"https://oxax.tv/playboy-tv.html", "https://x.example/a.HTM?k=1", "https://x.example/live/index.m3u8", "https://x.example/page.html.m3u8"}) {
            Iptv.Channel c = new Iptv.Channel();
            c.url = u;
            g.append(Iptv.page(c) ? 'P' : 's');
        }
        String[][] rows = {{"SIN CENSURA", "x"}, {"uncensored", "x"}, {"CENSURA", "x"}, {"ASIATICO", "x"}, {"PORN", "[Brazzers] Scene"}, {"PORN", "No studio"}, {"DAHLIA", "x"}, {"ADULTO", "x"}, {"Mature", "x"}};
        for (String[] r : rows) {
            Iptv.Channel c = new Iptv.Channel();
            c.group = r[0];
            c.name = r[1];
            g.append('|').append(Iptv.adultLive(c) ? "live" : Iptv.adultRow(c));
        }
        got += "#" + g;
        want += "#PPss|Uncensored JAV|Uncensored JAV|JAV|Asian|Brazzers||DAHLIA|live|live";
        // The finished list comes back from disk as it was; not when it was made of something else or is cut short
        try {
            java.util.List<Iptv.Channel> all = Iptv.parse("#EXTM3U\n#EXTINF:-1 tvg-id=\"A.in@SD\" tvg-logo=\"http://l/a,b.png\" group-title=\"News;Kids\",Aaj Tak HD\n#EXTVLCOPT:http-referrer=http://r/\nhttp://s/1.m3u8?x=1\n"
                + "#EXTINF:-1 tvg-id=\"B.uk\",\u0939\u093f\u0928\u094d\u0926\u0940\nhttp://s/2\n", false);
            all.get(0).langs = new String[]{"Hindi", "English"};
            all.get(1).adult = true;
            java.io.StringWriter w = new java.io.StringWriter();
            Iptv.write(all, "sig 1", w);
            StringBuilder back = new StringBuilder();
            for (Iptv.Channel c : Iptv.load(w.toString(), "sig 1"))
                back.append(String.join("~", c.name, c.logo, c.url, c.ua, c.ref, c.country, c.group, c.source, c.playlist, String.join("+", c.cats), String.join("+", c.langs), "" + c.adult)).append('\n');
            got += "#" + back + Iptv.load(w.toString(), "sig 2");
            want += "#Aaj Tak HD~http://l/a,b.png~http://s/1.m3u8?x=1~~http://r/~India~News;Kids~~~News+Kids~Hindi+English~false\n\u0939\u093f\u0928\u094d\u0926\u0940~~http://s/2~~~United Kingdom~~~~Other~~true\nnull";
            try { Iptv.load(w.toString().substring(0, w.toString().length() - 5), "sig 1"); got += "#read"; } catch (RuntimeException cut) { got += "#cut"; }
            want += "#cut";
        } catch (java.io.IOException e) { got += e; }
        System.out.println(got.equals(want) ? "iptv tests passed" : "FAIL got " + got + " want " + want);
        System.exit(got.equals(want) ? 0 : 1);
    }
}
