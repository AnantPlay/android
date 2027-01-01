package me.champdev.weblock;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** The viewer's own order of a fixed list (Home's rows, the menu's tabs) and what of it is hidden, kept as one text: "movies,-kids,tv". */
final class Arrange {
    /** Every one of `ids` once, in the saved order, hidden ones with a "-". One the saved text does not know (a newer version's) follows the one before it in `ids`. */
    static List<String> all(String saved, String[] ids) {
        List<String> known = Arrays.asList(ids), out = new ArrayList<>(), names = new ArrayList<>();
        for (String s : saved.split(",")) {
            String id = s.startsWith("-") ? s.substring(1) : s;
            if (!known.contains(id) || names.contains(id)) continue;
            names.add(id);
            out.add(s);
        }
        for (int i = 0; i < ids.length; i++) {
            if (names.contains(ids[i])) continue;
            int at = i == 0 ? 0 : names.indexOf(ids[i - 1]) + 1;
            names.add(at, ids[i]);
            out.add(at, ids[i]);
        }
        return out;
    }

    static List<String> shown(String saved, String[] ids) {
        List<String> out = all(saved, ids);
        out.removeIf(s -> s.startsWith("-"));
        return out;
    }

    /** What Settings says beside the row: all shown, or how many are hidden. */
    static String label(String saved, String[] ids) {
        int hidden = ids.length - shown(saved, ids).size();
        return hidden == 0 ? App.t(R.string.arrange_all) : App.t(R.string.arrange_hidden, hidden);
    }

    /**
     * The panel: a line for each thing with up, down and Shown / Hidden. Kept at each press; `done` runs when it closes.
     * `still`: stays first, can only be hidden. `always`: can be moved, not hidden. `absent`: left out of the panel, its place is kept.
     */
    static void open(Home a, String title, String help, String pref, String[] ids, String[] names, String still, String always, Set<String> absent, Runnable done) {
        LinearLayout body = new LinearLayout(a), rows = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        rows.setOrientation(LinearLayout.VERTICAL);
        body.addView(rows);
        draw(a, rows, pref, ids, names, still, always, absent, null);
        Subs.show(a, title, body, help, () -> {
            App.prefs.edit().remove(pref).apply();
            draw(a, rows, pref, ids, names, still, always, absent, null);
        }, done);
    }

    private static void draw(Home a, LinearLayout rows, String pref, String[] ids, String[] names, String still, String always, Set<String> absent, String focus) {
        rows.removeAllViews();
        List<String> all = all(App.prefs.getString(pref, ""), ids), list = new ArrayList<>();
        for (String s : all) if (!absent.contains(s.replaceFirst("^-", ""))) list.add(s);
        int first = list.size() > 0 && list.get(0).replaceFirst("^-", "").equals(still) ? 1 : 0;   // the first one that can move
        for (int i = 0; i < list.size(); i++) {
            String s = list.get(i), id = s.replaceFirst("^-", ""), name = names[Arrays.asList(ids).indexOf(id)];
            boolean hidden = s.startsWith("-");
            LinearLayout r = new LinearLayout(a);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, Home.dp(a, 3), 0, Home.dp(a, 3));
            TextView t = new TextView(a);
            t.setText(name);
            t.setTextColor(hidden ? Home.MUTED : Home.TEXT);
            t.setTextSize(16);
            t.setSingleLine();
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            java.util.function.BiConsumer<List<String>, String> keep = (now, to) -> {
                App.prefs.edit().putString(pref, String.join(",", now)).apply();
                draw(a, rows, pref, ids, names, still, always, absent, to);
            };
            if (!id.equals(still)) for (int by : new int[]{-1, 1}) {
                int j = i + by;
                TextView b = Subs.button(a, by < 0 ? "\u2191" : "\u2193", Home.dp(a, 46), v -> {
                    if (j < first || j >= list.size()) return;
                    List<String> now = new ArrayList<>(all);
                    java.util.Collections.swap(now, all.indexOf(s), all.indexOf(list.get(j)));
                    keep.accept(now, id + by);
                });
                b.setContentDescription(App.t(by < 0 ? R.string.arrange_up : R.string.arrange_down, name));
                if (j < first || j >= list.size()) b.setTextColor(Home.MUTED & 0x66FFFFFF);   // the arrow alone: the remote's ring on it stays bright
                b.setTag(id + by);
                r.addView(b);
            }
            TextView b = Subs.button(a, App.t(hidden ? R.string.arrange_off : R.string.arrange_on), 0, v -> {
                if (id.equals(always)) return;
                List<String> now = new ArrayList<>(all);
                now.set(all.indexOf(s), hidden ? id : "-" + id);
                keep.accept(now, id);
            });
            b.setTextColor(hidden ? Home.MUTED : Home.GREEN);
            b.setContentDescription(name + ", " + b.getText());
            b.setMinWidth(Home.dp(a, 104));
            b.setTag(i == 0 && focus == null ? "plus" : id);   // where Subs.show puts the remote
            if (id.equals(always)) b.setVisibility(View.INVISIBLE);
            r.addView(b);
            rows.addView(r);
        }
        View to = focus == null ? null : rows.findViewWithTag(focus);
        if (to != null) to.requestFocus();
    }
}
