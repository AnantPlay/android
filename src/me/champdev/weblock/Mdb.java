package me.champdev.weblock;

import android.content.SharedPreferences;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** IMDb and Rotten Tomatoes ratings from MDBList with the viewer's own key (Settings): on posters, and on a title's page. Nothing is asked without a key. */
final class Mdb {
    static final String API = "https://api.mdblist.com/", KEY = "mdblist";
    static final int DAYS = 7, MOST = 200;   // kept a week; ids in one request
    private static final Map<String, String[]> got = new ConcurrentHashMap<>();   // by IMDb id: {IMDb "8.8", Rotten Tomatoes "87%", its page}, "" = none
    private static volatile long quietUntil;   // the day's requests are used up, or the key was refused

    static String key() { return App.prefs.getString(KEY, "").trim(); }

    static boolean on() { return !key().isEmpty(); }

    private static SharedPreferences kept() { return App.app.getSharedPreferences("mdblist", 0); }

    private static long today() { return System.currentTimeMillis() / 86_400_000L; }

    /** What is known of a title without asking; null when it has to be asked. */
    static String[] known(String id) {
        String[] r = got.get(id);
        if (r != null) return r;
        String[] f = kept().getString(id, "").split("\\|", 4);   // day|imdb|tomatoes|page
        if (f.length < 4 || today() - Long.parseLong(f[0]) > DAYS) return null;
        got.put(id, r = new String[]{f[1], f[2], f[3]});
        return r;
    }

    // ---- posters: the ids of every row that is being drawn go out together ----

    private static final Map<String, List<Runnable>> waiting = new HashMap<>();   // main thread only

    /** `done` runs on the main thread once the title's ratings are known (at once when they are). */
    static void want(String id, Runnable done) {
        if (!on() || !id.startsWith("tt")) return;
        if (known(id) != null) { done.run(); return; }
        if (waiting.isEmpty()) App.main.postDelayed(Mdb::send, 120);
        waiting.computeIfAbsent(id, k -> new ArrayList<>()).add(done);
    }

    private static void send() {
        Map<String, List<Runnable>> now = new HashMap<>(waiting);
        waiting.clear();
        List<String> ids = new ArrayList<>(now.keySet());
        for (int i = 0; i < ids.size(); i += MOST) {
            List<String> part = ids.subList(i, Math.min(ids.size(), i + MOST));
            App.io.execute(() -> {
                if (ask(part)) App.main.post(() -> { for (String id : part) for (Runnable r : now.get(id)) r.run(); });
            });
        }
    }

    /** One title, for its page. Waits for the network; null without a key or an answer. */
    static String[] of(String id) {
        if (!on() || !id.startsWith("tt")) return null;
        if (known(id) == null) ask(java.util.Collections.singletonList(id));
        return known(id);
    }

    private static boolean ask(List<String> ids) {
        if (System.currentTimeMillis() < quietUntil) return false;
        try {
            Map<String, String[]> found = parse(post("imdb/any/", new JSONObject().put("ids", new JSONArray(ids)).toString(), key()));
            SharedPreferences p = kept();
            SharedPreferences.Editor e = p.edit();
            if (p.getAll().size() > 4000) e.clear();   // ponytail: all of them go at once, as in Aio.details
            for (String id : ids) {
                String[] r = found.getOrDefault(id, new String[]{"", "", ""});   // one it does not know is not asked for again this week
                got.put(id, r);
                e.putString(id, today() + "|" + String.join("|", r));
            }
            e.apply();
            return true;
        } catch (IOException | JSONException e) {
            android.util.Log.w("Mdb", String.valueOf(e.getMessage()));   // never the address: the key is in it
            return false;
        }
    }

    private static String post(String path, String body, String key) throws IOException {
        HttpURLConnection c = Warp.connect(API + path + "?apikey=" + java.net.URLEncoder.encode(key, "UTF-8"), java.net.Proxy.NO_PROXY, 6000, 15000);
        try {
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            if (code == 401 || code == 403) quietUntil = Long.MAX_VALUE;   // until another key is set or the app starts again
            if (code == 429) quietUntil = System.currentTimeMillis() + 1000L * Math.max(60, c.getHeaderFieldInt("Retry-After", 3600));
            if (code != 200) throw new IOException("MDBList answered " + code);
            return Sites.readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    /** The service's answer, by IMDb id. */
    static Map<String, String[]> parse(String json) throws JSONException {
        Map<String, String[]> out = new HashMap<>();
        JSONArray all = new JSONArray(json);
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i), ids = o == null ? null : o.optJSONObject("ids");
            if (o == null) continue;
            String id = ids != null && !ids.optString("imdb").isEmpty() ? ids.optString("imdb") : o.optString("imdb_id");
            JSONArray ratings = o.optJSONArray("ratings");
            if (!id.startsWith("tt") || ratings == null) continue;
            String[] r = {"", "", ""};
            for (int k = 0; k < ratings.length(); k++) {
                JSONObject x = ratings.optJSONObject(k);
                double v = x == null ? 0 : x.optDouble("value", 0);   // null or missing: no rating
                if (!(v > 0)) continue;
                if (x.optString("source").equals("imdb")) r[0] = String.format(java.util.Locale.ROOT, "%.1f", v);
                if (x.optString("source").equals("tomatoes")) { r[1] = Math.round(v) + "%"; r[2] = page(x.isNull("url") ? "" : x.optString("url")); }
            }
            out.put(id, r);
        }
        return out;
    }

    /** A title's page on Rotten Tomatoes from "m/inception", "/m/inception" or the whole address; "" for anything else. */
    static String page(String at) {
        String p = at.replaceFirst("^https?://(www\\.)?rottentomatoes\\.com", "").replaceFirst("^/", "");
        return p.matches("(m|tv)/[A-Za-z0-9_\\-/]+") ? "https://www.rottentomatoes.com/" + p : "";
    }

    /** Settings: asks for the key (empty turns it off) and keeps it once MDBList knows it; then `done` runs. */
    static void edit(android.app.Activity a, Runnable done) {
        android.widget.EditText in = WebActivity.field(a, "", android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        in.setText(key());
        in.setSingleLine(true);
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(a).setTitle("MDBList").setMessage(App.t(R.string.mdb_help))
            .setView(WebActivity.box(a, in)).setPositiveButton(android.R.string.ok, null).setNegativeButton(android.R.string.cancel, null).show();
        android.widget.Button ok = d.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        ok.setOnClickListener(v -> {
            String key = in.getText().toString().trim();
            ok.setEnabled(false);
            App.io.execute(() -> {
                String wrong = "";
                if (!key.isEmpty()) try { post("user", null, key); } catch (IOException e) { wrong = String.valueOf(e.getMessage()); }
                final String why = wrong;
                App.main.post(() -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    ok.setEnabled(true);
                    if (!why.isEmpty()) { in.setError(App.t(why.endsWith("401") || why.endsWith("403") ? R.string.mdb_bad_key : R.string.mdb_no_answer)); return; }
                    App.prefs.edit().putString(KEY, key).apply();
                    quietUntil = 0;
                    d.dismiss();
                    done.run();
                });
            });
        });
    }
}
