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
import android.widget.EditText;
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
    private interface Task {
        void run() throws Exception;
    }

    /** The file itself is the problem, not the connection: another one can take its place. */
    private static final class Unreadable extends Exception {
        Unreadable(Exception cause) {
            super("photo_unreadable", cause);
        }
    }

    private static final String INVITATION = "https://arnaudchalandat-sketch.github.io/PhotoRoulette/rejoindre.html#";
    private static final String[] EMOJIS = {"😂", "😱", "🤔", "👀", "🔥", "💀", "👏", "❤️"};
    private static final long DRUM_MS = 900;
    private static final long FLASH_MS = 2000;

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
    private final Runnable modeTick = this::modeTick;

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
    /** In the order of the draw: the ones to play, one for a tiebreak, then replacements. */
    private List<MainActivity.MediaItem> media = new ArrayList<>();
    private int mediaCount;
    private boolean tiebreak;
    /** The number of photos played stays a secret. */
    private boolean hideCount;
    private LinearLayout liveView;
    private String liveShown = "";
    private String uploadState = "";
    private boolean uploadFailed;
    private volatile boolean slowUpload;
    private volatile boolean slowDownload;
    private String myAvatar = "monster:0";
    private File myAvatarFile;
    private final Map<String, Bitmap> avatars = new HashMap<>();
    private final Map<String, List<Ui.Avatar>> avatarsWaiting = new HashMap<>();

    private long latency = -1;
    /** Visit during which the player was told that his phone is silent. */
    private int silenceTold = -1;
    private String drummed = "";
    private String flashRound = "";
    private long flashUntil;
    /** Last scores displayed, to show who climbs. */
    private final Map<String, Integer> shownScores = new HashMap<>();

    /** Photo currently hidden by a special rule. */
    private ImageView modeImage;
    private String modeName;
    private String modeRound;
    private Bitmap[] modeLevels;

    private TextView qualityView;
    private LinearLayout waitingView;
    private String waitingShown = "";
    private LinearLayout rulesView;
    private TextView countdownView;
    private TextView questionView;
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

    Effects effects() {
        return effects;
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

    static String translate(Exception error) {
        String message = String.valueOf(error.getMessage());
        switch (message) {
            case "game_not_found": return T.s("code de partie inconnu", "unknown game code");
            case "game_already_started": return T.s("la partie a déjà commencé ou vient de finir", "the game has already started or has just ended");
            case "nickname_already_used": return T.s("ce pseudo est déjà pris", "this nickname is already taken");
            case "game_full": return T.s("la partie est complète", "the game is full");
            case "player_kicked": return T.s("tu as été exclu de cette partie", "you were removed from this game");
            case "two_players_required": return T.s("il faut au moins deux joueurs", "at least two players are needed");
            case "players_not_ready": return T.s("tous les joueurs ne sont pas prêts", "some players are not ready");
            case "empty_team": return T.s("il faut au moins un joueur dans chaque équipe", "each team needs at least one player");
            case "code_taken": return T.s("ce salon vient d'être ouvert, rejoins-le", "this room has just been opened, join it");
            case "game_paused": return T.s("la partie est en pause", "the game is paused");
            case "invalid_player": return T.s("ce joueur n'est pas connecté", "this player is not connected");
            case "photo_unreadable": return T.s("fichier illisible, relance avec d'autres photos", "unreadable file, try again with other photos");
            case "answer_deadline_passed":
            case "round_not_active": return T.s("trop tard pour cette manche", "too late for this round");
            case "server_full": return T.s("trop de monde joue en ce moment, réessaie plus tard", "too many people are playing right now, try again later");
            case "games_paused": return T.s("les nouvelles parties sont suspendues pour le moment", "new games are suspended for now");
            case "too_many_games": return T.s("trop de parties créées depuis ce réseau, réessaie dans une heure", "too many games created from this network, try again in an hour");
            case "too_many_bugs": return T.s("tu en as déjà envoyé plusieurs, réessaie dans une heure", "you already sent several, try again in an hour");
            case "photo_too_large": return T.s("photo trop lourde", "photo too large");
            case "game_storage_full": return T.s("cette partie contient trop de photos", "this game holds too many photos");
            case "key_missing": return T.s("la clé de la partie n'est pas arrivée, le chef est peut-être hors ligne", "the key of the game has not arrived, the host may be offline");
            default: return error instanceof IOException ? T.s("pas de connexion", "no connection") : message;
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

    /** fixedCode: room of a group of friends, or null for a new code. */
    void create(String nickname, JSONObject rules, String fixedCode, List<MainActivity.MediaItem> drawn, int count) {
        if (busy) return;
        busy = true;
        tiebreak = rules.optBoolean("tiebreak");
        hideCount = rules.optBoolean("hide_count");
        run(T.s("Création impossible", "Could not create the game"), () -> {
            for (int attempt = 0; ; attempt++) {
                String newCode = fixedCode == null ? Crypto.newCode() : fixedCode;
                String newToken = tokenFor(newCode);
                JSONObject body = new JSONObject(rules.toString()).put("nickname", nickname)
                        .put("public_key", publicKeyFor(newCode, true));
                try {
                    GameServer.request("PUT", "/games/" + newCode, newToken, body);
                } catch (Exception error) {
                    if (fixedCode == null && attempt < 4 && "code_taken".equals(error.getMessage())) continue;
                    throw error;
                }
                prefs("game_keys").edit().putString("game", Crypto.encode(Crypto.random(32))).commit();
                handler.post(() -> {
                    busy = false;
                    enter(newCode, newToken, nickname, false);
                    sendMedia(drawn, count);
                });
                return;
            }
        });
    }

    /** missing: called instead of an error message when nobody has opened this room yet; may be null. */
    void join(String nickname, String joinCode, Runnable missing) {
        if (busy) return;
        busy = true;
        run(T.s("Impossible de rejoindre", "Could not join"), () -> {
            if (!joinCode.matches("[A-Z0-9]{6}")) throw new Exception("game_not_found");
            String newToken = tokenFor(joinCode);
            JSONObject game;
            try {
                game = GameServer.request("POST", "/games/" + joinCode + "/join", newToken,
                        args("nickname", nickname, "public_key", publicKeyFor(joinCode, false)));
            } catch (Exception error) {
                forgetIfOver(joinCode, error);
                if (missing == null || !"game_not_found".equals(error.getMessage())) throw error;
                handler.post(() -> {
                    busy = false;
                    missing.run();
                });
                return;
            }
            boolean playing = "playing".equals(game.optString("status"));
            handler.post(() -> {
                busy = false;
                enter(joinCode, newToken, nickname, playing);
                if (playing) {
                    uploadState = T.s("Retour dans la partie…", "Back into the game…");
                    showLobby();
                    display();
                } else {
                    tiebreak = game.optBoolean("tiebreak");
                    hideCount = game.optBoolean("hide_count");
                    activity.chooseMedia(game);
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
                        statusView.setText(T.s("Connexion perdue, nouvel essai…", "Connection lost, trying again…"));
                    }
                });
            }

            @Override
            public void onEvent(JSONObject event) {
                handler.post(() -> {
                    if (current == session) showEvent(event);
                });
            }

            @Override
            public void onLatency(long value) {
                handler.post(() -> {
                    if (current != session) return;
                    latency = value;
                    updateQuality();
                });
            }

            @Override
            public void onClosed(String reason) {
                handler.post(() -> {
                    if (current != session) return;
                    if ("finished".equals(screen)) {
                        // The ranking stays, but this room no longer exists.
                        if (replayButton != null) replayButton.setVisibility(View.GONE);
                        if (statusView != null) statusView.setText(T.s("Le salon est fermé.", "The room is closed."));
                        return;
                    }
                    toast("player_kicked".equals(reason) ? T.s("Tu as été exclu de cette partie.", "You were removed from this game.")
                            : "closed_by_owner".equals(reason) ? T.s("Le serveur a arrêté cette partie.", "The server stopped this game.")
                            : T.s("Cette partie n'existe plus.", "This game no longer exists."));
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
                    if (current == session) toast(T.s("Avatar non envoyé : ", "Avatar not sent: ") + translate(error));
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
    void sendMedia(List<MainActivity.MediaItem> drawn, int count) {
        if (code == null) return;
        media = new ArrayList<>(drawn);
        mediaCount = count;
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
        final int count = mediaCount;
        final int wanted = count + (tiebreak ? 1 : 0);
        uploadFailed = false;
        slowUpload = Settings.on(Settings.DATA_SAVER);
        uploadState = T.s("Préparation des photos…", "Preparing the photos…");
        updateUploadViews();
        network.execute(() -> {
            try {
                byte[] shared = await(key);
                for (int i = 0; i < Math.min(wanted, items.size()) && current == session; i++) {
                    MainActivity.MediaItem item = items.get(i);
                    if (item.sentIn != current) {
                        try {
                            uploadMedia(gameCode, gameToken, shared, item);
                        } catch (Unreadable damaged) {
                            // The next one of the draw takes its place.
                            if (items.size() <= count) throw damaged;
                            items.remove(i--);
                            continue;
                        }
                        item.sentIn = current;
                    }
                    target.call("register_media", args("id", item.path, "light", item.light, "key", item.key,
                            "kind", item.video ? "video" : "photo").put("spare", i >= count));
                    Settings.addPlayed(item);
                    final int done = i + 1;
                    handler.post(() -> {
                        if (current != session) return;
                        uploadState = T.s("Envoi chiffré en cours", "Sending, encrypted")
                                + (hideCount ? "…" : T.s(" : ", ": ") + done + "/" + Math.min(wanted, items.size()))
                                + (slowUpload ? Settings.on(Settings.DATA_SAVER) ? T.s("\nPhotos allégées", "\nLighter photos")
                                        : T.s("\nConnexion lente : photos allégées", "\nSlow connection: lighter photos") : "");
                        updateUploadViews();
                    });
                }
                if (current != session) return;
                target.call("ready", args());
                handler.post(() -> {
                    if (current != session) return;
                    uploadState = T.s("Tout est envoyé : tu es prêt.", "Everything is sent: you are ready.");
                    updateUploadViews();
                });
            } catch (Exception error) {
                handler.post(() -> {
                    if (current != session) return;
                    uploadFailed = true;
                    uploadState = T.s("Envoi impossible : ", "Could not send: ") + translate(error);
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
    private void uploadMedia(String gameCode, String gameToken, byte[] shared, MainActivity.MediaItem item) throws Exception {
        byte[] key = Crypto.random(32);
        File source;
        try {
            source = copyToCache(item.uri);
        } catch (Exception gone) {
            throw new Unreadable(gone);
        }
        File original = null;
        File light = null;
        item.light = null;
        item.key = Crypto.encode(Crypto.encrypt(shared, key));
        item.path = UUID.randomUUID().toString();
        try {
            try {
                if (item.video) original = Videos.prepare(source, activity.getCacheDir());
                else light = Photos.light(source, activity.getCacheDir());
                if (!item.video && !slowUpload) original = Photos.original(source, activity.getCacheDir());
            } catch (Exception damaged) {
                throw new Unreadable(damaged);
            }
            if (item.video) {
                send(gameCode, gameToken, item.path, original, key, 0);
                keep(original, item.path);
                return;
            }
            if (!slowUpload) {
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

    // ---- Display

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
        } else if (state.optBoolean("paused")) {
            String key = "pause " + state.optBoolean("is_host");
            if (!key.equals(screen)) showPause(state, key);
        } else if (round.optBoolean("revealed")) {
            renderReveal(state, round);
        } else {
            String id = round.optString("id");
            deadline = state.optLong("received") + round.optLong("remaining_ms");
            long start = state.optLong("received") + round.optLong("starts_in_ms");
            if (System.currentTimeMillis() < start) {
                if (!screen.equals("intro " + id)) showIntro(state, round, "intro " + id);
                tick();
                return;
            }
            String key = "question " + id + round.optBoolean("answered");
            if (!key.equals(screen)) showQuestion(state, round, key);
            updateWaiting(state, round);
            updateLive(state, round);
            tick();
        }
        updateQuality();
    }

    /** The result waits for the end of the drum roll. */
    private void renderReveal(JSONObject state, JSONObject round) {
        String id = round.optString("id");
        String key = "reveal " + id + round.optBoolean("confirmed");
        if (key.equals(screen)) return;
        if (Settings.on(Settings.SOUND) && screen.startsWith("question " + id)) {
            if (!drummed.equals(id)) {
                drummed = id;
                final int current = session;
                effects.drumRoll();
                if (questionView != null) questionView.setText(T.s("Et le coupable est…", "And the culprit is…"));
                if (timerView != null) timerView.set(0, 1);
                handler.postDelayed(() -> {
                    if (current != session || lastState == null) return;
                    screen = "drum over";
                    render(lastState);
                }, DRUM_MS);
            }
            return;
        }
        showReveal(state, round, key);
    }

    /** The host launched another game: everybody chooses new photos. */
    private void playAgain(JSONObject state) {
        displayed = false;
        screen = "";
        uploadState = "";
        uploadFailed = false;
        shownScores.clear();
        tiebreak = state.optBoolean("tiebreak");
        hideCount = state.optBoolean("hide_count");
        effects.stopMusic();
        prefs("current_game").edit().putString("code", code).putString("nickname", nickname).apply();
        sendAvatar();
        activity.chooseMedia(state);
    }

    /** Moves the timers between two messages from the server. */
    private void tick() {
        handler.removeCallbacks(tick);
        JSONObject round = lastState == null ? null : lastState.optJSONObject("round");
        if (round == null) return;
        if (screen.startsWith("intro ")) {
            long left = lastState.optLong("received") + round.optLong("starts_in_ms") - System.currentTimeMillis();
            if (left <= 0) {
                render(lastState);
                return;
            }
            String seconds = String.valueOf((left + 999) / 1000);
            if (countdownView != null && !seconds.contentEquals(countdownView.getText())) {
                countdownView.setText(seconds);
                Ui.pop(countdownView, 0);
                effects.tick();
            }
            handler.postDelayed(tick, Math.min(left, 100));
            return;
        }
        if (!screen.startsWith("question ")) return;
        updateTimer(round.optString("id"), duration(round));
        handler.postDelayed(tick, 1000);
    }

    /** Some special rounds are shorter than the others. */
    private long duration(JSONObject round) {
        return round.optLong("duration_ms", lastState.optLong("response_seconds") * 1000);
    }

    private void updateTimer(String roundId, long total) {
        if (timerView == null || drummed.equals(roundId)) return;
        if (!roundId.equals(timerRound)) {
            timerRound = roundId;
            timerTotal = Math.max(1, total);
        }
        timerView.set(deadline, timerTotal);
        long left = deadline - System.currentTimeMillis();
        if (left > 0 && left < 3600 && screen.endsWith("false") && !timerView.isMystery()) effects.tick();
    }

    private LinearLayout newScreen(String key, String title) {
        screen = key;
        handler.removeCallbacks(modeTick);
        if (!"lobby".equals(key)) effects.stopMusic();
        modeImage = null;
        modeLevels = null;
        qualityView = null;
        waitingView = null;
        liveView = null;
        liveShown = "";
        waitingShown = "";
        rulesView = null;
        countdownView = null;
        questionView = null;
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

    // ---- Pieces used by several screens

    private static String me(JSONObject state) {
        return state.optString("me");
    }

    private static int indexOf(JSONArray players, String id) {
        for (int i = 0; i < players.length(); i++) if (players.optJSONObject(i).optString("id").equals(id)) return i;
        return -1;
    }

    /** Colors and symbols follow the order of arrival, so that everybody sees the same ones. */
    private static int colorOf(JSONArray players, String id) {
        int index = indexOf(players, id);
        return index < 0 ? Ui.PAPER : Ui.playerColor(index);
    }

    private static String nameOf(JSONArray players, String id) {
        int index = indexOf(players, id);
        if (index < 0) return T.s("quelqu'un", "someone");
        String name = players.optJSONObject(index).optString("nickname");
        return Settings.on(Settings.SYMBOLS) ? Ui.symbol(index) + " " + name : name;
    }

    private static String teamName(int team) {
        return team == 0 ? T.s("Roses", "Pinks") : T.s("Bleus", "Blues");
    }

    private TextView badge(String text, int color) {
        TextView badge = Ui.text(activity, text, 14);
        Ui.sticker(badge, color, 10, 0);
        badge.setPadding(activity.dp(8), activity.dp(2), activity.dp(8), activity.dp(2));
        return badge;
    }

    private TextView centered(String text, int size) {
        TextView view = activity.label(text, size);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private TextView link(String text, Runnable action) {
        TextView view = Ui.text(activity, text, 15);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(activity.dp(48));
        view.setPadding(activity.dp(12), 0, 0, 0);
        view.setPaintFlags(view.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private LinearLayout playerRow(JSONArray players, JSONObject player, String detail) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, activity.dp(4), 0, activity.dp(4));
        row.addView(avatarView(player), new LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)));
        TextView nameView = Ui.title(activity, nameOf(players, player.optString("id")), 20);
        nameView.setPadding(activity.dp(10), 0, activity.dp(8), 0);
        row.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(Ui.text(activity, detail, 16));
        return row;
    }

    private void addBottomActions(LinearLayout layout, JSONObject state) {
        if (state != null && state.optBoolean("is_host")) {
            Button pause = new Ui.StickerButton(activity, T.s("Mettre en pause", "Pause the game"), Ui.BLUE);
            pause.setOnClickListener(v -> setPaused(true));
            layout.addView(pause);
        }
        Button leave = activity.quietButton(T.s("Quitter la partie", "Leave the game"));
        leave.setOnClickListener(v -> confirmLeave());
        layout.addView(leave);
    }

    private void addReactions(LinearLayout layout) {
        LinearLayout row = new LinearLayout(activity);
        row.setPadding(0, activity.dp(6), 0, activity.dp(6));
        for (int i = 0; i < EMOJIS.length; i++) {
            final int index = i;
            TextView emoji = Ui.text(activity, EMOJIS[i], 22);
            emoji.setGravity(Gravity.CENTER);
            emoji.setPadding(0, 0, 0, 0);
            Ui.sticker(emoji, Ui.PAPER, 14, 0);
            emoji.setContentDescription(T.s("Envoyer ", "Send ") + EMOJIS[i]);
            emoji.setOnClickListener(v -> {
                Ui.pop(v, 0);
                quietCall("react", index);
            });
            row.addView(emoji, Ui.params(0, activity.dp(48), 1, activity.dp(2)));
        }
        layout.addView(row);
    }

    /** A reaction that is lost does not deserve an error message. */
    private void quietCall(String action, int emoji) {
        final Link target = link;
        if (target == null) return;
        network.execute(() -> {
            try {
                target.call(action, new JSONObject().put("emoji", emoji));
            } catch (Exception ignored) {
                // Nothing to repair.
            }
        });
    }

    private void showEvent(JSONObject event) {
        JSONArray players = lastState == null ? new JSONArray() : lastState.optJSONArray("players");
        JSONObject reaction = event.optJSONObject("reaction");
        if (reaction != null) {
            int emoji = reaction.optInt("emoji", -1);
            if (displayed && emoji >= 0 && emoji < EMOJIS.length) {
                Ui.fly(activity, EMOJIS[emoji], nameOf(players, reaction.optString("player")));
            }
        } else if (event.has("nudge")) {
            effects.nudge();
            toast(nameOf(players, event.optString("nudge")) + T.s(" : dépêche-toi !", ": hurry up!"));
        } else if (event.has("captured")) {
            String who = event.optString("captured");
            boolean mine = lastState != null && who.equals(me(lastState));
            toast(mine ? T.s("Les autres savent que tu as fait une capture.", "The others know you took a screenshot.")
                    : "📸 " + nameOf(players, who) + T.s(" vient de faire une capture !", " just took a screenshot!"));
        } else if (event.has("notice")) {
            new android.app.AlertDialog.Builder(activity).setTitle(T.s("Message de Photo Roulette", "Message from Photo Roulette"))
                    .setMessage(event.optString("notice")).setPositiveButton("OK", null).show();
        }
    }

    /** Called by Android 14 and later, only when the host allowed the screenshots. */
    void reportCapture() {
        final Link target = link;
        if (target == null || !displayed) return;
        network.execute(() -> {
            try {
                target.call("captured", args());
            } catch (Exception ignored) {
                // The others will not know this time.
            }
        });
    }

    private void updateQuality() {
        if (qualityView == null) return;
        boolean lobby = "lobby".equals(screen);
        String text = latency < 0 ? "" : latency < 250 ? lobby ? T.s("● Bonne connexion", "● Good connection") : ""
                : latency < 800 ? T.s("▲ Connexion moyenne", "▲ Fair connection") : T.s("■ Connexion faible", "■ Weak connection");
        qualityView.setText(text);
        qualityView.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void addQuality(LinearLayout layout) {
        qualityView = centered("", 14);
        layout.addView(qualityView);
        updateQuality();
    }

    void visible(boolean visible) {
        if (!visible) effects.stopMusic();
        else if ("lobby".equals(screen)) effects.startMusic();
    }

    // ---- Lobby

    private void copyCode() {
        android.content.ClipboardManager clipboard = activity.getSystemService(android.content.ClipboardManager.class);
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Code Photo Roulette", code));
        // Android 13 and later show their own confirmation.
        if (android.os.Build.VERSION.SDK_INT < 33) toast(T.s("Code copié.", "Code copied."));
    }

    private void showInvitation() {
        String address = INVITATION + code;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(activity.dp(20), activity.dp(12), activity.dp(20), 0);
        box.addView(new Ui.Code(activity, address), new LinearLayout.LayoutParams(activity.dp(236), activity.dp(236)));
        box.addView(centered(T.s("Scanne avec l'appareil photo, ou partage le lien.", "Scan it with the camera, or share the link."), 16));
        new android.app.AlertDialog.Builder(activity).setTitle(T.s("Inviter des potes", "Invite friends")).setView(box)
                .setPositiveButton(T.s("Partager le lien", "Share the link"), (dialog, which) -> {
                    android.content.Intent share = new android.content.Intent(android.content.Intent.ACTION_SEND);
                    share.setType("text/plain");
                    share.putExtra(android.content.Intent.EXTRA_TEXT, T.s("Rejoins ma partie de Photo Roulette, code " + code + " : ",
                            "Join my Photo Roulette game, code " + code + ": ") + address);
                    activity.open(android.content.Intent.createChooser(share, null));
                })
                .setNegativeButton(T.s("Fermer", "Close"), null).show();
    }

    private void saveGroup() {
        EditText name = activity.field(T.s("Les potes du jeudi", "Thursday crew"));
        if (lastState != null) name.setText(lastState.optString("name"));
        LinearLayout box = new LinearLayout(activity);
        box.setPadding(activity.dp(20), activity.dp(12), activity.dp(20), 0);
        box.addView(name);
        String gameCode = code;
        new android.app.AlertDialog.Builder(activity).setTitle(T.s("Enregistrer ce groupe", "Save this group"))
                .setMessage(T.s("Tu retrouveras ce salon et son code sur l'accueil. Les autres peuvent l'enregistrer aussi.",
                        "You will find this room and its code on the home page. The others can save it too."))
                .setView(box)
                .setPositiveButton(T.s("Enregistrer", "Save"), (dialog, which) -> {
                    String text = name.getText().toString().trim();
                    History.addGroup(text.isEmpty() ? T.s("Mes potes", "My friends") : text, gameCode);
                    toast(T.s("Groupe enregistré.", "Group saved."));
                })
                .setNegativeButton(T.s("Annuler", "Cancel"), null).show();
    }

    private void showLobby() {
        LinearLayout layout = newScreen("lobby", T.s("Ça se chauffe…", "Warming up…"));
        LinearLayout codeCard = activity.cardLayout();
        codeCard.setGravity(Gravity.CENTER_HORIZONTAL);
        codeCard.addView(activity.label(T.s("Le code à donner aux potes", "The code for your friends"), 16));
        TextView codeView = Ui.title(activity, code, 46);
        codeView.setLetterSpacing(0.14f);
        codeView.setTextIsSelectable(true);
        codeCard.addView(codeView);
        LinearLayout actions = new LinearLayout(activity);
        actions.setBaselineAligned(false);
        Button invite = activity.primaryButton(T.s("Inviter", "Invite"));
        invite.setOnClickListener(v -> showInvitation());
        actions.addView(invite, Ui.params(0, -2, 1, activity.dp(4)));
        Button copy = activity.button(T.s("Copier", "Copy"));
        copy.setContentDescription(T.s("Copier le code", "Copy the code"));
        copy.setOnClickListener(v -> copyCode());
        actions.addView(copy, Ui.params(0, -2, 1, activity.dp(4)));
        codeCard.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        layout.addView(codeCard);

        playersView = activity.cardLayout();
        playersView.addView(activity.label(T.s("Les joueurs arrivent…", "Players are coming…"), 18));
        layout.addView(playersView);
        statusView = centered(uploadState, 17);
        layout.addView(statusView);
        addQuality(layout);
        retryButton = activity.button(T.s("Réessayer l'envoi", "Try sending again"));
        retryButton.setOnClickListener(v -> upload());
        layout.addView(retryButton);
        startButton = activity.primaryButton(T.s("C'est parti !", "Let's go!"));
        startButton.setOnClickListener(v -> call(T.s("Démarrage impossible", "Could not start"), "start", args()));
        startButton.setVisibility(View.GONE);
        layout.addView(startButton);
        addReactions(layout);
        rulesView = activity.cardLayout();
        rulesView.setVisibility(View.GONE);
        layout.addView(rulesView);
        if (!History.hasGroup(code)) {
            Button group = activity.quietButton(T.s("Enregistrer ce groupe d'amis", "Save this group of friends"));
            group.setOnClickListener(v -> saveGroup());
            layout.addView(group);
        }
        addBottomActions(layout, null);
        updateUploadViews();
        activity.setScreen(layout, Ui.GREEN);
        effects.startMusic();
        String silence = effects.silence();
        if (silence != null && silenceTold != session) toast(silence);
        silenceTold = session;
    }

    private void updateUploadViews() {
        if (!"lobby".equals(screen)) return;
        if (statusView != null) statusView.setText(uploadState);
        if (retryButton != null) retryButton.setVisibility(uploadFailed ? View.VISIBLE : View.GONE);
    }

    private void updateLobby(JSONObject state) {
        JSONArray players = state.optJSONArray("players");
        boolean host = state.optBoolean("is_host");
        int ready = 0;
        for (int i = 0; i < players.length(); i++) {
            if ("ready".equals(players.optJSONObject(i).optString("status"))) ready++;
        }
        String shown = players + " " + host + " " + Rules.summary(state) + state.optString("name");
        if (!playersShown.equals(shown)) {
            playersShown = shown;
            playersView.removeAllViews();
            if (!state.optString("name").isEmpty()) playersView.addView(activity.label(state.optString("name"), 24));
            for (int i = 0; i < players.length(); i++) playersView.addView(lobbyRow(state, players, players.optJSONObject(i)));
            if (state.optBoolean("teams")) {
                JSONObject mine = find(players, me(state));
                Button change = activity.button(T.s("Changer d'équipe", "Change team"));
                change.setOnClickListener(v -> setTeam(me(state), 1 - mine.optInt("team")));
                playersView.addView(change);
            }
            rulesView.removeAllViews();
            rulesView.setVisibility(View.VISIBLE);
            rulesView.addView(activity.label(T.s("Les règles", "The rules"), 20));
            rulesView.addView(activity.label(Rules.summary(state), 16));
            if (host) {
                Button edit = activity.button(T.s("Modifier les règles", "Change the rules"));
                edit.setOnClickListener(v -> editRules());
                rulesView.addView(edit);
            }
        }
        updateUploadViews();
        boolean canStart = players.length() >= 2 && ready == players.length();
        startButton.setVisibility(host ? View.VISIBLE : View.GONE);
        startButton.setEnabled(canStart);
        startButton.setText(canStart ? T.s("C'est parti !", "Let's go!")
                : players.length() < 2 ? T.s("Il manque des potes", "Friends are missing")
                : T.s("On attend les autres (", "Waiting for the others (") + ready + "/" + players.length() + ")");
    }

    private LinearLayout lobbyRow(JSONObject state, JSONArray players, JSONObject player) {
        String id = player.optString("id");
        boolean ready = "ready".equals(player.optString("status"));
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, activity.dp(4), 0, activity.dp(4));
        row.addView(avatarView(player), new LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)));
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(activity.dp(10), 0, activity.dp(8), 0);
        texts.addView(Ui.title(activity, nameOf(players, id), 20));
        texts.addView(Ui.text(activity, player.optBoolean("away") ? T.s("Déconnecté…", "Disconnected…")
                : ready ? T.s("Prêt !", "Ready!") : T.s("Fouille sa galerie…", "Searching the gallery…"), 15));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        if (state.optBoolean("teams")) {
            int team = player.optInt("team");
            row.addView(badge(teamName(team), team == 0 ? Ui.PINK : Ui.BLUE), Ui.params(-2, -2, 0, activity.dp(3)));
        }
        if (player.optBoolean("is_host")) row.addView(badge(T.s("Chef", "Host"), Ui.YELLOW), Ui.params(-2, -2, 0, activity.dp(3)));
        if (id.equals(me(state))) return row;
        if (state.optBoolean("is_host")) {
            TextView manage = link(T.s("Gérer", "Manage"), () -> manage(state, player));
            manage.setContentDescription(T.s("Gérer ", "Manage ") + player.optString("nickname"));
            row.addView(manage);
        } else if (!ready) {
            row.addView(link(T.s("Presser", "Nudge"), () -> nudge(id)));
        }
        return row;
    }

    private void nudge(String playerId) {
        call(T.s("Impossible de le presser", "Could not nudge"), "nudge", args("player", playerId));
    }

    private void setTeam(String playerId, int team) {
        try {
            call(T.s("Changement impossible", "Could not change"), "set_team", args("player", playerId).put("team", team));
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void manage(JSONObject state, JSONObject player) {
        String id = player.optString("id");
        String name = player.optString("nickname");
        List<String> names = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        names.add(T.s("Dépêche-toi !", "Hurry up!"));
        actions.add(() -> nudge(id));
        names.add(T.s("Donner le rôle de chef", "Make host"));
        actions.add(() -> call(T.s("Changement impossible", "Could not change"), "give_host", args("player", id)));
        if (state.optBoolean("teams")) {
            names.add(T.s("Changer d'équipe", "Change team"));
            actions.add(() -> setTeam(id, 1 - player.optInt("team")));
        }
        names.add(T.s("Exclure", "Remove"));
        actions.add(() -> confirmKick(id, name));
        new android.app.AlertDialog.Builder(activity).setTitle(name)
                .setItems(names.toArray(new String[0]), (dialog, which) -> actions.get(which).run()).show();
    }

    private void confirmKick(String playerId, String name) {
        new android.app.AlertDialog.Builder(activity)
                .setTitle(T.s("Exclure ", "Remove ") + name + T.s(" ?", "?"))
                .setMessage(T.s("Ce joueur ne pourra pas revenir dans cette partie.", "This player will not be able to come back into this game."))
                .setPositiveButton(T.s("Exclure", "Remove"), (dialog, which) -> call(T.s("Exclusion impossible", "Could not remove"), "kick", args("player", playerId)))
                .setNegativeButton(T.s("Annuler", "Cancel"), null)
                .show();
    }

    /** The number of photos is already settled: everybody has sent theirs. */
    private void editRules() {
        if (lastState == null) return;
        displayed = false;
        LinearLayout layout = newScreen("rules", T.s("Les règles", "The rules"));
        layout.addView(activity.label(T.s("Le nombre de photos ne change plus : elles sont déjà choisies.",
                "The number of photos no longer changes: they are already chosen."), 16));
        Rules form = new Rules(activity, false);
        form.addTo(layout, lastState);
        Button save = activity.primaryButton(T.s("Appliquer", "Apply"));
        save.setOnClickListener(v -> {
            try {
                call(T.s("Règles non changées", "Rules not changed"), "set_rules", new JSONObject().put("rules", form.read()));
            } catch (JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
            backToLobby();
        });
        layout.addView(save);
        Button cancel = activity.quietButton(T.s("Annuler", "Cancel"));
        cancel.setOnClickListener(v -> backToLobby());
        layout.addView(cancel);
        activity.setScreen(layout, Ui.BLUE);
    }

    private void backToLobby() {
        if (code == null) return;
        showLobby();
        display();
    }

    // ---- Round

    private void setPaused(boolean paused) {
        try {
            call(T.s("Pause impossible", "Could not pause"), "pause", new JSONObject().put("paused", paused));
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Nothing to see here: the pause must not give more time to think. */
    private void showPause(JSONObject state, String key) {
        LinearLayout layout = newScreen(key, null);
        layout.setGravity(Gravity.CENTER);
        layout.addView(centered("Pause", 52));
        boolean host = state.optBoolean("is_host");
        layout.addView(centered(host ? T.s("Le temps est arrêté pour tout le monde.", "Time has stopped for everyone.")
                : T.s("Le chef a arrêté le temps. Va boire un verre d'eau.", "The host stopped the clock. Go and have a glass of water."), 18));
        if (host) {
            Button resume = activity.primaryButton(T.s("Reprendre", "Resume"));
            resume.setOnClickListener(v -> setPaused(false));
            layout.addView(resume);
        }
        addReactions(layout);
        addBottomActions(layout, null);
        activity.setScreen(layout, Ui.LILAC);
    }

    /** Countdown of the first round, or rule of a special one. */
    private void showIntro(JSONObject state, JSONObject round, String key) {
        LinearLayout layout = newScreen(key, null);
        layout.setGravity(Gravity.CENTER);
        String mode = round.isNull("mode") ? "" : round.optString("mode");
        String title = round.optBoolean("tiebreak") ? T.s("Départage !", "Tiebreak!")
                : round.optBoolean("finale") ? T.s("Dernière manche !", "Last round!")
                : !mode.isEmpty() ? Modes.name(mode) : T.s("Prêts ?", "Ready?");
        layout.addView(centered(title, 42));
        List<String> details = new ArrayList<>();
        if (round.optBoolean("tiebreak")) details.add(T.s("Les premiers sont à égalité. Une photo va décider.", "The leaders are tied. One photo will decide."));
        if (round.optBoolean("finale")) details.add(T.s("Les points comptent double.", "Points count double."));
        if (!mode.isEmpty()) {
            if (!title.equals(Modes.name(mode))) details.add(Modes.name(mode) + ".");
            details.add(Modes.detail(mode));
        }
        if (details.isEmpty()) details.add(T.s("Une photo sort. Trouve le coupable.", "A photo comes up. Find the culprit."));
        layout.addView(centered(String.join(" ", details), 20));
        countdownView = centered("", 96);
        layout.addView(countdownView);
        activity.setScreen(layout, round.optBoolean("tiebreak") || round.optBoolean("finale") ? Ui.ORANGE : Ui.LILAC);
        // The photo arrives during the countdown.
        mediaNetwork.execute(() -> {
            try {
                synchronized (round.optString("path").intern()) {
                    fetch(round);
                }
            } catch (Exception retriedLater) {
                // The question asks for it again.
            }
        });
    }

    private void showQuestion(JSONObject state, JSONObject round, String key) {
        boolean answered = round.optBoolean("answered");
        boolean watching = !round.optBoolean("can_answer", true);
        String mode = round.isNull("mode") ? "" : round.optString("mode");
        LinearLayout layout = newScreen(key, null);
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView number = Ui.title(activity, round.optBoolean("tiebreak") ? T.s("Départage", "Tiebreak")
                : T.s("Manche ", "Round ") + round.optInt("number") + (state.optBoolean("hide_count") ? "" : "/" + round.optInt("total"))
                + (round.optBoolean("finale") ? " ×2" : ""), 18);
        number.setPadding(0, 0, activity.dp(12), 0);
        header.addView(number);
        timerView = new Ui.TimerBar(activity);
        timerView.setMystery("bomb".equals(mode));
        header.addView(timerView, new LinearLayout.LayoutParams(0, activity.dp(34), 1));
        if (state.optBoolean("is_host")) {
            TextView pause = Ui.title(activity, "Pause", 17);
            pause.setGravity(Gravity.CENTER);
            pause.setPadding(activity.dp(14), 0, activity.dp(14), activity.dp(4));
            Ui.sticker(pause, Ui.BLUE, 16, 4);
            pause.setContentDescription(T.s("Mettre en pause", "Pause the game"));
            pause.setOnClickListener(v -> setPaused(true));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, activity.dp(48));
            params.leftMargin = activity.dp(10);
            header.addView(pause, params);
        }
        layout.addView(header);
        addQuality(layout);
        TextView question = centered(answered ? T.s("C'est noté !", "Got it!")
                : watching ? T.s("Tu regardes seulement", "You are only watching") : T.s("C'est à qui, ça ?", "Whose is this?"), 32);
        questionView = question;
        layout.addView(question);
        if (!mode.isEmpty()) layout.addView(centered(Modes.name(mode) + T.s(" : ", ": ") + Modes.detail(mode), 15));
        addMedia(layout, state, round, key, !answered);
        if (!answered) effects.round();
        if ("live".equals(mode)) {
            liveView = activity.cardLayout();
            liveView.setVisibility(View.GONE);
            layout.addView(liveView);
        }
        if (answered || watching) {
            layout.addView(centered(answered ? T.s("On attend les autres. Garde ton air innocent.", "Waiting for the others. Look innocent.")
                    : T.s("Les ex æquo se départagent.", "The tied players are fighting it out."), 18));
            addReactions(layout);
            waitingView = new LinearLayout(activity);
            waitingView.setOrientation(LinearLayout.VERTICAL);
            layout.addView(waitingView);
        } else {
            addAnswers(layout, state, round, question);
        }
        addBottomActions(layout, null);
        activity.setScreen(layout, Ui.PINK);
    }

    private void addAnswers(LinearLayout layout, JSONObject state, JSONObject round, TextView question) {
        JSONArray players = state.optJSONArray("players");
        List<View> answers = new ArrayList<>();
        LinearLayout row = null;
        for (int i = 0; i < players.length(); i++) {
            JSONObject player = players.optJSONObject(i);
            if (i % 2 == 0) {
                row = new LinearLayout(activity);
                row.setBaselineAligned(false);
                row.setClipChildren(false);
                layout.addView(row);
            }
            boolean masked = "masks".equals(round.optString("mode"));
            View answer = new Ui.AnswerTile(activity, masked ? "???" : nameOf(players, player.optString("id")), avatarView(player));
            answer.setOnClickListener(v -> {
                if (Settings.on(Settings.CONFIRM_ANSWER) && !v.isSelected()) {
                    for (View other : answers) other.setSelected(other == v);
                    question.setText(T.s("Touche encore pour valider", "Tap again to confirm"));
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

    /** Rule "live votes": who blames whom, as it happens. */
    private void updateLive(JSONObject state, JSONObject round) {
        JSONArray votes = round.optJSONArray("live_votes");
        if (liveView == null || votes == null || votes.length() == 0 || liveShown.equals(votes.toString())) return;
        liveShown = votes.toString();
        JSONArray players = state.optJSONArray("players");
        liveView.removeAllViews();
        liveView.setVisibility(View.VISIBLE);
        for (int i = 0; i < votes.length(); i++) {
            JSONObject vote = votes.optJSONObject(i);
            liveView.addView(activity.label("👉 " + nameOf(players, vote.optString("player")) + " → " + nameOf(players, vote.optString("guess")), 17));
        }
    }

    /** Who is still thinking, with a way to hurry them. */
    private void updateWaiting(JSONObject state, JSONObject round) {
        JSONArray waiting = round.optJSONArray("waiting");
        if (waitingView == null || waiting == null || waitingShown.equals(waiting.toString())) return;
        waitingShown = waiting.toString();
        waitingView.removeAllViews();
        for (int i = 0; i < waiting.length(); i++) {
            String id = waiting.optString(i);
            if (id.equals(me(state))) continue;
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(Ui.text(activity, nameOf(state.optJSONArray("players"), id) + T.s(" réfléchit…", " is thinking…"), 17),
                    new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(link(T.s("Dépêche-toi !", "Hurry up!"), () -> nudge(id)));
            waitingView.addView(row);
        }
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
                    toast(T.s("Réponse impossible : ", "Could not answer: ") + translate(error));
                    screen = "";
                    if (lastState != null) render(lastState);
                });
            }
        });
    }

    private static String line(boolean won, String roundId) {
        String[] lines = won
                ? new String[]{T.s("Dans le mille !", "Bullseye!"), T.s("Quel flair !", "What a nose!"), T.s("T'as l'œil !", "Good eye!"),
                    T.s("Démasqué !", "Unmasked!"), T.s("Tu les connais trop bien", "You know them too well"), T.s("Affaire classée !", "Case closed!"),
                    T.s("Rien ne t'échappe", "Nothing escapes you")}
        : new String[]{T.s("Raté !", "Missed!"), T.s("Même pas proche…", "Not even close…"), T.s("Aïe aïe aïe", "Ouch"),
            T.s("Bien tenté !", "Nice try!"), T.s("Tu les connais vraiment ?", "Do you really know them?"),
            T.s("Erreur judiciaire", "Wrongful conviction"), T.s("Le doute t'a perdu", "Doubt got you")};
        return lines[Ui.seed(roundId) % lines.length];
    }

    private void showReveal(JSONObject state, JSONObject round, String key) {
        JSONArray players = state.optJSONArray("players");
        String ownerId = round.optString("owner_id");
        boolean mine = ownerId.equals(me(state));
        boolean ownerHere = indexOf(players, ownerId) >= 0;
        boolean nobody = round.optBoolean("nobody");
        int points = round.optInt("my_points");
        boolean won = points > 0;
        boolean first = !key.regionMatches(0, screen, 0, ("reveal " + round.optString("id")).length());
        LinearLayout layout = newScreen(key, null);
        boolean crowd = "crowd".equals(round.optString("mode"));
        layout.addView(centered(crowd ? won ? T.s("La foule a parlé !", "The crowd has spoken!") : T.s("Seul contre la foule…", "Alone against the crowd…")
                : nobody ? mine ? T.s("Personne ne t'a grillé !", "Nobody caught you!") : T.s("Tout le monde s'est trompé !", "Everyone got it wrong!")
                : line(won, round.optString("id")), 36));

        LinearLayout ownerCard = activity.cardLayout();
        ownerCard.setOrientation(LinearLayout.HORIZONTAL);
        ownerCard.setGravity(Gravity.CENTER_VERTICAL);
        if (ownerHere) ownerCard.addView(avatarView(find(players, ownerId)), new LinearLayout.LayoutParams(activity.dp(64), activity.dp(64)));
        TextView ownerView = activity.label(!ownerHere ? T.s("Le coupable a pris la fuite", "The culprit has fled")
                : mine ? T.s("C'était toi", "It was you") : T.s("C'était ", "It was ") + nameOf(players, ownerId), 24);
        ownerView.setPadding(activity.dp(10), 0, activity.dp(8), 0);
        ownerCard.addView(ownerView, new LinearLayout.LayoutParams(0, -2, 1));
        TextView stamp = Ui.title(activity, (points < 0 ? "−" : "+") + Math.abs(points), 26);
        Ui.sticker(stamp, won ? Ui.YELLOW : android.graphics.Color.WHITE, 14, 0);
        stamp.setTextColor(Ui.INK);
        stamp.setPadding(activity.dp(12), activity.dp(4), activity.dp(12), activity.dp(4));
        stamp.setRotation(6);
        stamp.setContentDescription(points < 0 ? T.s("Tu perds " + -points + " points", "You lose " + -points + " points")
                : T.s("Tu gagnes " + points + " points", "You win " + points + " points"));
        ownerCard.addView(stamp);
        layout.addView(ownerCard);
        addBonuses(layout, round);
        if (first) {
            Ui.pop(ownerCard, 80);
            if (won) effects.win(); else effects.lose();
            remember(state, round, mine, ownerId);
        }
        addMedia(layout, state, round, key, false);
        addReactions(layout);

        String progression = state.optString("progression");
        if ("host_controlled".equals(progression) && state.optBoolean("is_host")) {
            Button next = activity.primaryButton(T.s("Manche suivante", "Next round"));
            next.setOnClickListener(v -> call(T.s("Impossible de continuer", "Could not continue"), "next", args()));
            layout.addView(next);
        } else if ("all_confirm".equals(progression) && !round.optBoolean("confirmed")) {
            Button confirm = activity.primaryButton(T.s("Prêt pour la suite", "Ready for the next one"));
            confirm.setOnClickListener(v -> call(T.s("Confirmation impossible", "Could not confirm"), "confirm", args("round", round.optString("id"))));
            layout.addView(confirm);
        } else {
            layout.addView(centered("automatic".equals(progression) ? T.s("La suite arrive…", "Next one coming…") : T.s("On attend la suite…", "Waiting for the next one…"), 17));
        }
        addVotes(layout, players, round, ownerId);
        addTeams(layout, state);
        LinearLayout scores = activity.cardLayout();
        addRanking(scores, players, 0, first);
        layout.addView(scores);
        addBottomActions(layout, state);
        activity.setScreen(layout, won ? Ui.GREEN : Ui.ORANGE);
        if (won && first) activity.celebrate();
    }

    private void addBonuses(LinearLayout layout, JSONObject round) {
        List<String> lines = new ArrayList<>();
        JSONArray bonuses = round.optJSONArray("my_bonuses");
        int base = round.optInt("my_points");
        for (int i = 0; bonuses != null && i < bonuses.length(); i++) {
            base -= bonuses.optJSONObject(i).optInt("points");
            JSONObject bonus = bonuses.optJSONObject(i);
            String kind = bonus.optString("kind");
            lines.add("+" + bonus.optInt("points") + " " + ("fastest".equals(kind) ? T.s("le plus rapide", "the fastest")
                    : "streak".equals(kind) ? T.s("série de ", "streak of ") + bonus.optInt("length") : T.s("personne n'a trouvé", "nobody found out")));
        }
        JSONArray extras = round.optJSONArray("my_extras");
        for (int i = 0; extras != null && i < extras.length(); i++) lines.add(Modes.result(extras.optJSONObject(i)).trim());
        if (round.optBoolean("finale") && round.optInt("my_earned", base) > 0) lines.add(0, T.s("Points doublés", "Double points"));
        for (String line : lines) {
            TextView view = badge(line, line.startsWith("-") ? Ui.PINK : Ui.YELLOW);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.gravity = Gravity.CENTER_HORIZONTAL;
            params.setMargins(0, activity.dp(3), 0, activity.dp(3));
            layout.addView(view, params);
        }
    }

    /** Statistics of this phone. */
    private static void remember(JSONObject state, JSONObject round, boolean mine, String ownerId) {
        JSONArray votes = round.optJSONArray("votes");
        for (int i = 0; votes != null && i < votes.length(); i++) {
            JSONObject vote = votes.optJSONObject(i);
            if (vote.optString("player").equals(me(state))) {
                History.round(mine, vote.optString("guess").equals(ownerId), find(state.optJSONArray("players"), me(state)).optInt("streak"));
            }
        }
    }

    private void addVotes(LinearLayout layout, JSONArray players, JSONObject round, String ownerId) {
        JSONArray votes = round.optJSONArray("votes");
        if (votes == null || votes.length() == 0) return;
        LinearLayout card = activity.cardLayout();
        card.addView(activity.label(T.s("Qui a accusé qui", "Who blamed whom"), 20));
        Set<String> silent = new java.util.LinkedHashSet<>();
        for (int i = 0; i < players.length(); i++) silent.add(players.optJSONObject(i).optString("id"));
        for (int i = 0; i < votes.length(); i++) {
            String voter = votes.optJSONObject(i).optString("player");
            String guess = votes.optJSONObject(i).optString("guess");
            silent.remove(voter);
            if (voter.equals(ownerId)) continue;
            card.addView(activity.label((guess.equals(ownerId) ? "✓ " : "✗ ") + nameOf(players, voter) + " → " + nameOf(players, guess), 17));
        }
        silent.remove(ownerId);
        if (!round.optBoolean("tiebreak")) {
            for (String id : silent) card.addView(activity.label("… " + nameOf(players, id) + T.s(" n'a pas répondu", " did not answer"), 17));
        }
        if (card.getChildCount() > 1) layout.addView(card);
    }

    private void addTeams(LinearLayout layout, JSONObject state) {
        JSONArray scores = state.optJSONArray("team_scores");
        if (!state.optBoolean("teams") || scores == null) return;
        LinearLayout row = new LinearLayout(activity);
        for (int team = 0; team < 2; team++) {
            TextView view = Ui.title(activity, teamName(team) + "\n" + scores.optInt(team) + " pts", 22);
            view.setGravity(Gravity.CENTER);
            view.setPadding(0, activity.dp(8), 0, activity.dp(10));
            Ui.sticker(view, team == 0 ? Ui.PINK : Ui.BLUE, 16, 0);
            row.addView(view, Ui.params(0, -2, 1, activity.dp(4)));
        }
        layout.addView(row);
    }

    /** The server answers by sending the new state to everybody. */
    private void call(String failure, String action, JSONObject arguments) {
        final Link target = link;
        if (target != null) run(failure, () -> target.call(action, arguments));
    }

    // ---- Photo of the round

    private void addMedia(LinearLayout layout, JSONObject state, JSONObject round, String key, boolean animate) {
        boolean video = "video".equals(round.optString("kind"));
        boolean revealed = round.optBoolean("revealed");
        String rule = round.isNull("mode") ? "" : round.optString("mode");
        String mode = video || revealed || !Modes.onPhoto(rule) ? "" : rule;
        int seed = Ui.seed(round.optString("id"));
        String path = round.optString("path");
        View view;
        if (video) {
            VideoView player = new VideoView(activity);
            player.setOnPreparedListener(media -> {
                media.setLooping(true);
                if (Settings.on(Settings.MUTE_VIDEOS)) media.setVolume(0, 0);
            });
            player.setOnErrorListener((media, what, extra) -> {
                toast(T.s("Cette vidéo ne passe pas sur ton téléphone.", "This video does not play on your phone."));
                return true;
            });
            view = player;
        } else {
            Modes.Photo image = new Modes.Photo(activity);
            image.setMode(mode, seed);
            image.setBackgroundColor(Ui.INK);
            image.setScaleType("zoom".equals(mode) ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
            view = image;
        }
        FrameLayout polaroid = new FrameLayout(activity);
        polaroid.setBackground(new Ui.Sticker(android.graphics.Color.WHITE, 8, 0));
        int border = activity.dp(10);
        polaroid.setPadding(border, border, border, activity.dp(video ? 26 : 4));
        int height = Math.max(activity.dp(200), (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.36f));
        // The frame hides what a zoomed photo shows outside.
        FrameLayout frame = new FrameLayout(activity);
        // A video keeps its shape, whatever the room it gets.
        if (video) frame.setBackgroundColor(Ui.INK);
        frame.addView(view, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        FrameLayout.LayoutParams frameParams = new FrameLayout.LayoutParams(-1, height);
        if (!video) {
            frameParams.bottomMargin = activity.dp(24);
            TextView hint = Ui.text(activity, mode.isEmpty() ? T.s("Touche pour zoomer", "Tap to zoom") : Modes.name(mode), 14);
            hint.setTextColor(Ui.INK);
            hint.setGravity(Gravity.CENTER);
            polaroid.addView(hint, new FrameLayout.LayoutParams(-1, activity.dp(24), Gravity.BOTTOM));
        }
        polaroid.addView(frame, frameParams);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(activity.dp(6), activity.dp(8), activity.dp(6), activity.dp(12));
        layout.addView(polaroid, params);
        // A video surface does not follow the rotation or scale of its parent.
        if (!video) {
            polaroid.setRotation(Ui.seed(path) % 2 == 0 ? -1.6f : 1.6f);
            if (animate) Ui.pop(polaroid, 0);
        }
        run(mediaNetwork, T.s("Média indisponible", "Media unavailable"), () -> {
            if (!key.equals(screen)) return;
            File file;
            // The question and its result show the same file: the second one waits for the first.
            synchronized (path.intern()) {
                file = fetch(round);
            }
            Bitmap photo = video ? null : Photos.decode(file, Photos.MAX_SIDE);
            Bitmap bitmap = "puzzle".equals(mode) ? Modes.puzzle(photo, seed) : photo;
            Bitmap[] levels = "blur".equals(mode) ? blurred(bitmap) : null;
            handler.post(() -> {
                if (!key.equals(screen)) return;
                if (video) {
                    ((VideoView) view).setVideoPath(file.getPath());
                    ((VideoView) view).start();
                } else {
                    showImage((ImageView) view, bitmap, levels, mode, round.optString("id"));
                    if (mode.isEmpty()) polaroid.setOnClickListener(v -> activity.showPhoto(bitmap));
                }
            });
        });
    }

    /** From a few pixels to almost readable. */
    private static Bitmap[] blurred(Bitmap bitmap) {
        int[] widths = {8, 12, 18, 27, 42, 64};
        Bitmap[] levels = new Bitmap[widths.length];
        Bitmap last = bitmap;
        while (last.getWidth() > 256) last = Bitmap.createScaledBitmap(last, last.getWidth() / 2, Math.max(1, last.getHeight() / 2), true);
        for (int i = widths.length - 1; i >= 0; i--) {
            last = Bitmap.createScaledBitmap(last, widths[i], Math.max(1, Math.round(widths[i] * bitmap.getHeight() / (float) bitmap.getWidth())), true);
            levels[i] = last;
        }
        return levels;
    }

    private void showImage(ImageView image, Bitmap bitmap, Bitmap[] levels, String mode, String roundId) {
        if ("bw".equals(mode) || "negative".equals(mode)) image.setColorFilter(Modes.filter(mode));
        if ("upside".equals(mode)) image.setRotation(180);
        if ("zoom".equals(mode)) {
            int seed = Ui.seed(roundId);
            image.setPivotX(image.getWidth() * (0.3f + seed % 100 / 250f));
            image.setPivotY(image.getHeight() * (0.3f + seed / 100 % 100 / 250f));
        }
        if ("flash".equals(mode) && !flashRound.equals(roundId)) {
            flashRound = roundId;
            flashUntil = System.currentTimeMillis() + FLASH_MS;
        }
        modeImage = image;
        modeName = mode;
        modeLevels = levels;
        if (levels == null) image.setImageBitmap(bitmap);
        modeTick();
    }

    /** Sharpens, moves back or hides the photo as time goes by. */
    private void modeTick() {
        handler.removeCallbacks(modeTick);
        JSONObject round = lastState == null ? null : lastState.optJSONObject("round");
        if (modeImage == null || round == null) return;
        float total = Math.max(1, duration(round));
        float spent = Math.max(0, Math.min(1, 1 - (deadline - System.currentTimeMillis()) / total));
        if ("blur".equals(modeName)) {
            modeImage.setImageBitmap(modeLevels[Math.min(modeLevels.length - 1, (int) (spent * modeLevels.length))]);
        } else if ("zoom".equals(modeName)) {
            float scale = 1.4f + 6 * (1 - spent) * (1 - spent);
            modeImage.setScaleX(scale);
            modeImage.setScaleY(scale);
        } else if ("flash".equals(modeName)) {
            modeImage.setVisibility(System.currentTimeMillis() < flashUntil ? View.VISIBLE : View.INVISIBLE);
        } else if ("blink".equals(modeName)) {
            modeImage.setVisibility(spent * total % 1800 < 350 ? View.VISIBLE : View.INVISIBLE);
        } else if ("keyhole".equals(modeName) || "curtain".equals(modeName)) {
            ((Modes.Photo) modeImage).setSpent(spent);
        } else {
            return;
        }
        handler.postDelayed(modeTick, "keyhole".equals(modeName) ? 33 : 80);
    }

    // ---- Scores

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

    /** With climb, each row slides from the place it had before this round. */
    private void addRanking(LinearLayout layout, JSONArray players, int from, boolean climb) {
        List<JSONObject> sorted = sorted(players);
        List<JSONObject> before = new ArrayList<>();
        for (int i = 0; i < players.length(); i++) before.add(players.optJSONObject(i));
        before.sort((a, b) -> shownScores.getOrDefault(b.optString("id"), 0) - shownScores.getOrDefault(a.optString("id"), 0));
        layout.setClipChildren(false);
        for (int i = from; i < sorted.size(); i++) {
            JSONObject player = sorted.get(i);
            String id = player.optString("id");
            int score = player.optInt("score");
            int gain = score - shownScores.getOrDefault(id, 0);
            int streak = player.optInt("streak");
            LinearLayout row = playerRow(players, player, (streak > 1 ? "🔥" + streak + "  " : "")
                    + (climb && gain > 0 ? "+" + gain + "  " : "") + score + " pts");
            TextView place = Ui.title(activity, String.valueOf(rank(sorted, i)), 22);
            row.addView(place, 0, new LinearLayout.LayoutParams(activity.dp(28), -2));
            layout.addView(row);
            int moved = before.indexOf(player) - i;
            if (!climb || moved == 0 || !Ui.animated()) continue;
            row.post(() -> {
                row.setTranslationY(moved * row.getHeight());
                row.animate().translationY(0).setStartDelay(500).setDuration(700).start();
            });
        }
        for (JSONObject player : sorted) shownScores.put(player.optString("id"), player.optInt("score"));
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
            String id = player.optString("id");
            int rank = rank(sorted, index);
            LinearLayout column = new LinearLayout(activity);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            int size = activity.dp(rank == 1 ? 104 : 78);
            Ui.Avatar avatar = avatarView(player);
            column.addView(avatar, new LinearLayout.LayoutParams(size, size));
            Ui.pop(avatar, 200 + index * 150);
            TextView nameView = centered(nameOf(players, id), 20);
            nameView.setMaxLines(2);
            column.addView(nameView);
            TextView block = Ui.title(activity, rank + "\n" + player.optInt("score") + " pts", 20);
            block.setGravity(Gravity.CENTER);
            Ui.sticker(block, colorOf(players, id), 12, 0);
            column.addView(block, new LinearLayout.LayoutParams(-1, activity.dp(rank == 1 ? 140 : rank == 2 ? 104 : 78)));
            podium.addView(column, Ui.params(0, -2, 1, activity.dp(3)));
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, activity.dp(16), 0, activity.dp(12));
        layout.addView(podium, params);
    }

    /** Name, then explanation. */
    private static String[] title(String title) {
        switch (title) {
            case "ghost": return new String[]{T.s("Le fantôme", "The ghost"), T.s("Ses photos ont trompé tout le monde", "Their photos fooled everyone")};
            case "sniper": return new String[]{T.s("La gâchette", "The sharpshooter"), T.s("Trouve plus vite que son ombre", "Faster than their own shadow")};
            case "streak": return new String[]{T.s("En feu", "On fire"), T.s("La plus longue série", "The longest streak")};
            case "suspect": return new String[]{T.s("Suspect n° 1", "Prime suspect"), T.s("Accusé pour tout et n'importe quoi", "Blamed for everything")};
            case "detective": return new String[]{T.s("Le détective", "The detective"), T.s("Le plus de bonnes réponses", "The most right answers")};
            case "lost": return new String[]{T.s("Complètement perdu", "Completely lost"), T.s("Connaît-il vraiment ses amis ?", "Do they really know their friends?")};
            case "perfect": return new String[]{T.s("Sans faute", "Flawless"), T.s("Pas une seule erreur", "Not a single mistake")};
            case "comeback": return new String[]{T.s("La remontada", "The comeback"), T.s("Au fond à mi-partie, bien mieux à la fin", "Behind at half-time, far better at the end")};
            case "finisher": return new String[]{T.s("Nerfs d'acier", "Nerves of steel"), T.s("A trouvé la toute dernière photo", "Got the very last photo right")};
            case "unlucky": return new String[]{T.s("Si près…", "So close…"), T.s("À un cheveu de la victoire", "A hair away from winning")};
            case "lightning": return new String[]{T.s("L'éclair", "Lightning"), T.s("Le premier à trouver, encore et encore", "First to find out, again and again")};
            case "chameleon": return new String[]{T.s("Le caméléon", "The chameleon"), T.s("Plusieurs photos que personne n'a reconnues", "Several photos nobody recognised")};
            case "transparent": return new String[]{T.s("Le livre ouvert", "The open book"), T.s("Grillé par tout le monde, à chaque fois", "Caught by everyone, every time")};
            case "angel": return new String[]{T.s("L'ange", "The angel"), T.s("Jamais accusé à tort, pas une fois", "Never wrongly blamed, not once")};
            case "mirror": return new String[]{T.s("Le narcissique", "The narcissist"), T.s("S'accuse lui-même, même innocent", "Blames themselves, even when innocent")};
            case "obsessed": return new String[]{T.s("L'obsédé", "The obsessed"), T.s("Accuse presque toujours la même personne", "Almost always blames the same person")};
            case "sleeper": return new String[]{T.s("La marmotte", "The sleeper"), T.s("S'est endormi pendant plusieurs manches", "Slept through several rounds")};
            case "sloth": return new String[]{T.s("Le paresseux", "The sloth"), T.s("Répond toujours à la dernière seconde", "Always answers at the last second")};
            case "trigger": return new String[]{T.s("Gâchette facile", "Trigger-happy"), T.s("Très rapide, et très souvent à côté", "Very fast, and very often wrong")};
            case "cold": return new String[]{T.s("Série noire", "Losing streak"), T.s("La plus longue suite d'erreurs", "The longest run of mistakes")};
            case "zero": return new String[]{T.s("Zéro pointé", "Big fat zero"), T.s("Aucune bonne réponse, il faut le faire", "Not one right answer, that takes talent")};
            case "eye": return new String[]{T.s("Œil de lynx", "Eagle eye"), T.s("Redoutable dans les manches spéciales", "Unbeatable in special rounds")};
            case "stalker": return new String[]{T.s("Le stalker", "The stalker"), T.s("Reconnaît les photos de tout le monde", "Recognises everyone's photos")};
            default: return new String[]{T.s("Le touriste", "The tourist"), T.s("Était là pour l'ambiance", "Was there for the mood")};
        }
    }

    private void addTitles(LinearLayout layout, JSONArray players) {
        LinearLayout card = activity.cardLayout();
        card.addView(activity.label(T.s("Les titres de la soirée", "Tonight's titles"), 22));
        for (int i = 0; i < players.length(); i++) {
            JSONObject player = players.optJSONObject(i);
            if (player.isNull("title")) continue;
            JSONArray titles = player.optJSONArray("titles");
            if (titles == null || titles.length() == 0) titles = new JSONArray().put(player.optString("title"));
            String[] title = title(titles.optString(0));
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, activity.dp(5), 0, activity.dp(5));
            row.addView(avatarView(player), new LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)));
            LinearLayout texts = new LinearLayout(activity);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(activity.dp(10), 0, 0, 0);
            texts.addView(Ui.title(activity, nameOf(players, player.optString("id")) + T.s(" : ", ": ") + title[0], 18));
            texts.addView(Ui.text(activity, title[1], 15));
            for (int j = 1; j < titles.length(); j++) {
                String[] extra = title(titles.optString(j));
                texts.addView(Ui.title(activity, T.s("Et aussi : ", "Also: ") + extra[0], 16));
                texts.addView(Ui.text(activity, extra[1], 15));
            }
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(row);
        }
        if (card.getChildCount() > 1) layout.addView(card);
    }

    private static String headline(JSONObject state, List<JSONObject> sorted) {
        JSONArray teams = state.optJSONArray("team_scores");
        if (state.optBoolean("teams") && teams != null) {
            int gap = teams.optInt(0) - teams.optInt(1);
            return gap == 0 ? T.s("Égalité entre les équipes !", "The teams are tied!")
                    : teamName(gap > 0 ? 0 : 1) + T.s(" : victoire !", " win!");
        }
        if (sorted.isEmpty()) return T.s("Partie terminée", "Game over");
        if (sorted.size() > 1 && rank(sorted, 1) == 1) return T.s("Égalité ! Ça sent la revanche", "A tie! This calls for a rematch");
        return sorted.get(0).optString("nickname") + T.s(" vous a tous grillés !", " caught you all!");
    }

    private void showRanking(JSONObject state) {
        JSONArray players = state.optJSONArray("players");
        List<JSONObject> sorted = sorted(players);
        LinearLayout layout = newScreen("finished", null);
        layout.setGravity(Gravity.CENTER);
        layout.addView(centered(headline(state, sorted), 34));
        addTeams(layout, state);
        addPodium(layout, players);
        if (players.length() > 3) {
            LinearLayout others = activity.cardLayout();
            addRanking(others, players, 3, false);
            layout.addView(others);
        }
        addReactions(layout);
        addTitles(layout, players);
        replayButton = activity.primaryButton(T.s("Rejouer", "Play again"));
        replayButton.setVisibility(View.GONE);
        replayButton.setOnClickListener(v -> call(T.s("Impossible de rejouer", "Could not play again"), "replay", args()));
        layout.addView(replayButton);
        statusView = centered("", 16);
        layout.addView(statusView);
        Button home = activity.button(T.s("Retour à l'accueil", "Back to the home page"));
        home.setOnClickListener(v -> leave());
        layout.addView(home);
        activity.setScreen(layout, Ui.YELLOW);
        activity.celebrate();
        int score = find(players, me(state)).optInt("score");
        JSONArray teams = state.optJSONArray("team_scores");
        int team = find(players, me(state)).optInt("team");
        boolean won = state.optBoolean("teams") && teams != null ? teams.optInt(team) > teams.optInt(1 - team)
                : !sorted.isEmpty() && score == sorted.get(0).optInt("score") && score > 0;
        History.game(score, won);
        forgetGame();
        // The connection and the keys are kept for another game.
        deleteMyFiles();
        flushUsage();
    }

    private void updateRanking(JSONObject state) {
        boolean host = state.optBoolean("is_host");
        if (replayButton != null) replayButton.setVisibility(host ? View.VISIBLE : View.GONE);
        if (statusView != null) statusView.setText(host ? T.s("Mêmes joueurs, mêmes règles, nouvelles photos.", "Same players, same rules, new photos.")
                : T.s("Le chef peut relancer une partie. Reste ici pour rejouer.", "The host can start another game. Stay here to play again."));
    }

    // ---- Leaving

    /** Photos of this device and of the other players. The server deletes its own copies. */
    private void deleteMyFiles() {
        File[] cached = activity.getCacheDir().listFiles();
        if (cached != null) {
            for (File file : cached) file.delete();
        }
    }

    void confirmLeave() {
        new android.app.AlertDialog.Builder(activity)
                .setTitle(T.s("Tu nous lâches ?", "Leaving us?"))
                .setMessage(T.s("Tu vas quitter la partie en cours.", "You are about to leave the current game."))
                .setPositiveButton(T.s("Quitter", "Leave"), (dialog, which) -> leave())
                .setNegativeButton(T.s("Rester", "Stay"), null)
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
        run(T.s("Départ non transmis", "The others were not told"), () -> {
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
        effects.stopMusic();
        closeLink();
        network.shutdown();
        mediaNetwork.shutdown();
    }

    private void goHome() {
        handler.removeCallbacks(tick);
        handler.removeCallbacks(modeTick);
        effects.stopMusic();
        closeLink();
        session++;
        code = null;
        screen = "";
        displayed = false;
        lastState = null;
        latency = -1;
        uploadState = "";
        uploadFailed = false;
        shownScores.clear();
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
