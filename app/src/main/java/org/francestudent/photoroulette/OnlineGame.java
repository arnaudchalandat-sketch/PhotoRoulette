package org.francestudent.photoroulette;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONException;
import java.io.IOException;
import java.nio.file.Files;
import java.security.KeyPair;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Online lobby, rounds and ranking. The server owns the game state and pushes it; this class displays it. */
final class OnlineGame {
    interface Joined {
        void onJoined(String mode, int mediaCount, int poolCount);
    }

    private interface Task {
        void run() throws Exception;
    }

    /** Beyond these durations, a photo is exchanged in its light version. */
    private static final long UPLOAD_BUDGET_MS = 12000;
    private static final long DOWNLOAD_BUDGET_MS = 5000;

    private final MainActivity activity;
    private final Effects effects;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newFixedThreadPool(4);
    /** Separate from the rest, so that a slow download never blocks the game itself. */
    private final ExecutorService mediaNetwork = Executors.newFixedThreadPool(2);
    private final Runnable tick = this::tick;

    /** Changes whenever the player changes game, so that late answers are ignored. */
    private volatile int session;
    private volatile String code;
    private volatile String token;
    private volatile Link link;
    /** Known by the phones only. */
    private volatile CompletableFuture<byte[]> gameKey = new CompletableFuture<>();
    private final Set<String> keysShared = ConcurrentHashMap.newKeySet();
    /** False while the player chooses his photos: the game goes on without changing his screen. */
    private boolean displayed;
    private JSONObject lastState;
    private boolean busy;
    private volatile String screen = "";
    private List<MainActivity.MediaItem> media = new ArrayList<>();
    private String uploadState = "";
    private boolean uploadFailed;
    private volatile boolean slowUpload;
    private volatile boolean slowDownload;
    private String myAvatar = "monster:0";
    private File myAvatarFile;
    private final Map<String, Bitmap> avatars = new HashMap<>();
    private final Map<String, List<Ui.Avatar>> avatarsWaiting = new HashMap<>();

    private TextView statusView;
    private LinearLayout playersView;
    private String playersShown = "";
    private Ui.TimerBar timerView;
    private String timerRound;
    private long timerTotal;
    private Button retryButton;
    private Button startButton;
    private Button replayButton;
    private String nickname = "";
    private long deadline;

    OnlineGame(MainActivity activity) {
        this.activity = activity;
        this.effects = new Effects(activity);
        // Files left by an app closed abruptly, unless its game can still be resumed.
        if (savedCode() == null) {
            deleteMyFiles();
            forgetKeys();
        }
        activity.deleteSharedPreferences("supabase_session");
    }

    private SharedPreferences prefs(String name) {
        return activity.getSharedPreferences(name, Context.MODE_PRIVATE);
    }

    /** Code of the game interrupted by the closing of the app, or null. */
    String savedCode() {
        return prefs("current_game").getString("code", null);
    }

    String savedNickname() {
        return prefs("current_game").getString("nickname", "");
    }

    private void forgetGame() {
        prefs("current_game").edit().clear().apply();
    }

    private void forgetKeys() {
        prefs("game_keys").edit().clear().apply();
    }

    /** The interrupted game is over: stop offering it. */
    private void forgetIfOver(String joinCode, Exception error) {
        String message = String.valueOf(error.getMessage());
        if (!message.equals("game_not_found") && !message.equals("game_already_started")
                && !message.equals("player_kicked")) return;
        handler.post(() -> {
            if (code != null || !joinCode.equals(savedCode())) return;
            forgetGame();
            forgetKeys();
            deleteMyFiles();
            activity.refreshHome();
        });
    }

    void flushUsage() {
        Settings.addData(GameServer.RECEIVED.getAndSet(0));
    }

    boolean inGame() {
        return code != null;
    }

    private void run(String failure, Task task) {
        run(network, failure, task);
    }

    private void run(ExecutorService executor, String failure, Task task) {
        executor.execute(() -> {
            try {
                task.run();
            } catch (Exception error) {
                handler.post(() -> {
                    busy = false;
                    toast(failure + " : " + translate(error));
                });
            }
        });
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    private static String translate(Exception error) {
        String message = String.valueOf(error.getMessage());
        switch (message) {
            case "game_not_found": return "code de partie inconnu";
            case "game_already_started": return "la partie a déjà commencé";
            case "nickname_already_used": return "ce pseudo est déjà pris";
            case "game_full": return "la partie est complète";
            case "player_kicked": return "tu as été exclu de cette partie";
            case "two_players_required": return "il faut au moins deux joueurs";
            case "players_not_ready": return "tous les joueurs ne sont pas prêts";
            case "answer_deadline_passed":
            case "round_not_active": return "trop tard pour cette manche";
            case "server_full": return "trop de monde joue en ce moment, réessaie plus tard";
            case "games_paused": return "les nouvelles parties sont suspendues pour le moment";
            case "too_many_games": return "trop de parties créées depuis ce réseau, réessaie dans une heure";
            case "photo_too_large": return "photo trop lourde";
            case "game_storage_full": return "cette partie contient trop de photos";
            case "key_missing": return "la clé de la partie n'est pas arrivée, le chef est peut-être hors ligne";
            default: return error instanceof IOException ? "pas de connexion" : message;
        }
    }

    /** Pairs of name and value; a null value is left out. */
    private static JSONObject args(String... pairs) {
        JSONObject result = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) result.put(pairs[i], pairs[i + 1]);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        return result;
    }

