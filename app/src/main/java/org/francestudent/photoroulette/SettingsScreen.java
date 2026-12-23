package org.francestudent.photoroulette;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.os.Build;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONObject;

final class SettingsScreen {
    private final MainActivity activity;

    SettingsScreen(MainActivity activity) {
        this.activity = activity;
    }

    void show() {
        LinearLayout root = activity.baseLayout();
        root.addView(activity.label(T.s("Réglages", "Settings"), 34));

        LinearLayout game = section(root, T.s("Pendant la partie", "During the game"));
        String silent = T.s("Ils suivent le volume des médias, et se taisent en mode silencieux.", "They follow the media volume, and stay quiet in silent mode.");
        toggle(game, Settings.SOUND, T.s("Sons", "Sounds"), silent);
        toggle(game, Settings.MUSIC, T.s("Musique du salon", "Lobby music"), null);
        toggle(game, Settings.MUTE_VIDEOS, T.s("Vidéos sans le son", "Mute videos"), null);
        toggle(game, Settings.VIBRATION, T.s("Vibrations", "Vibration"), null);
        toggle(game, Settings.SCREEN_ON, T.s("Garder l'écran allumé", "Keep the screen on"), null);
        toggle(game, Settings.CONFIRM_ANSWER, T.s("Confirmer ma réponse", "Confirm my answer"),
                T.s("Touche deux fois un joueur pour valider.", "Tap a player twice to confirm."));

        LinearLayout media = section(root, T.s("Tirage au hasard", "Random pick"));
        toggle(media, Settings.NO_REPEAT, T.s("Éviter les photos déjà jouées", "Avoid photos already played"),
                T.s("Elles reviennent seulement s'il n'en reste plus d'autres.", "They only come back when nothing else is left."));
        toggle(media, Settings.SKIP_SCREENSHOTS, T.s("Ignorer les captures d'écran", "Ignore screenshots"), null);
        media.addView(activity.label(T.s("Piocher dans", "Pick from"), 20));
        Ui.Choice age = new Ui.Choice(activity, new String[]{T.s("Tout", "All"), T.s("1 an", "1 year"), T.s("1 mois", "1 month")}, false);
        age.setSelection(Settings.number(Settings.AGE, 0));
        age.setOnPick(position -> Settings.set(Settings.AGE, position));
        media.addView(age);

        LinearLayout create = section(root, T.s("Créer une partie", "Creating a game"));
        toggle(create, Settings.REMEMBER_RULES, T.s("Retenir mes règles", "Remember my rules"),
                T.s("Tu retrouves les choix de ta dernière partie.", "You get back the choices of your last game."));

        LinearLayout look = section(root, T.s("Affichage", "Display"));
        look.addView(activity.label(T.s("Langue", "Language"), 20));
        Ui.Choice language = new Ui.Choice(activity, new String[]{"Auto", "Français", "English"}, false);
        language.setSelection(Settings.number(Settings.LANGUAGE, 0));
        language.setOnPick(position -> {
            Settings.set(Settings.LANGUAGE, position);
            T.init();
            activity.keepPosition(this::show);
        });
        look.addView(language);
        toggle(look, Settings.DARK, T.s("Thème sombre", "Dark theme"), null);
        toggle(look, Settings.SYMBOLS, T.s("Symboles pour daltoniens", "Colour-blind symbols"),
                T.s("Chaque joueur a aussi un symbole devant son pseudo.", "Each player also has a symbol before the nickname."));
        toggle(look, Settings.BIG_TEXT, T.s("Texte plus grand", "Larger text"), null);
        toggle(look, Settings.CALM, T.s("Moins d'animations", "Fewer animations"), T.s("Sans confettis ni rebonds.", "No confetti, no bouncing."));

        LinearLayout data = section(root, T.s("Données mobiles", "Mobile data"));
        toggle(data, Settings.DATA_SAVER, T.s("Économiser les données", "Save data"),
                T.s("Envoie et reçoit des photos allégées, et ne pioche pas de vidéos.", "Sends and receives lighter photos, and picks no videos."));
        data.addView(activity.label(T.s("Reçu ce mois-ci sur ce téléphone : ", "Received this month on this phone: ")
                + String.format(T.locale(), "%.1f ", Settings.dataThisMonth() / 1e6) + T.s("Mo", "MB"), 16));

        LinearLayout about = section(root, T.s("À propos", "About"));
        action(about, T.s("Quoi de neuf ?", "What's new?"), () -> News.show(activity, true, this::show));
        action(about, T.s("Chercher une mise à jour", "Check for updates"), activity::searchUpdate);
        action(about, T.s("Signaler un bug", "Report a bug"), this::reportBug);
        action(about, T.s("Comment jouer", "How to play"), () -> message(T.s("Comment jouer", "How to play"),
                T.s("1. Le chef crée une partie, choisit les règles et invite les autres avec un lien, un QR code ou un code.\n\n"
                        + "2. Chacun propose des photos de sa galerie. Le jeu en tire quelques-unes en secret, sauf si le chef a désactivé la surprise.\n\n"
                        + "3. Une photo s'affiche : devine à qui elle est. Plus tu réponds vite, plus tu marques.\n\n"
                        + "4. Bonus : +20 pour le plus rapide, jusqu'à +50 pour une série, +50 si personne ne devine ta photo.\n\n"
                        + "5. La dernière manche compte double. En cas d'égalité, une photo de secours départage les premiers.\n\n"
                        + "6. Manches spéciales : leur règle s'affiche juste avant. Le détail des 24 est dans « Créer une partie ».",
                        "1. The host creates a game, picks the rules and invites the others with a link, a QR code or a code.\n\n"
                        + "2. Everyone offers photos from their gallery. The game secretly draws a few, unless the host turned the surprise off.\n\n"
                        + "3. A photo appears: guess whose it is. The faster you answer, the more you score.\n\n"
                        + "4. Bonuses: +20 for the fastest, up to +50 for a streak, +50 if nobody guesses your photo.\n\n"
                        + "5. The last round counts double. In case of a tie, a spare photo separates the leaders.\n\n"
                        + "6. Special rounds: their rule is shown just before. All 24 are explained in \"Create a game\".")));
        action(about, T.s("Vie privée", "Privacy"), () -> message(T.s("Vie privée", "Privacy"),
                T.s("Les photos et vidéos jouées sont chiffrées sur ton téléphone avant l'envoi, avec une photo de secours pour départager. Le serveur les garde sans recevoir la clé : seuls les téléphones de ta partie l'ont.\n\n"
                        + "Elles sont supprimées du serveur à la fin de la partie, ou après 5 minutes sans joueur.\n\n"
                        + "La position GPS, la date et le modèle du téléphone sont retirés avant l'envoi.\n\n"
                        + "Le serveur voit les pseudos, les règles, les votes, les scores et les horaires pendant la partie, puis les efface. Il garde seulement des totaux anonymes et des messages de panne sans contenu.\n\n"
                        + "Si tu signales un bug, ton message part avec la version de l'appli, celle d'Android et le modèle du téléphone, sans ton pseudo.\n\n"
                        + "Tes statistiques et tes groupes restent sur ce téléphone.\n\n"
                        + "Un joueur peut toujours photographier son écran avec un autre appareil.",
                        "The photos and videos played are encrypted on your phone before being sent, with one spare photo for a tiebreak. The server keeps them without receiving the key: only the phones in your game have it.\n\n"
                        + "They are deleted from the server at the end of the game, or after 5 minutes without any player.\n\n"
                        + "The GPS position, the date and the phone model are removed before sending.\n\n"
                        + "The server sees nicknames, rules, votes, scores and times during the game, then erases them. It only keeps anonymous totals and failure messages without any content.\n\n"
                        + "If you report a bug, your message is sent with the version of the app, the one of Android and the phone model, without your nickname.\n\n"
                        + "Your statistics and your groups stay on this phone.\n\n"
                        + "A player can always photograph the screen with another device.")));
        action(about, T.s("Oublier les photos déjà jouées", "Forget the photos already played"), () -> {
            Settings.forgetPlayed();
            activity.toast(T.s("C'est oublié.", "Forgotten."));
        });
        action(about, T.s("Remettre les réglages d'origine", "Restore the original settings"), () -> new AlertDialog.Builder(activity)
                .setTitle(T.s("Tout remettre à zéro ?", "Reset everything?"))
                .setMessage(T.s("Tes réglages reviennent à leur valeur d'origine. Ton profil, tes groupes et tes statistiques ne changent pas.",
                        "Your settings go back to their original values. Your profile, groups and statistics do not change."))
                .setPositiveButton(T.s("Remettre", "Reset"), (dialog, which) -> {
                    Settings.reset();
                    activity.restart();
                })
                .setNegativeButton(T.s("Annuler", "Cancel"), null)
                .show());
        about.addView(activity.label("Photo Roulette " + version(), 14));

        Button back = activity.primaryButton(T.s("C'est bon", "Done"));
        back.setOnClickListener(v -> activity.showHome());
        root.addView(back);
        activity.setScreen(root, Ui.LILAC);
    }

