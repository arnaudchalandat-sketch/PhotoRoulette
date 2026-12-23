package org.francestudent.photoroulette;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Preferences of this device. */
final class Settings {
    static final String SOUND = "sound";
    static final String VIBRATION = "vibration";
    static final String CALM = "calm";
    static final String BIG_TEXT = "big_text";
    static final String SCREEN_ON = "screen_on";
    static final String MUTE_VIDEOS = "mute_videos";
    static final String CONFIRM_ANSWER = "confirm_answer";
    static final String DATA_SAVER = "data_saver";
    static final String SKIP_SCREENSHOTS = "skip_screenshots";
    static final String NO_REPEAT = "no_repeat";
    static final String REMEMBER_RULES = "remember_rules";
    static final String MUSIC = "music";
    static final String DARK = "dark";
    static final String SYMBOLS = "symbols";
    /** 0: as the phone, 1: French, 2: English. */
    static final String LANGUAGE = "language";
    /** 0: any date, 1: last year, 2: last month. */
    static final String AGE = "age";

    private static final String PLAYED = "played";

    private static SharedPreferences prefs;

    private Settings() {
    }

    static void init(Context context) {
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean on(String key) {
        boolean byDefault = SOUND.equals(key) || VIBRATION.equals(key) || SCREEN_ON.equals(key)
                || NO_REPEAT.equals(key) || REMEMBER_RULES.equals(key)
                || MUSIC.equals(key);
        return prefs.getBoolean(key, byDefault);
    }

    static void set(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
    }

    static int number(String key, int byDefault) {
        return prefs.getInt(key, byDefault);
    }

    static void set(String key, int value) {
        prefs.edit().putInt(key, value).apply();
    }

    static String text(String key, String byDefault) {
        return prefs.getString(key, byDefault);
    }

    static void set(String key, String value) {
        prefs.edit().putString(key, value).apply();
    }

    static float textScale() {
        return on(BIG_TEXT) ? 1.15f : 1;
    }

    /** Keeps what is not a preference: counters, statistics, groups and the photos already played. */
    static void reset() {
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            boolean kept = key.equals(PLAYED) || key.equals("groups") || key.equals("news_seen") || key.equals("notice_seen")
                    || key.startsWith("data ") || key.startsWith("stat ");
            if (!kept) editor.remove(key);
        }
        editor.apply();
    }

    static Set<String> played() {
        return new HashSet<>(prefs.getStringSet(PLAYED, new HashSet<>()));
    }

    static synchronized void addPlayed(MainActivity.MediaItem item) {
        Set<String> played = played();
        played.add(item.uri.toString());
        prefs.edit().putStringSet(PLAYED, played).apply();
    }

    static void forgetPlayed() {
        prefs.edit().remove(PLAYED).apply();
    }

    private static String month() {
        return "data " + new SimpleDateFormat("yyyy-MM", Locale.US).format(new Date());
    }

    static long dataThisMonth() {
        return prefs.getLong(month(), 0);
    }

    static synchronized void addData(long bytes) {
        if (bytes > 0) prefs.edit().putLong(month(), dataThisMonth() + bytes).remove("pending_usage").apply();
    }
}
