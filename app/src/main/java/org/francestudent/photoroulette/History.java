package org.francestudent.photoroulette;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** What this phone remembers: the player's own numbers and his groups of friends. Nothing is sent. */
final class History {
    static final class Group {
        final String name;
        final String code;

        Group(String name, String code) {
            this.name = name;
            this.code = code;
        }
    }

    private History() {
    }

    private static void add(String key, int value) {
        Settings.set("stat " + key, Settings.number("stat " + key, 0) + value);
    }

    private static void best(String key, int value) {
        if (value > Settings.number("stat " + key, 0)) Settings.set("stat " + key, value);
    }

    static void round(boolean mine, boolean found, int streak) {
        if (mine) return;
        add("guesses", 1);
        if (found) add("right", 1);
        best("streak", streak);
    }

    static void game(int score, boolean won) {
        add("games", 1);
        if (won) add("wins", 1);
        add("points", score);
        best("best", score);
    }

    static String describe() {
        int games = Settings.number("stat games", 0);
        if (games == 0) return T.s("Joue une première partie, tes chiffres arriveront ici.", "Play a first game, your numbers will show up here.");
        int guesses = Settings.number("stat guesses", 0);
        int right = Settings.number("stat right", 0);
        int percent = guesses == 0 ? 0 : Math.round(100f * right / guesses);
        return T.s("Parties : ", "Games: ") + games
                + T.s("\nVictoires : ", "\nWins: ") + Settings.number("stat wins", 0)
                + T.s("\nBonnes réponses : ", "\nRight answers: ") + right + "/" + guesses + " (" + percent + " %)"
                + T.s("\nMeilleure série : ", "\nBest streak: ") + Settings.number("stat streak", 0)
                + T.s("\nMeilleur score : ", "\nBest score: ") + Settings.number("stat best", 0)
                + T.s("\nPoints en tout : ", "\nPoints in total: ") + Settings.number("stat points", 0);
    }

    static List<Group> groups() {
        List<Group> groups = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(Settings.text("groups", "[]"));
            for (int i = 0; i < saved.length(); i++) {
                groups.add(new Group(saved.getJSONObject(i).getString("name"), saved.getJSONObject(i).getString("code")));
            }
        } catch (JSONException damaged) {
            return new ArrayList<>();
        }
        return groups;
    }

    private static void save(List<Group> groups) {
        JSONArray saved = new JSONArray();
        try {
            for (Group group : groups) saved.put(new JSONObject().put("name", group.name).put("code", group.code));
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        Settings.set("groups", saved.toString());
    }

    static void addGroup(String name, String code) {
        removeGroup(code);
        List<Group> groups = groups();
        groups.add(0, new Group(name, code));
        save(groups);
    }

    static void removeGroup(String code) {
        List<Group> groups = groups();
        groups.removeIf(group -> group.code.equals(code));
        save(groups);
    }

    static boolean hasGroup(String code) {
        for (Group group : groups()) if (group.code.equals(code)) return true;
        return false;
    }
}
