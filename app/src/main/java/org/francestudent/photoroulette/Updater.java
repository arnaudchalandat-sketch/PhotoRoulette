package org.francestudent.photoroulette;

import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Downloads a new version and hands it to Android, which checks its signature and asks the player. */
final class Updater {
    private static final int MAX_BYTES = 50_000_000;
    /** Update in progress, to which Android answers. */
    private static Updater current;

    private final MainActivity activity;
    private final String url;
    private AlertDialog dialog;
    private ProgressBar bar;
    private TextView status;
    private volatile boolean cancelled;
    /** The player is in the settings of Android, to allow the installation. */
    private boolean waiting;

    Updater(MainActivity activity, String url) {
        this.activity = activity;
        this.url = url;
        current = this;
    }

    void start() {
        if (!activity.getPackageManager().canRequestPackageInstalls()) {
            askPermission();
            return;
        }
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(activity.dp(24), activity.dp(16), activity.dp(24), 0);
        status = Ui.text(activity, T.s("Téléchargement…", "Downloading…"), 17);
        box.addView(status);
        bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        box.addView(bar, new LinearLayout.LayoutParams(-1, activity.dp(32)));
        dialog = new AlertDialog.Builder(activity).setTitle(T.s("Mise à jour", "Update")).setView(box).setCancelable(false)
                .setNegativeButton(T.s("Annuler", "Cancel"), (d, which) -> cancelled = true).show();
        new Thread(this::install).start();
    }

    private void askPermission() {
        new AlertDialog.Builder(activity).setTitle(T.s("Une autorisation à donner", "One permission to give"))
                .setMessage(T.s("Android demande ton accord pour que Photo Roulette installe sa mise à jour. Active l'option, puis reviens ici.",
                        "Android needs your approval before Photo Roulette can install its update. Turn the option on, then come back here."))
                .setPositiveButton(T.s("Continuer", "Continue"), (d, which) -> {
                    waiting = true;
                    activity.open(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName())));
                })
                .setNegativeButton(T.s("Annuler", "Cancel"), null).show();
    }

    /** Called when the player comes back to the app. */
    void resumed() {
        if (!waiting) return;
        waiting = false;
        if (activity.getPackageManager().canRequestPackageInstalls()) start();
        else activity.toast(T.s("Sans cette autorisation, la mise à jour ne peut pas s'installer.",
                "Without this permission, the update cannot be installed."));
    }

    private void install() {
        Context context = activity.getApplicationContext();
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        int id = -1;
        try {
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            // Android refuses anything else than this app with this signature.
            params.setAppPackageName(context.getPackageName());
            id = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(id)) {
                download(session);
                if (cancelled) throw new IOException("cancelled");
                activity.runOnUiThread(() -> {
                    status.setText(T.s("Android vérifie le fichier…", "Android is checking the file…"));
                    bar.setIndeterminate(true);
                });
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                session.commit(PendingIntent.getBroadcast(context, id, new Intent(context, Answer.class), flags).getIntentSender());
            }
        } catch (Exception error) {
            if (id >= 0) {
                try {
                    installer.abandonSession(id);
                } catch (RuntimeException alreadyGone) {
                    // Nothing left to clean.
                }
            }
            if (!cancelled) failed(T.s("Le téléchargement a échoué. Vérifie ta connexion.", "The download failed. Check your connection."));
        }
    }

    private void download(PackageInstaller.Session session) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(30000);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
            long total = connection.getContentLengthLong();
            try (InputStream input = connection.getInputStream();
                    OutputStream output = session.openWrite("update", 0, total > 0 ? total : -1)) {
                        byte[] buffer = new byte[16384];
                        long done = 0;
                        int shown = -1;
                        int read;
                        while ((read = input.read(buffer)) != -1) {
                            done += read;
                            if (cancelled || done > MAX_BYTES) throw new IOException("stopped");
                            output.write(buffer, 0, read);
                            int percent = total > 0 ? (int) (done * 100 / total) : 0;
                            if (percent == shown) continue;
                            shown = percent;
                            activity.runOnUiThread(() -> bar.setProgress(percent));
                        }
                        if (total > 0 && done != total) throw new IOException("incomplete");
                        session.fsync(output);
                    }
        } finally {
            connection.disconnect();
        }
    }

    private void close() {
        if (dialog != null && !activity.isDestroyed()) dialog.dismiss();
        dialog = null;
    }

    private void failed(String reason) {
        activity.runOnUiThread(() -> {
            close();
            if (activity.isFinishing() || activity.isDestroyed()) return;
            new AlertDialog.Builder(activity).setTitle(T.s("Mise à jour impossible", "Could not update")).setMessage(reason)
                    .setPositiveButton(T.s("Ouvrir dans le navigateur", "Open in the browser"),
                            (d, which) -> activity.open(new Intent(Intent.ACTION_VIEW, Uri.parse(url))))
                    .setNegativeButton(T.s("Plus tard", "Later"), null).show();
        });
    }

    /** Answer of Android: a question for the player, or a refusal. After a success, the app has been stopped. */
    public static final class Answer extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            Updater updater = current;
            if (updater == null || updater.activity.isDestroyed()) return;
            int result = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (result == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent question = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                updater.close();
                if (question != null) updater.activity.open(question);
            } else if (result == PackageInstaller.STATUS_FAILURE_ABORTED) {
                updater.close();
            } else if (result == PackageInstaller.STATUS_FAILURE_CONFLICT || result == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) {
                updater.failed(T.s("Android refuse ce fichier : il n'a pas la même signature que ta version.",
                        "Android refuses this file: its signature differs from your version."));
            } else if (result != PackageInstaller.STATUS_SUCCESS) {
                updater.failed(T.s("Android n'a pas pu installer la mise à jour.", "Android could not install the update."));
            }
        }
    }
}
