package org.francestudent.photoroulette;

import java.util.Locale;

/** Texts, written in both languages where they are used. */
final class T {
    private static boolean english;

    private T() {
    }

    /** Setting: 0 follows the phone, 1 is French, 2 is English. */
    static void init() {
        int choice = Settings.number(Settings.LANGUAGE, 0);
        english = choice == 2 || (choice == 0 && !"fr".equals(Locale.getDefault().getLanguage()));
    }

    static String s(String french, String englishText) {
        return english ? englishText : french;
    }

    static Locale locale() {
        return english ? Locale.UK : Locale.FRANCE;
    }
}