    /** Same player when coming back into a game, but nothing in common between two games. */
    private synchronized String tokenFor(String gameCode) throws Exception {
        SharedPreferences identity = prefs("identity");
        String secret = identity.getString("secret", null);
        if (secret == null) {
            secret = Crypto.encode(Crypto.random(32));
            identity.edit().putString("secret", secret).apply();
        }
        return Crypto.sha256(secret + " " + gameCode);
    }

    /** Public key of this phone for a game, kept so that the player can come back. */
    private String publicKeyFor(String gameCode, boolean fresh) throws Exception {
        SharedPreferences keys = prefs("game_keys");
        if (fresh || !gameCode.equals(keys.getString("code", null))) {
            KeyPair pair = Crypto.newPair();
            keys.edit().clear().putString("code", gameCode)
                    .putString("private", Crypto.encode(pair.getPrivate().getEncoded()))
                    .putString("public", Crypto.encode(pair.getPublic().getEncoded())).commit();
        }
        return keys.getString("public", null);
    }

    void create(String nickname, int count, int poolCount, int responseSeconds, int delaySeconds,
            String progression, boolean screenshots, List<MainActivity.MediaItem> selection) {
                if (busy) return;
                busy = true;
                List<MainActivity.MediaItem> copy = new ArrayList<>(selection);
                run("Création impossible", () -> {
                    for (int attempt = 0; ; attempt++) {
                        String newCode = Crypto.newCode();
                        String newToken = tokenFor(newCode);
                        JSONObject body = new JSONObject().put("nickname", nickname).put("media_count", count)
                                .put("pool_count", poolCount)
                                .put("response_seconds", responseSeconds).put("next_delay_seconds", delaySeconds)
                                .put("progression", progression).put("screenshots_allowed", screenshots)
                                .put("public_key", publicKeyFor(newCode, true));
                        try {
                            GameServer.request("PUT", "/games/" + newCode, newToken, body);
                        } catch (Exception error) {
                            if (attempt < 4 && "code_taken".equals(error.getMessage())) continue;
                            throw error;
                        }
                        prefs("game_keys").edit().putString("game", Crypto.encode(Crypto.random(32))).commit();
                        handler.post(() -> {
                            busy = false;
                            enter(newCode, newToken, nickname, false);
                            sendMedia(copy);
                        });
                        return;
                    }
                });
            }

    void join(String nickname, String joinCode, Joined joined) {
        if (busy) return;
        busy = true;
        run("Impossible de rejoindre", () -> {
            if (!joinCode.matches("[A-Z0-9]{6}")) throw new Exception("game_not_found");
            String newToken = tokenFor(joinCode);
            JSONObject game;
            try {
                game = GameServer.request("POST", "/games/" + joinCode + "/join", newToken,
                        args("nickname", nickname, "public_key", publicKeyFor(joinCode, false)));
            } catch (Exception error) {
                forgetIfOver(joinCode, error);
                throw error;
            }
            boolean playing = "playing".equals(game.optString("status"));
            handler.post(() -> {
                busy = false;
                enter(joinCode, newToken, nickname, playing);
                if (playing) {
                    uploadState = "Retour dans la partie…";
                    showLobby();
                    display();
                } else {
                    joined.onJoined(game.optString("mode", "photos"), game.optInt("media_count", 3), game.optInt("pool_count"));
                }
            });
        });
    }

    private void enter(String gameCode, String gameToken, String nickname, boolean resumed) {
        prefs("current_game").edit().putString("code", gameCode).putString("nickname", nickname).apply();
        this.nickname = nickname;
        slowDownload = Settings.on(Settings.DATA_SAVER);
        if (Settings.on(Settings.SCREEN_ON)) activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        final int current = ++session;
        code = gameCode;
        token = gameToken;
        gameKey = new CompletableFuture<>();
        keysShared.clear();
        displayed = false;
        lastState = null;
        closeLink();
        link = new Link(gameCode, gameToken, new Link.Listener() {
            @Override
            public void onState(JSONObject state) {
                if (current != session) return;
                exchangeKeys(state, current);
                long received = System.currentTimeMillis();
                handler.post(() -> {
                    if (current != session) return;
                    try {
                        state.put("received", received);
                    } catch (JSONException impossible) {
                        return;
                    }
                    lastState = state;
                    if (displayed) render(state);
                });
            }

            @Override
            public void onLost() {
                handler.post(() -> {
                    if (current == session && displayed && statusView != null) {
                        statusView.setText("Connexion perdue, nouvel essai…");
                    }
                });
            }

            @Override
            public void onClosed(String reason) {
                handler.post(() -> {
                    if (current != session) return;
                    if ("finished".equals(screen)) {
                        // The ranking stays, but this room no longer exists.
                        if (replayButton != null) replayButton.setVisibility(View.GONE);
                        if (statusView != null) statusView.setText("Le salon est fermé.");
                        return;
                    }
                    toast("player_kicked".equals(reason) ? "Tu as été exclu de cette partie."
                            : "closed_by_owner".equals(reason) ? "Le serveur a arrêté cette partie."
                            : "Cette partie n'existe plus.");
                    forgetKeys();
                    deleteMyFiles();
                    goHome();
                });
            }
        });
        link.start();
        if (!resumed) sendAvatar();
    }

