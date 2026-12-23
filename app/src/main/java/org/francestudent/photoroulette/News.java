package org.francestudent.photoroulette;

import android.content.pm.PackageInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** What changed, shown once after an update. Add the new version at the top. */
final class News {
    private static final String SEEN = "news_seen";
    /** Last version published before this screen existed. */
    private static final int BEFORE = 8;

    private News() {
    }

    private static int[] codes() {
        return new int[]{13, 12, 11, 9, 8};
    }

    private static String name(int code) {
        return code == 13 ? "1.0.0" : code == 12 ? "0.7.1" : code == 11 ? "0.7.0" : code == 9 ? "0.6.0" : "0.5.0";
    }

    /** Title, then details, in pairs. */
    private static String[] changes(int code) {
        if (code == 13) return new String[]{
            T.s("20 manches picantes 🌶️", "20 spicy rounds 🌶️"),
            T.s("Puzzle, bombe, pickpocket, procès populaire… Elles sont rangées par famille, et chacune s'active à part.",
                    "Puzzle, bomb, pickpocket, mob trial… Sorted by family, and each one can be turned on separately."),
            T.s("Photos, vidéos ou les deux", "Photos, videos or both"),
            T.s("Une partie peut maintenant se jouer seulement en vidéo.", "A game can now be played with videos only."),
            T.s("Combien ? Mystère…", "How many? Mystery…"),
            T.s("Le chef peut cacher combien de photos seront jouées.", "The host can hide how many photos will be played."),
            T.s("Relance une seule photo", "Swap a single photo"),
            T.s("🎲 en remplace une, ou coches-en plusieurs. Une dernière vérification évite les gaffes.",
                    "🎲 swaps one, or tick several. A last check avoids blunders."),
            T.s("Signaler un bug", "Report a bug"),
            T.s("Le bouton est dans les réglages, qui ne te renvoient plus à l'accueil.",
                    "The button is in the settings, which no longer send you back to the home page."),
            T.s("La roue ne s'arrête plus", "The wheel never sleeps"),
            T.s("Elle repart toute seule quand tu la laisses tranquille.", "It starts again on its own when you leave it alone.")};
        if (code == 12) return new String[]{
            T.s("Une roue fluide", "A smooth wheel"),
            T.s("Elle ne rame plus, même à pleine vitesse.", "It no longer stutters, even at full speed.")};
        if (code == 11) return new String[]{
            T.s("Une vraie roue", "A real wheel"),
            T.s("Les picots la freinent et font plier la flèche. Lance-la avec le doigt et retiens ton souffle à la fin.",
                    "The pegs slow it down and bend the pointer. Throw it with your finger and hold your breath at the end."),
            T.s("Mise à jour dans l'appli", "Updates inside the app"),
            T.s("Plus besoin du navigateur : touche « Installer la version… » sur l'accueil.",
                    "No more browser: tap \"Install version…\" on the home page."),
            T.s("Du son, enfin", "Sound at last"),
            T.s("De nouveaux sons, qui marchent aussi en mode vibreur, au volume des médias.",
                    "New sounds, which also work in vibrate mode, at the media volume."),
            T.s("17 titres de plus", "17 more titles"),
            T.s("Le narcissique, la marmotte, la remontada… et jusqu'à deux titres par joueur.",
                    "The narcissist, the sleeper, the comeback… and up to two titles per player."),
            T.s("Pause bien visible", "A pause button you can see"),
            T.s("Le chef l'a en haut de l'écran pendant chaque manche.", "The host has it at the top of the screen during each round.")};
        if (code == 8) return new String[]{
            T.s("La surprise", "The surprise"),
            T.s("Chacun propose une quinzaine de photos, le jeu en tire quelques-unes en secret.",
                    "Everyone offers about fifteen photos, the game secretly draws a few."),
            T.s("Le dernier joueur", "The last player"),
            T.s("À 3, 5, 7 ou 9 joueurs, le dernier est enfin affiché en entier.",
                    "With 3, 5, 7 or 9 players, the last one is finally shown in full.")};
        return new String[]{
            T.s("Manches spéciales", "Special rounds"),
            T.s("Photo floue, zoomée, en noir et blanc ou visible 2 secondes. La règle s'affiche avant la manche.",
                    "Blurry, zoomed, black and white, or visible for 2 seconds. The rule is shown before the round."),
            T.s("Plus de points", "More points"),
            T.s("Bonus pour le plus rapide, les séries et les photos que personne ne devine. Dernière manche doublée, et départage des premiers ex æquo.",
                    "Bonuses for the fastest, for streaks and for photos nobody guesses. Double last round, and a tiebreak for first place."),
            T.s("Qui a accusé qui", "Who blamed whom"),
            T.s("Les votes s'affichent après chaque manche, et chacun reçoit un titre à la fin.",
                    "Votes are shown after each round, and everyone gets a title at the end."),
            T.s("Réactions", "Reactions"),
            T.s("Envoie des emojis à tout le monde, et presse les retardataires avec « Dépêche-toi ! ».",
                    "Send emojis to everyone, and nudge the slow ones with \"Hurry up!\"."),
            T.s("Son et suspense", "Sound and suspense"),
            T.s("Compte à rebours, roulement de tambour et musique de salon. Tout se coupe dans les réglages.",
                    "Countdown, drum roll and lobby music. Everything can be turned off in the settings."),
            T.s("Inviter plus vite", "Faster invitations"),
            T.s("Lien ou QR code à partager. Enregistre un groupe d'amis pour rouvrir le même salon.",
                    "Share a link or a QR code. Save a group of friends to open the same room again."),
            T.s("Le chef a plus de pouvoir", "More power for the host"),
            T.s("Ambiances prêtes, règles modifiables dans le salon, pause, nom du salon, et rôle de chef à passer.",
                    "Ready-made moods, rules editable in the lobby, pause, room name, and the host role can be given away."),
            T.s("Deux équipes", "Two teams"),
            T.s("Joue en équipe : le score est la moyenne de ses joueurs.", "Play as a team: the score is the average of its players."),
            T.s("Vidéos", "Videos"),
            T.s("Le chef peut accepter les vidéos. Elles sont réduites à 15 secondes sur ton téléphone avant l'envoi.",
                    "The host can allow videos. They are cut to 15 seconds on your phone before being sent."),
            T.s("À ton goût", "Your way"),
            T.s("Thème sombre, anglais, 12 monstres de plus, pseudo au hasard, symboles pour daltoniens et statistiques.",
                    "Dark theme, English, 12 more monsters, random nicknames, colour-blind symbols and statistics."),
            T.s("Moins de mystère", "Less mystery"),
            T.s("Alerte quand quelqu'un fait une capture (Android 14 ou plus), et qualité de ta connexion.",
                    "Alert when someone takes a screenshot (Android 14 or later), and quality of your connection.")};
    }

