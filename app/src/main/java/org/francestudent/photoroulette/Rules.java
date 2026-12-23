package org.francestudent.photoroulette;

import android.text.SpannableString;
import android.text.style.RelativeSizeSpan;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Rules of a game: form of the host, presets and summary for everybody. The names are those of the server. */
final class Rules {
    private static final int[] TIMES = {10, 20, 30, 45, 60};
    private static final int[] DELAYS = {3, 5, 10};
    private static final String[] PROGRESSIONS = {"automatic", "host_controlled", "all_confirm"};
    private static final String[] SPECIALS = {"never", "sometimes", "always"};
    /** Played by each player when only videos are allowed. */
    private static final int MAX_VIDEOS = 5;

    private final MainActivity activity;
    /** The number of photos cannot change once they are sent. */
    private final boolean creating;
    private Ui.Choice count;
    private CheckBox pool;
    private Ui.Choice kinds;
    private CheckBox hidden;
    private TextView poolDetail;
    private EditText name;
    private Ui.Choice time;
    private Ui.Choice delay;
    private Ui.Choice progression;
    private Ui.Choice special;
    private final Map<String, CheckBox> modes = new LinkedHashMap<>();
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



    /** 0: classic, 1: quick, 2: chaos, 3: simple, 4: spicy. */
    static JSONObject preset(int index) {
        boolean simple = index == 3;
        boolean always = index == 2 || index == 4;
        List<String> modes = index == 2 ? Modes.all() : index == 4 ? Modes.spicy() : Modes.classic();
        try {
            return new JSONObject().put("media_count", index == 1 ? 3 : always ? 5 : 4).put("pool", true)
                    .put("photos", true).put("videos", false).put("hide_count", index == 4)
                    .put("response_seconds", index == 1 || index == 2 ? 10 : 20).put("next_delay_seconds", index == 1 ? 3 : 5)
                    .put("progression", "automatic").put("special", always ? "always" : index == 0 ? "sometimes" : "never")
                    .put("modes", new JSONArray(modes)).put("countdown", !simple).put("bonuses", !simple)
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

    private void addPresets(LinearLayout root) {
        LinearLayout presets = activity.cardLayout();
        presets.addView(activity.label(T.s("Ambiance", "Mood"), 20));
        Ui.Choice calm = new Ui.Choice(activity, new String[]{T.s("Classique", "Classic"), T.s("Rapide", "Quick"), "Chaos",
            "Simple"}, false);
        Ui.Choice spicy = new Ui.Choice(activity, new String[]{T.s("🌶️ Picante", "🌶️ Spicy")}, false);
        calm.clear();
        spicy.clear();
        calm.setOnPick(position -> {
            spicy.clear();
            show(preset(position));
        });
        spicy.setOnPick(position -> {
            calm.clear();
            show(preset(4));
        });
        presets.addView(calm);
        presets.addView(spicy);
        root.addView(presets);
    }

    private void addMedia(LinearLayout root) {
        LinearLayout what = activity.cardLayout();
        what.addView(activity.label(T.s("On joue avec quoi ?", "What do we play with?"), 20));
        kinds = new Ui.Choice(activity, new String[]{"Photos", T.s("Vidéos", "Videos"), T.s("Les deux", "Both")}, false);
        what.addView(kinds);
        what.addView(activity.label(T.s("Combien par joueur ?", "How many per player?"), 20));
        List<String> counts = new ArrayList<>();
        for (int i = 3; i <= 20; i++) counts.add(String.valueOf(i));
        count = new Ui.Choice(activity, counts.toArray(new String[0]), true);
        what.addView(count);
        pool = check(what, T.s("Garder la surprise", "Keep it a surprise"));
        hidden = check(what, T.s("Cacher combien seront jouées", "Hide how many will be played"));
        poolDetail = activity.label("", 15);
        what.addView(poolDetail);
        pool.setOnCheckedChangeListener((box, checked) -> describePool());
        hidden.setOnCheckedChangeListener((box, checked) -> describePool());
        kinds.setOnPick(position -> {
            count.setSelection(count.getSelectedItemPosition());
            describePool();
        });
        count.setOnPick(position -> {
            // Videos are heavy: beyond this, ten players would fill the room.
            if (onlyVideos() && position + 3 > MAX_VIDEOS) count.setSelection(MAX_VIDEOS - 3);
            else describePool();
        });
        root.addView(what);
    }

    private boolean onlyVideos() {
        return kinds.getSelectedItemPosition() == 1;
    }

    private void addSpecial(LinearLayout root) {
        LinearLayout spice = activity.cardLayout();
        spice.addView(activity.label(T.s("Manches spéciales", "Special rounds"), 20));
        special = new Ui.Choice(activity, new String[]{T.s("Jamais", "Never"), T.s("Parfois", "Sometimes"),
            T.s("Toujours", "Always")}, false);
        spice.addView(special);
        modesBox = new LinearLayout(activity);
        modesBox.setOrientation(LinearLayout.VERTICAL);
        Ui.Choice pick = new Ui.Choice(activity, new String[]{T.s("Classiques", "Classics"), T.s("🌶️ Picantes", "🌶️ Spicy"),
            T.s("Toutes", "All")}, false);
        pick.clear();
        pick.setOnPick(position -> choose(position == 0 ? Modes.classic() : position == 1 ? Modes.spicy() : Modes.all()));
        modesBox.addView(pick);
        for (int i = 0; i < Modes.GROUPS.length; i++) addGroup(i);
        spice.addView(modesBox);
        special.setOnPick(position -> modesBox.setVisibility(position == 0 ? android.view.View.GONE : android.view.View.VISIBLE));
        root.addView(spice);
    }

    /** One line per group; touching it opens the list of its rounds. */
    private void addGroup(int index) {
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        CheckBox every = box("");
        every.setContentDescription(T.s("Tout cocher : ", "Check all: ") + Modes.groupName(index));
        header.addView(every);
        header.addView(Ui.title(activity, Modes.groupName(index), 18), new LinearLayout.LayoutParams(0, -2, 1));
        TextView counter = Ui.text(activity, "", 16);
        header.addView(counter);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(activity.dp(12), 0, 0, activity.dp(8));
        list.setVisibility(android.view.View.GONE);
        String[] group = Modes.GROUPS[index];
        Runnable refresh = () -> {
            int on = 0;
            for (String mode : group) if (modes.get(mode).isChecked()) on++;
            counter.setText(on + "/" + group.length + (list.getVisibility() == android.view.View.VISIBLE ? "  ▲" : "  ▼"));
            every.setChecked(on == group.length);
        };
        for (String mode : group) {
            String name = Modes.name(mode);
            SpannableString text = new SpannableString(name + "\n" + Modes.detail(mode));
            text.setSpan(new RelativeSizeSpan(0.88f), name.length(), text.length(), 0);
            CheckBox box = box("");
            box.setText(text);
            box.setPadding(box.getPaddingLeft(), activity.dp(5), 0, activity.dp(5));
            modes.put(mode, box);
            list.addView(box);
        }
        for (String mode : group) modes.get(mode).setOnCheckedChangeListener((box, checked) -> refresh.run());
        every.setOnClickListener(v -> {
            boolean on = every.isChecked();
            for (String mode : group) modes.get(mode).setChecked(on);
        });
        header.setOnClickListener(v -> {
            list.setVisibility(list.getVisibility() == android.view.View.VISIBLE ? android.view.View.GONE : android.view.View.VISIBLE);
            refresh.run();
        });
        refresh.run();
        modesBox.addView(header, new LinearLayout.LayoutParams(-1, -2));
        modesBox.addView(list);
    }

    private void choose(List<String> chosen) {
        for (Map.Entry<String, CheckBox> mode : modes.entrySet()) mode.getValue().setChecked(chosen.contains(mode.getKey()));
    }


    void addTo(LinearLayout root, JSONObject values) {
        addPresets(root);
        if (creating) addMedia(root);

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

        addSpecial(root);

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
        CheckBox box = box(text);
        card.addView(box);
        return box;
    }

    private CheckBox box(String text) {
        CheckBox box = new CheckBox(activity);
        box.setText(text);
        Ui.styleBody(box, 16);
        box.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
        box.setMinHeight(activity.dp(48));
        return box;
    }

    /** At least 15 photos, twice what is played for long games. Videos are rarer. */
    private int poolCount() {
        int played = count.getSelectedItemPosition() + 3;
        return !pool.isChecked() ? 0 : onlyVideos() ? played * 2 : Math.max(15, played * 2);
    }

    /** "photos", "videos" or both, in the language of the player. */
    static String noun(boolean photos, boolean videos) {
        return !videos ? "photos" : photos ? T.s("photos et vidéos", "photos and videos") : T.s("vidéos", "videos");
    }

    private void describePool() {
        int played = count.getSelectedItemPosition() + 3;
        boolean surprise = pool.isChecked();
        hidden.setVisibility(surprise ? android.view.View.VISIBLE : android.view.View.GONE);
        String noun = noun(!onlyVideos(), kinds.getSelectedItemPosition() > 0);
        String text = !surprise ? T.s("Chacun choisit exactement les " + played + " " + noun + " jouées.",
                "Everyone picks exactly the " + played + " " + noun + " played.")
                : hidden.isChecked() ? T.s("Chacun propose " + poolCount() + " " + noun + ". Les autres liront seulement : « Un certain nombre seront choisies ».",
                        "Everyone offers " + poolCount() + " " + noun + ". The others will only read: \"A certain number will be chosen\".")
                : T.s("Chacun propose " + poolCount() + " " + noun + ", le jeu en tire " + played + " en secret.",
                        "Everyone offers " + poolCount() + " " + noun + ", the game secretly draws " + played + ".");
        if (kinds.getSelectedItemPosition() > 0) text += T.s(" 15 secondes au plus par vidéo.", " 15 seconds at most per video.");
        if (onlyVideos()) text += T.s(" " + MAX_VIDEOS + " vidéos jouées par joueur au maximum.", " At most " + MAX_VIDEOS + " videos played per player.");
        poolDetail.setText(text);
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
            kinds.setSelection(!values.optBoolean("photos", true) ? 1 : values.optBoolean("videos") ? 2 : 0);
            hidden.setChecked(values.optBoolean("hide_count"));
            describePool();
        }
        time.setSelection(index(TIMES, values.optInt("response_seconds", 20)));
        delay.setSelection(index(DELAYS, values.optInt("next_delay_seconds", 5)));
        progression.setSelection(index(PROGRESSIONS, values.optString("progression")));
        special.setSelection(index(SPECIALS, values.optString("special")));
        JSONArray chosen = values.optJSONArray("modes");
        List<String> wanted = new ArrayList<>();
        for (int i = 0; chosen != null && i < chosen.length(); i++) wanted.add(chosen.optString(i));
        choose(wanted.isEmpty() ? Modes.classic() : wanted);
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
        for (Map.Entry<String, CheckBox> mode : modes.entrySet()) if (mode.getValue().isChecked()) chosen.put(mode.getKey());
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
                        .put("pool", pool.isChecked()).put("hide_count", pool.isChecked() && hidden.isChecked())
                        .put("photos", !onlyVideos()).put("videos", kinds.getSelectedItemPosition() > 0);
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
        String noun = noun(state.optBoolean("photos", true), state.optBoolean("videos"));
        String played = state.optBoolean("hide_count") ? T.s("Nombre de " + noun + " : mystère", "Number of " + noun + ": a mystery")
                : count + " " + noun + T.s(" par joueur", " per player");
        lines.add(played + ", " + state.optInt("response_seconds") + T.s(" s pour répondre", " s to answer"));
        String progression = state.optString("progression");
        if (!"automatic".equals(progression)) {
            lines.add("host_controlled".equals(progression) ? T.s("Le chef lance chaque manche", "The host starts each round")
                    : T.s("Tout le monde valide chaque manche", "Everyone confirms each round"));
        }
        if (!"never".equals(state.optString("special", "never"))) {
            List<String> names = new ArrayList<>();
            JSONArray modes = state.optJSONArray("modes");
            int classic = 0;
            int total = modes == null ? 0 : modes.length();
            for (int i = 0; i < total; i++) {
                if (Modes.classic().contains(modes.optString(i))) classic++;
                names.add(Modes.name(modes.optString(i)).toLowerCase(T.locale()));
            }
            if (total > 5) {
                // Too many to read: only how many of each family.
                names.clear();
                if (classic > 0) names.add(classic + T.s(classic > 1 ? " classiques" : " classique", " classic"));
                if (total > classic) names.add(total - classic + T.s(total - classic > 1 ? " picantes 🌶️" : " picante 🌶️", " spicy 🌶️"));
            }
            lines.add(("always".equals(state.optString("special")) ? T.s("Que des manches spéciales : ", "Only special rounds: ")
                    : T.s("Manches spéciales : ", "Special rounds: ")) + String.join(", ", names));
        }
        List<String> extras = new ArrayList<>();
        if (state.optBoolean("bonuses")) extras.add(T.s("bonus", "bonuses"));
        if (state.optBoolean("finale")) extras.add(T.s("finale doublée", "double finale"));
        if (state.optBoolean("tiebreak")) extras.add(T.s("départage", "tiebreak"));
        if (state.optBoolean("teams")) extras.add(T.s("deux équipes", "two teams"));

        extras.add(state.optBoolean("screenshots_allowed") ? T.s("captures autorisées", "screenshots allowed")
                : T.s("captures bloquées", "screenshots blocked"));
        String last = String.join(", ", extras);
        lines.add(Character.toUpperCase(last.charAt(0)) + last.substring(1));
        return String.join("\n", lines);
    }
}
