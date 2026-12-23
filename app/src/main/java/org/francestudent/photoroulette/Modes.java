package org.francestudent.photoroulette;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.widget.ImageView;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.Random;

/** Special rounds: names, explanations and effects on the photo. The points are computed by the server. */
final class Modes {
    /** The first group holds the original ones, the others are the spicy ones. */
    static final String[][] GROUPS = {
        {"blur", "zoom", "bw", "flash"},
        {"puzzle", "upside", "keyhole", "negative", "curtain"},
        {"sprint", "bomb", "patience", "first", "blink"},
        {"allin", "thief", "jackpot", "robin", "solo"},
        {"trap", "live", "crowd", "scapegoat", "masks"}};
    private static final List<String> ON_PHOTO = Arrays.asList("blur", "zoom", "bw", "flash", "puzzle", "upside", "keyhole",
            "negative", "curtain", "blink");
    private static final int COLUMNS = 4;
    private static final int ROWS = 5;
    private static final int STRIPS = 9;

    private Modes() {
    }

    static List<String> all() {
        List<String> result = new ArrayList<>();
        for (String[] group : GROUPS) result.addAll(Arrays.asList(group));
        return result;
    }

    static List<String> classic() {
        return Arrays.asList(GROUPS[0]);
    }

    static List<String> spicy() {
        List<String> result = all();
        result.removeAll(classic());
        return result;
    }

    /** True when the phone changes the photo itself. */
    static boolean onPhoto(String mode) {
        return ON_PHOTO.contains(mode);
    }

    static String groupName(int group) {
        switch (group) {
            case 0: return T.s("Les classiques", "The classics");
            case 1: return T.s("🌶️ Vue brouillée", "🌶️ Messed-up view");
            case 2: return T.s("🌶️ Sous pression", "🌶️ Under pressure");
            case 3: return T.s("🌶️ Points de folie", "🌶️ Crazy points");
            default: return T.s("🌶️ Coups bas", "🌶️ Low blows");
        }
    }

    static String name(String mode) {
        switch (mode) {
            case "blur": return T.s("Photo floue", "Blurry photo");
            case "zoom": return T.s("Photo zoomée", "Zoomed photo");
            case "bw": return T.s("Noir et blanc", "Black and white");
            case "flash": return T.s("2 secondes", "2 seconds");
            case "puzzle": return T.s("Puzzle", "Puzzle");
            case "upside": return T.s("Tête en bas", "Upside down");
            case "keyhole": return T.s("Trou de serrure", "Keyhole");
            case "negative": return T.s("Négatif", "Negative");
            case "curtain": return T.s("L'effeuillage", "Peekaboo");
            case "sprint": return T.s("Sprint", "Sprint");
            case "bomb": return T.s("La bombe", "The bomb");
            case "patience": return T.s("Sang-froid", "Cold blood");
            case "first": return T.s("Premier servi", "First come, first served");
            case "blink": return T.s("Clin d'œil", "Wink");
            case "allin": return T.s("Quitte ou double", "Double or nothing");
            case "thief": return T.s("Pickpocket", "Pickpocket");
            case "jackpot": return T.s("Jackpot", "Jackpot");
            case "robin": return T.s("Robin des Bois", "Robin Hood");
            case "solo": return T.s("Seul contre tous", "One against all");
            case "trap": return T.s("Le piège", "The trap");
            case "live": return T.s("Votes en direct", "Live votes");
            case "crowd": return T.s("Procès populaire", "Mob trial");
            case "scapegoat": return T.s("Bouc émissaire", "Scapegoat");
            case "masks": return T.s("Bal masqué", "Masked ball");
            default: return T.s("Manche spéciale", "Special round");
        }
    }