    /** Receives the game key, then hands it to the players who do not have it yet. */
    private void exchangeKeys(JSONObject state, int current) {
        if (!state.optBoolean("has_key")) return;
        final CompletableFuture<byte[]> known = gameKey;
        final SharedPreferences keys = prefs("game_keys");
        final String mine = keys.getString("private", null);
        try {
            if (!known.isDone()) {
                JSONObject envelope = state.optJSONObject("game_key");
                byte[] key;
                if (envelope == null) {
                    key = Crypto.decode(keys.getString("game", ""));
                } else {
                    key = Crypto.decrypt(Crypto.sharedKey(mine, envelope.getString("from")),
                            Crypto.decode(envelope.getString("data")));
                }
                if (key.length != 32) return;
                known.complete(key);
            }
        } catch (Exception unreadable) {
            return;
        }
        final Link target = link;
        JSONArray waiting = state.optJSONArray("needs_key");
        if (target == null || waiting == null) return;
        for (int i = 0; i < waiting.length(); i++) {
            final String player = waiting.optJSONObject(i).optString("id");
            final String publicKey = waiting.optJSONObject(i).optString("public_key");
            if (current != session || !keysShared.add(player + publicKey)) continue;
            network.execute(() -> {
                try {
                    byte[] wrapped = Crypto.encrypt(Crypto.sharedKey(mine, publicKey), known.get());
                    target.call("share_key", args("player", player, "data", Crypto.encode(wrapped)));
                } catch (Exception failed) {
                    // Tried again with the next state.
                    keysShared.remove(player + publicKey);
                }
            });
        }
    }

    private static byte[] await(CompletableFuture<byte[]> key) throws Exception {
        try {
            return key.get(40, TimeUnit.SECONDS);
        } catch (TimeoutException missing) {
            throw new Exception("key_missing");
        }
    }

    private static String blob(String gameCode, String id) {
        return "/games/" + gameCode + "/blobs/" + id;
    }

    /** Avatar for the next game: "monster:N", or the picture stored in the file. */
    void useAvatar(String avatar, File image) {
        myAvatar = avatar;
        myAvatarFile = image;
    }

    private void sendAvatar() {
        final String gameCode = code;
        final String gameToken = token;
        final Link target = link;
        final CompletableFuture<byte[]> key = gameKey;
        final String avatar = myAvatar;
        final File image = myAvatarFile;
        final int current = session;
        network.execute(() -> {
            try {
                String value = avatar;
                if (Profile.IMAGE.equals(avatar)) {
                    String id = UUID.randomUUID().toString();
                    GameServer.upload(blob(gameCode, id), gameToken,
                            Crypto.encrypt(await(key), Files.readAllBytes(image.toPath())), 0);
                    value = "image:" + id;
                }
                target.call("set_avatar", args("avatar", value));
            } catch (Exception error) {
                handler.post(() -> {
                    if (current == session) toast("Avatar non envoyé : " + translate(error));
                });
            }
        });
    }

    private Ui.Avatar avatarView(JSONObject player) {
        String avatar = player.optString("avatar");
        boolean monster = avatar.startsWith("monster:");
        Ui.Avatar view = new Ui.Avatar(activity,
                monster ? Integer.parseInt(avatar.substring(8)) : Ui.seed(player.optString("nickname")));
        if (!avatar.startsWith("image:")) return view;
        Bitmap known = avatars.get(avatar);
        if (known != null) {
            view.setPhoto(known);
            return view;
        }
        List<Ui.Avatar> waiting = avatarsWaiting.get(avatar);
        if (waiting != null) {
            waiting.add(view);
            return view;
        }
        waiting = new ArrayList<>();
        waiting.add(view);
        avatarsWaiting.put(avatar, waiting);
        final String gameCode = code;
        final String gameToken = token;
        final CompletableFuture<byte[]> key = gameKey;
        final int current = session;
        if (gameCode == null) return view;
        mediaNetwork.execute(() -> {
            Bitmap loaded = null;
            File file = null;
            try {
                file = File.createTempFile("avatar", ".jpg", activity.getCacheDir());
                Files.write(file.toPath(), Crypto.decrypt(await(key),
                        GameServer.download(blob(gameCode, avatar.substring(6)), gameToken, 0)));
                loaded = Photos.decode(file, 512);
            } catch (Exception ignored) {
                // The monster stays visible; the next screen tries again.
            }
            if (file != null) file.delete();
            final Bitmap bitmap = loaded;
            handler.post(() -> {
                if (current != session) return;
                List<Ui.Avatar> views = avatarsWaiting.remove(avatar);
                if (bitmap == null) return;
                avatars.put(avatar, bitmap);
                if (views != null) for (Ui.Avatar item : views) item.setPhoto(bitmap);
            });
        });
        return view;
    }

    private static JSONObject find(JSONArray players, String id) {
        for (int i = 0; i < players.length(); i++) {
            if (players.optJSONObject(i).optString("id").equals(id)) return players.optJSONObject(i);
        }
        return new JSONObject();
    }

    /** Uploads the selection, declares the player ready, then shows the lobby. */
    void sendMedia(List<MainActivity.MediaItem> selection) {
        if (code == null) return;
        media = new ArrayList<>(selection);
        screen = "";
        showLobby();
        upload();
        display();
    }

    /** From now on, the screen follows the game. */
    private void display() {
        displayed = true;
        if (lastState != null) render(lastState);
    }

