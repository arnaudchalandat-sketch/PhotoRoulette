package org.francestudent.photoroulette;

import android.app.AlertDialog;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/** Personal build only: live numbers, quota and emergency stop. */
final class OwnerGauge {
    static final boolean PERSONAL = true;

    private OwnerGauge() {
    }

    static void attach(MainActivity activity, OnlineGame game, LinearLayout root) {
        TextView pill = Ui.text(activity, "Serveur : …", 15);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(activity.dp(14), activity.dp(6), activity.dp(14), activity.dp(6));
        pill.setBackground(new Ui.Sticker(Ui.PAPER, 14, 0));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.topMargin = activity.dp(8);
        root.addView(pill, params);
        pill.setOnClickListener(v -> load(activity, pill, null, true));
        load(activity, pill, null, false);
    }

    private static JSONObject order(String name, boolean value) {
        try {
            return new JSONObject().put(name, value);
        } catch (org.json.JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** order: null only reads the numbers. */
    private static void load(MainActivity activity, TextView pill, JSONObject order, boolean open) {
        new Thread(() -> {
            JSONObject numbers = null;
            try {
                numbers = GameServer.request(order == null ? "GET" : "POST", "/admin", OwnerKey.VALUE, order);
            } catch (Exception unreachable) {
                // Shown below.
            }
            final JSONObject result = numbers;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (result == null) {
                    pill.setText("Serveur injoignable");
                    if (open) Toast.makeText(activity, "Serveur injoignable.", Toast.LENGTH_SHORT).show();
                    return;
                }
                show(pill, result);
                JSONObject purged = result.optJSONObject("purged");
                if (purged != null) {
                    int errors = purged.optInt("errors");
                    Toast.makeText(activity, "Médias supprimés, parties arrêtées : " + purged.optInt("games")
                            + (errors > 0 ? ". Échecs : " + errors + ", réessaie." : "."), Toast.LENGTH_LONG).show();
                }
                if (open) details(activity, pill, result);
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

    private static void show(TextView pill, JSONObject numbers) {
        int worst = Math.max(percent(today(numbers).optDouble("requests", 0), numbers.optDouble("requests_limit")),
                percent(numbers.optDouble("bytes", 0), numbers.optDouble("bytes_limit")));
        boolean paused = numbers.optBoolean("paused");
        pill.setText(paused ? "Nouvelles parties suspendues"
                : numbers.optInt("players") + " en ligne · quota " + worst + " %");
        pill.setBackground(new Ui.Sticker(paused || worst >= 90 ? Ui.PINK : worst >= 70 ? Ui.ORANGE : Ui.GREEN, 14, 0));
    }

    /** Games kept for a while so that their players can come back. */
    private static String empty(JSONObject numbers) {
        int games = numbers.optInt("empty");
        if (games == 0) return "";
        return String.format(Locale.FRANCE, "\nParties sans joueur : %d (%.1f Mo), effacées vers %tR", games,
                numbers.optDouble("empty_bytes", 0) / 1e6, numbers.optLong("empty_until"));
    }

    private static void details(MainActivity activity, TextView pill, JSONObject numbers) {
        JSONObject today = today(numbers);
        StringBuilder text = new StringBuilder();
        text.append("EN DIRECT\n")
                .append("Joueurs connectés : ").append(numbers.optInt("players"))
                .append("\nParties en cours : ").append(numbers.optInt("playing"))
                .append("\nSalons en attente : ").append(numbers.optInt("waiting"))
                .append(empty(numbers))
                .append("\n\nLIMITES (estimation)\n")
                .append(String.format(Locale.FRANCE, "Requêtes du jour : %,d / %,d (%d %%)", today.optInt("requests"),
                        numbers.optInt("requests_limit"), percent(today.optDouble("requests", 0), numbers.optDouble("requests_limit"))))
                .append(String.format(Locale.FRANCE, "\nPhotos stockées : %.1f Mo / %.0f Go (%d %%)", numbers.optDouble("bytes", 0) / 1e6,
                        numbers.optDouble("bytes_limit") / 1e9, percent(numbers.optDouble("bytes", 0), numbers.optDouble("bytes_limit"))))
                .append("\nRemise à zéro à minuit UTC. Blocage des nouvelles parties à 90 %.")
                .append("\n\nDERNIERS JOURS\n");
        JSONArray days = numbers.optJSONArray("days");
        for (int i = 0; days != null && i < days.length(); i++) {
            JSONObject day = days.optJSONObject(i);
            text.append(day.optString("day")).append(" : ").append(day.optInt("games")).append(" parties, pic de ")
                    .append(day.optInt("peak")).append(" joueurs\n");
        }
        boolean paused = numbers.optBoolean("paused");
        android.widget.Button purge = activity.button("Supprimer tous les médias");
        LinearLayout extra = new LinearLayout(activity);
        extra.setPadding(activity.dp(20), activity.dp(8), activity.dp(20), 0);
        extra.addView(purge, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog panel = new AlertDialog.Builder(activity).setTitle("Panel admin").setMessage(text.toString().trim())
                .setView(extra)
                .setPositiveButton("Fermer", null)
                .setNeutralButton("Actualiser", (dialog, which) -> load(activity, pill, null, true))
                .setNegativeButton(paused ? "Rouvrir les parties" : "Suspendre",
                        (dialog, which) -> load(activity, pill, order("paused", !paused), true))
                .show();
        purge.setOnClickListener(v -> {
            panel.dismiss();
            new AlertDialog.Builder(activity).setTitle("Supprimer tous les médias ?")
                    .setMessage("Toutes les photos du serveur sont effacées et toutes les parties s'arrêtent, même celles en cours. C'est définitif.")
                    .setPositiveButton("Tout supprimer", (dialog, which) -> load(activity, pill, order("purge", true), true))
                    .setNegativeButton("Annuler", null)
                    .show();
        });
    }
}