    static String detail(String mode) {
        switch (mode) {
            case "blur": return T.s("Elle devient nette petit à petit.", "It gets sharper little by little.");
            case "zoom": return T.s("On part de très près, puis ça recule.", "It starts very close, then moves back.");
            case "bw": return T.s("Les couleurs sont parties.", "The colours are gone.");
            case "flash": return T.s("Ouvre l'œil, elle disparaît aussitôt.", "Keep your eyes open, it vanishes at once.");
            case "puzzle": return T.s("La photo est en morceaux, dans le désordre.", "The photo is in pieces, in the wrong order.");
            case "upside": return T.s("Penche la tête, ou pas.", "Tilt your head, or don't.");
            case "keyhole": return T.s("Tu ne vois qu'un petit trou qui se balade.", "You only see through a small moving hole.");
            case "negative": return T.s("Toutes les couleurs sont inversées.", "Every colour is reversed.");
            case "curtain": return T.s("La photo se dévoile bande par bande.", "The photo is revealed strip by strip.");
            case "sprint": return T.s("5 secondes pour répondre, pas une de plus.", "5 seconds to answer, not one more.");
            case "bomb": return T.s("Le temps est caché. Réponds avant que ça explose : 100 points.", "The time is hidden. Answer before it blows up: 100 points.");
            case "patience": return T.s("Plus tu attends, plus tu marques. Trop tard, c'est zéro.", "The longer you wait, the more you score. Too late is zero.");
            case "first": return T.s("Seul le premier à trouver marque des points.", "Only the first one to find out scores.");
            case "blink": return T.s("La photo n'apparaît que par éclairs.", "The photo only shows up in flashes.");
            case "allin": return T.s("Juste : points doublés. Faux : 50 points en moins.", "Right: double points. Wrong: 50 points lost.");
            case "thief": return T.s("Trouve le coupable et vole-lui jusqu'à 30 points.", "Find the culprit and steal up to 30 points.");
            case "jackpot": return T.s("Les points sont multipliés par 1 à 5, au hasard.", "Points are multiplied by 1 to 5, at random.");
            case "robin": return T.s("Le dernier marque double, le premier la moitié.", "The last player scores double, the first one half.");
            case "solo": return T.s("200 points à partager entre ceux qui trouvent.", "200 points to share between those who find out.");
            case "trap": return T.s("Le coupable gagne 40 points par joueur trompé.", "The culprit wins 40 points per fooled player.");
            case "live": return T.s("Tout le monde voit qui tu accuses, tout de suite.", "Everyone sees who you blame, right away.");
            case "crowd": return T.s("La vérité ne compte pas : vote comme la majorité, 100 points.", "The truth does not matter: vote like the majority, 100 points.");
            case "scapegoat": return T.s("Le plus accusé perd 50 points, coupable ou pas.", "The most blamed player loses 50 points, guilty or not.");
            case "masks": return T.s("Les pseudos sont cachés, il ne reste que les têtes.", "Nicknames are hidden, only the faces remain.");
            default: return T.s("Mets l'appli à jour pour voir la règle.", "Update the app to see the rule.");
        }
    }

    /** What the special rule changed in the points of this player. */
    static String result(JSONObject extra) {
        String points = extra.optInt("points") > 0 ? "+" + extra.optInt("points") + " " : extra.optInt("points") + " ";
        int factor = extra.optInt("factor", 1);
        switch (extra.optString("kind")) {
            case "first": return T.s("Premier servi !", "First one there!");
            case "late": return T.s("Juste, mais trop tard", "Right, but too late");
            case "allin": return T.s("Quitte ou double : ×2", "Double or nothing: ×2");
            case "lost": return points + T.s("quitte ou double", "double or nothing");
            case "thief": return points + T.s("volés au coupable", "stolen from the culprit");
            case "robbed": return points + T.s("on t'a fait les poches", "your pockets were picked");
            case "jackpot": return factor > 1 ? "Jackpot : ×" + factor : T.s("Jackpot : ×1, pas de chance", "Jackpot: ×1, bad luck");
            case "poor": return T.s("Robin des Bois : ×2", "Robin Hood: ×2");
            case "rich": return T.s("Robin des Bois : moitié", "Robin Hood: half");
            case "solo": return factor > 1 ? T.s("200 points partagés à " + factor, "200 points shared by " + factor)
                        : T.s("Seul à trouver !", "The only one to find out!");
            case "trap": return points + T.s("ton piège a marché", "your trap worked");
            case "crowd": return points + T.s("avec la majorité", "with the majority");
            case "scapegoat": return points + T.s("bouc émissaire", "scapegoat");
            default: return points;
        }
    }

