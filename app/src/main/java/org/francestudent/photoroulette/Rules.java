package org.francestudent.photoroulette;

import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Rules of a game: form of the host, presets and summary for everybody. The names are those of the server. */
final class Rules {
    private static final int[] TIMES = {10, 20, 30, 45, 60};
    private static final int[] DELAYS = {3, 5, 10};
    private static final String[] PROGRESSIONS = {"automatic", "host_controlled", "all_confirm"};
    private static final String[] SPECIALS = {"never", "sometimes", "always"};
    static final String[] MODES = {"blur", "zoom", "bw", "flash"};

    private final MainActivity activity;
    /** The number of photos cannot change once they are sent. */
    private final boolean creating;
    private Ui.Choice count;
    private CheckBox pool;
    private CheckBox videos;
    private TextView poolDetail;
    private EditText name;
    private Ui.Choice time;
    private Ui.Choice delay;
    private Ui.Choice progression;
    private Ui.Choice special;
    private final CheckBox[] modes = new CheckBox[MODES.length];
    private LinearLayout modesBox;
    private CheckBox countdown;
    private CheckBox bonuses;
    private CheckBox finale;
    private CheckBox tiebreak;
    private CheckBox teams;
    private CheckBox screenshots;

    Rules(MainActivity activity, boolean creating) {
        this.activity = activity;
        this.creating = creating;
    }

    static String modeName(String mode) {
        switch (mode) {
            case "blur": return T.s("Photo floue", "Blurry photo");
            case "zoom": return T.s("Photo zoomée", "Zoomed photo");
            case "bw": return T.s("Noir et blanc", "Black and white");
            case "flash": return T.s("2 secondes", "2 seconds");
            default: return "";
        }
    }

    static String modeDetail(String mode) {
        switch (mode) {
            case "blur": return T.s("Elle devient nette petit à petit.", "It gets sharper little by little.");
            case "zoom": return T.s("On part de très près, puis ça recule.", "It starts very close, then moves back.");
            case "bw": return T.s("Les couleurs sont parties.", "The colours are gone.");
            case "flash": return T.s("Ouvre l'œil, elle disparaît aussitôt.", "Keep your eyes open, it vanishes at once.");
            default: return "";
        }
    }