    private void upload() {
        final int current = session;
        final String gameCode = code;
        final String gameToken = token;
        final Link target = link;
        final CompletableFuture<byte[]> key = gameKey;
        final List<MainActivity.MediaItem> items = media;
        uploadFailed = false;
        slowUpload = Settings.on(Settings.DATA_SAVER);
        uploadState = "Préparation des photos…";
        updateUploadViews();
        network.execute(() -> {
            try {
                byte[] shared = await(key);
                for (int i = 0; i < items.size() && current == session; i++) {
                    MainActivity.MediaItem item = items.get(i);
                    if (item.sentIn != current) {
                        uploadPhoto(gameCode, gameToken, shared, item);
                        item.sentIn = current;
                    }
                    target.call("register_media", args("id", item.path, "light", item.light, "key", item.key));
                    final int done = i + 1;
                    handler.post(() -> {
                        if (current != session) return;
                        uploadState = "Envoi des photos chiffrées : " + done + "/" + items.size()
                                + (slowUpload ? Settings.on(Settings.DATA_SAVER) ? "\nPhotos allégées" : "\nConnexion lente : photos allégées" : "");
                        updateUploadViews();
                    });
                }
                if (current != session) return;
                target.call("ready", args());
                handler.post(() -> {
                    if (current != session) return;
                    uploadState = "Photos envoyées : tu es prêt.";
                    updateUploadViews();
                });
            } catch (Exception error) {
                handler.post(() -> {
                    if (current != session) return;
                    uploadFailed = true;
                    uploadState = "Envoi impossible : " + translate(error);
                    updateUploadViews();
                });
            }
        });
    }

    /** Our own photos are shown from this copy instead of being downloaded again. */
    private void keep(File file, String id) {
        file.renameTo(new File(activity.getCacheDir(), id));
    }

    private static long send(String gameCode, String gameToken, String id, File file, byte[] key, long budget) throws Exception {
        return GameServer.upload(blob(gameCode, id), gameToken,
                Crypto.encrypt(key, Files.readAllBytes(file.toPath())), budget);
    }

    /**
     * Sends the original quality with a light twin, for the players whose own connection is slow.
     * If this connection is too slow, sends the light version only.
     */
    private void uploadPhoto(String gameCode, String gameToken, byte[] shared, MainActivity.MediaItem item) throws Exception {
        byte[] key = Crypto.random(32);
        File source = copyToCache(item.uri);
        File original = null;
        File light = null;
        item.light = null;
        item.key = Crypto.encode(Crypto.encrypt(shared, key));
        item.path = UUID.randomUUID().toString();
        try {
            light = Photos.light(source, activity.getCacheDir());
            if (!slowUpload) {
                original = Photos.original(source, activity.getCacheDir());
                if (original.length() < light.length() * 3 / 2) {
                    send(gameCode, gameToken, item.path, original, key, 0);
                    keep(original, item.path);
                    return;
                }
                if (original.length() < GameServer.MAX_BYTES - 100) {
                    try {
                        long elapsed = send(gameCode, gameToken, item.path, original, key, UPLOAD_BUDGET_MS);
                        if (elapsed > UPLOAD_BUDGET_MS) slowUpload = true;
                        String twin = UUID.randomUUID().toString();
                        send(gameCode, gameToken, twin, light, key, 0);
                        item.light = twin;
                        keep(original, item.path);
                        return;
                    } catch (GameServer.TooSlow tooSlow) {
                        slowUpload = true;
                        item.path = UUID.randomUUID().toString();
                    }
                }
            }
            send(gameCode, gameToken, item.path, light, key, 0);
            keep(light, item.path);
        } finally {
            source.delete();
            if (original != null) original.delete();
            if (light != null) light.delete();
        }
    }

    /** What Android knows about the current network, before trying. */
    private boolean announcedSlow() {
        ConnectivityManager manager = activity.getSystemService(ConnectivityManager.class);
        NetworkCapabilities current = manager.getNetworkCapabilities(manager.getActiveNetwork());
        int speed = current == null ? 0 : current.getLinkDownstreamBandwidthKbps();
        return speed > 0 && speed < 3000;
    }

    /** Downloads and decrypts once per device, falling back to the light version on slow connections. */
    private File fetch(JSONObject round) throws Exception {
        String id = round.getString("path");
        String light = round.isNull("light") ? null : round.getString("light");
        File file = new File(activity.getCacheDir(), id);
        if (file.exists()) return file;
        File lightFile = light == null ? null : new File(activity.getCacheDir(), light);
        if (light != null && lightFile.exists()) return lightFile;
        String gameCode = code;
        String gameToken = token;
        byte[] key = Crypto.decrypt(await(gameKey), Crypto.decode(round.getString("key")));
        byte[] data = null;
        if (light == null || !(slowDownload || announcedSlow())) {
            try {
                data = GameServer.download(blob(gameCode, id), gameToken, light == null ? 0 : DOWNLOAD_BUDGET_MS);
            } catch (GameServer.TooSlow tooSlow) {
                slowDownload = true;
            }
        }
        if (data == null) {
            data = GameServer.download(blob(gameCode, light), gameToken, 0);
            file = lightFile;
        }
        File part = new File(file.getPath() + ".part");
        Files.write(part.toPath(), Crypto.decrypt(key, data));
        part.renameTo(file);
        return file;
    }

    private File copyToCache(Uri uri) throws Exception {
        File file = File.createTempFile("upload", ".tmp", activity.getCacheDir());
        try (InputStream input = activity.getContentResolver().openInputStream(uri);
                OutputStream output = new FileOutputStream(file)) {
                    GameServer.copy(input, output);
                }
        return file;
    }

    private void render(JSONObject state) {
        applyScreenshotRule(state.optBoolean("screenshots_allowed", false));
        String status = state.optString("status");
        JSONObject round = state.optJSONObject("round");
        handler.removeCallbacks(tick);
        if ("finished".equals(status)) {
            if (!"finished".equals(screen)) showRanking(state);
            updateRanking(state);
        } else if (round == null) {
            if (!"lobby".equals(screen)) {
                playAgain(state);
                return;
            }
            updateLobby(state);
        } else if (round.optBoolean("revealed")) {
            String key = "reveal " + round.optString("id") + round.optBoolean("confirmed");
            if (!key.equals(screen)) showReveal(state, round, key);
        } else {
            String key = "question " + round.optString("id") + round.optBoolean("answered");
            if (!key.equals(screen)) showQuestion(state, round, key);
            deadline = state.optLong("received") + round.optLong("remaining_ms");
            tick();
        }
    }

