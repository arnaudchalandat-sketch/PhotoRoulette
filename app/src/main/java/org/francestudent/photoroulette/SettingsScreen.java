package org.francestudent.photoroulette;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

final class SettingsScreen {
    private final MainActivity activity;

    SettingsScreen(MainActivity activity) {
        this.activity = activity;
    }

    void show() {
        LinearLayout root = activity.baseLayout();
        root.addView(activity.label("Réglages", 34));

        LinearLayout game = section(root, "Pendant la partie");
        toggle(game, Settings.SOUND, "Sons", "Ils se taisent si ton téléphone est en silencieux.");
        toggle(game, Settings.VIBRATION, "Vibrations", null);
        toggle(game, Settings.SCREEN_ON, "Garder l'écran allumé", null);
        toggle(game, Settings.CONFIRM_ANSWER, "Confirmer ma réponse", "Touche deux fois un joueur pour valider.");

        LinearLayout media = section(root, "Tirage au hasard");
        toggle(media, Settings.NO_REPEAT, "Éviter les photos déjà jouées", "Elles reviennent seulement s'il n'en reste plus d'autres.");
        toggle(media, Settings.SKIP_SCREENSHOTS, "Ignorer les captures d'écran", null);
        media.addView(activity.label("Piocher dans", 20));
        Ui.Choice age = new Ui.Choice(activity, new String[]{"Tout", "1 an", "1 mois"}, false);
        age.setSelection(Settings.number(Settings.AGE, 0));
        age.setOnPick(position -> Settings.set(Settings.AGE, position));
        media.addView(age);

        LinearLayout create = section(root, "Créer une partie");
        toggle(create, Settings.REMEMBER_RULES, "Retenir mes règles", "Tu retrouves les choix de ta dernière partie.");

        LinearLayout look = section(root, "Affichage");
        toggle(look, Settings.BIG_TEXT, "Texte plus grand", null);
        toggle(look, Settings.CALM, "Moins d'animations", "Sans confettis ni rebonds.");

        LinearLayout data = section(root, "Données mobiles");
        toggle(data, Settings.DATA_SAVER, "Économiser les données", "Envoie et reçoit des photos allégées.");
        data.addView(activity.label(String.format(Locale.FRANCE, "Reçu ce mois-ci sur ce téléphone : %.1f Mo",
                Settings.dataThisMonth() / 1e6), 16));

        LinearLayout about = section(root, "À propos");
        action(about, "Comment jouer", () -> message("Comment jouer",
                "1. Le chef crée une partie et donne le code.\n\n"
                + "2. Chacun propose des photos de sa galerie. Le jeu en tire quelques-unes en secret, sauf si le chef a désactivé la surprise.\n\n"
                + "3. Une photo s'affiche : devine à qui elle est. Plus tu réponds vite, plus tu marques.\n\n"
                + "4. Le meilleur score gagne."));
        action(about, "Vie privée", () -> message("Vie privée",
                "Les photos que tu valides sont chiffrées sur ton téléphone avant l'envoi. Le serveur les garde sans pouvoir les lire : seuls les téléphones de ta partie ont la clé.\n\n"
                + "Elles sont supprimées du serveur à la fin de la partie, ou après 5 minutes sans joueur.\n\n"
                + "La position GPS, la date et le modèle du téléphone sont retirés avant l'envoi.\n\n"
                + "Le serveur voit les pseudos, les scores et les horaires pendant la partie, puis les efface. Il ne conserve que des totaux anonymes, comme le nombre de parties par jour.\n\n"
                + "Un joueur peut toujours photographier son écran avec un autre appareil."));
        action(about, "Oublier les photos déjà jouées", () -> {
            Settings.forgetPlayed();
            Toast.makeText(activity, "C'est oublié.", Toast.LENGTH_SHORT).show();
        });
        action(about, "Remettre les réglages d'origine", () -> new AlertDialog.Builder(activity)
                .setTitle("Tout remettre à zéro ?")
                .setMessage("Tes réglages reviennent à leur valeur d'origine. Ton profil ne change pas.")
                .setPositiveButton("Remettre", (dialog, which) -> {
                    Settings.reset();
                    show();
                })
                .setNegativeButton("Annuler", null)
                .show());
        about.addView(activity.label("Photo Roulette " + version(), 14));

        Button back = activity.primaryButton("C'est bon");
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
        box.setThumbTintList(new ColorStateList(states, new int[]{Ui.INK, 0xFF8A829C}));
        box.setTrackTintList(new ColorStateList(states, new int[]{Ui.PINK, 0xFFB9B3C6}));
        box.setContentDescription(title);
        box.setChecked(Settings.on(key));
        box.setOnCheckedChangeListener((view, checked) -> {
            Settings.set(key, checked);
            if (Settings.BIG_TEXT.equals(key)) show();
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
        new AlertDialog.Builder(activity).setTitle(title).setMessage(text).setPositiveButton("Compris", null).show();
    }

    private String version() {
        try {
            return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception impossible) {
            return "";
        }
    }
}