    /** 0: classic, 1: quick, 2: chaos, 3: simple. */
    static JSONObject preset(int index) {
        boolean simple = index == 3;
        try {
            return new JSONObject().put("media_count", index == 1 ? 3 : index == 2 ? 5 : 4).put("pool", true).put("videos", false)
                    .put("response_seconds", index == 1 || index == 2 ? 10 : 20).put("next_delay_seconds", index == 1 ? 3 : 5)
                    .put("progression", "automatic").put("special", index == 2 ? "always" : index == 0 ? "sometimes" : "never")
                    .put("modes", new JSONArray(java.util.Arrays.asList(MODES))).put("countdown", !simple).put("bonuses", !simple)
                    .put("finale", !simple).put("tiebreak", true).put("teams", false).put("screenshots_allowed", false).put("name", "");
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static JSONObject saved() {
        if (Settings.on(Settings.REMEMBER_RULES)) {
            try {
                return new JSONObject(Settings.text("rules", ""));
            } catch (JSONException none) {
                // First game.
            }
        }
        return preset(0);
    }

    void addTo(LinearLayout root, JSONObject values) {
        LinearLayout presets = activity.cardLayout();
        presets.addView(activity.label(T.s("Ambiance", "Mood"), 20));
        Ui.Choice preset = new Ui.Choice(activity, new String[]{T.s("Classique", "Classic"), T.s("Rapide", "Quick"), "Chaos",
            "Simple"}, false);
        preset.clear();
        preset.setOnPick(position -> show(preset(position)));
        presets.addView(preset);
        root.addView(presets);

        if (creating) {
            LinearLayout what = activity.cardLayout();
            what.addView(activity.label(T.s("Combien de photos par joueur ?", "How many photos per player?"), 20));
            List<String> counts = new ArrayList<>();
            for (int i = 3; i <= 20; i++) counts.add(String.valueOf(i));
            count = new Ui.Choice(activity, counts.toArray(new String[0]), true);
            what.addView(count);
            pool = check(what, T.s("Garder la surprise", "Keep it a surprise"));
            poolDetail = activity.label("", 15);
            what.addView(poolDetail);
            videos = check(what, T.s("Accepter aussi les vidéos (15 s au plus)", "Allow videos too (15 s at most)"));
            pool.setOnCheckedChangeListener((box, checked) -> describePool());
            count.setOnPick(position -> describePool());
            root.addView(what);
        }

        LinearLayout pace = activity.cardLayout();
        pace.addView(activity.label(T.s("Temps pour répondre", "Time to answer"), 20));
        time = choice(pace, TIMES);
        pace.addView(activity.label(T.s("Pause entre deux manches", "Break between rounds"), 20));
        delay = choice(pace, DELAYS);
        pace.addView(activity.label(T.s("Qui lance la suite ?", "Who starts the next round?"), 20));
        progression = new Ui.Choice(activity, new String[]{T.s("Tout seul", "Automatic"), T.s("Le chef", "The host"),
            T.s("Tout le monde", "Everyone")}, false);
        pace.addView(progression);
        root.addView(pace);

        LinearLayout spice = activity.cardLayout();
        spice.addView(activity.label(T.s("Manches spéciales", "Special rounds"), 20));
        special = new Ui.Choice(activity, new String[]{T.s("Jamais", "Never"), T.s("Parfois", "Sometimes"),
            T.s("Toujours", "Always")}, false);
        spice.addView(special);
        modesBox = new LinearLayout(activity);
        modesBox.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < MODES.length; i++) modes[i] = check(modesBox, modeName(MODES[i]));
        spice.addView(modesBox);
        special.setOnPick(position -> modesBox.setVisibility(position == 0 ? android.view.View.GONE : android.view.View.VISIBLE));
        root.addView(spice);

        LinearLayout points = activity.cardLayout();
        points.addView(activity.label(T.s("Points et ambiance", "Points and mood"), 20));
        bonuses = check(points, T.s("Bonus : rapidité, série, personne ne trouve", "Bonuses: speed, streak, nobody finds"));
        finale = check(points, T.s("Dernière manche : points doublés", "Last round: double points"));
        tiebreak = check(points, T.s("Départager les premiers ex æquo", "Break a tie for first place"));
        countdown = check(points, T.s("Compte à rebours au départ", "Countdown at the start"));
        teams = check(points, T.s("Jouer en deux équipes", "Play in two teams"));
        screenshots = check(points, T.s("Autoriser les captures d'écran", "Allow screenshots"));
        points.addView(activity.label(T.s("Nom du salon (facultatif)", "Room name (optional)"), 20));
        name = activity.field(T.s("Les potes du jeudi", "Thursday crew"));
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(24)});
        points.addView(name);
        root.addView(points);
        show(values);
    }

    private Ui.Choice choice(LinearLayout card, int[] seconds) {
        String[] texts = new String[seconds.length];
        for (int i = 0; i < seconds.length; i++) texts[i] = seconds[i] + " s";
        Ui.Choice choice = new Ui.Choice(activity, texts, false);
        card.addView(choice);
        return choice;
    }

    private CheckBox check(LinearLayout card, String text) {
        CheckBox box = new CheckBox(activity);
        box.setText(text);
        Ui.styleBody(box, 16);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
        box.setMinHeight(activity.dp(48));
        card.addView(box);
        return box;
    }

    /** At least 15 photos, twice what is played for long games. */
    private int poolCount() {
        int played = count.getSelectedItemPosition() + 3;
        return pool.isChecked() ? Math.max(15, played * 2) : 0;
    }

    private void describePool() {
        int played = count.getSelectedItemPosition() + 3;
        poolDetail.setText(poolCount() > 0
                ? T.s("Chacun propose " + poolCount() + " photos, le jeu en tire " + played + " en secret.",
                        "Everyone offers " + poolCount() + " photos, the game secretly draws " + played + ".")
                : T.s("Chacun choisit exactement les " + played + " photos jouées.",
                        "Everyone picks exactly the " + played + " photos played."));
    }

    private static int index(int[] values, int value) {
        int best = 0;
        for (int i = 0; i < values.length; i++) if (Math.abs(values[i] - value) < Math.abs(values[best] - value)) best = i;
        return best;
    }

    private static int index(String[] values, String value) {
        return Math.max(0, java.util.Arrays.asList(values).indexOf(value));
    }

    private void show(JSONObject values) {
        if (creating) {
            count.setSelection(values.optInt("media_count", 4) - 3);
            pool.setChecked(values.optBoolean("pool", true));
            videos.setChecked(values.optBoolean("videos"));
            describePool();
        }
        time.setSelection(index(TIMES, values.optInt("response_seconds", 20)));
        delay.setSelection(index(DELAYS, values.optInt("next_delay_seconds", 5)));
        progression.setSelection(index(PROGRESSIONS, values.optString("progression")));
        special.setSelection(index(SPECIALS, values.optString("special")));
        JSONArray chosen = values.optJSONArray("modes");
        for (int i = 0; i < MODES.length; i++) {
            boolean on = chosen == null || chosen.length() == 0;
            for (int j = 0; chosen != null && j < chosen.length(); j++) on |= MODES[i].equals(chosen.optString(j));
            modes[i].setChecked(on);
        }
        countdown.setChecked(values.optBoolean("countdown"));
        bonuses.setChecked(values.optBoolean("bonuses"));
        finale.setChecked(values.optBoolean("finale"));
        tiebreak.setChecked(values.optBoolean("tiebreak"));
        teams.setChecked(values.optBoolean("teams"));
        screenshots.setChecked(values.optBoolean("screenshots_allowed"));
        if (!values.optString("name").isEmpty()) name.setText(values.optString("name"));
    }

    JSONObject read() {
        JSONArray chosen = new JSONArray();
        for (int i = 0; i < MODES.length; i++) if (modes[i].isChecked()) chosen.put(MODES[i]);
        try {
            JSONObject rules = new JSONObject().put("response_seconds", TIMES[time.getSelectedItemPosition()])
                    .put("next_delay_seconds", DELAYS[delay.getSelectedItemPosition()])
                    .put("progression", PROGRESSIONS[progression.getSelectedItemPosition()])
                    .put("special", chosen.length() == 0 ? "never" : SPECIALS[special.getSelectedItemPosition()]).put("modes", chosen)
                    .put("countdown", countdown.isChecked()).put("bonuses", bonuses.isChecked()).put("finale", finale.isChecked())
                    .put("tiebreak", tiebreak.isChecked()).put("teams", teams.isChecked())
                    .put("screenshots_allowed", screenshots.isChecked()).put("name", name.getText().toString().trim());
            if (creating) {
                rules.put("media_count", count.getSelectedItemPosition() + 3).put("pool_count", poolCount())
                        .put("pool", pool.isChecked()).put("videos", videos.isChecked());
                Settings.set("rules", rules.toString());
            }
            return rules;
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String summary(JSONObject state) {
        List<String> lines = new ArrayList<>();
        int count = state.optInt("media_count");
        lines.add(T.s(count + " photos par joueur, " + state.optInt("response_seconds") + " s pour répondre",
                count + " photos per player, " + state.optInt("response_seconds") + " s to answer"));
        String progression = state.optString("progression");
        if (!"automatic".equals(progression)) {
            lines.add("host_controlled".equals(progression) ? T.s("Le chef lance chaque manche", "The host starts each round")
                    : T.s("Tout le monde valide chaque manche", "Everyone confirms each round"));
        }
        if (!"never".equals(state.optString("special", "never"))) {
            List<String> names = new ArrayList<>();
            JSONArray modes = state.optJSONArray("modes");
            for (int i = 0; modes != null && i < modes.length(); i++) names.add(modeName(modes.optString(i)).toLowerCase(T.locale()));
            lines.add(("always".equals(state.optString("special")) ? T.s("Que des manches spéciales : ", "Only special rounds: ")
                    : T.s("Manches spéciales : ", "Special rounds: ")) + String.join(", ", names));
        }
        List<String> extras = new ArrayList<>();
        if (state.optBoolean("bonuses")) extras.add(T.s("bonus", "bonuses"));
        if (state.optBoolean("finale")) extras.add(T.s("finale doublée", "double finale"));
        if (state.optBoolean("tiebreak")) extras.add(T.s("départage", "tiebreak"));
        if (state.optBoolean("teams")) extras.add(T.s("deux équipes", "two teams"));
        if (state.optBoolean("videos")) extras.add(T.s("vidéos acceptées", "videos allowed"));
        extras.add(state.optBoolean("screenshots_allowed") ? T.s("captures autorisées", "screenshots allowed")
                : T.s("captures bloquées", "screenshots blocked"));
        String last = String.join(", ", extras);
        lines.add(Character.toUpperCase(last.charAt(0)) + last.substring(1));
        return String.join("\n", lines);
    }
}