    /** The host launched another game: everybody chooses new photos. */
    private void playAgain(JSONObject state) {
        displayed = false;
        screen = "";
        uploadState = "";
        uploadFailed = false;
        prefs("current_game").edit().putString("code", code).putString("nickname", nickname).apply();
        sendAvatar();
        activity.chooseMedia(state.optString("mode", "photos"), state.optInt("media_count", 3), state.optInt("pool_count"));
    }

    private void updateRanking(JSONObject state) {
        boolean host = state.optBoolean("is_host");
        if (replayButton != null) replayButton.setVisibility(host ? View.VISIBLE : View.GONE);
        if (statusView != null) statusView.setText(host ? "Mêmes joueurs, mêmes règles, nouvelles photos."
                : "Le chef peut relancer une partie. Reste ici pour rejouer.");
    }

    private void copyCode() {
        android.content.ClipboardManager clipboard = activity.getSystemService(android.content.ClipboardManager.class);
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Code Photo Roulette", code));
        // Android 13 and later show their own confirmation.
        if (android.os.Build.VERSION.SDK_INT < 33) toast("Code copié.");
    }

    /** Moves the timer between two messages from the server. */
    private void tick() {
        handler.removeCallbacks(tick);
        JSONObject round = lastState == null ? null : lastState.optJSONObject("round");
        if (round == null || !screen.startsWith("question ")) return;
        updateTimer(round.optString("id"), lastState.optLong("response_seconds") * 1000);
        handler.postDelayed(tick, 1000);
    }

    private LinearLayout newScreen(String key, String title) {
        screen = key;
        statusView = null;
        playersView = null;
        playersShown = "";
        timerView = null;
        retryButton = null;
        startButton = null;
        replayButton = null;
        LinearLayout layout = activity.baseLayout();
        if (title != null) layout.addView(activity.label(title, 34));
        return layout;
    }

    /** Colors follow the order of arrival, so that everybody sees the same ones. */
    private int colorOf(JSONArray players, String id) {
        for (int i = 0; i < players.length(); i++) {
            if (players.optJSONObject(i).optString("id").equals(id)) return Ui.playerColor(i);
        }
        return Ui.PAPER;
    }

