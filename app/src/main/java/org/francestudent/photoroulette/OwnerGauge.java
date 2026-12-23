package org.francestudent.photoroulette;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Live numbers, quota, message to the players and emergency stop. Hidden without the owner key, which the server checks. */
final class OwnerGauge {

    private static final String PHONE_KEY = "owner_phone";
    private static final int ALERT_PERCENT = 80;

    private OwnerGauge() {
    }

    /** Brought once by the personal build, then kept by the updates. Null on every other phone. */
    private static String key(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("owner", Context.MODE_PRIVATE);
        if (OwnerSeed.KEY != null) prefs.edit().putString("key", OwnerSeed.KEY).apply();
        return prefs.getString("key", null);
    }

    static void attach(MainActivity activity, LinearLayout root) {
        if (key(activity) == null) return;
        TextView pill = Ui.text(activity, "Serveur : …", 15);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(activity.dp(14), activity.dp(6), activity.dp(14), activity.dp(6));
        Ui.sticker(pill, Ui.PAPER, 14, 0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.topMargin = activity.dp(8);
        root.addView(pill, params);
        pill.setOnClickListener(v -> load(activity, pill, null, true));
        load(activity, pill, null, false);
    }

    /** The private key stays in the secure storage of this phone: the server refuses any other one. */
    private static synchronized String[] signature(String method, String body) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(PHONE_KEY)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(PHONE_KEY, KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256).build());
            generator.generateKeyPair();
        }
        String time = String.valueOf(System.currentTimeMillis());
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign((PrivateKey) store.getKey(PHONE_KEY, null));
        signature.update((method + "\n" + time + "\n" + Crypto.sha256(body)).getBytes(StandardCharsets.UTF_8));
        return new String[]{"X-Device", Crypto.encode(store.getCertificate(PHONE_KEY).getPublicKey().getEncoded()),
            "X-Time", time, "X-Sign", Crypto.encode(signature.sign())};
    }

    private static JSONObject order(String name, Object value) {
        try {
            return new JSONObject().put(name, value);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String explain(String error) {
        switch (error) {
            case "other_device": return "La clé admin est liée à un autre téléphone.";
            case "wrong_clock": return "L'heure de ce téléphone est fausse.";
            case "owner_required": return "Clé admin refusée.";
            default: return "Serveur injoignable.";
        }
    }

    /** order: null only reads the numbers. */
    private static void load(MainActivity activity, TextView pill, JSONObject order, boolean open) {
        new Thread(() -> {
            JSONObject numbers = null;
            String error = "";
            try {
                String method = order == null ? "GET" : "POST";
                String body = order == null ? "" : order.toString();
                numbers = GameServer.request(method, "/admin", key(activity), order == null ? null : body, signature(method, body));
            } catch (Exception failure) {
                error = explain(String.valueOf(failure.getMessage()));
            }
            final JSONObject result = numbers;
            final String problem = error;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (result == null) {
                    pill.setText(problem);
                    if (open) activity.toast(problem);
                    return;
                }
                show(pill, result);
                JSONObject purged = result.optJSONObject("purged");
                if (purged != null) {
                    int errors = purged.optInt("errors");
                    activity.toast("Médias supprimés, parties arrêtées : " + purged.optInt("games")
                            + (errors > 0 ? ". Échecs : " + errors + ", réessaie." : "."));
                }
                if (open) details(activity, pill, result);
                else alert(activity, pill, result);
            });
        }).start();
    }

    private static JSONObject today(JSONObject numbers) {
        JSONArray days = numbers.optJSONArray("days");
        JSONObject today = days == null ? null : days.optJSONObject(0);
        return today == null ? new JSONObject() : today;
    }

    private static int percent(double used, double limit) {
        return limit <= 0 ? 0 : (int) Math.round(100 * used / limit);
    }

    private static int worst(JSONObject numbers) {
        return Math.max(percent(today(numbers).optDouble("requests", 0), numbers.optDouble("requests_limit")),
                percent(numbers.optDouble("bytes", 0), numbers.optDouble("bytes_limit")));
    }

    private static void show(TextView pill, JSONObject numbers) {
        int worst = worst(numbers);
        boolean paused = numbers.optBoolean("paused");
        JSONArray reports = numbers.optJSONArray("bugs");
        int bugs = reports == null ? 0 : reports.length();
        pill.setText(paused ? "Nouvelles parties suspendues"
                : numbers.optInt("players") + " en ligne · quota " + worst + " %" + (bugs == 0 ? "" : bugs == 1 ? " · 1 bug" : " · " + bugs + " bugs"));
        Ui.sticker(pill, paused || worst >= 90 ? Ui.PINK : worst >= 70 ? Ui.ORANGE : Ui.GREEN, 14, 0);
    }

    /** Once a day at most, when the app opens. */
    private static void alert(MainActivity activity, TextView pill, JSONObject numbers) {
        String day = today(numbers).optString("day");
        int worst = worst(numbers);
        if (worst < ALERT_PERCENT || day.equals(Settings.text("quota_alert", ""))) return;
        Settings.set("quota_alert", day);
        new AlertDialog.Builder(activity).setTitle("Quota à " + worst + " %")
                .setMessage("Il reste environ " + numbers.optInt("games_left") + " parties avant le blocage automatique à 90 %.")
                .setPositiveButton("Ouvrir le panel", (dialog, which) -> load(activity, pill, null, true))
                .setNegativeButton("Plus tard", null).show();
    }

    /** Games kept for a while so that their players can come back. */
    private static String empty(JSONObject numbers) {
        int games = numbers.optInt("empty");
        if (games == 0) return "";
        return String.format(Locale.FRANCE, "\nParties sans joueur : %d (%.1f Mo), effacées vers %tR", games,
                numbers.optDouble("empty_bytes", 0) / 1e6, numbers.optLong("empty_until"));
    }

    private static LinearLayout card(MainActivity activity, LinearLayout root, String title, String text) {
        LinearLayout card = activity.cardLayout();
        card.addView(activity.label(title, 20));
        if (!text.isEmpty()) card.addView(activity.label(text, 16));
        root.addView(card);
        return card;
    }

    private static void details(MainActivity activity, TextView pill, JSONObject numbers) {
        JSONObject today = today(numbers);
        LinearLayout root = activity.baseLayout();
        root.addView(activity.label("Panel admin", 34));
        card(activity, root, "En direct", "Joueurs connectés : " + numbers.optInt("players")
                + "\nParties en cours : " + numbers.optInt("playing")
                + "\nSalons en attente : " + numbers.optInt("waiting") + empty(numbers));
        card(activity, root, "Limites (estimation)",
                String.format(Locale.FRANCE, "Requêtes du jour : %,d / %,d (%d %%)", today.optInt("requests"),
                        numbers.optInt("requests_limit"), percent(today.optDouble("requests", 0), numbers.optDouble("requests_limit")))
                + String.format(Locale.FRANCE, "\nPhotos stockées : %.1f Mo / %.0f Go (%d %%)", numbers.optDouble("bytes", 0) / 1e6,
                        numbers.optDouble("bytes_limit") / 1e9, percent(numbers.optDouble("bytes", 0), numbers.optDouble("bytes_limit")))
                + "\nEncore environ " + String.format(Locale.FRANCE, "%,d", numbers.optInt("games_left")) + " parties possibles aujourd'hui"
                + "\nRemise à zéro à minuit UTC. Blocage des nouvelles parties à 90 %.");

        JSONArray days = numbers.optJSONArray("days");
        LinearLayout week = card(activity, root, "Parties des 7 derniers jours", "");
        week.addView(new Bars(activity, days), new LinearLayout.LayoutParams(-1, activity.dp(170)));

        String current = numbers.optString("message");
        LinearLayout message = card(activity, root, "Message à tous",
                current.isEmpty() ? "Il s'affiche dans les parties en cours, et à l'ouverture de l'app pendant 24 h." : "En ce moment : « " + current + " »");
        EditText text = activity.field("Maintenance ce soir à 23 h");
        text.setSingleLine(false);
        text.setMaxLines(4);
        text.setTextSize(17);
        text.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(200)});
        text.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        text.setPadding(activity.dp(16), activity.dp(14), activity.dp(16), activity.dp(14));
        message.addView(text);
        Button send = activity.primaryButton("Envoyer à tout le monde");
        send.setOnClickListener(v -> {
            String value = text.getText().toString().trim();
            if (!value.isEmpty()) load(activity, pill, order("message", value), true);
        });
        message.addView(send);
        if (!current.isEmpty()) {
            Button clear = activity.quietButton("Retirer le message");
            clear.setOnClickListener(v -> load(activity, pill, order("message", ""), true));
            message.addView(clear);
        }

        JSONArray bugs = numbers.optJSONArray("bugs");
        SimpleDateFormat day = new SimpleDateFormat("d MMM HH:mm", Locale.FRANCE);
        LinearLayout reports = card(activity, root, "Bugs signalés par les joueurs", bugs == null || bugs.length() == 0 ? "Aucun." : "");
        for (int i = 0; bugs != null && i < bugs.length(); i++) {
            JSONObject bug = bugs.optJSONObject(i);
            TextView line = activity.label(bug.optString("message"), 17);
            line.setTextIsSelectable(true);
            reports.addView(line);
            reports.addView(activity.label(day.format(new Date(bug.optLong("at"))) + ", " + bug.optString("info"), 14));
        }
        if (bugs != null && bugs.length() > 0) {
            Button clearBugs = activity.quietButton("Effacer les signalements");
            clearBugs.setOnClickListener(v -> new AlertDialog.Builder(activity).setTitle("Effacer les signalements ?")
                    .setPositiveButton("Effacer", (dialog, which) -> load(activity, pill, order("clear_bugs", true), true))
                    .setNegativeButton("Annuler", null).show());
            reports.addView(clearBugs);
        }

        JSONArray faults = numbers.optJSONArray("faults");
        StringBuilder errors = new StringBuilder();
        SimpleDateFormat format = new SimpleDateFormat("d MMM HH:mm", Locale.FRANCE);
        for (int i = 0; faults != null && i < faults.length(); i++) {
            JSONObject fault = faults.optJSONObject(i);
            errors.append(i == 0 ? "" : "\n").append(format.format(new Date(fault.optLong("at")))).append(" : ").append(fault.optString("message"));
        }
        card(activity, root, "Erreurs récentes", errors.length() == 0 ? "Aucune." : errors.toString());

        boolean paused = numbers.optBoolean("paused");
        Button refresh = activity.primaryButton("Actualiser");
        refresh.setOnClickListener(v -> load(activity, pill, null, true));
        root.addView(refresh);
        Button pause = activity.button(paused ? "Rouvrir les parties" : "Suspendre les nouvelles parties");
        pause.setOnClickListener(v -> load(activity, pill, order("paused", !paused), true));
        root.addView(pause);
        Button purge = activity.button("Supprimer tous les médias");
        purge.setOnClickListener(v -> new AlertDialog.Builder(activity).setTitle("Supprimer tous les médias ?")
                .setMessage("Toutes les photos du serveur sont effacées et toutes les parties s'arrêtent, même celles en cours. C'est définitif.")
                .setPositiveButton("Tout supprimer", (dialog, which) -> load(activity, pill, order("purge", true), true))
                .setNegativeButton("Annuler", null).show());
        root.addView(purge);
        Button back = activity.quietButton("Retour");
        back.setOnClickListener(v -> activity.showHome());
        root.addView(back);
        activity.setScreen(root, Ui.BLUE);
    }

    /** One bar per day, the oldest on the left. */
    private static final class Bars extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final JSONArray days;

        Bars(Context context, JSONArray days) {
            super(context);
            this.days = days == null ? new JSONArray() : days;
            StringBuilder description = new StringBuilder("Parties par jour.");
            for (int i = 0; i < this.days.length(); i++) {
                description.append(' ').append(this.days.optJSONObject(i).optString("day")).append(" : ")
                        .append(this.days.optJSONObject(i).optInt("games")).append('.');
            }
            setContentDescription(description);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int most = 1;
            for (int i = 0; i < days.length(); i++) most = Math.max(most, days.optJSONObject(i).optInt("games"));
            float slot = getWidth() / 7f;
            float bottom = getHeight() - Ui.dp(24);
            float full = bottom - Ui.dp(24);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(Ui.dp(13));
            for (int i = 0; i < days.length(); i++) {
                JSONObject day = days.optJSONObject(i);
                float x = getWidth() - slot * (i + 0.5f);
                float top = bottom - Math.max(Ui.dp(3), full * day.optInt("games") / most);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(i == 0 ? Ui.PINK : Ui.BLUE);
                canvas.drawRoundRect(x - slot * 0.32f, top, x + slot * 0.32f, bottom, Ui.dp(5), Ui.dp(5), paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Ui.dp(2));
                paint.setColor(Ui.INK);
                canvas.drawRoundRect(x - slot * 0.32f, top, x + slot * 0.32f, bottom, Ui.dp(5), Ui.dp(5), paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Ui.TEXT);
                canvas.drawText(String.valueOf(day.optInt("games")), x, top - Ui.dp(6), paint);
                String date = day.optString("day");
                if (date.length() == 10) canvas.drawText(date.substring(8) + "/" + date.substring(5, 7), x, getHeight() - Ui.dp(6), paint);
            }
        }
    }
}
