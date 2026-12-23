package org.francestudent.photoroulette;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.MediaStore;
import android.util.Size;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int ACTION_MANUAL_PICK = 1;
    private static final int ACTION_RANDOM_PICK = 2;
    private static final int PICK_MEDIA = 42;
    private static final int PICK_AVATAR = 44;
    private static final int REQUEST_MEDIA_PERMISSION = 43;
    private static final int MAX_POOL = 60;
    private Ui.Choice countSpinner;
    private final Handler demoHandler;
    private long demoQuestionDeadline;
    private int demoQuestionIndex;
    private long demoQuestionStartedAt;
    private int demoResponseSeconds;
    private final DemoTicker demoTick;
    private TextView demoTimerView;
    private Ui.Choice modeSpinner;
    private Ui.Choice nextDelaySpinner;
    private Ui.Choice progressionSpinner;
    private Ui.Choice responseSpinner;
    private LinearLayout root;
    private CheckBox screenshotsCheckBox;
    private CheckBox poolCheckBox;
    private TextView selectionStatus;
    private EditText creatorNickname;
    private EditText joinNicknameField;
    private EditText joinCodeField;
    private String currentGameMode;
    private int currentMediaCount;
    /** Photos each player offers, or 0 when he chooses exactly those that are played. */
    private int currentPoolCount;
    private boolean joiningExistingGame;
    private boolean homeShown;
    private Dialog photoDialog;
    private Profile profile;
    /** Newer version announced by the server, or null. */
    private JSONObject update;
    private String gameAvatar = "monster:0";
    private String draftAvatar;
    private Bitmap draftImage;
    private Ui.Avatar profilePreview;
    private final ArrayList<Ui.Avatar> profileTiles = new ArrayList<>();
    private OnlineGame game;
    private final ArrayList<MediaItem> selectedMedia = new ArrayList<>();
    private final Set<String> manuallySelectedUris = new HashSet();
    private int pendingMediaAction = ACTION_MANUAL_PICK;
    private final ArrayList<String> demoPlayers = new ArrayList<>();
    private final ArrayList<Integer> demoScores = new ArrayList<>();

    static class MediaItem {
        /** Set once sent: ids on the server, encrypted key, and the visit it was sent during. */
        String path;
        String light;
        String key;
        int sentIn;
        final long durationMs;
        final Uri uri;
        final boolean video;

        MediaItem(Uri uri, boolean z, long j) {
            this.uri = uri;
            this.video = z;
            this.durationMs = j;
        }
    }



    public MainActivity() {
        Handler handler = new Handler();
        this.demoHandler = handler;
        this.demoTick = new DemoTicker(this, handler);
        this.demoResponseSeconds = 20;
    }

    private void addPreview(LinearLayout row, MediaItem item, int index, int columns) {
        int size = getResources().getDisplayMetrics().widthPixels / columns;
        FrameLayout polaroid = new FrameLayout(this);
        polaroid.setBackground(new Ui.Sticker(Color.WHITE, 6, 0));
        polaroid.setPadding(dp(7), dp(7), dp(7), dp(24));
        polaroid.setContentDescription((item.video ? "Vidéo " : "Photo ") + (index + 1) + ", voir en grand");
        polaroid.setOnClickListener(v -> showMediaPreview(item));
        polaroid.setRotation(new float[]{-2.5f, 1.8f, -1.2f, 2.6f}[index % 4]);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(Ui.INK);
        polaroid.addView(image, new FrameLayout.LayoutParams(-1, size - dp(24)));
        if (item.video) {
            TextView badge = Ui.title(this, "Vidéo " + (item.durationMs / 1000) + " s", 14);
            badge.setBackground(new Ui.Sticker(Ui.YELLOW, 10, 0));
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            polaroid.addView(badge, new FrameLayout.LayoutParams(-2, -2));
        }
        row.addView(polaroid, Ui.params(0, -2, 1, dp(5)));
        Ui.pop(polaroid, index * 45);
        new Thread(() -> {
            try {
                Bitmap bitmap = Build.VERSION.SDK_INT >= 29
                        ? getContentResolver().loadThumbnail(item.uri, new Size(size, size), null)
                        : MediaStore.Images.Media.getBitmap(getContentResolver(), item.uri);
                runOnUiThread(() -> image.setImageBitmap(bitmap));
            } catch (Exception ignored) {
            }
        }).start();
    }

    private void showMediaPreview(MediaItem mediaItem) {
        if (!mediaItem.video) {
            ZoomImage view = showPhoto(null);
            new Thread(() -> {
                java.io.File copy = null;
                try {
                    copy = java.io.File.createTempFile("preview", ".tmp", getCacheDir());
                    try (java.io.InputStream input = getContentResolver().openInputStream(mediaItem.uri);
                            java.io.OutputStream output = new java.io.FileOutputStream(copy)) {
                                GameServer.copy(input, output);
                            }
                    Bitmap bitmap = Photos.decode(copy, Photos.MAX_SIDE);
                    runOnUiThread(() -> view.setBitmap(bitmap));
                } catch (Exception error) {
                    runOnUiThread(() -> Toast.makeText(this, "Cette photo est illisible.", Toast.LENGTH_LONG).show());
                } finally {
                    if (copy != null) copy.delete();
                }
            }).start();
            return;
        }
        Dialog dialog = new Dialog(this);
        LinearLayout frame = new LinearLayout(this);
        frame.setOrientation(LinearLayout.VERTICAL);
        frame.setPadding(dp(12), dp(12), dp(12), dp(12));
        frame.setBackground(new Ui.Sticker(Color.WHITE, 10, 0));
        int height = (int) (getResources().getDisplayMetrics().heightPixels * 0.6f);
        VideoView video = new VideoView(this);
        video.setVideoURI(mediaItem.uri);
        video.setOnPreparedListener(player -> {
            player.setLooping(true);
            player.setVolume(0f, 0f);
        });
        video.setOnClickListener(v -> {
            if (video.isPlaying()) video.pause(); else video.start();
        });
        frame.addView(video, new LinearLayout.LayoutParams(-1, height));
        video.post(video::start);
        Button close = primaryButton("Fermer");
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

    /** Full screen photo, closed automatically when the game moves on. */
    ZoomImage showPhoto(Bitmap bitmap) {
        closePhoto();
        Dialog dialog = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        // A dialog has its own window: the screenshot rule of the game applies to it too.
        dialog.getWindow().addFlags(getWindow().getAttributes().flags
                & android.view.WindowManager.LayoutParams.FLAG_SECURE);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Ui.INK);
        ZoomImage image = new ZoomImage(this);
        image.setBitmap(bitmap);
        frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
        Button close = primaryButton("Fermer");
        close.setOnClickListener(v -> dialog.dismiss());
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(dp(150), -2,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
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

    private void answerDemo(int i) {
        this.demoHandler.removeCallbacks(this.demoTick);
        long jCurrentTimeMillis = System.currentTimeMillis() - this.demoQuestionStartedAt;
        int i2 = this.demoResponseSeconds;
        int iMax = Math.max(ACTION_MANUAL_PICK, (int) ((((((long) i2) * 1000) - jCurrentTimeMillis) * 100) / (((long) i2) * 1000)));
        boolean correct = i == ACTION_MANUAL_PICK;
        int points = correct ? iMax : 0;
        // Le joueur qui lance la démonstration représente l'utilisateur local.
        showDemoResult(correct ? 0 : i, points);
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

    private EditText field(String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        Ui.styleDisplay(field, 22);
        field.setHintTextColor(0xFF756C8C);
        field.setSingleLine(true);
        field.setPadding(dp(16), 0, dp(16), 0);
        field.setBackground(new Ui.Sticker(Color.WHITE, 16, 0));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(58));
        params.setMargins(0, dp(2), 0, dp(12));
        field.setLayoutParams(params);
        return field;
    }

    void celebrate() {
        addContentView(new Ui.Confetti(this), new FrameLayout.LayoutParams(-1, -1));
    }

    Button button(String str) {
        return new Ui.StickerButton(this, str, Ui.PAPER);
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

    private void chooseRandomMedia() {
        ArrayList<MediaItem> arrayList = new ArrayList();
        int i = 0;
        if (selectedMode() != ACTION_MANUAL_PICK) {
            arrayList.addAll(queryMedia(false));
        }
        if (selectedMode() != 0) {
            arrayList.addAll(queryMedia(true));
        }
        Collections.shuffle(arrayList);
        if (Settings.on(Settings.NO_REPEAT)) {
            Set<String> played = Settings.played();
            arrayList.sort((a, b) -> Boolean.compare(played.contains(a.uri.toString()), played.contains(b.uri.toString())));
        }
        ArrayList arrayList2 = new ArrayList();
        HashSet hashSet = new HashSet();
        int i2 = 0;
        int wantedPhotos = requiredPhotos() + Math.max(0, poolCount() - selectedCount());
        for (MediaItem mediaItem : arrayList) {
            if (!hashSet.contains(mediaItem.uri.toString()) && (!mediaItem.video || i < requiredVideos())) {
                if (mediaItem.video ? Videos.usable(this, mediaItem.uri) : i2 < wantedPhotos) {
                    arrayList2.add(mediaItem);
                    hashSet.add(mediaItem.uri.toString());
                    if (mediaItem.video) {
                        i += ACTION_MANUAL_PICK;
                    } else {
                        i2 += ACTION_MANUAL_PICK;
                    }
                    if (i == requiredVideos() && i2 == wantedPhotos) {
                        break;
                    }
                }
            }
        }
        // A small gallery offers what it has.
        if (arrayList2.size() < selectedCount()) {
            Toast.makeText(this, "Pas assez de médias compatibles trouvés dans la galerie.", ACTION_MANUAL_PICK).show();
            return;
        }
        this.selectedMedia.clear();
        this.selectedMedia.addAll(arrayList2);
        this.manuallySelectedUris.clear();
        showMediaConfirmation();
    }

    private void continueMediaAction() {
        if (this.pendingMediaAction == ACTION_RANDOM_PICK) {
            chooseRandomMedia();
        } else {
            launchPicker();
        }
    }

    int dp(int i) {
        return (int) ((i * getResources().getDisplayMetrics().density) + 0.5f);
    }

    private long getDuration(Uri uri) {
        MediaMetadataRetriever mediaMetadataRetriever = new MediaMetadataRetriever();
        long j = 0;
        try {
            mediaMetadataRetriever.setDataSource(this, uri);
            String strExtractMetadata = mediaMetadataRetriever.extractMetadata(9);
            if (strExtractMetadata != null) {
                j = Long.parseLong(strExtractMetadata);
            }
            return j;
        } catch (Exception e) {
            return 0L;
        } finally {
            try {
                mediaMetadataRetriever.release();
            } catch (Exception e2) {
            }
        }
    }

    TextView label(String str, int i) {
        TextView view = i >= 20 ? Ui.title(this, str, i) : Ui.text(this, str, i);
        view.setPadding(0, dp(4), 0, dp(4));
        return view;
    }

    private void launchPicker() {
        String str;
        Intent intent = new Intent("android.intent.action.OPEN_DOCUMENT");
        intent.addCategory("android.intent.category.OPENABLE");
        if (selectedMode() == 0) {
            str = "image/*";
        } else {
            str = selectedMode() == ACTION_MANUAL_PICK ? "video/*" : "*/*";
        }
        intent.setType(str);
        if ("*/*".equals(str)) {
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        }
        intent.putExtra("android.intent.extra.ALLOW_MULTIPLE", true);
        startActivityForResult(intent, PICK_MEDIA);
    }

    private String modeName() {
        if (selectedMode() == 0) {
            return "Photos uniquement";
        }
        return selectedMode() == ACTION_MANUAL_PICK ? "Vidéos uniquement" : "Photos + vidéos";
    }

    Button primaryButton(String str) {
        return new Ui.StickerButton(this, str, Ui.YELLOW);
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

    private ArrayList<MediaItem> queryMedia(boolean z) {
        Uri contentUri;
        String[] strArr;
        ArrayList<MediaItem> arrayList = new ArrayList<>();
        int i = Build.VERSION.SDK_INT;
        if (z) {
            contentUri = i >= 29 ? MediaStore.Video.Media.getContentUri("external") : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            strArr = new String[]{"_id", "duration"};
        } else {
            contentUri = i >= 29 ? MediaStore.Images.Media.getContentUri("external") : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            strArr = new String[]{"_id"};
        }
        try {
            Cursor cursorQuery = getContentResolver().query(contentUri, strArr,
                    randomFilter() + (z ? " AND _size <= " + Videos.MAX_BYTES : ""), null, null);
            if (cursorQuery == null) {
                if (cursorQuery != null) {
                    cursorQuery.close();
                }
                return arrayList;
            }
            try {
                int columnIndexOrThrow = cursorQuery.getColumnIndexOrThrow("_id");
                int columnIndex = z ? cursorQuery.getColumnIndex("duration") : -1;
                while (cursorQuery.moveToNext()) {
                    long j = cursorQuery.getLong(columnIndexOrThrow);
                    long j2 = columnIndex >= 0 ? cursorQuery.getLong(columnIndex) : 0L;
                    if (!z || (j2 > 0 && j2 <= 30000)) {
                        arrayList.add(new MediaItem(ContentUris.withAppendedId(contentUri, j), z, j2));
                    }
                }
                if (cursorQuery != null) {
                    cursorQuery.close();
                }
                return arrayList;
            } catch (Throwable th) {
                if (cursorQuery != null) {
                    try {
                        cursorQuery.close();
                    } catch (Throwable th2) {
                        th.addSuppressed(th2);
                    }
                }
                throw th;
            }
        } catch (Exception e) {
        }
        return arrayList;
    }

    private MediaItem readMedia(Uri uri) {
        String type = getContentResolver().getType(uri);
        boolean z = type != null && type.toLowerCase(Locale.US).startsWith("video/");
        long duration = z ? getDuration(uri) : 0L;
        try {
            getContentResolver().takePersistableUriPermission(uri, ACTION_MANUAL_PICK);
        } catch (Exception e) {
        }
        return new MediaItem(uri, z, duration);
    }

    private void requestMediaAccessAndContinue() {
        if (Build.VERSION.SDK_INT < 33) {
            if (checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE") != 0) {
                requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE"}, REQUEST_MEDIA_PERMISSION);
                return;
            } else {
                continueMediaAction();
                return;
            }
        }
        ArrayList arrayList = new ArrayList();
        if (selectedMode() != ACTION_MANUAL_PICK) {
            arrayList.add("android.permission.READ_MEDIA_IMAGES");
        }
        if (selectedMode() != 0) {
            arrayList.add("android.permission.READ_MEDIA_VIDEO");
        }
        requestPermissions((String[]) arrayList.toArray(new String[0]), REQUEST_MEDIA_PERMISSION);
    }

    private int requiredPhotos() {
        if (selectedMode() == 0) {
            return selectedCount();
        }
        if (selectedMode() == ACTION_MANUAL_PICK) {
            return 0;
        }
        return selectedCount() - requiredVideos();
    }

    private int requiredVideos() {
        if (selectedMode() == 0) {
            return 0;
        }
        return selectedMode() == ACTION_MANUAL_PICK ? selectedCount() : selectedCount() / ACTION_RANDOM_PICK;
    }

    private TextView scoreboardText() {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < this.demoPlayers.size()) {
            int i2 = i + ACTION_MANUAL_PICK;
            sb.append(i2).append(". ").append(this.demoPlayers.get(i)).append(" — ").append(this.demoScores.get(i)).append(" points");
            if (i2 < this.demoPlayers.size()) {
                sb.append("\n");
            }
            i = i2;
        }
        return label(sb.toString(), 17);
    }

    private TextView secondaryLabel(String str, int i) {
        return label(str, i);
    }

    private int selectedCount() {
        if (this.countSpinner != null && this.countSpinner.getSelectedItem() != null) {
            return Integer.parseInt((String) this.countSpinner.getSelectedItem());
        }
        return currentMediaCount > 0 ? currentMediaCount : 3;
    }

    /** Photos to offer in the current game; 0 without a draw. Only for games with photos alone. */
    private int poolCount() {
        if (selectedMode() != 0) return 0;
        if (countSpinner == null) return currentPoolCount;
        return poolCheckBox.isChecked() ? Math.max(15, selectedCount() * 2) : 0;
    }

    /** What is really played: a secret draw when the player offered more photos than needed. */
    private ArrayList<MediaItem> drawMedia() {
        ArrayList<MediaItem> drawn = new ArrayList<>(selectedMedia);
        if (drawn.size() > selectedCount()) {
            Collections.shuffle(drawn, new java.security.SecureRandom());
            drawn.subList(selectedCount(), drawn.size()).clear();
        }
        return drawn;
    }

    private int selectedMode() {
        if (this.modeSpinner != null) return this.modeSpinner.getSelectedItemPosition();
        if ("videos".equals(currentGameMode)) return ACTION_MANUAL_PICK;
        if ("mixed".equals(currentGameMode)) return ACTION_RANDOM_PICK;
        return 0;
    }

    private String selectionSummary() {
        int videos = 0;
        for (MediaItem item : selectedMedia) if (item.video) videos++;
        int photos = selectedMedia.size() - videos;
        String photoText = photos + (photos > 1 ? " photos" : " photo");
        String videoText = videos + (videos > 1 ? " vidéos" : " vidéo");
        return videos == 0 ? photoText : photos == 0 ? videoText : photoText + " et " + videoText;
    }

    void setScreen(View view) {
        setScreen(view, Ui.BLUE);
    }

    void setScreen(View view, int color) {
        closePhoto();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackground(new Ui.Sunburst(color));
        scroll.addView(view);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(scroll);
        Window window = getWindow();
        window.setStatusBarColor(color);
        window.setNavigationBarColor(color);
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    @Override
    protected void onDestroy() {
        game.shutdown();
        super.onDestroy();
    }

    @Override
    protected void onStop() {
        super.onStop();
        game.flushUsage();
    }

    private void showCreateGame() {
        this.root = baseLayout();
        this.root.addView(label("À toi de fixer les règles", 32));

        LinearLayout who = cardLayout();
        who.addView(label("Ton pseudo", 20));
        this.creatorNickname = field("Le boss final");
        who.addView(identityRow(this.creatorNickname));
        this.root.addView(who);

        LinearLayout what = cardLayout();
        what.addView(label("Combien de photos par joueur ?", 20));
        // Photos only for now: videos would fill the free storage of the server.
        this.modeSpinner = null;
        this.currentGameMode = "photos";
        ArrayList<String> counts = new ArrayList<>();
        for (int i = 3; i <= 20; i++) counts.add(String.valueOf(i));
        this.countSpinner = new Ui.Choice(this, counts.toArray(new String[0]), true);
        this.countSpinner.setSelection(1);
        what.addView(this.countSpinner);
        this.poolCheckBox = new CheckBox(this);
        poolCheckBox.setText("Garder la surprise");
        Ui.styleBody(poolCheckBox, 18);
        poolCheckBox.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.INK));
        poolCheckBox.setMinHeight(dp(48));
        poolCheckBox.setChecked(true);
        what.addView(poolCheckBox);
        TextView poolDetail = label("", 15);
        what.addView(poolDetail);
        Runnable describePool = () -> poolDetail.setText(poolCount() > 0
                ? "Chacun propose " + poolCount() + " photos, le jeu en tire " + selectedCount() + " en secret."
                : "Chacun choisit exactement les " + selectedCount() + " photos jouées.");
        poolCheckBox.setOnCheckedChangeListener((box, checked) -> describePool.run());
        countSpinner.setOnPick(position -> describePool.run());
        describePool.run();
        this.root.addView(what);

        LinearLayout pace = cardLayout();
        pace.addView(label("Temps pour répondre", 20));
        this.responseSpinner = new Ui.Choice(this, new String[]{"10 s", "20 s", "30 s", "45 s", "60 s"}, false);
        pace.addView(this.responseSpinner);
        pace.addView(label("Pause entre deux manches", 20));
        this.nextDelaySpinner = new Ui.Choice(this, new String[]{"1 s", "3 s", "5 s", "10 s"}, false);
        pace.addView(this.nextDelaySpinner);
        pace.addView(label("Qui lance la suite ?", 20));
        this.progressionSpinner = new Ui.Choice(this, new String[]{"Tout seul", "Le chef", "Tout le monde"}, false);
        pace.addView(this.progressionSpinner);
        CheckBox checkBox = new CheckBox(this);
        this.screenshotsCheckBox = checkBox;
        checkBox.setText("Autoriser les captures d'écran");
        Ui.styleBody(checkBox, 16);
        checkBox.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.INK));
        checkBox.setMinHeight(dp(48));
        checkBox.setChecked(false);
        pace.addView(checkBox);
        this.root.addView(pace);
        if (Settings.on(Settings.REMEMBER_RULES)) {
            countSpinner.setSelection(Settings.number("rule_count", 1));
            responseSpinner.setSelection(Settings.number("rule_time", 0));
            nextDelaySpinner.setSelection(Settings.number("rule_delay", 0));
            progressionSpinner.setSelection(Settings.number("rule_next", 0));
            checkBox.setChecked(Settings.on("rule_screenshots"));
            poolCheckBox.setChecked(Settings.on(Settings.POOL));
        }

        this.root.addView(label("Et maintenant, tes médias", 24));
        Button random = primaryButton("Tirer au hasard (même pas peur)");
        random.setOnClickListener(this::m1x3e844194);
        this.root.addView(random);
        Button pick = button("Choisir moi-même");
        pick.setOnClickListener(this::m0x850cb3f5);
        this.root.addView(pick);
        Button back = quietButton("Retour");
        back.setOnClickListener(v -> showHome());
        this.root.addView(back);
        setScreen(this.root, Ui.BLUE);
    }

    private void showDemoFinalRanking() {
        this.demoHandler.removeCallbacks(this.demoTick);
        LinearLayout linearLayoutBaseLayout = baseLayout();
        this.root = linearLayoutBaseLayout;
        linearLayoutBaseLayout.addView(label("Classement final", 29));
        this.root.addView(label("Score total", 18));
        this.root.addView(scoreboardText());

        Button button = button("Rejouer la démonstration");
        button.setOnClickListener(new MainActivity$$ExternalSyntheticLambda0(this));
        this.root.addView(button);
        Button button2 = button("Retour à l'accueil");
        button2.setOnClickListener(new MainActivity$$ExternalSyntheticLambda1(this));
        this.root.addView(button2);
        setScreen(this.root);
    }

    private void showDemoQuestion() {
        if (this.demoQuestionIndex >= Math.max(3, selectedCount())) {
            showDemoFinalRanking();
            return;
        }
        this.demoHandler.removeCallbacks(this.demoTick);
        LinearLayout linearLayoutBaseLayout = baseLayout();
        this.root = linearLayoutBaseLayout;
        linearLayoutBaseLayout.addView(label("Démonstration locale — manche " + (this.demoQuestionIndex + ACTION_MANUAL_PICK), 25));
        this.root.addView(label("Média de démonstration #" + (this.demoQuestionIndex + ACTION_MANUAL_PICK), 22));
        this.root.addView(label("À qui appartient ce média ?", 17));
        TextView textViewLabel = label("Temps restant : " + this.demoResponseSeconds + " s", 20);
        this.demoTimerView = textViewLabel;
        textViewLabel.setTextColor(Color.rgb(255, 210, 80));
        this.root.addView(this.demoTimerView);
        LinearLayout linearLayout = new LinearLayout(this);
        linearLayout.setOrientation(ACTION_MANUAL_PICK);
        for (int i = 0; i < this.demoPlayers.size(); i += ACTION_MANUAL_PICK) {
            final int playerIndex = i;
            Button button = button(this.demoPlayers.get(i));
            button.setOnClickListener(new View.OnClickListener() {
                @Override // android.view.View.OnClickListener
                public final void onClick(View view) {
                    MainActivity.this.m3xa98c853a(playerIndex, view);
                }
            });
            linearLayout.addView(button);
        }
        this.root.addView(linearLayout);
        TextView textViewLabel2 = label("La réponse est définitive. Le score dépend de la rapidité.", 14);
        textViewLabel2.setTextColor(Color.rgb(182, 194, 190));
        this.root.addView(textViewLabel2);
        setScreen(this.root);
        long jCurrentTimeMillis = System.currentTimeMillis();
        this.demoQuestionStartedAt = jCurrentTimeMillis;
        this.demoQuestionDeadline = jCurrentTimeMillis + (((long) this.demoResponseSeconds) * 1000);
        this.demoHandler.post(this.demoTick);
    }

    private void showDemoResult(int i, int i2) {
        if (i >= 0 && i2 > 0) {
            ArrayList<Integer> arrayList = this.demoScores;
            arrayList.set(i, Integer.valueOf(arrayList.get(i).intValue() + i2));
        }
        LinearLayout linearLayoutBaseLayout = baseLayout();
        this.root = linearLayoutBaseLayout;
        linearLayoutBaseLayout.addView(label("Résultat de la manche", 27));
        this.root.addView(label("La bonne réponse était : Camille", 20));
        if (i < 0) {
            this.root.addView(label("Temps de réponse dépassé", 17));
        } else if (i2 > 0) {
            this.root.addView(label("Bonne réponse : +" + i2 + " points", 18));
        } else {
            this.root.addView(label("Mauvaise réponse : +0 point", 18));
        }
        this.root.addView(label("Score actuel", 19));
        this.root.addView(scoreboardText(), new LinearLayout.LayoutParams(-1, -2));
        Button button = button("Manche suivante");
        button.setOnClickListener(new View.OnClickListener() {
            @Override // android.view.View.OnClickListener
            public final void onClick(View view) {
                MainActivity.this.m4x71b684e3(view);
            }
        });
        this.root.addView(button);
        setScreen(this.root);
    }

    /** Asked once per launch. Without an answer, the app simply says nothing. */
    private void checkUpdate() {
        new Thread(() -> {
            try {
                JSONObject latest = GameServer.request("GET", "/version", "none", null);
                int installed = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
                if (latest.optInt("code") <= installed) return;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    update = latest;
                    refreshHome();
                });
            } catch (Exception offline) {
                // Asked again at the next launch.
            }
        }).start();
    }

    private void showUpdate() {
        // The personal build has another signature: Android would refuse the public file.
        String url = OwnerGauge.PERSONAL || update.isNull("url") ? "" : update.optString("url");
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle("Version " + update.optString("name") + " disponible")
                .setMessage(url.isEmpty() ? "Demande le nouveau fichier à la personne qui t'a donné le jeu, puis installe-le par-dessus. Ton profil et tes réglages sont conservés."
                        : "Télécharge le fichier, puis installe-le par-dessus. Ton profil et tes réglages sont conservés.")
                .setNegativeButton("Plus tard", null);
        if (url.startsWith("https://")) {
            dialog.setPositiveButton("Télécharger", (d, which) -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (android.content.ActivityNotFoundException noBrowser) {
                    Toast.makeText(this, "Aucun navigateur trouvé.", Toast.LENGTH_LONG).show();
                }
            });
        }
        dialog.show();
    }

    void refreshHome() {
        if (homeShown) showHome();
    }

    void showHome() {
        this.joiningExistingGame = false;
        this.selectedMedia.clear();
        this.root = baseLayout();
        homeShown = true;
        this.root.setGravity(android.view.Gravity.CENTER_HORIZONTAL);

        LinearLayout corner = new LinearLayout(this);
        corner.setGravity(android.view.Gravity.CENTER_VERTICAL);
        corner.setPadding(dp(6), dp(4), dp(16), dp(8));
        corner.setBackground(new Ui.Sticker(Ui.PAPER, 26, 4));
        corner.setContentDescription("Mon profil");
        corner.setOnClickListener(v -> showProfile());
        corner.addView(avatarView(profile.avatar()), new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView name = Ui.title(this, profile.exists() ? profile.nickname() : "Mon profil", 17);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setMaxWidth(dp(130));
        name.setPadding(dp(8), 0, 0, 0);
        corner.addView(name);
        TextView settings = Ui.title(this, "Réglages", 17);
        settings.setGravity(android.view.Gravity.CENTER);
        settings.setPadding(dp(16), 0, dp(16), dp(4));
        settings.setBackground(new Ui.Sticker(Ui.PAPER, 26, 4));
        settings.setOnClickListener(v -> new SettingsScreen(this).show());
        LinearLayout top = new LinearLayout(this);
        top.setBaselineAligned(false);
        top.addView(settings, new LinearLayout.LayoutParams(-2, dp(56)));
        top.addView(new Space(this), new LinearLayout.LayoutParams(0, 1, 1));
        top.addView(corner, new LinearLayout.LayoutParams(-2, dp(56)));
        this.root.addView(top, new LinearLayout.LayoutParams(-1, -2));

        this.root.addView(new Space(this), new LinearLayout.LayoutParams(1, 0, 1));
        this.root.addView(new Ui.Logo(this), new LinearLayout.LayoutParams(-1, -2));
        TextView tagline = Ui.text(this, "Une photo sort. Qui va avoir honte ?", 18);
        tagline.setGravity(android.view.Gravity.CENTER);
        tagline.setPadding(0, dp(4), 0, dp(14));
        this.root.addView(tagline);
        int width = getResources().getDisplayMetrics().widthPixels;
        int height = getResources().getDisplayMetrics().heightPixels;
        int size = (int) Math.min(width * 0.82f, height * 0.37f);
        Ui.Wheel wheel = new Ui.Wheel(this);
        this.root.addView(wheel, new LinearLayout.LayoutParams(size, size + dp(16)));
        Ui.pop(wheel, 0);
        this.root.addView(new Space(this), new LinearLayout.LayoutParams(1, dp(18)));
        if (update != null) {
            TextView notice = Ui.text(this, "Version " + update.optString("name") + " disponible", 16);
            notice.setGravity(android.view.Gravity.CENTER);
            notice.setMinHeight(dp(48));
            notice.setPadding(dp(16), dp(6), dp(16), dp(8));
            notice.setBackground(new Ui.Sticker(Ui.GREEN, 14, 0));
            notice.setOnClickListener(v -> showUpdate());
            LinearLayout.LayoutParams noticeParams = new LinearLayout.LayoutParams(-2, -2);
            noticeParams.bottomMargin = dp(10);
            this.root.addView(notice, noticeParams);
        }
        if (game.savedCode() != null) {
            Button resume = primaryButton("Reprendre ma partie");
            resume.setTextSize(22);
            resume.setOnClickListener(v -> {
                if (game.savedCode() == null) return;
                game.useAvatar(profile.avatar(), profile.imageFile());
                joinOnline(game.savedNickname(), game.savedCode());
            });
            this.root.addView(resume);
        }
        Button create = new Ui.StickerButton(this, "Créer une partie", Ui.PINK);
        create.setTextSize(22);
        create.setOnClickListener(v -> showCreateGame());
        this.root.addView(create);
        Button join = button("Rejoindre une partie");
        join.setTextSize(22);
        join.setOnClickListener(v -> showJoinGame());
        this.root.addView(join);
        OwnerGauge.attach(this, game, this.root);
        this.root.addView(new Space(this), new LinearLayout.LayoutParams(1, 0, 1));
        setScreen(this.root, Ui.YELLOW);
    }

    private void showJoinGame() {
        this.root = baseLayout();
        this.root.addView(label("On t'attendait !", 34));
        LinearLayout card = cardLayout();
        card.addView(label("Ton pseudo", 20));
        this.joinNicknameField = field("Ton pseudo");
        card.addView(identityRow(this.joinNicknameField));
        card.addView(label("Le code de la partie", 20));
        this.joinCodeField = field("ABC123");
        this.joinCodeField.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        this.joinCodeField.setLetterSpacing(0.2f);
        card.addView(this.joinCodeField);
        card.addView(label("Demande-le à celui qui a créé la partie.", 15));
        this.root.addView(card);
        Button join = primaryButton("Rejoindre");
        join.setOnClickListener(this::m7x62dc5687);
        this.root.addView(join);
        Button back = quietButton("Retour");
        back.setOnClickListener(v -> showHome());
        this.root.addView(back);
        setScreen(this.root, Ui.LILAC);
    }

    private void showMediaConfirmation() {
        this.root = baseLayout();
        this.root.addView(label("Alors, t'assumes ?", 34));
        boolean surprise = selectedMedia.size() > selectedCount();
        this.selectionStatus = label(selectionSummary() + (surprise ? " proposées, seulement " + selectedCount()
                + " seront jouées. Même toi, tu ne sauras pas lesquelles. Les autres restent sur ton téléphone."
                : ". Touche pour voir en grand."), 17);
        this.root.addView(this.selectionStatus);
        int columns = selectedMedia.size() > 4 ? 3 : 2;
        LinearLayout row = null;
        for (int i = 0; i < selectedMedia.size(); i++) {
            if (i % columns == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                this.root.addView(row);
            }
            addPreview(row, selectedMedia.get(i), i, columns);
        }
        for (int i = selectedMedia.size(); i % columns != 0; i++) {
            row.addView(new Space(this), Ui.params(0, 1, 1, dp(5)));
        }
        this.root.addView(new Space(this), new LinearLayout.LayoutParams(1, dp(10)));
        Button send = primaryButton("J'assume, on envoie !");
        send.setOnClickListener(this::m9xb59b957d);
        this.root.addView(send);
        Button again = button("Relancer le hasard");
        again.setOnClickListener(this::m8xfc2407de);
        this.root.addView(again);
        Button pick = button("Choisir moi-même");
        pick.setOnClickListener(this::m10x6f13231c);
        this.root.addView(pick);
        TextView warning = label("Une fois envoyées, plus moyen de les changer.", 15);
        warning.setGravity(android.view.Gravity.CENTER);
        this.root.addView(warning);
        Button leave = quietButton(joiningExistingGame ? "Quitter la partie" : "Tout annuler");
        leave.setOnClickListener(v -> {
            if (joiningExistingGame) game.confirmLeave(); else showHome();
        });
        this.root.addView(leave);
        setScreen(this.root, Ui.PINK);
    }

    private int spinnerNumber(Ui.Choice spinner, int fallback) {
        if (spinner == null || spinner.getSelectedItem() == null) return fallback;
        return Integer.parseInt(((String) spinner.getSelectedItem()).split(" ")[0]);
    }

    private void createOnlineGame(ArrayList<MediaItem> drawn) {
        String nickname = creatorNickname.getText().toString().trim();
        int progressionIndex = progressionSpinner.getSelectedItemPosition();
        String progression = progressionIndex == 0 ? "automatic"
                : (progressionIndex == 1 ? "host_controlled" : "all_confirm");
        game.useAvatar(gameAvatar, profile.imageFile());
        Settings.set("rule_count", countSpinner.getSelectedItemPosition());
        Settings.set("rule_time", responseSpinner.getSelectedItemPosition());
        Settings.set("rule_delay", nextDelaySpinner.getSelectedItemPosition());
        Settings.set("rule_next", progressionSpinner.getSelectedItemPosition());
        Settings.set("rule_screenshots", screenshotsCheckBox.isChecked());
        Settings.set(Settings.POOL, poolCheckBox.isChecked());
        game.create(nickname, selectedCount(), poolCount(), spinnerNumber(responseSpinner, 20),
                spinnerNumber(nextDelaySpinner, 3), progression, screenshotsCheckBox.isChecked(), drawn);
    }

    private static int monsterIndex(String avatar) {
        return avatar.startsWith("monster:") ? Integer.parseInt(avatar.substring(8)) : 0;
    }

    private Ui.Avatar avatarView(String avatar) {
        Ui.Avatar view = new Ui.Avatar(this, monsterIndex(avatar));
        if (Profile.IMAGE.equals(avatar)) view.setPhoto(profile.image());
        return view;
    }

    /** Nickname field with its avatar: from the profile, or a random monster that changes on tap. */
    private View identityRow(EditText nickname) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        gameAvatar = profile.exists() ? profile.avatar() : "monster:" + Ui.randomMonster();
        Ui.Avatar avatar = avatarView(gameAvatar);
        if (!profile.exists()) {
            avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            avatar.setContentDescription("Changer de monstre");
            avatar.setOnClickListener(v -> {
                int next = (monsterIndex(gameAvatar) + 1 + new java.util.Random().nextInt(Ui.MONSTERS - 1)) % Ui.MONSTERS;
                gameAvatar = "monster:" + next;
                avatar.setMonster(next);
                Ui.pop(avatar, 0);
            });
        }
        row.addView(avatar, new LinearLayout.LayoutParams(dp(64), dp(64)));
        nickname.setText(profile.nickname());
        limitNickname(nickname);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(58), 1);
        params.setMargins(dp(10), dp(4), 0, dp(4));
        row.addView(nickname, params);
        return row;
    }

    private static void limitNickname(EditText field) {
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(24)});
    }

    private void showProfile() {
        this.root = baseLayout();
        this.root.addView(label("Montre ta tête", 34));
        draftAvatar = profile.exists() ? profile.avatar() : "monster:" + Ui.randomMonster();
        draftImage = null;

        LinearLayout card = cardLayout();
        card.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        profilePreview = avatarView(draftAvatar);
        card.addView(profilePreview, new LinearLayout.LayoutParams(dp(132), dp(132)));
        EditText nickname = field("Ton pseudo");
        nickname.setText(profile.nickname());
        limitNickname(nickname);
        nickname.setGravity(android.view.Gravity.CENTER);
        ((LinearLayout.LayoutParams) nickname.getLayoutParams()).topMargin = dp(12);
        card.addView(nickname);
        this.root.addView(card);

        LinearLayout choices = cardLayout();
        choices.addView(label("Choisis ton monstre", 20));
        profileTiles.clear();
        LinearLayout row = null;
        for (int i = 0; i < Ui.MONSTERS; i++) {
            if (i % 5 == 0) {
                row = new LinearLayout(this);
                choices.addView(row);
            }
            final int index = i;
            Ui.Avatar tile = new Ui.Avatar(this, i);
            int inset = dp(5);
            tile.setPadding(inset, inset, inset, inset);
            tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            tile.setContentDescription("Monstre " + (i + 1));
            tile.setOnClickListener(v -> {
                draftAvatar = "monster:" + index;
                draftImage = null;
                profilePreview.setMonster(index);
                Ui.pop(profilePreview, 0);
                showSelectedMonster();
            });
            profileTiles.add(tile);
            row.addView(tile, Ui.params(0, dp(60), 1, dp(2)));
        }
        showSelectedMonster();
        Button importButton = button("Importer une image");
        importButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, PICK_AVATAR);
        });
        choices.addView(importButton);
        this.root.addView(choices);

        Button save = primaryButton("Enregistrer");
        save.setOnClickListener(v -> {
            String name = nickname.getText().toString().trim();
            if (name.isEmpty()) {
                Toast.makeText(this, "Il manque ton pseudo.", Toast.LENGTH_SHORT).show();
                nickname.requestFocus();
                return;
            }
            try {
                profile.save(name, draftAvatar, draftImage);
                showHome();
            } catch (Exception error) {
                Toast.makeText(this, "Impossible d'enregistrer le profil.", Toast.LENGTH_LONG).show();
            }
        });
        this.root.addView(save);
        Button back = quietButton("Retour");
        back.setOnClickListener(v -> showHome());
        this.root.addView(back);
        if (profile.exists()) {
            Button delete = quietButton("Supprimer mon profil");
            delete.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Supprimer ton profil ?")
                    .setMessage("Ton pseudo et ton avatar seront effacés de ce téléphone.")
                    .setPositiveButton("Supprimer", (dialog, which) -> {
                        profile.clear();
                        showHome();
                    })
                    .setNegativeButton("Garder", null)
                    .show());
            this.root.addView(delete);
        }
        setScreen(this.root, Ui.GREEN);
    }

    private void showSelectedMonster() {
        for (int i = 0; i < profileTiles.size(); i++) {
            boolean selected = draftAvatar.equals("monster:" + i);
            profileTiles.get(i).setSelected(selected);
            profileTiles.get(i).setBackground(selected ? new Ui.Sticker(Color.WHITE, 14, 0) : null);
        }
    }

    private void importAvatar(Uri uri) {
        new Thread(() -> {
            java.io.File copy = null;
            try {
                copy = java.io.File.createTempFile("avatar", ".tmp", getCacheDir());
                try (java.io.InputStream input = getContentResolver().openInputStream(uri);
                        java.io.OutputStream output = new java.io.FileOutputStream(copy)) {
                            GameServer.copy(input, output);
                        }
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
                runOnUiThread(() -> Toast.makeText(this, "Cette image est illisible.", Toast.LENGTH_LONG).show());
            } finally {
                if (copy != null) copy.delete();
            }
        }).start();
    }

    private void showJoinMediaChoice() {
        this.root = baseLayout();
        this.root.addView(label("Balance tes dossiers", 34));
        int videos = requiredVideos();
        int photos = requiredPhotos();
        String wanted = videos == 0 ? photos + " photos" : photos == 0 ? videos + " vidéos" : photos + " photos et " + videos + " vidéos";
        LinearLayout card = cardLayout();
        boolean surprise = poolCount() > selectedCount();
        card.addView(label(surprise ? poolCount() + " photos à proposer" : wanted, 28));
        card.addView(label(surprise ? "Le jeu en tirera " + photos + " en secret, les autres restent sur ton téléphone. Tu pourras vérifier avant l'envoi."
                : "C'est ce que tu mets en jeu. Tu pourras vérifier avant l'envoi.", 16));
        this.root.addView(card);
        Button random = primaryButton("Tirer au hasard (même pas peur)");
        random.setOnClickListener(v -> {
            pendingMediaAction = ACTION_RANDOM_PICK;
            requestMediaAccessAndContinue();
        });
        this.root.addView(random);
        Button pick = button("Choisir moi-même");
        pick.setOnClickListener(v -> {
            pendingMediaAction = ACTION_MANUAL_PICK;
            requestMediaAccessAndContinue();
        });
        this.root.addView(pick);
        Button leave = quietButton("Quitter la partie");
        leave.setOnClickListener(v -> game.confirmLeave());
        this.root.addView(leave);
        setScreen(this.root, Ui.LILAC);
    }

    @Override
    public void onBackPressed() {
        if (game.inGame()) {
            game.confirmLeave();
        } else if (!homeShown) {
            showHome();
        } else {
            super.onBackPressed();
        }
    }

    private void showWaitingScreen() {
        LinearLayout linearLayoutBaseLayout = baseLayout();
        this.root = linearLayoutBaseLayout;
        linearLayoutBaseLayout.addView(label("En attente des autres joueurs", 26));
        this.root.addView(label("Ta sélection est validée définitivement.", 16));
        this.root.addView(label("Configuration : " + modeName() + ", " + selectedCount() + " média(s) par joueur.", 15));

        Button button = button("Lancer une démonstration locale");
        button.setOnClickListener(new MainActivity$$ExternalSyntheticLambda0(this));
        this.root.addView(button);
        Button button2 = button("Retour à l'accueil");
        button2.setOnClickListener(new MainActivity$$ExternalSyntheticLambda1(this));
        this.root.addView(button2);
        setScreen(this.root);
    }



    private void startDemo() {
        this.demoPlayers.clear();
        this.demoScores.clear();
        String localNickname = creatorNickname == null ? "Moi" : creatorNickname.getText().toString().trim();
        if (localNickname.isEmpty()) localNickname = "Moi";
        this.demoPlayers.add(localNickname);
        this.demoPlayers.add("Camille");
        this.demoPlayers.add("Sam");
        for (int i = 0; i < this.demoPlayers.size(); i += ACTION_MANUAL_PICK) {
            this.demoScores.add(0);
        }
        this.demoQuestionIndex = 0;
        Ui.Choice spinner = this.responseSpinner;
        this.demoResponseSeconds = spinner == null ? 20 : Integer.parseInt(((String) spinner.getSelectedItem()).split(" ")[0]);
        showDemoQuestion();
    }





    private boolean validType(MediaItem mediaItem) {
        if (selectedMode() == 0) {
            return !mediaItem.video;
        }
        if (selectedMode() == ACTION_MANUAL_PICK) {
            return mediaItem.video;
        }
        return true;
    }

    private void validateAndShowSelection(ArrayList<MediaItem> arrayList, boolean z) {
        StringBuilder sbAppend;
        String str;
        ArrayList arrayList2 = new ArrayList();
        int i = 0;
        int i2 = 0;
        for (MediaItem mediaItem : arrayList) {
            if (validType(mediaItem)) {
                if (!mediaItem.video || (mediaItem.durationMs > 0 && mediaItem.durationMs <= 30000
                        && Videos.usable(this, mediaItem.uri))) {
                            arrayList2.add(mediaItem);
                        } else {
                            i2 += ACTION_MANUAL_PICK;
                        }
            }
        }
        int iSelectedCount = selectedCount();
        if (poolCount() > 0) {
            if (arrayList2.size() <= iSelectedCount || arrayList2.size() > MAX_POOL) {
                Toast.makeText(this, "Choisis entre " + (iSelectedCount + 1) + " et " + MAX_POOL + " photos, idéalement "
                        + poolCount() + ". Le jeu en tirera " + iSelectedCount + ".", Toast.LENGTH_LONG).show();
                return;
            }
            selectedMedia.clear();
            selectedMedia.addAll(arrayList2);
            showMediaConfirmation();
            return;
        }
        if (arrayList2.size() != iSelectedCount) {
            str = i2 > 0 ? " " + i2 + " vidéo(s) refusée(s) : 30 secondes et 50 Mo maximum, format courant." : "";
            sbAppend = new StringBuilder().append("Il faut sélectionner exactement ").append(iSelectedCount).append(" média(s).");
        } else {
            Iterator it = arrayList2.iterator();
            while (it.hasNext()) {
                if (((MediaItem) it.next()).video) {
                    i += ACTION_MANUAL_PICK;
                }
            }
            int size = arrayList2.size() - i;
            if (i == requiredVideos() && size == requiredPhotos()) {
                this.selectedMedia.clear();
                this.selectedMedia.addAll(arrayList2);
                this.manuallySelectedUris.clear();
                if (z) {
                    Iterator it2 = arrayList2.iterator();
                    while (it2.hasNext()) {
                        this.manuallySelectedUris.add(((MediaItem) it2.next()).uri.toString());
                    }
                }
                showMediaConfirmation();
                return;
            }
            sbAppend = new StringBuilder().append("Sélection incorrecte : ").append(requiredPhotos()).append(" photo(s) et ").append(requiredVideos());
            str = " vidéo(s) sont nécessaires.";
        }
        Toast.makeText(this, sbAppend.append(str).toString(), ACTION_MANUAL_PICK).show();
    }

    private boolean validateGameSettings() {
        if (selectedMode() != ACTION_RANDOM_PICK || selectedCount() >= 4) {
            return true;
        }
        Toast.makeText(this, "Le mode Photos + vidéos nécessite au moins 4 médias.", ACTION_MANUAL_PICK).show();
        this.countSpinner.setSelection(ACTION_MANUAL_PICK);
        return false;
    }

    /* synthetic */ void m0x850cb3f5(View view) {
        if (creatorNickname == null || creatorNickname.getText().toString().trim().isEmpty()) {
            Toast.makeText(this, "Choisis un pseudo avant de continuer.", ACTION_MANUAL_PICK).show();
            if (creatorNickname != null) creatorNickname.requestFocus();
            return;
        }
        if (validateGameSettings()) {
            this.pendingMediaAction = ACTION_MANUAL_PICK;
            requestMediaAccessAndContinue();
        }
    }

    /* synthetic */ void m1x3e844194(View view) {
        if (creatorNickname == null || creatorNickname.getText().toString().trim().isEmpty()) {
            Toast.makeText(this, "Choisis un pseudo avant de continuer.", ACTION_MANUAL_PICK).show();
            if (creatorNickname != null) creatorNickname.requestFocus();
            return;
        }
        if (validateGameSettings()) {
            this.pendingMediaAction = ACTION_RANDOM_PICK;
            requestMediaAccessAndContinue();
        }
    }

    /* synthetic */ void m2xf7fbcf33(View view) {
        showHome();
    }

    /* synthetic */ void m3xa98c853a(int i, View view) {
        answerDemo(i);
    }

    /* synthetic */ void m4x71b684e3(View view) {
        this.demoQuestionIndex += ACTION_MANUAL_PICK;
        showDemoQuestion();
    }

    /* synthetic */ void m5lambda$showHome$0$orgfrancestudentphotorouletteMainActivity(View view) {
        showCreateGame();
    }

    /* synthetic */ void m6lambda$showHome$1$orgfrancestudentphotorouletteMainActivity(View view) {
        showJoinGame();
    }

    /* synthetic */ void m7x62dc5687(View view) {
        String nickname = joinNicknameField.getText().toString().trim();
        String code = joinCodeField.getText().toString().trim().toUpperCase(Locale.US);
        if (nickname.isEmpty() || code.isEmpty()) {
            Toast.makeText(this, "Renseigne ton pseudo et ton code de partie.", Toast.LENGTH_SHORT).show();
            return;
        }
        game.useAvatar(gameAvatar, profile.imageFile());
        joinOnline(nickname, code);
    }

    private void joinOnline(String nickname, String code) {
        game.join(nickname, code, this::chooseMedia);
    }

    /** The game exists and its rules are known: only the photos are missing. */
    void chooseMedia(String mode, int count, int poolCount) {
        joiningExistingGame = true;
        currentGameMode = mode;
        currentMediaCount = count;
        currentPoolCount = poolCount;
        modeSpinner = null;
        countSpinner = null;
        selectedMedia.clear();
        showJoinMediaChoice();
    }

    /* synthetic */ void m8xfc2407de(View view) {
        chooseRandomMedia();
    }

    /* synthetic */ void m9xb59b957d(View view) {
        ArrayList<MediaItem> drawn = drawMedia();
        Settings.addPlayed(drawn);
        if (joiningExistingGame) game.sendMedia(drawn);
        else createOnlineGame(drawn);
    }

    /* synthetic */ void m10x6f13231c(View view) {
        this.pendingMediaAction = ACTION_MANUAL_PICK;
        requestMediaAccessAndContinue();
    }

    /* synthetic */ void m11x85cc6dfe(View view) {
        startDemo();
    }

    @Override // android.app.Activity
    protected void onActivityResult(int i, int i2, Intent intent) {
        super.onActivityResult(i, i2, intent);
        if (i == PICK_AVATAR && i2 == RESULT_OK && intent != null && intent.getData() != null) importAvatar(intent.getData());
        if (i == PICK_MEDIA && i2 == -1 && intent != null) {
            ArrayList<MediaItem> arrayList = new ArrayList<>();
            if (intent.getClipData() != null) {
                for (int i3 = 0; i3 < intent.getClipData().getItemCount(); i3 += ACTION_MANUAL_PICK) {
                    arrayList.add(readMedia(intent.getClipData().getItemAt(i3).getUri()));
                }
            } else if (intent.getData() != null) {
                arrayList.add(readMedia(intent.getData()));
            }
            validateAndShowSelection(arrayList, true);
        }
    }

    @Override // android.app.Activity
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        Settings.init(this);
        Ui.init(this);
        profile = new Profile(this);
        game = new OnlineGame(this);
        showHome();
        checkUpdate();
    }

    boolean onDemoTick() {
        long jCurrentTimeMillis = this.demoQuestionDeadline - System.currentTimeMillis();
        if (jCurrentTimeMillis <= 0) {
            showDemoResult(-1, 0);
            return false;
        }
        TextView textView = this.demoTimerView;
        if (textView == null) {
            return true;
        }
        textView.setText("Temps restant : " + ((jCurrentTimeMillis + 999) / 1000) + " s");
        return true;
    }

    @Override // android.app.Activity
    public void onRequestPermissionsResult(int i, String[] strArr, int[] iArr) {
        super.onRequestPermissionsResult(i, strArr, iArr);
        if (i != REQUEST_MEDIA_PERMISSION) {
            return;
        }
        boolean z = iArr.length > 0;
        int length = iArr.length;
        for (int i2 = 0; i2 < length; i2 += ACTION_MANUAL_PICK) {
            z = z && iArr[i2] == 0;
        }
        if (z) {
            continueMediaAction();
        } else {
            Toast.makeText(this, "L'accès aux médias est nécessaire pour choisir des photos ou vidéos.", ACTION_MANUAL_PICK).show();
        }
    }
}