    private LinearLayout playerRow(JSONObject player, String detail) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, activity.dp(4), 0, activity.dp(4));
        row.addView(avatarView(player), new LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)));
        TextView nameView = Ui.title(activity, player.optString("nickname"), 20);
        nameView.setPadding(activity.dp(10), 0, activity.dp(8), 0);
        row.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(Ui.text(activity, detail, 16));
        return row;
    }

    private void addLeaveButton(LinearLayout layout) {
        Button leave = activity.quietButton("Quitter la partie");
        leave.setOnClickListener(v -> confirmLeave());
        layout.addView(leave);
    }

    private void showLobby() {
        LinearLayout layout = newScreen("lobby", "Ça se chauffe…");
        LinearLayout codeCard = activity.cardLayout();
        codeCard.setGravity(Gravity.CENTER_HORIZONTAL);
        codeCard.addView(activity.label("Le code à donner aux potes", 16));
        TextView codeView = Ui.title(activity, code, 46);
        codeView.setLetterSpacing(0.14f);
        codeView.setTextIsSelectable(true);
        codeCard.addView(codeView);
        Button copy = activity.button("Copier le code");
        copy.setOnClickListener(v -> copyCode());
        codeCard.addView(copy);
        layout.addView(codeCard);

        playersView = activity.cardLayout();
        playersView.addView(activity.label("Les joueurs arrivent…", 18));
        layout.addView(playersView);
        statusView = activity.label(uploadState, 17);
        statusView.setGravity(Gravity.CENTER);
        layout.addView(statusView);
        retryButton = activity.button("Réessayer l'envoi");
        retryButton.setOnClickListener(v -> upload());
        layout.addView(retryButton);
        startButton = activity.primaryButton("C'est parti !");
        startButton.setOnClickListener(v -> call("Démarrage impossible", "start", args()));
        startButton.setVisibility(View.GONE);
        layout.addView(startButton);
        addLeaveButton(layout);
        updateUploadViews();
        activity.setScreen(layout, Ui.GREEN);
    }

    private void updateUploadViews() {
        if (!"lobby".equals(screen)) return;
        if (statusView != null) statusView.setText(uploadState);
        if (retryButton != null) retryButton.setVisibility(uploadFailed ? View.VISIBLE : View.GONE);
    }

    private void updateLobby(JSONObject state) {
        JSONArray players = state.optJSONArray("players");
        int ready = 0;
        for (int i = 0; i < players.length(); i++) {
            if ("ready".equals(players.optJSONObject(i).optString("status"))) ready++;
        }
        if (!playersShown.equals(players.toString())) {
            playersShown = players.toString();
            playersView.removeAllViews();
            for (int i = 0; i < players.length(); i++) {
                JSONObject player = players.optJSONObject(i);
                String name = player.optString("nickname");
                LinearLayout row = playerRow(player,
                        "ready".equals(player.optString("status")) ? "Prêt !" : "Fouille sa galerie…");
                if (player.optBoolean("is_host")) {
                    TextView badge = Ui.text(activity, "Chef", 14);
                    badge.setBackground(new Ui.Sticker(Ui.YELLOW, 10, 0));
                    badge.setPadding(activity.dp(8), activity.dp(2), activity.dp(8), activity.dp(2));
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
                    params.setMargins(0, 0, activity.dp(8), 0);
                    row.addView(badge, 2, params);
                }
                if (state.optBoolean("is_host") && !player.optString("id").equals(state.optString("me"))) {
                    TextView kick = Ui.text(activity, "Exclure", 14);
                    kick.setGravity(Gravity.CENTER);
                    kick.setMinHeight(activity.dp(48));
                    kick.setPadding(activity.dp(12), 0, 0, 0);
                    kick.setPaintFlags(kick.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
                    kick.setContentDescription("Exclure " + name);
                    kick.setOnClickListener(v -> confirmKick(player.optString("id"), name));
                    row.addView(kick);
                }
                playersView.addView(row);
            }
        }
        updateUploadViews();
        boolean canStart = players.length() >= 2 && ready == players.length();
        startButton.setVisibility(state.optBoolean("is_host") ? View.VISIBLE : View.GONE);
        startButton.setEnabled(canStart);
        startButton.setText(canStart ? "C'est parti !"
                : players.length() < 2 ? "Il manque des potes" : "On attend les autres (" + ready + "/" + players.length() + ")");
    }

    private void confirmKick(String playerId, String name) {
        new android.app.AlertDialog.Builder(activity)
                .setTitle("Exclure " + name + " ?")
                .setMessage("Ce joueur ne pourra pas revenir dans cette partie.")
                .setPositiveButton("Exclure", (dialog, which) -> call("Exclusion impossible", "kick", args("player", playerId)))
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void showQuestion(JSONObject state, JSONObject round, String key) {
        boolean answered = round.optBoolean("answered");
        LinearLayout layout = newScreen(key, null);
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView number = Ui.title(activity, "Manche " + round.optInt("number") + "/" + round.optInt("total"), 18);
        number.setPadding(0, 0, activity.dp(12), 0);
        header.addView(number);
        timerView = new Ui.TimerBar(activity);
        header.addView(timerView, new LinearLayout.LayoutParams(0, activity.dp(34), 1));
        layout.addView(header);
        TextView question = activity.label(answered ? "C'est noté !" : "C'est à qui, ça ?", 32);
        question.setGravity(Gravity.CENTER);
        layout.addView(question);
        addMedia(layout, round, key, !answered);
        if (!answered) effects.round();
        if (answered) {
            TextView wait = activity.label("On attend les autres. Garde ton air innocent.", 18);
            wait.setGravity(Gravity.CENTER);
            layout.addView(wait);
        } else {
            JSONArray players = state.optJSONArray("players");
            List<View> answers = new ArrayList<>();
            LinearLayout row = null;
            for (int i = 0; i < players.length(); i++) {
                JSONObject player = players.optJSONObject(i);
                if (i % 2 == 0) {
                    row = new LinearLayout(activity); row.setBaselineAligned(false);
                    row.setClipChildren(false);
                    layout.addView(row);
                }
                View answer = new Ui.AnswerTile(activity, player.optString("nickname"), avatarView(player));
                answer.setOnClickListener(v -> {
                    if (Settings.on(Settings.CONFIRM_ANSWER) && !v.isSelected()) {
                        for (View other : answers) other.setSelected(other == v);
                        question.setText("Touche encore pour valider");
                        return;
                    }
                    v.setSelected(true);
                    for (View other : answers) other.setEnabled(false);
                    answer(round.optString("id"), player.optString("id"));
                });
                answers.add(answer);
                row.addView(answer, Ui.params(0, -1, 1, activity.dp(4)));
            }
            // As tall as the row: with its own height, this filler would flatten the last player.
            if (players.length() % 2 != 0) row.addView(new android.widget.Space(activity), Ui.params(0, -1, 1, activity.dp(4)));
        }
        addLeaveButton(layout);
        activity.setScreen(layout, Ui.PINK);
    }

    private void updateTimer(String roundId, long total) {
        if (timerView == null) return;
        if (!roundId.equals(timerRound)) {
            timerRound = roundId;
            timerTotal = Math.max(total, deadline - System.currentTimeMillis());
        }
        timerView.set(deadline, timerTotal);
        long left = deadline - System.currentTimeMillis();
        if (left > 0 && left < 3600 && screen.endsWith("false")) effects.tick();
    }

    private void answer(String roundId, String playerId) {
        final int current = session;
        final Link target = link;
        if (target == null) return;
        network.execute(() -> {
            try {
                target.call("answer", args("round", roundId, "player", playerId));
            } catch (Exception error) {
                handler.post(() -> {
                    if (current != session) return;
                    toast("Réponse impossible : " + translate(error));
                    screen = "";
                    if (lastState != null) render(lastState);
                });
            }
        });
    }

    private void showReveal(JSONObject state, JSONObject round, String key) {
        int points = round.optInt("my_points");
        boolean won = points > 0;
        boolean first = !key.regionMatches(0, screen, 0, ("reveal " + round.optString("id")).length());
        String[] lines = won
                ? new String[]{"Dans le mille !", "Quel flair !", "T'as l'œil !", "Démasqué !"}
        : new String[]{"Raté !", "Même pas proche…", "Aïe aïe aïe", "Bien tenté !"};
        LinearLayout layout = newScreen(key, null);
        TextView title = activity.label(lines[Ui.seed(round.optString("id")) % lines.length], 36);
        title.setGravity(Gravity.CENTER);
        layout.addView(title);

        JSONArray players = state.optJSONArray("players");
        String owner = null;
        for (int i = 0; i < players.length(); i++) {
            JSONObject player = players.optJSONObject(i);
            if (player.optString("id").equals(round.optString("owner_id"))) owner = player.optString("nickname");
        }
        LinearLayout ownerCard = activity.cardLayout();
        ownerCard.setOrientation(LinearLayout.HORIZONTAL);
        ownerCard.setGravity(Gravity.CENTER_VERTICAL);
        if (owner != null) {
            ownerCard.addView(avatarView(find(players, round.optString("owner_id"))),
                    new LinearLayout.LayoutParams(activity.dp(64), activity.dp(64)));
        }
        TextView ownerView = activity.label(owner == null ? "Le coupable a pris la fuite" : "C'était " + owner, 24);
        ownerView.setPadding(activity.dp(10), 0, activity.dp(8), 0);
        ownerCard.addView(ownerView, new LinearLayout.LayoutParams(0, -2, 1));
        TextView stamp = Ui.title(activity, "+" + points, 26);
        stamp.setBackground(new Ui.Sticker(won ? Ui.YELLOW : android.graphics.Color.WHITE, 14, 0));
        stamp.setPadding(activity.dp(12), activity.dp(4), activity.dp(12), activity.dp(4));
        stamp.setRotation(6);
        stamp.setContentDescription("Tu gagnes " + points + " points");
        ownerCard.addView(stamp);
        layout.addView(ownerCard);
        if (first) {
            Ui.pop(ownerCard, 80);
            if (won) effects.win(); else effects.lose();
        }
        addMedia(layout, round, key, false);

        String progression = state.optString("progression");
        if ("host_controlled".equals(progression) && state.optBoolean("is_host")) {
            Button next = activity.primaryButton("Manche suivante");
            next.setOnClickListener(v -> call("Impossible de continuer", "next", args()));
            layout.addView(next);
        } else if ("all_confirm".equals(progression) && !round.optBoolean("confirmed")) {
            Button confirm = activity.primaryButton("Prêt pour la suite");
            confirm.setOnClickListener(v -> call("Confirmation impossible", "confirm", args("round", round.optString("id"))));
            layout.addView(confirm);
        } else {
            TextView wait = activity.label("automatic".equals(progression) ? "La suite arrive…" : "On attend la suite…", 17);
            wait.setGravity(Gravity.CENTER);
            layout.addView(wait);
        }
        LinearLayout scores = activity.cardLayout();
        addRanking(scores, players, 0);
        layout.addView(scores);
        addLeaveButton(layout);
        activity.setScreen(layout, won ? Ui.GREEN : Ui.ORANGE);
        if (won && first) activity.celebrate();
    }

    /** The server answers by sending the new state to everybody. */
    private void call(String failure, String action, JSONObject arguments) {
        final Link target = link;
        if (target != null) run(failure, () -> target.call(action, arguments));
    }

    private static List<JSONObject> sorted(JSONArray players) {
        List<JSONObject> sorted = new ArrayList<>();
        for (int i = 0; i < players.length(); i++) sorted.add(players.optJSONObject(i));
        sorted.sort((a, b) -> b.optInt("score") - a.optInt("score"));
        return sorted;
    }

    /** Players with the same score share the same rank. */
    private static int rank(List<JSONObject> sorted, int index) {
        int rank = index;
        while (rank > 0 && sorted.get(rank - 1).optInt("score") == sorted.get(index).optInt("score")) rank--;
        return rank + 1;
    }

    private void addRanking(LinearLayout layout, JSONArray players, int from) {
        List<JSONObject> sorted = sorted(players);
        for (int i = from; i < sorted.size(); i++) {
            JSONObject player = sorted.get(i);
            LinearLayout row = playerRow(player,
                    player.optInt("score") + " pts");
            TextView place = Ui.title(activity, String.valueOf(rank(sorted, i)), 22);
            row.addView(place, 0, new LinearLayout.LayoutParams(activity.dp(28), -2));
            layout.addView(row);
        }
    }

    private void addPodium(LinearLayout layout, JSONArray players) {
        List<JSONObject> sorted = sorted(players);
        LinearLayout podium = new LinearLayout(activity);
        podium.setGravity(Gravity.BOTTOM);
        podium.setBaselineAligned(false);
        podium.setClipChildren(false);
        for (int index : new int[]{1, 0, 2}) {
            if (index >= sorted.size()) continue;
            JSONObject player = sorted.get(index);
            int rank = rank(sorted, index);
            String name = player.optString("nickname");
            int color = colorOf(players, player.optString("id"));
            LinearLayout column = new LinearLayout(activity);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            int size = activity.dp(rank == 1 ? 104 : 78);
            Ui.Avatar avatar = avatarView(player);
            column.addView(avatar, new LinearLayout.LayoutParams(size, size));
            Ui.pop(avatar, 200 + index * 150);
            TextView nameView = Ui.title(activity, name, 18);
            nameView.setGravity(Gravity.CENTER);
            nameView.setMaxLines(2);
            column.addView(nameView);
            TextView block = Ui.title(activity, rank + "\n" + player.optInt("score") + " pts", 20);
            block.setGravity(Gravity.CENTER);
            block.setBackground(new Ui.Sticker(color, 12, 0));
            column.addView(block, new LinearLayout.LayoutParams(-1, activity.dp(rank == 1 ? 140 : rank == 2 ? 104 : 78)));
            podium.addView(column, Ui.params(0, -2, 1, activity.dp(3)));
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, activity.dp(16), 0, activity.dp(12));
        layout.addView(podium, params);
    }

    private void addMedia(LinearLayout layout, JSONObject round, String key, boolean animate) {
        boolean video = "video".equals(round.optString("kind"));
        String path = round.optString("path");
        View view;
        if (video) {
            VideoView player = new VideoView(activity);
            player.setOnPreparedListener(media -> {
                media.setLooping(true);
                if (Settings.on(Settings.MUTE_VIDEOS)) media.setVolume(0, 0);
            });
            view = player;
        } else {
            ImageView image = new ImageView(activity);
            image.setBackgroundColor(Ui.INK);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            view = image;
        }
        FrameLayout polaroid = new FrameLayout(activity);
        polaroid.setBackground(new Ui.Sticker(android.graphics.Color.WHITE, 8, 0));
        int border = activity.dp(10);
        polaroid.setPadding(border, border, border, activity.dp(video ? 26 : 4));
        int height = Math.max(activity.dp(200), (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.36f));
        FrameLayout.LayoutParams viewParams = new FrameLayout.LayoutParams(-1, height);
        if (!video) {
            viewParams.bottomMargin = activity.dp(24);
            TextView hint = Ui.text(activity, "Touche pour zoomer", 14);
            hint.setGravity(Gravity.CENTER);
            polaroid.addView(hint, new FrameLayout.LayoutParams(-1, activity.dp(24), Gravity.BOTTOM));
        }
        polaroid.addView(view, viewParams);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(activity.dp(6), activity.dp(8), activity.dp(6), activity.dp(12));
        layout.addView(polaroid, params);
        // A video surface does not follow the rotation or scale of its parent.
        if (!video) {
            polaroid.setRotation(Ui.seed(path) % 2 == 0 ? -1.6f : 1.6f);
            if (animate) Ui.pop(polaroid, 0);
        }
        run(mediaNetwork, "Média indisponible", () -> {
            if (!key.equals(screen)) return;
            File file;
            // The question and its result show the same file: the second one waits for the first.
            synchronized (path.intern()) {
                file = fetch(round);
            }
            Bitmap bitmap = video ? null : Photos.decode(file, Photos.MAX_SIDE);
            handler.post(() -> {
                if (!key.equals(screen)) return;
                if (video) {
                    ((VideoView) view).setVideoPath(file.getPath());
                    ((VideoView) view).start();
                } else {
                    ((ImageView) view).setImageBitmap(bitmap);
                    polaroid.setOnClickListener(v -> activity.showPhoto(bitmap));
                }
            });
        });
    }

    private void showRanking(JSONObject state) {
        JSONArray players = state.optJSONArray("players");
        List<JSONObject> sorted = sorted(players);
        boolean tie = sorted.size() > 1 && rank(sorted, 1) == 1;
        LinearLayout layout = newScreen("finished", null);
        layout.setGravity(Gravity.CENTER);
        TextView title = activity.label(tie ? "Égalité ! Ça sent la revanche"
                : sorted.isEmpty() ? "Partie terminée" : sorted.get(0).optString("nickname") + " vous a tous grillés !", 34);
        title.setGravity(Gravity.CENTER);
        layout.addView(title);
        addPodium(layout, players);
        if (players.length() > 3) {
            LinearLayout others = activity.cardLayout();
            addRanking(others, players, 3);
            layout.addView(others);
        }
        replayButton = activity.primaryButton("Rejouer");
        replayButton.setVisibility(View.GONE);
        replayButton.setOnClickListener(v -> call("Impossible de rejouer", "replay", args()));
        layout.addView(replayButton);
        statusView = activity.label("", 16);
        statusView.setGravity(Gravity.CENTER);
        layout.addView(statusView);
        Button home = activity.button("Retour à l'accueil");
        home.setOnClickListener(v -> leave());
        layout.addView(home);
        activity.setScreen(layout, Ui.YELLOW);
        activity.celebrate();
        forgetGame();
        // The connection and the keys are kept for another game.
        deleteMyFiles();
        flushUsage();
    }

    /** Photos of this device and of the other players. The server deletes its own copies. */
    private void deleteMyFiles() {
        File[] cached = activity.getCacheDir().listFiles();
        if (cached != null) {
            for (File file : cached) file.delete();
        }
    }

    void confirmLeave() {
        new android.app.AlertDialog.Builder(activity)
                .setTitle("Tu nous lâches ?")
                .setMessage("Tu vas quitter la partie en cours.")
                .setPositiveButton("Quitter", (dialog, which) -> leave())
                .setNegativeButton("Rester", null)
                .show();
    }

    void leave() {
        final boolean over = "finished".equals(screen);
        final Link left = link;
        link = null;
        deleteMyFiles();
        goHome();
        if (left == null) return;
        if (over) {
            // Nobody is waiting for him any more: a failure does not matter.
            network.execute(() -> {
                try {
                    left.call("leave", args());
                } catch (Exception ignored) {
                }
                left.close();
            });
            return;
        }
        run("Départ non transmis", () -> {
            try {
                left.call("leave", args());
            } finally {
                left.close();
            }
        });
    }

    private void closeLink() {
        if (link != null) link.close();
        link = null;
    }

    /** The screen is destroyed: the game can be resumed from the home page. */
    void shutdown() {
        session++;
        handler.removeCallbacksAndMessages(null);
        closeLink();
        network.shutdown();
        mediaNetwork.shutdown();
    }

    private void goHome() {
        handler.removeCallbacks(tick);
        closeLink();
        session++;
        code = null;
        screen = "";
        displayed = false;
        lastState = null;
        uploadState = "";
        uploadFailed = false;
        avatars.clear();
        avatarsWaiting.clear();
        applyScreenshotRule(true);
        activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        flushUsage();
        forgetGame();
        forgetKeys();
        activity.showHome();
    }

    private void applyScreenshotRule(boolean allowed) {
        if (allowed) activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
}