    private LinearLayout section(LinearLayout root, String title) {
        LinearLayout card = activity.cardLayout();
        card.addView(activity.label(title, 22));
        root.addView(card);
        return card;
    }

    private void toggle(LinearLayout card, String key, String title, String detail) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(activity.dp(52));
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.text(activity, title, 17));
        if (detail != null) texts.addView(Ui.text(activity, detail, 14));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        Switch box = new Switch(activity);
        int[][] states = {{android.R.attr.state_checked}, {}};
        box.setThumbTintList(new ColorStateList(states, new int[]{Ui.TEXT, 0xFF8A829C}));
        box.setTrackTintList(new ColorStateList(states, new int[]{Ui.PINK, 0xFFB9B3C6}));
        box.setContentDescription(title);
        box.setChecked(Settings.on(key));
        box.setOnCheckedChangeListener((view, checked) -> {
            Settings.set(key, checked);
            if (Settings.BIG_TEXT.equals(key)) activity.keepPosition(this::show);
            if (Settings.DARK.equals(key)) activity.restart();
        });
        row.addView(box);
        row.setOnClickListener(v -> box.toggle());
        card.addView(row);
    }

    private void action(LinearLayout card, String title, Runnable run) {
        TextView view = Ui.text(activity, title, 17);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setMinHeight(activity.dp(50));
        view.setPaintFlags(view.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        view.setOnClickListener((View v) -> run.run());
        card.addView(view);
    }

    private void message(String title, String text) {
        new AlertDialog.Builder(activity).setTitle(title).setMessage(text).setPositiveButton(T.s("Compris", "Got it"), null).show();
    }

    /** Goes to the panel of the owner. Nothing is sent without this window. */
    private void reportBug() {
        String info = "v" + version() + ", Android " + Build.VERSION.RELEASE + ", " + Build.MANUFACTURER + " " + Build.MODEL;
        String shortInfo = info.length() > 120 ? info.substring(0, 120) : info;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(activity.dp(20), activity.dp(8), activity.dp(20), 0);
        EditText text = activity.field(T.s("Que s'est-il passé ? À quel moment ?", "What happened? When?"));
        text.setSingleLine(false);
        text.setMinLines(4);
        text.setMaxLines(8);
        text.setTextSize(17);
        text.setGravity(Gravity.TOP);
        text.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        text.setPadding(activity.dp(16), activity.dp(14), activity.dp(16), activity.dp(14));
        text.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        box.addView(text);
        box.addView(activity.label(T.s("Envoyé avec : ", "Sent with: ") + shortInfo, 14));
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(T.s("Signaler un bug", "Report a bug")).setView(box)
                .setPositiveButton(T.s("Envoyer", "Send"), null).setNegativeButton(T.s("Annuler", "Cancel"), null).show();
        Button send = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        // The window stays open until the message has really left.
        send.setOnClickListener(v -> {
            String message = text.getText().toString().trim();
            if (message.isEmpty()) {
                activity.toast(T.s("Raconte d'abord ce qui s'est passé.", "Tell what happened first."));
                return;
            }
            send.setEnabled(false);
            new Thread(() -> {
                String problem = null;
                try {
                    GameServer.request("POST", "/bug", "none", new JSONObject().put("text", message).put("info", shortInfo));
                } catch (Exception error) {
                    problem = OnlineGame.translate(error);
                }
                String failure = problem;
                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed()) return;
                    send.setEnabled(true);
                    activity.toast(failure == null ? T.s("Merci, c'est envoyé !", "Thanks, it's sent!") : T.s("Envoi impossible : ", "Could not send: ") + failure);
                    if (failure == null) dialog.dismiss();
                });
            }).start();
        });
    }

    private String version() {
        try {
            return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception impossible) {
            return "";
        }
    }
}