    // ---- Effects

    /** Pieces in a random order, the same one on every phone. */
    static Bitmap puzzle(Bitmap photo, int seed) {
        int width = photo.getWidth() / COLUMNS * COLUMNS;
        int height = photo.getHeight() / ROWS * ROWS;
        if (width == 0 || height == 0) return photo;
        List<Integer> order = order(COLUMNS * ROWS, seed);
        Bitmap result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        int w = width / COLUMNS;
        int h = height / ROWS;
        for (int i = 0; i < order.size(); i++) {
            int from = order.get(i);
            Rect source = new Rect(from % COLUMNS * w, from / COLUMNS * h, (from % COLUMNS + 1) * w, (from / COLUMNS + 1) * h);
            Rect target = new Rect(i % COLUMNS * w, i / COLUMNS * h, (i % COLUMNS + 1) * w, (i / COLUMNS + 1) * h);
            canvas.drawBitmap(photo, source, target, null);
        }
        return result;
    }

    private static List<Integer> order(int count, int seed) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < count; i++) order.add(i);
        Collections.shuffle(order, new Random(seed));
        return order;
    }

    static ColorMatrixColorFilter filter(String mode) {
        if ("negative".equals(mode)) {
            return new ColorMatrixColorFilter(new float[]{-1, 0, 0, 0, 255, 0, -1, 0, 0, 255, 0, 0, -1, 0, 255, 0, 0, 0, 1, 0});
        }
        ColorMatrix grey = new ColorMatrix();
        grey.setSaturation(0);
        return new ColorMatrixColorFilter(grey);
    }

    /** Photo seen through a hole or strip by strip. */
    static final class Photo extends ImageView {
        private final Path window = new Path();
        /** Where the photo is drawn: the black borders around it have nothing to reveal. */
        private final RectF shown = new RectF();
        private String mode = "";
        private List<Integer> strips;
        private int seed;
        /** Part of the round already spent, from 0 to 1. */
        private float spent;

        Photo(Context context) {
            super(context);
        }

        void setMode(String mode, int seed) {
            this.mode = mode;
            this.seed = seed;
            strips = order(STRIPS, seed);
        }

        void setSpent(float spent) {
            this.spent = spent;
            if ("keyhole".equals(mode) || "curtain".equals(mode)) invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!"keyhole".equals(mode) && !"curtain".equals(mode)) {
                super.onDraw(canvas);
                return;
            }
            if (getDrawable() == null) return;
            shown.set(0, 0, getDrawable().getIntrinsicWidth(), getDrawable().getIntrinsicHeight());
            getImageMatrix().mapRect(shown);
            float width = shown.width();
            float height = shown.height();
            window.reset();
            if ("keyhole".equals(mode)) {
                // A slow walk that never repeats exactly, with a hole that grows a little.
                double turn = seed % 628 / 100.0 + spent * 14;
                float x = shown.left + width * (0.5f + 0.3f * (float) Math.sin(turn));
                float y = shown.top + height * (0.5f + 0.32f * (float) Math.sin(turn * 1.37 + 1));
                window.addCircle(x, y, Math.min(getWidth(), getHeight()) * (0.17f + 0.13f * spent), Path.Direction.CW);
            } else {
                int open = Math.min(STRIPS, 1 + (int) (spent * (STRIPS + 1)));
                for (int strip : strips.subList(0, open)) {
                    window.addRect(shown.left + width * strip / STRIPS, shown.top, shown.left + width * (strip + 1) / STRIPS, shown.bottom, Path.Direction.CW);
                }
            }
            canvas.save();
            canvas.clipPath(window);
            super.onDraw(canvas);
            canvas.restore();
        }
    }
}
