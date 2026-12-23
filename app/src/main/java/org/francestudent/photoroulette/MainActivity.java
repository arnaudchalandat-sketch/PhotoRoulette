package org.francestudent.photoroulette;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/** Home, profile, creation of a game and choice of the photos. The game itself is in OnlineGame. */
public class MainActivity extends Activity {
    private static final int PICK_MEDIA = 42;
    private static final int REQUEST_MEDIA_PERMISSION = 43;
    private static final int PICK_AVATAR = 44;
    private static final int MAX_POOL = 60;

    static final class MediaItem {
        final Uri uri;
        final boolean video;
        /** Set once sent: ids on the server, encrypted key, and the visit it was sent during. */
        String path;
        String light;
        String key;
        int sentIn;

        MediaItem(Uri uri, boolean video) {
            this.uri = uri;
            this.video = video;
        }
    }

    private LinearLayout root;
    private boolean homeShown;
    private Dialog photoDialog;
    private OnlineGame game;
    private Profile profile;
    /** Newer version announced by the server, or null. */
    private JSONObject update;
    private Updater updater;

    private EditText nicknameField;
    private EditText codeField;
    private String gameAvatar = "monster:0";

    /** Rules of the game being created, or null when joining one. */
    private JSONObject newRules;
    /** Code of the group of friends whose room is being opened, or null. */
    private String groupCode;
    private int mediaCount = 3;
    private int poolCount;
    private boolean videosAllowed;
    private boolean photosAllowed = true;
    /** The player lacks videos and adds photos. */
    private boolean completing;
    private boolean hideCount;
    /** Current screen, to keep its position. */
    private ScrollView page;
    /** Position of the settings to show after a restart of the screen, or -1. */
    private static int settingsAt = -1;
    /** Positions ticked in the selection, and their frames. */
    private final java.util.TreeSet<Integer> marked = new java.util.TreeSet<>();
    private final List<FrameLayout> slots = new ArrayList<>();
    private TextView summaryView;
    private Button rerollButton;
    private boolean pickAtRandom;
    private final ArrayList<MediaItem> selectedMedia = new ArrayList<>();

    private String draftAvatar;
    private Bitmap draftImage;
    private Ui.Avatar profilePreview;
    private final ArrayList<Ui.Avatar> profileTiles = new ArrayList<>();
    /** Kept as an Object: the class does not exist before Android 14. */
    private Object captureCallback;

    // ---- Life of the screen