    /** True when the app was updated since the last visit. A first installation has nothing to announce. */
    static boolean pending(MainActivity activity) {
        try {
            PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            int seen = Settings.number(SEEN, info.firstInstallTime == info.lastUpdateTime ? info.versionCode : BEFORE);
            for (int code : codes()) if (code > seen && code <= info.versionCode) return true;
            Settings.set(SEEN, info.versionCode);
            return false;
        } catch (Exception impossible) {
            return false;
        }
    }

    /** Everything since the last visit, or all versions when opened from the settings. */
    static void show(MainActivity activity, boolean all, Runnable back) {
        int seen = all ? 0 : Settings.number(SEEN, BEFORE);
        LinearLayout root = activity.baseLayout();
        root.addView(activity.label(T.s("Quoi de neuf ?", "What's new?"), 34));
        for (int code : codes()) {
            if (code <= seen) continue;
            LinearLayout card = activity.cardLayout();
            TextView version = Ui.text(activity, "Version " + name(code), 15);
            Ui.sticker(version, Ui.YELLOW, 10, 0);
            version.setPadding(activity.dp(10), activity.dp(3), activity.dp(10), activity.dp(3));
            card.addView(version, new LinearLayout.LayoutParams(-2, -2));
            String[] changes = changes(code);
            for (int i = 0; i < changes.length; i += 2) {
                TextView title = Ui.title(activity, changes[i], 20);
                title.setPadding(0, activity.dp(12), 0, 0);
                card.addView(title);
                card.addView(Ui.text(activity, changes[i + 1], 16));
            }
            root.addView(card);
        }
        Button close = activity.primaryButton(all ? T.s("C'est bon", "Done") : T.s("C'est parti !", "Let's go!"));
        close.setOnClickListener(v -> {
            seen(activity);
            back.run();
        });
        root.addView(close);
        activity.setScreen(root, Ui.GREEN);
    }

    static void seen(MainActivity activity) {
        try {
            Settings.set(SEEN, activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionCode);
        } catch (Exception impossible) {
            // Shown again next time.
        }
    }
}