    @Override
    protected void onCreate(Bundle state) {
        Settings.init(this);
        if (Settings.on(Settings.DARK)) setTheme(R.style.AppThemeDark);
        super.onCreate(state);
        T.init();
        Ui.init(this);
        // The volume buttons act on the sounds of the game, even when nothing is playing.
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        profile = new Profile(this);
        game = new OnlineGame(this);
        if (settingsAt >= 0) {
            new SettingsScreen(this).show();
            scrollTo(settingsAt);
            settingsAt = -1;
        } else if (News.pending(this)) News.show(this, false, () -> openInvitation(getIntent()));
        else openInvitation(getIntent());
        checkUpdate();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.getData() == null) return;
        setIntent(intent);
        if (game.inGame()) toast(T.s("Quitte d'abord la partie en cours.", "Leave the current game first."));
        else openInvitation(intent);
    }

    /** Link of an invitation: photoroulette://rejoindre/ABC123. Otherwise the home page. */
    private void openInvitation(Intent intent) {
        Uri link = intent == null ? null : intent.getData();
        String code = link == null || link.getLastPathSegment() == null ? "" : link.getLastPathSegment().toUpperCase(Locale.US);
        if (intent != null) intent.setData(null);
        showHome();
        if (code.matches("[A-Z0-9]{6}")) showJoinGame(code);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (Build.VERSION.SDK_INT >= 34) {
            Activity.ScreenCaptureCallback callback = game::reportCapture;
            captureCallback = callback;
            registerScreenCaptureCallback(getMainExecutor(), callback);
        }
        game.visible(true);
        if (updater != null) updater.resumed();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (Build.VERSION.SDK_INT >= 34 && captureCallback != null) {
            unregisterScreenCaptureCallback((Activity.ScreenCaptureCallback) captureCallback);
        }
        game.visible(false);
        game.flushUsage();
    }

    @Override
    protected void onDestroy() {
        game.shutdown();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (game.inGame()) game.confirmLeave();
        else if (!homeShown) showHome();
        else super.onBackPressed();
    }

    /** New colours: everything is drawn again, and the settings come back where they were. */
    void restart() {
        settingsAt = page == null ? 0 : page.getScrollY();
        recreate();
    }

    /** Draws a screen again without moving it. */
    void keepPosition(Runnable show) {
        int at = page == null ? 0 : page.getScrollY();
        show.run();
        scrollTo(at);
    }

    private void scrollTo(int at) {
        ScrollView target = page;
        // Once the content has its height.
        target.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                target.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                target.scrollTo(0, at);
            }
        });
    }

    // ---- Building blocks shared by all screens

    int dp(int value) {
        return Ui.dp(value);
    }

    void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    LinearLayout baseLayout() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(18), dp(20), dp(20));
        layout.setClipToPadding(false);
        layout.setClipChildren(false);
        homeShown = false;
        return layout;
    }

    LinearLayout cardLayout() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(18));
        card.setBackground(new Ui.Sticker(Ui.PAPER, 22, 5));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(8), 0, dp(8));
        card.setLayoutParams(params);
        return card;
    }

    TextView label(String text, int size) {
        TextView view = size >= 20 ? Ui.title(this, text, size) : Ui.text(this, text, size);
        view.setPadding(0, dp(4), 0, dp(4));
        return view;
    }

    Button button(String text) {
        return new Ui.StickerButton(this, text, Ui.PAPER);
    }

    Button primaryButton(String text) {
        return new Ui.StickerButton(this, text, Ui.YELLOW);
    }

    /** Low-key action, for leaving or going back. */
    Button quietButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        Ui.styleBody(button, 16);
        button.setAllCaps(false);
        button.setStateListAnimator(null);
        button.setBackground(null);
        button.setPaintFlags(button.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        button.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(52)));
        return button;
    }

    EditText field(String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        Ui.styleDisplay(field, 22);
        field.setHintTextColor(Ui.HINT);
        field.setSingleLine(true);
        field.setPadding(dp(16), 0, dp(16), 0);
        field.setBackground(new Ui.Sticker(Ui.FIELD, 16, 0));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(58));
        params.setMargins(0, dp(2), 0, dp(12));
        field.setLayoutParams(params);
        return field;
    }

    private void addBack(LinearLayout layout, Runnable action) {
        Button back = quietButton(T.s("Retour", "Back"));
        back.setOnClickListener(v -> action.run());
        layout.addView(back);
    }

    void celebrate() {
        addContentView(new Ui.Confetti(this), new FrameLayout.LayoutParams(-1, -1));
    }

    void setScreen(View view, int color) {
        closePhoto();
        int background = Ui.background(color);
        ScrollView scroll = new ScrollView(this);
        page = scroll;
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        scroll.addView(view);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        View rays = new View(this);
        rays.setBackground(new Ui.Sunburst(background));
        rays.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        FrameLayout stack = new FrameLayout(this);
        stack.addView(rays, new FrameLayout.LayoutParams(-1, -1));
        stack.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        setContentView(stack);
        Window window = getWindow();
        window.setStatusBarColor(background);
        window.setNavigationBarColor(background);
        window.getDecorView().setSystemUiVisibility(Settings.on(Settings.DARK) ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    // ---- Full screen photo

    /** Closed automatically when the game moves on. */
    ZoomImage showPhoto(Bitmap bitmap) {
        closePhoto();
        Dialog dialog = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        // A dialog has its own window: the screenshot rule of the game applies to it too.
        dialog.getWindow().addFlags(getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Ui.INK);
        ZoomImage image = new ZoomImage(this);
        image.setBitmap(bitmap);
        frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        Button close = primaryButton(T.s("Fermer", "Close"));
        close.setOnClickListener(v -> dialog.dismiss());
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(150), -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        params.bottomMargin = dp(36);
        frame.addView(close, params);
        dialog.setContentView(frame);
        dialog.show();
        photoDialog = dialog;
        return image;
    }

    private void closePhoto() {
        if (photoDialog != null) photoDialog.dismiss();
        photoDialog = null;
    }

    private File copyOf(Uri uri, String prefix) throws Exception {
        File copy = File.createTempFile(prefix, ".tmp", getCacheDir());
        try (InputStream input = getContentResolver().openInputStream(uri); OutputStream output = new FileOutputStream(copy)) {
            GameServer.copy(input, output);
        }
        return copy;
    }

    private void showMediaPreview(MediaItem item) {
        if (item.video) {
            showVideoPreview(item);
            return;
        }
        ZoomImage view = showPhoto(null);
        new Thread(() -> {
            File copy = null;
            try {
                copy = copyOf(item.uri, "preview");
                Bitmap bitmap = Photos.decode(copy, Photos.MAX_SIDE);
                runOnUiThread(() -> view.setBitmap(bitmap));
            } catch (Exception error) {
                runOnUiThread(() -> toast(T.s("Cette photo est illisible.", "This photo cannot be read.")));
            } finally {
                if (copy != null) copy.delete();
            }
        }).start();
    }

    private void showVideoPreview(MediaItem item) {
        Dialog dialog = new Dialog(this);
        LinearLayout frame = new LinearLayout(this);
        frame.setOrientation(LinearLayout.VERTICAL);
        frame.setPadding(dp(12), dp(12), dp(12), dp(12));
        frame.setBackground(new Ui.Sticker(Color.WHITE, 10, 0));
               frame.setGravity(Gravity.CENTER_HORIZONTAL);
 VideoView video = new VideoView(this);
        video.setVideoURI(item.uri);
        video.setOnPreparedListener(player -> {
            player.setLooping(true);
            player.setVolume(0, 0);
        });
        frame.addView(video, new LinearLayout.LayoutParams(-1, (int) (getResources().getDisplayMetrics().heightPixels * 0.6f)));
        video.post(video::start);
        Button close = primaryButton(T.s("Fermer", "Close"));
        close.setOnClickListener(v -> dialog.dismiss());
        frame.addView(close);
        dialog.setContentView(frame);
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f), -2);
        }
    }

    // ---- Home

    /** Asked once per launch. Without an answer, the app simply says nothing. */
    private void checkUpdate() {
        askVersion(false);
    }

    /** From the settings: the player gets an answer in every case. */
    void searchUpdate() {
        askVersion(true);
    }

    private void askVersion(boolean asked) {
        new Thread(() -> {
            JSONObject latest = null;
            int installed = 0;
            try {
                latest = GameServer.request("GET", "/version", "none", null);
                installed = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
            } catch (Exception offline) {
                // Asked again at the next launch.
            }
            JSONObject answer = latest;
            boolean newer = latest != null && latest.optInt("code") > installed;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (answer != null) showNotice(answer);
                if (newer) update = answer;
                if (asked && newer) showUpdate();
                else if (newer) refreshHome();
                else if (asked) toast(answer == null ? T.s("Pas de connexion.", "No connection.")
                        : T.s("Tu as déjà la dernière version.", "You already have the latest version."));
            });
        }).start();
    }

    /** Message of the person who runs the server, shown once. */
    private void showNotice(JSONObject latest) {
        String id = latest.optString("notice_id");
        if (latest.isNull("notice") || id.equals(Settings.text("notice_seen", ""))) return;
        new AlertDialog.Builder(this).setTitle(T.s("Message de Photo Roulette", "Message from Photo Roulette"))
                .setMessage(latest.optString("notice")).setPositiveButton("OK", null).show();
        Settings.set("notice_seen", id);
    }

    private void showUpdate() {
        String url = update.isNull("url") ? "" : update.optString("url");
        boolean direct = url.startsWith("https://");
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(T.s("Version " + update.optString("name") + " disponible", "Version " + update.optString("name") + " available"))
                .setMessage(direct ? T.s("Elle s'installe par-dessus celle-ci. Ton profil et tes réglages sont conservés.",
                        "It installs over this one. Your profile and settings are kept.")
                        : T.s("Demande le nouveau fichier à la personne qui t'a donné le jeu, puis installe-le par-dessus. Ton profil et tes réglages sont conservés.",
                                "Ask the person who gave you the game for the new file, then install it over this one. Your profile and settings are kept."))
                .setNegativeButton(T.s("Plus tard", "Later"), null);
        if (direct) {
            dialog.setPositiveButton(T.s("Installer", "Install"), (d, which) -> {
                updater = new Updater(this, url);
                updater.start();
            });
        }
        dialog.show();
    }

    void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException none) {
            toast(T.s("Aucune application ne peut ouvrir ça.", "No app can open this."));
        }
    }

    void refreshHome() {
        if (homeShown) showHome();
    }

    void showHome() {
        newRules = null;
        groupCode = null;
        selectedMedia.clear();
        root = baseLayout();
        homeShown = true;
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        LinearLayout corner = new LinearLayout(this);
        corner.setGravity(Gravity.CENTER_VERTICAL);
        corner.setPadding(dp(6), dp(4), dp(16), dp(8));
        corner.setBackground(new Ui.Sticker(Ui.PAPER, 26, 4));
        corner.setContentDescription(T.s("Mon profil", "My profile"));
        corner.setOnClickListener(v -> showProfile());
        corner.addView(avatarView(profile.avatar()), new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView name = Ui.title(this, profile.exists() ? profile.nickname() : T.s("Mon profil", "My profile"), 17);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setMaxWidth(dp(130));
        name.setPadding(dp(8), 0, 0, 0);
        corner.addView(name);
        TextView settings = Ui.title(this, T.s("Réglages", "Settings"), 17);
        settings.setGravity(Gravity.CENTER);
        settings.setPadding(dp(16), 0, dp(16), dp(4));
        settings.setBackground(new Ui.Sticker(Ui.PAPER, 26, 4));
        settings.setOnClickListener(v -> new SettingsScreen(this).show());
        LinearLayout top = new LinearLayout(this);
        top.setBaselineAligned(false);
        top.addView(settings, new LinearLayout.LayoutParams(-2, dp(56)));
        top.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
        top.addView(corner, new LinearLayout.LayoutParams(-2, dp(56)));
        root.addView(top, new LinearLayout.LayoutParams(-1, -2));

        root.addView(new Space(this), new LinearLayout.LayoutParams(1, 0, 1));
        root.addView(new Ui.Logo(this), new LinearLayout.LayoutParams(-1, -2));
        TextView tagline = Ui.text(this, T.s("Une photo sort. Qui va avoir honte ?", "A photo comes up. Who will be ashamed?"), 18);
        tagline.setGravity(Gravity.CENTER);
        tagline.setPadding(0, dp(4), 0, dp(14));
        root.addView(tagline);
        int width = getResources().getDisplayMetrics().widthPixels;
        int height = getResources().getDisplayMetrics().heightPixels;
        int size = (int) Math.min(width * 0.82f, height * 0.34f);
        Wheel wheel = new Wheel(this);
        wheel.setEvents(new Wheel.Events() {
            @Override
            public void click(float strength) {
                game.effects().click(strength);
            }

            @Override
            public void stopped() {
                game.effects().wheelStopped();
            }
        });
        root.addView(wheel, new LinearLayout.LayoutParams(size, size + dp(16)));
        Ui.pop(wheel, 0);
        root.addView(new Space(this), new LinearLayout.LayoutParams(1, dp(18)));
        if (update != null) {
            TextView notice = Ui.text(this, T.s("Installer la version " + update.optString("name"), "Install version " + update.optString("name")), 18);
            notice.setGravity(Gravity.CENTER);
            notice.setMinHeight(dp(48));
            notice.setPadding(dp(16), dp(6), dp(16), dp(8));
            Ui.sticker(notice, Ui.GREEN, 14, 0);
            notice.setOnClickListener(v -> showUpdate());
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.bottomMargin = dp(10);
            root.addView(notice, params);
        }
        if (game.savedCode() != null) {
            Button resume = primaryButton(T.s("Reprendre ma partie", "Resume my game"));
            resume.setTextSize(22);
            resume.setOnClickListener(v -> {
                if (game.savedCode() == null) return;
                game.useAvatar(profile.avatar(), profile.imageFile());
                joinOnline(game.savedNickname(), game.savedCode(), null);
            });
            root.addView(resume);
        }
        Button create = new Ui.StickerButton(this, T.s("Créer une partie", "Create a game"), Ui.PINK);
        create.setTextSize(22);
        create.setOnClickListener(v -> showCreateGame(null, ""));
        root.addView(create);
        Button join = button(T.s("Rejoindre une partie", "Join a game"));
        join.setTextSize(22);
        join.setOnClickListener(v -> showJoinGame(""));
        root.addView(join);
        if (!History.groups().isEmpty()) {
            Button groups = quietButton(T.s("Mes groupes", "My groups"));
            groups.setOnClickListener(v -> showGroups());
            root.addView(groups);
        }
        OwnerGauge.attach(this, root);
        root.addView(new Space(this), new LinearLayout.LayoutParams(1, 0, 1));
        setScreen(root, Ui.YELLOW);
    }

    // ---- Creating and joining

    /** True when the nickname is there; otherwise the player is told. */
    private boolean hasNickname() {
        if (!nicknameField.getText().toString().trim().isEmpty()) return true;
        toast(T.s("Il manque ton pseudo.", "Your nickname is missing."));
        nicknameField.requestFocus();
        return false;
    }

    private void showCreateGame(String code, String roomName) {
        groupCode = code;
        root = baseLayout();
        root.addView(label(T.s("À toi de fixer les règles", "You make the rules"), 32));
        LinearLayout who = cardLayout();
        who.addView(label(T.s("Ton pseudo", "Your nickname"), 20));
        nicknameField = field(T.s("Le boss final", "The final boss"));
        who.addView(identityRow(nicknameField));
        root.addView(who);
        JSONObject values = Rules.saved();
        try {
            values.put("name", code == null ? "" : roomName);
        } catch (org.json.JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        Rules form = new Rules(this, true);
        form.addTo(root, values);

        root.addView(label(T.s("Et maintenant, tes photos", "And now, your photos"), 24));
        addPickButtons(() -> {
            if (!hasNickname()) return false;
            newRules = form.read();
            mediaCount = newRules.optInt("media_count");
            poolCount = newRules.optInt("pool_count");
            readKinds(newRules);
            return true;
        });
        addBack(root, this::showHome);
        setScreen(root, Ui.BLUE);
    }

    private void readKinds(JSONObject rules) {
        videosAllowed = rules.optBoolean("videos");
        photosAllowed = rules.optBoolean("photos", true);
        hideCount = rules.optBoolean("hide_count");
        completing = false;
    }

    private interface Check {
        boolean ready();
    }

    private void addPickButtons(Check check) {
        Button random = primaryButton(T.s("Tirer au hasard (même pas peur)", "Pick at random (not scared)"));
        random.setOnClickListener(v -> {
            if (check.ready()) pick(true);
        });
        root.addView(random);
        Button choose = button(T.s("Choisir moi-même", "Choose myself"));
        choose.setOnClickListener(v -> {
            if (check.ready()) pick(false);
        });
        root.addView(choose);
    }

    private void showJoinGame(String code) {
        root = baseLayout();
        root.addView(label(T.s("On t'attendait !", "There you are!"), 34));
        LinearLayout card = cardLayout();
        card.addView(label(T.s("Ton pseudo", "Your nickname"), 20));
        nicknameField = field(T.s("Ton pseudo", "Your nickname"));
        card.addView(identityRow(nicknameField));
        card.addView(label(T.s("Le code de la partie", "The code of the game"), 20));
        codeField = field("ABC123");
        codeField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        codeField.setLetterSpacing(0.2f);
        codeField.setText(code);
        card.addView(codeField);
        card.addView(label(T.s("Demande-le à celui qui a créé la partie.", "Ask the person who created the game."), 15));
        root.addView(card);
        Button join = primaryButton(T.s("Rejoindre", "Join"));
        join.setOnClickListener(v -> {
            String wanted = codeField.getText().toString().trim().toUpperCase(Locale.US);
            if (!hasNickname()) return;
            if (wanted.isEmpty()) {
                toast(T.s("Il manque le code de la partie.", "The code of the game is missing."));
                return;
            }
            game.useAvatar(gameAvatar, profile.imageFile());
            joinOnline(nicknameField.getText().toString().trim(), wanted, null);
        });
        root.addView(join);
        addBack(root, this::showHome);
        setScreen(root, Ui.LILAC);
    }

    /** Rooms that always keep the same code. The first member who comes opens the room, the others join it. */
    private void showGroups() {
        root = baseLayout();
        root.addView(label(T.s("Mes groupes", "My groups"), 34));
        root.addView(label(T.s("Le salon d'un groupe garde toujours le même code. Le premier arrivé fixe les règles.",
                "The room of a group always keeps the same code. The first one there makes the rules."), 17));
        LinearLayout who = cardLayout();
        nicknameField = field(T.s("Ton pseudo", "Your nickname"));
        who.addView(identityRow(nicknameField));
        root.addView(who);
        for (History.Group group : History.groups()) {
            LinearLayout card = cardLayout();
            card.addView(label(group.name, 24));
            card.addView(label("Code " + group.code, 16));
            Button enter = primaryButton(T.s("Entrer dans le salon", "Enter the room"));
            enter.setOnClickListener(v -> {
                if (!hasNickname()) return;
                String nickname = nicknameField.getText().toString().trim();
                String avatar = gameAvatar;
                game.useAvatar(avatar, profile.imageFile());
                joinOnline(nickname, group.code, () -> {
                    showCreateGame(group.code, group.name);
                    nicknameField.setText(nickname);
                });
            });
            card.addView(enter);
            Button remove = quietButton(T.s("Oublier ce groupe", "Forget this group"));
            remove.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle(T.s("Oublier « " + group.name + " » ?", "Forget \"" + group.name + "\"?"))
                    .setMessage(T.s("Il disparaît seulement de ton téléphone.", "It only disappears from your phone."))
                    .setPositiveButton(T.s("Oublier", "Forget"), (dialog, which) -> {
                        History.removeGroup(group.code);
                        if (History.groups().isEmpty()) showHome(); else showGroups();
                    })
                    .setNegativeButton(T.s("Garder", "Keep"), null).show());
            card.addView(remove);
            root.addView(card);
        }
        addBack(root, this::showHome);
        setScreen(root, Ui.GREEN);
    }

    private void joinOnline(String nickname, String code, Runnable missing) {
        game.join(nickname, code, missing);
    }

    // ---- Choice of the photos

    /** The game exists and its rules are known: only the photos are missing. */
    void chooseMedia(JSONObject rules) {
        newRules = null;
        mediaCount = rules.optInt("media_count", 3);
        poolCount = rules.optInt("pool_count");
        readKinds(rules);
        selectedMedia.clear();
        showMediaChoice();
    }

    private boolean photosOk() {
        return photosAllowed || completing;
    }

    /** "15 photos", "6 vidéos"… */
    private String noun() {
        return Rules.noun(photosOk(), videosAllowed);
    }

    /** What the player may know about the draw. */
    private String mystery(boolean reserve) {
        if (hideCount) {
            return T.s("Un certain nombre seront choisies. Combien ? Mystère… ", "A certain number will be chosen. How many? Mystery… ")
                    + (reserve ? T.s("Même toi, tu ne sauras pas lesquelles. ", "Even you won't know which ones. ") : "")
                    + T.s("Le reste ne sera pas montré.", "The rest will not be shown.");
        }
        return reserve ? T.s("Seulement " + mediaCount + " seront jouées. Même toi, tu ne sauras pas lesquelles. Les autres ne servent qu'en secours, pour départager ou remplacer un fichier illisible.",
                "Only " + mediaCount + " will be played. Even you won't know which. The others are only spares, for a tiebreak or to replace an unreadable file.")
                : T.s("Le jeu en tirera " + mediaCount + " en secret, les autres restent sur ton téléphone. Tu pourras vérifier avant l'envoi.",
                        "The game will secretly draw " + mediaCount + ", the others stay on your phone. You can check before sending.");
    }


    private void showMediaChoice() {
        root = baseLayout();
        root.addView(label(T.s("Balance tes dossiers", "Spill your secrets"), 34));
        LinearLayout card = cardLayout();
        boolean surprise = poolCount > mediaCount;
        int shown = surprise ? poolCount : mediaCount;
        card.addView(label(shown + " " + noun() + (surprise ? T.s(" à proposer", " to offer") : ""), 28));
        card.addView(label(surprise ? mystery(false)
                : T.s("C'est ce que tu mets en jeu. Tu pourras vérifier avant l'envoi.", "This is what you put at stake. You can check before sending."), 16));
        if (videosAllowed) card.addView(label(T.s("Seules les 15 premières secondes de chaque vidéo sont envoyées.",
                "Only the first 15 seconds of each video are sent."), 16));
        root.addView(card);
        addPickButtons(() -> true);
        Button leave = quietButton(T.s("Quitter la partie", "Leave the game"));
        leave.setOnClickListener(v -> game.confirmLeave());
        root.addView(leave);
        setScreen(root, Ui.LILAC);
    }

    private void pick(boolean random) {
        pickAtRandom = random;
        List<String> wanted = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 33) {
            wanted.add("android.permission.READ_EXTERNAL_STORAGE");
        } else {
            if (photosOk()) wanted.add("android.permission.READ_MEDIA_IMAGES");
            if (videosAllowed) wanted.add("android.permission.READ_MEDIA_VIDEO");
        }
        requestPermissions(wanted.toArray(new String[0]), REQUEST_MEDIA_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != REQUEST_MEDIA_PERMISSION || results.length == 0) return;
        // Without the videos, the photos are enough to play.
        if (results[0] != 0) toast(T.s("L'accès à ta galerie est nécessaire pour jouer.", "Access to your gallery is needed to play."));
        else if (pickAtRandom) chooseRandomMedia();
        else launchPicker();
    }

    private void launchPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(!videosAllowed ? "image/*" : photosOk() ? "*/*" : "video/*");
        if (videosAllowed && photosOk()) intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, PICK_MEDIA);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (result != RESULT_OK || intent == null) return;
        if (request == PICK_AVATAR && intent.getData() != null) importAvatar(intent.getData());
        if (request != PICK_MEDIA) return;
        List<Uri> chosen = new ArrayList<>();
        if (intent.getClipData() != null) {
            for (int i = 0; i < intent.getClipData().getItemCount(); i++) chosen.add(intent.getClipData().getItemAt(i).getUri());
        } else if (intent.getData() != null) {
            chosen.add(intent.getData());
        }
        useChosenMedia(chosen);
    }

    private void useChosenMedia(List<Uri> chosen) {
        List<MediaItem> items = new ArrayList<>();
        int refused = 0;
        for (Uri uri : chosen) {
            String type = String.valueOf(getContentResolver().getType(uri)).toLowerCase(Locale.US);
            boolean video = type.startsWith("video/");
            if (video ? videosAllowed && duration(uri) <= Videos.MAX_SOURCE_MS && Videos.usable(this, uri) : photosOk() && type.startsWith("image/")) {
                items.add(new MediaItem(uri, video));
            } else {
                refused++;
            }
        }
        String detail = refused == 0 ? "" : T.s(" " + refused + " fichier(s) refusé(s) : vidéo de plus d'une minute, en 4K ou en HDR, ou fichier non accepté dans cette partie.",
                " " + refused + " file(s) refused: video longer than a minute, 4K or HDR, or not allowed in this game.");
        if (poolCount > 0 ? items.size() <= mediaCount || items.size() > MAX_POOL : items.size() != mediaCount) {
            toast((poolCount > 0 && hideCount
                    ? T.s("Choisis-en environ " + poolCount + ", et jamais plus de " + MAX_POOL + ".", "Choose about " + poolCount + ", and never more than " + MAX_POOL + ".")
                    : poolCount > 0
                    ? T.s("Choisis entre " + (mediaCount + 1) + " et " + MAX_POOL + " fichiers, idéalement " + poolCount + ". Le jeu en tirera " + mediaCount + ".",
                            "Choose between " + (mediaCount + 1) + " and " + MAX_POOL + " files, ideally " + poolCount + ". The game will draw " + mediaCount + ".")
                    : T.s("Il faut choisir exactement " + mediaCount + " " + noun() + ".", "You must choose exactly " + mediaCount + " " + noun() + ".")) + detail);
            return;
        }
        selectedMedia.clear();
        selectedMedia.addAll(items);
        showMediaConfirmation();
    }

    private long duration(Uri uri) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(this, uri);
            return Long.parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        } catch (Exception unreadable) {
            return Long.MAX_VALUE;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // Nothing left to close.
            }
        }
    }

    /** Limits the random draw according to the settings. */
    private static String randomFilter() {
        String filter = "1=1";
        int age = Settings.number(Settings.AGE, 0);
        if (age > 0) filter += " AND date_added >= " + (System.currentTimeMillis() / 1000 - (age == 1 ? 365 : 31) * 86400L);
        if (Settings.on(Settings.SKIP_SCREENSHOTS)) {
            filter += " AND _display_name NOT LIKE 'Screenshot%' AND _display_name NOT LIKE 'Capture d_%cran%' AND (bucket_display_name IS NULL"
                    + " OR (bucket_display_name NOT LIKE '%screenshot%' AND bucket_display_name NOT LIKE '%screen%record%'))";
        }
        return filter;
    }

    /** Whole gallery in a random order, the photos never played first. */
    private List<MediaItem> gallery(boolean video) {
        List<MediaItem> items = new ArrayList<>();
        boolean recent = Build.VERSION.SDK_INT >= 29;
        Uri source = video ? recent ? MediaStore.Video.Media.getContentUri("external") : MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : recent ? MediaStore.Images.Media.getContentUri("external") : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        String filter = randomFilter() + (video ? " AND duration BETWEEN 1 AND " + Videos.MAX_SOURCE_MS
                + " AND _size <= " + Videos.MAX_SOURCE_BYTES : "");
        try (Cursor cursor = getContentResolver().query(source, new String[]{"_id"}, filter, null, null)) {
            while (cursor != null && cursor.moveToNext()) items.add(new MediaItem(ContentUris.withAppendedId(source, cursor.getLong(0)), video));
        } catch (RuntimeException refused) {
            // No access to this kind of media.
        }
        Collections.shuffle(items);
        if (Settings.on(Settings.NO_REPEAT)) {
            Set<String> played = Settings.played();
            items.sort((a, b) -> Boolean.compare(played.contains(a.uri.toString()), played.contains(b.uri.toString())));
        }
        return items;
    }

    private void chooseRandomMedia() {
        int wanted = Math.max(mediaCount, poolCount);
        List<MediaItem> items = new ArrayList<>();
        if (videosAllowed && (!photosOk() || completing || !Settings.on(Settings.DATA_SAVER))) {
            int most = photosAllowed ? Math.max(1, wanted / 4) : wanted;
            for (MediaItem item : gallery(true)) {
                if (items.size() >= most) break;
                if (Videos.usable(this, item.uri)) items.add(item);
            }
        }
        if (photosOk()) {
            for (MediaItem item : gallery(false)) {
                if (items.size() >= wanted) break;
                items.add(item);
            }
        }
        // A small gallery offers what it has.
        if (items.size() < mediaCount) {
            if (photosOk()) toast(T.s("Pas assez de photos dans ta galerie.", "Not enough photos in your gallery."));
            else offerPhotos(items.size());
            return;
        }
        Collections.shuffle(items);
        selectedMedia.clear();
        selectedMedia.addAll(items);
        showMediaConfirmation();
    }

    /** A game of videos must not leave out the players who have none. */
    private void offerPhotos(int found) {
        new AlertDialog.Builder(this).setTitle(T.s("Tu manques de vidéos", "You are short of videos"))
                .setMessage((found == 0 ? T.s("Aucune vidéo utilisable dans ta galerie", "No video can be used in your gallery")
                        : found == 1 ? T.s("Une seule vidéo utilisable dans ta galerie", "Only one video can be used in your gallery")
                        : T.s("Seulement " + found + " vidéos utilisables dans ta galerie", "Only " + found + " videos can be used in your gallery"))
                        + T.s(" : une minute au plus, ni 4K ni HDR. Tu peux compléter avec des photos.",
                                ": one minute at most, no 4K or HDR. You can add photos to make up for it."))
                .setPositiveButton(T.s("Compléter avec des photos", "Add photos"), (dialog, which) -> {
                    completing = true;
                    pick(true);
                })
                .setNegativeButton(T.s("Annuler", "Cancel"), null).show();
    }

    private String selectionSummary() {
        int videos = 0;
        for (MediaItem item : selectedMedia) if (item.video) videos++;
        int photos = selectedMedia.size() - videos;
        String photoText = photos + (photos > 1 ? " photos" : " photo");
        String videoText = videos + (videos > 1 ? T.s(" vidéos", " videos") : T.s(" vidéo", " video"));
        return videos == 0 ? photoText : photos == 0 ? videoText : photoText + T.s(" et ", " and ") + videoText;
    }

    private void showMediaConfirmation() {
        root = baseLayout();
        marked.clear();
        slots.clear();
        root.addView(label(T.s("Alors, t'assumes ?", "So, no regrets?"), 34));
        summaryView = label("", 17);
        root.addView(summaryView);
        LinearLayout help = cardLayout();
        help.addView(label(T.s("Touche une image pour la voir en grand. 🎲 la remplace au hasard. Coche-en plusieurs pour les relancer ensemble.",
                "Tap a picture to see it full screen. 🎲 swaps it at random. Tick several to shuffle them together."), 16));
        root.addView(help);
        int columns = selectedMedia.size() > 4 ? 3 : 2;
        LinearLayout row = null;
        for (int i = 0; i < selectedMedia.size(); i++) {
            if (i % columns == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                root.addView(row);
            }
            FrameLayout slot = new FrameLayout(this);
            slot.setClipChildren(false);
            slots.add(slot);
            row.addView(slot, Ui.params(0, -2, 1, dp(5)));
            fillSlot(i, columns, i * 45);
        }
        for (int i = selectedMedia.size(); i % columns != 0; i++) row.addView(new Space(this), Ui.params(0, 1, 1, dp(5)));
        root.addView(new Space(this), new LinearLayout.LayoutParams(1, dp(10)));
        rerollButton = new Ui.StickerButton(this, "", Ui.BLUE);
        rerollButton.setOnClickListener(v -> reroll(new ArrayList<>(marked)));
        root.addView(rerollButton);
        Button send = primaryButton(T.s("J'assume, on envoie !", "No regrets, send!"));
        send.setOnClickListener(v -> confirmSending());
        root.addView(send);
        Button again = button(T.s("Tout relancer au hasard", "Shuffle everything"));
        again.setOnClickListener(v -> pick(true));
        root.addView(again);
        Button choose = button(T.s("Choisir moi-même", "Choose myself"));
        choose.setOnClickListener(v -> pick(false));
        root.addView(choose);
        Button leave = quietButton(newRules == null ? T.s("Quitter la partie", "Leave the game") : T.s("Tout annuler", "Cancel everything"));
        leave.setOnClickListener(v -> {
            if (newRules == null) game.confirmLeave(); else showHome();
        });
        root.addView(leave);
        refreshSelection();
        setScreen(root, Ui.PINK);
    }

    private void refreshSelection() {
        boolean surprise = selectedMedia.size() > mediaCount;
        summaryView.setText(selectionSummary() + (surprise ? T.s(" en réserve. ", " in reserve. ") + mystery(true)
                : T.s(". Toutes seront jouées.", ". All of them will be played.")));
        rerollButton.setVisibility(marked.isEmpty() ? View.GONE : View.VISIBLE);
        rerollButton.setText(T.s("🎲 Relancer la sélection (", "🎲 Shuffle the selection (") + marked.size() + ")");
    }

    /** Last look: once the game has started, a photo can no longer be taken back. */
    private void confirmSending() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), 0);
        boolean surprise = selectedMedia.size() > mediaCount;
        box.addView(label(selectionSummary() + (surprise ? T.s(" : n'importe laquelle peut sortir devant tout le monde.", ": any of them may come up in front of everyone.")
                : T.s(" : elles vont toutes sortir devant tout le monde.", ": they will all come up in front of everyone."))
                + T.s("\n\nUne fois envoyées, impossible d'en retirer une.", "\n\nOnce sent, none of them can be taken back."), 17));
        android.widget.CheckBox checked = new android.widget.CheckBox(this);
        checked.setText(T.s("J'ai tout regardé, rien de gênant", "I looked at everything, nothing embarrassing"));
        Ui.styleBody(checked, 17);
        checked.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
        checked.setMinHeight(dp(56));
        box.addView(checked);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(T.s("Dernière vérification", "Last check")).setView(box)
                .setPositiveButton(T.s("Envoyer", "Send"), (d, which) -> sendMedia())
                .setNegativeButton(T.s("Je revérifie", "Check again"), null).show();
        Button send = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        send.setEnabled(false);
        send.setAlpha(0.4f);
        checked.setOnCheckedChangeListener((view, on) -> {
            send.setEnabled(on);
            send.setAlpha(on ? 1 : 0.4f);
        });
    }

    /** Other items of the same kind, never offered in this selection. */
    private void reroll(List<Integer> positions) {
        Set<Uri> used = new java.util.HashSet<>();
        for (MediaItem item : selectedMedia) used.add(item.uri);
        java.util.Map<Boolean, java.util.Iterator<MediaItem>> sources = new java.util.HashMap<>();
        int missing = 0;
        int columns = selectedMedia.size() > 4 ? 3 : 2;
        int shown = 0;
        for (int position : positions) {
            boolean video = selectedMedia.get(position).video;
            java.util.Iterator<MediaItem> source = sources.computeIfAbsent(video, kind -> gallery(kind).iterator());
            MediaItem fresh = null;
            while (fresh == null && source.hasNext()) {
                MediaItem candidate = source.next();
                if (used.add(candidate.uri) && (!video || Videos.usable(this, candidate.uri))) fresh = candidate;
            }
            marked.remove(position);
            if (fresh == null) missing++;
            else selectedMedia.set(position, fresh);
            fillSlot(position, columns, fresh == null ? -1 : shown++ * 60);
        }
        if (missing > 0) toast(T.s("Plus rien d'autre à proposer dans ta galerie.", "Nothing else to offer in your gallery."));
        refreshSelection();
    }

    /** delay: before the small bounce; negative for none. */
    private void fillSlot(int index, int columns, int delay) {
        MediaItem item = selectedMedia.get(index);
        FrameLayout slot = slots.get(index);
        slot.removeAllViews();
        String name = (item.video ? T.s("Vidéo ", "Video ") : "Photo ") + (index + 1);
        int size = getResources().getDisplayMetrics().widthPixels / columns;
        LinearLayout polaroid = new LinearLayout(this);
        polaroid.setOrientation(LinearLayout.VERTICAL);
        polaroid.setPadding(dp(7), dp(7), dp(7), dp(3));
        polaroid.setRotation(new float[]{-2.5f, 1.8f, -1.2f, 2.6f}[index % 4]);
        polaroid.setBackground(new Ui.Sticker(marked.contains(index) ? Ui.BLUE : Color.WHITE, 6, 0));
        FrameLayout frame = new FrameLayout(this);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(Ui.INK);
        image.setContentDescription(name + T.s(", voir en grand", ", see full screen"));
        image.setOnClickListener(v -> showMediaPreview(item));
        frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        if (item.video) {
            TextView badge = Ui.title(this, T.s("Vidéo", "Video"), 14);
            Ui.sticker(badge, Ui.YELLOW, 10, 0);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            frame.addView(badge, new FrameLayout.LayoutParams(-2, -2));
        }
        polaroid.addView(frame, new LinearLayout.LayoutParams(-1, size - dp(24)));

        LinearLayout tools = new LinearLayout(this);
        TextView dice = Ui.text(this, "🎲", 20);
        dice.setGravity(Gravity.CENTER);
        dice.setContentDescription(T.s("Remplacer ", "Swap ") + name);
        dice.setOnClickListener(v -> reroll(Collections.singletonList(index)));
        tools.addView(dice, new LinearLayout.LayoutParams(0, dp(46), 1));
        android.widget.CheckBox mark = new android.widget.CheckBox(this);
        mark.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.INK));
        mark.setContentDescription(T.s("Sélectionner ", "Select ") + name);
        mark.setChecked(marked.contains(index));
        mark.setOnCheckedChangeListener((view, on) -> {
            if (on) marked.add(index); else marked.remove(index);
            polaroid.setBackground(new Ui.Sticker(on ? Ui.BLUE : Color.WHITE, 6, 0));
            refreshSelection();
        });
        tools.addView(mark, new LinearLayout.LayoutParams(dp(42), dp(46)));
        polaroid.addView(tools);
        slot.addView(polaroid, new FrameLayout.LayoutParams(-1, -2));
        if (delay >= 0) Ui.pop(polaroid, delay);
        new Thread(() -> {
            try {
                Bitmap bitmap = Build.VERSION.SDK_INT >= 29 ? getContentResolver().loadThumbnail(item.uri, new Size(size, size), null)
                        : item.video ? null : MediaStore.Images.Media.getBitmap(getContentResolver(), item.uri);
                runOnUiThread(() -> image.setImageBitmap(bitmap));
            } catch (Exception ignored) {
                // The frame stays dark.
            }
        }).start();
    }

    /** The order is the draw: the first ones are played, the next ones are spares. */
    private void sendMedia() {
        List<MediaItem> drawn = new ArrayList<>(selectedMedia);
        Collections.shuffle(drawn, new java.security.SecureRandom());
        if (newRules == null) {
            game.sendMedia(drawn, mediaCount);
            return;
        }
        game.useAvatar(gameAvatar, profile.imageFile());
        game.create(nicknameField.getText().toString().trim(), newRules, groupCode, drawn, mediaCount);
    }

    // ---- Profile

    private static int monsterIndex(String avatar) {
        return avatar.startsWith("monster:") ? Integer.parseInt(avatar.substring(8)) : 0;
    }

    private Ui.Avatar avatarView(String avatar) {
        Ui.Avatar view = new Ui.Avatar(this, monsterIndex(avatar));
        if (Profile.IMAGE.equals(avatar)) view.setPhoto(profile.image());
        return view;
    }

    static String randomNickname() {
        String[] who = {T.s("Patate", "Potato"), T.s("Poulpe", "Octopus"), "Ninja", T.s("Cornichon", "Pickle"),
            T.s("Licorne", "Unicorn"), "Panda", T.s("Moustache", "Moustache"), T.s("Raclette", "Waffle"), T.s("Flamant", "Flamingo"),
            T.s("Mamie", "Granny"), T.s("Pigeon", "Pigeon"), T.s("Chaussette", "Sock")};
        String[] how = {"turbo", T.s("cosmique", "of doom"), T.s("fantôme", "in space"), T.s("atomique", "atomic"), "express",
            T.s("en slip", "in pants"), T.s("suprême", "supreme"), "3000", T.s("magique", "magic"), T.s("du futur", "from 2099")};
        Random random = new Random();
        return who[random.nextInt(who.length)] + " " + how[random.nextInt(how.length)];
    }

    /** Nickname field with its avatar: from the profile, or a random monster that changes on tap. */
    private View identityRow(EditText nickname) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        gameAvatar = profile.exists() ? profile.avatar() : "monster:" + Ui.randomMonster();
        Ui.Avatar avatar = avatarView(gameAvatar);
        if (!profile.exists()) {
            avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            avatar.setContentDescription(T.s("Changer de monstre", "Change monster"));
            avatar.setOnClickListener(v -> {
                int next = (monsterIndex(gameAvatar) + 1 + new Random().nextInt(Ui.MONSTERS - 1)) % Ui.MONSTERS;
                gameAvatar = "monster:" + next;
                avatar.setMonster(next);
                Ui.pop(avatar, 0);
            });
        }
        row.addView(avatar, new LinearLayout.LayoutParams(dp(64), dp(64)));
        nickname.setText(profile.nickname());
        limitNickname(nickname);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(58), 1);
        params.setMargins(dp(10), dp(4), dp(8), dp(4));
        row.addView(nickname, params);
        row.addView(dice(nickname), new LinearLayout.LayoutParams(dp(52), dp(52)));
        return row;
    }

    private TextView dice(EditText nickname) {
        TextView dice = Ui.text(this, "🎲", 24);
        dice.setGravity(Gravity.CENTER);
        Ui.sticker(dice, Ui.YELLOW, 14, 0);
        dice.setContentDescription(T.s("Pseudo au hasard", "Random nickname"));
        dice.setOnClickListener(v -> nickname.setText(randomNickname()));
        return dice;
    }

    private static void limitNickname(EditText field) {
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
    }

    private void showProfile() {
        root = baseLayout();
        root.addView(label(T.s("Montre ta tête", "Show your face"), 34));
        draftAvatar = profile.exists() ? profile.avatar() : "monster:" + Ui.randomMonster();
        draftImage = null;

        LinearLayout card = cardLayout();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        profilePreview = avatarView(draftAvatar);
        card.addView(profilePreview, new LinearLayout.LayoutParams(dp(132), dp(132)));
        EditText nickname = field(T.s("Ton pseudo", "Your nickname"));
        nickname.setText(profile.nickname());
        limitNickname(nickname);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(0, dp(58), 1);
        wide.setMargins(0, dp(12), dp(8), dp(12));
        line.addView(nickname, wide);
        line.addView(dice(nickname), new LinearLayout.LayoutParams(dp(52), dp(52)));
        card.addView(line, new LinearLayout.LayoutParams(-1, -2));
        root.addView(card);

        LinearLayout choices = cardLayout();
        choices.addView(label(T.s("Choisis ton monstre", "Choose your monster"), 20));
        profileTiles.clear();
        LinearLayout row = null;
        for (int i = 0; i < Ui.MONSTERS; i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(this);
                choices.addView(row);
            }
            final int index = i;
            Ui.Avatar tile = new Ui.Avatar(this, i);
            int inset = dp(5);
            tile.setPadding(inset, inset, inset, inset);
            tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            tile.setContentDescription(T.s("Monstre ", "Monster ") + (i + 1));
            tile.setOnClickListener(v -> {
                draftAvatar = "monster:" + index;
                draftImage = null;
                profilePreview.setMonster(index);
                Ui.pop(profilePreview, 0);
                showSelectedMonster();
            });
            profileTiles.add(tile);
            row.addView(tile, Ui.params(0, dp(68), 1, dp(2)));
        }
        showSelectedMonster();
        Button importButton = button(T.s("Importer une image", "Import a picture"));
        importButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, PICK_AVATAR);
        });
        choices.addView(importButton);
        root.addView(choices);

        LinearLayout stats = cardLayout();
        stats.addView(label(T.s("Mes statistiques", "My statistics"), 20));
        stats.addView(label(History.describe(), 16));
        stats.addView(label(T.s("Elles restent sur ce téléphone.", "They stay on this phone."), 14));
        root.addView(stats);

        Button save = primaryButton(T.s("Enregistrer", "Save"));
        save.setOnClickListener(v -> {
            String name = nickname.getText().toString().trim();
            if (name.isEmpty()) {
                toast(T.s("Il manque ton pseudo.", "Your nickname is missing."));
                nickname.requestFocus();
                return;
            }
            try {
                profile.save(name, draftAvatar, draftImage);
                showHome();
            } catch (Exception error) {
                toast(T.s("Impossible d'enregistrer le profil.", "The profile could not be saved."));
            }
        });
        root.addView(save);
        addBack(root, this::showHome);
        if (profile.exists()) {
            Button delete = quietButton(T.s("Supprimer mon profil", "Delete my profile"));
            delete.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle(T.s("Supprimer ton profil ?", "Delete your profile?"))
                    .setMessage(T.s("Ton pseudo et ton avatar seront effacés de ce téléphone.", "Your nickname and avatar will be erased from this phone."))
                    .setPositiveButton(T.s("Supprimer", "Delete"), (dialog, which) -> {
                        profile.clear();
                        showHome();
                    })
                    .setNegativeButton(T.s("Garder", "Keep"), null)
                    .show());
            root.addView(delete);
        }
        setScreen(root, Ui.GREEN);
    }

    private void showSelectedMonster() {
        for (int i = 0; i < profileTiles.size(); i++) {
            boolean selected = draftAvatar.equals("monster:" + i);
            profileTiles.get(i).setSelected(selected);
            profileTiles.get(i).setBackground(selected ? new Ui.Sticker(Ui.FIELD, 14, 0) : null);
        }
    }

    private void importAvatar(Uri uri) {
        new Thread(() -> {
            File copy = null;
            try {
                copy = copyOf(uri, "avatar");
                Bitmap square = Photos.square(Photos.decode(copy, 1600), 512);
                runOnUiThread(() -> {
                    if (profilePreview == null) return;
                    draftAvatar = Profile.IMAGE;
                    draftImage = square;
                    profilePreview.setPhoto(square);
                    Ui.pop(profilePreview, 0);
                    showSelectedMonster();
                });
            } catch (Exception error) {
                runOnUiThread(() -> toast(T.s("Cette image est illisible.", "This picture cannot be read.")));
            } finally {
                if (copy != null) copy.delete();
            }
        }).start();
    }
}
