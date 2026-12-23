package org.francestudent.photoroulette;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Random;

/** Visual vocabulary of the game: sticker shapes, monsters, roulette wheel, timer and confetti. */
final class Ui {
    static final int INK = 0xFF1E1240;
    static final int LIGHT = 0xFFFFF9EC;
    static final int YELLOW = 0xFFFFD02E;
    static final int PINK = 0xFFFF76B1;
    static final int BLUE = 0xFF62C6FF;
    static final int GREEN = 0xFF55DF90;
    static final int ORANGE = 0xFFFF9152;
    static final int LILAC = 0xFFBBA1FF;
    static final int[] PLAYER_COLORS = {PINK, BLUE, YELLOW, GREEN, ORANGE, LILAC};

    /** Surfaces and texts change with the dark theme. Outlines, colours and monsters do not. */
    static int PAPER = LIGHT;
    static int FIELD = Color.WHITE;
    static int TEXT = INK;
    static int HINT = 0xFF756C8C;
    private static boolean darkTheme;

    private static float density = 1;
    private static Typeface display;
    private static Typeface body;

    private Ui() {
    }

    static void init(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        display = context.getResources().getFont(R.font.lilita_one);
        body = context.getResources().getFont(R.font.fredoka);
        darkTheme = Settings.on(Settings.DARK);
        PAPER = darkTheme ? 0xFF3B2C68 : LIGHT;
        FIELD = darkTheme ? 0xFF55438A : Color.WHITE;
        TEXT = darkTheme ? LIGHT : INK;
        HINT = darkTheme ? 0xFFBDB2DC : 0xFF756C8C;
    }

    static int dp(float value) {
        return (int) (value * density + 0.5f);
    }

    static int playerColor(int index) {
        return PLAYER_COLORS[index % PLAYER_COLORS.length];
    }

    static int background(int color) {
        return darkTheme ? mix(color, 0xFF150C30, 0.78f) : color;
    }

    /** Colour of a text written on this surface. */
    static int on(int surface) {
        return surface == PAPER || surface == FIELD ? TEXT : INK;
    }

    static void sticker(TextView view, int color, float radius, float edge) {
        view.setBackground(new Sticker(color, radius, edge));
        view.setTextColor(on(color));
    }

    /** Tells the players apart without any colour. */
    static String symbol(int index) {
        return new String[]{"●", "▲", "■", "◆", "★", "✚", "♥", "♣", "♠", "✦"}[index % 10];
    }

    private static int mix(int from, int to, float amount) {
        return Color.rgb(
                (int) (Color.red(from) + (Color.red(to) - Color.red(from)) * amount),
                (int) (Color.green(from) + (Color.green(to) - Color.green(from)) * amount),
                (int) (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * amount));
    }

    static void styleDisplay(TextView view, float size) {
        view.setTypeface(display);
        view.setTextSize(size * Settings.textScale());
        view.setTextColor(TEXT);
    }

    static void styleBody(TextView view, float size) {
        view.setTypeface(body);
        view.setFontVariationSettings("'wght' 500");
        view.setTextSize(size * Settings.textScale());
        view.setTextColor(TEXT);
    }

    static TextView title(Context context, String text, float size) {
        TextView view = new TextView(context);
        view.setText(text);
        styleDisplay(view, size);
        return view;
    }

    static TextView text(Context context, String text, float size) {
        TextView view = new TextView(context);
        view.setText(text);
        styleBody(view, size);
        return view;
    }

    static LinearLayout.LayoutParams params(int width, int height, float weight, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height, weight);
        params.setMargins(margin, margin, margin, margin);
        return params;
    }

    static boolean animated() {
        return ValueAnimator.areAnimatorsEnabled() && !Settings.on(Settings.CALM);
    }

    /** Small bounce used when something appears. */
    static void pop(View view, int delay) {
        if (Settings.on(Settings.CALM)) return;
        view.setScaleX(0.8f);
        view.setScaleY(0.8f);
        view.animate().scaleX(1).scaleY(1).setStartDelay(delay).setDuration(320)
                .setInterpolator(new OvershootInterpolator(2.5f)).start();
    }

    /** Rounded shape with a thick outline standing on a solid edge, like a toy button. */
    static final class Sticker extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF face = new RectF();
        private final int color;
        private final float radius;
        private final float edge;
        private final float stroke = dp(2.5f);
        private boolean pressed;

        Sticker(int color, float radius, float edge) {
            this.color = color;
            this.radius = dp(radius);
            this.edge = dp(edge);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float half = stroke / 2;
            face.set(b.left + half, b.top + half, b.right - half, b.bottom - half - edge);
            paint.setStyle(Paint.Style.FILL);
            if (edge > 0 && !pressed) {
                paint.setColor(INK);
                canvas.drawRoundRect(b.left, b.top + edge, b.right, b.bottom, radius + half, radius + half, paint);
            }
            paint.setColor(color);
            canvas.drawRoundRect(face, radius, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(INK);
            canvas.drawRoundRect(face, radius, radius, paint);
        }

        @Override
        public boolean isStateful() {
            return true;
        }

        @Override
        protected boolean onStateChange(int[] states) {
            boolean now = false;
            for (int state : states) now |= state == android.R.attr.state_pressed;
            if (now == pressed) return false;
            pressed = now;
            invalidateSelf();
            return true;
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** Game-show rays behind every screen. */
    static final class Sunburst extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int color;

        Sunburst(int color) {
            this.color = color;
            paint.setColor(mix(color, Color.WHITE, darkTheme ? 0.07f : 0.2f));
        }

        @Override
        public void draw(Canvas canvas) {
            canvas.drawColor(color);
            Rect b = getBounds();
            float x = b.exactCenterX();
            float y = b.top + b.height() * 0.32f;
            float reach = b.width() + b.height();
            path.reset();
            for (int i = 0; i < 12; i++) {
                double start = Math.toRadians(i * 30 + 4);
                double end = Math.toRadians(i * 30 + 19);
                path.moveTo(x, y);
                path.lineTo(x + (float) Math.cos(start) * reach, y + (float) Math.sin(start) * reach);
                path.lineTo(x + (float) Math.cos(end) * reach, y + (float) Math.sin(end) * reach);
                path.close();
            }
            canvas.drawPath(path, paint);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }

    static final class StickerButton extends Button {
        StickerButton(Context context, String text, int color) {
            super(context);
            setText(text);
            styleDisplay(this, 19);
            setAllCaps(false);
            setGravity(Gravity.CENTER);
            setStateListAnimator(null);
            setMinHeight(dp(62));
            setMinimumHeight(dp(62));
            setPadding(dp(16), dp(8), dp(16), dp(14));
            sticker(this, color, 20, 6);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.setMargins(0, dp(6), 0, dp(6));
            setLayoutParams(params);
        }

        @Override
        public void setPressed(boolean pressed) {
            super.setPressed(pressed);
            setTranslationY(pressed ? dp(6) : 0);
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setAlpha(enabled ? 1 : 0.55f);
        }
    }

    /** Clickable tile showing a monster and the nickname of a player. */
    static final class AnswerTile extends LinearLayout {
        private final TextView label;

        @Override
        public void setSelected(boolean selected) {
            super.setSelected(selected);
            setBackground(new Sticker(selected ? YELLOW : PAPER, 20, 6));
            label.setTextColor(on(selected ? YELLOW : PAPER));
        }

        AnswerTile(Context context, String name, Avatar avatar) {
            super(context);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(8), dp(6), dp(10), dp(12));
            setMinimumHeight(dp(68));
            setBackground(new Sticker(PAPER, 20, 6));
            setClickable(true);
            setFocusable(true);
            addView(avatar, new LayoutParams(dp(46), dp(46)));
            label = title(context, name, 18);
            label.setMaxLines(2);
            label.setPadding(dp(8), 0, 0, 0);
            addView(label, new LayoutParams(0, -2, 1));
        }

        @Override
        public void setPressed(boolean pressed) {
            super.setPressed(pressed);
            setTranslationY(pressed ? dp(6) : 0);
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setAlpha(enabled || isSelected() ? 1 : 0.45f);
        }
    }

    static final int MONSTERS = 32;
    /** From this one on, the monsters wear something. */
    private static final int DRESSED = 20;

    static int randomMonster() {
        return new Random().nextInt(MONSTERS);
    }

    /** The catalogue combines shapes, eyes, mouths and hair so that all monsters differ. */
    private static int monsterSeed(int index) {
        int shape = index % 4;
        int eyes = (index + index / 4) % 3;
        int mouth = (index / 2 + index / 5) % 4;
        int top = (index + index / 4) % 4;
        return shape + 4 * eyes + 12 * mouth + 48 * top + 192 * (index % 3);
    }

    /** One visible option among several, or a - / + counter for long lists. */
    static final class Choice extends LinearLayout {
        interface OnPick {
            void picked(int position);
        }

        private final String[] values;
        private final TextView[] pills;
        private TextView counter;
        private int selected;
        private OnPick listener;

        Choice(Context context, String[] values, boolean stepper) {
            super(context);
            this.values = values;
            this.pills = new TextView[stepper ? 0 : values.length];
            setBaselineAligned(false);
            setPadding(0, dp(2), 0, dp(12));
            if (stepper) {
                addStep(context, "−", T.s("Moins", "Less"), -1);
                counter = title(context, "", 34);
                counter.setGravity(Gravity.CENTER);
                addView(counter, new LayoutParams(0, dp(60), 1));
                addStep(context, "+", T.s("Plus", "More"), 1);
            }
            for (int i = 0; i < pills.length; i++) {
                final int position = i;
                TextView pill = text(context, values[i], 15);
                pill.setGravity(Gravity.CENTER);
                pill.setMinHeight(dp(52));
                pill.setPadding(dp(4), dp(6), dp(4), dp(6));
                pill.setOnClickListener(v -> setSelection(position));
                LayoutParams params = new LayoutParams(0, -1, 1);
                params.setMargins(i == 0 ? 0 : dp(3), 0, i == pills.length - 1 ? 0 : dp(3), 0);
                addView(pill, params);
                pills[i] = pill;
            }
            refresh();
        }

        private void addStep(Context context, String sign, String description, int delta) {
            StickerButton step = new StickerButton(context, sign, YELLOW);
            step.setContentDescription(description);
            step.setTextSize(28);
            step.setPadding(0, 0, 0, dp(6));
            step.setOnClickListener(v -> setSelection(selected + delta));
            addView(step, new LayoutParams(dp(68), dp(62)));
        }

        void setOnPick(OnPick listener) {
            this.listener = listener;
        }

        int getSelectedItemPosition() {
            return selected;
        }

        /** Nothing chosen, for shortcuts. */
        void clear() {
            selected = -1;
            refresh();
        }

        void setSelection(int position) {
            selected = Math.max(0, Math.min(values.length - 1, position));
            refresh();
            if (listener != null) listener.picked(selected);
        }

        private void refresh() {
            if (counter != null) counter.setText(values[selected]);
            for (int i = 0; i < pills.length; i++) {
                pills[i].setSelected(i == selected);
                sticker(pills[i], i == selected ? PINK : PAPER, 14, 0);
            }
        }
    }

    /** One of the monsters, or the picture of the player in a round frame. */
    static final class Avatar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint photoPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Path path = new Path();
        private int monster;
        private Bitmap photo;

        Avatar(Context context, int monster) {
            super(context);
            this.monster = monster % MONSTERS;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setMonster(int monster) {
            this.monster = monster % MONSTERS;
            photo = null;
            invalidate();
        }

        void setPhoto(Bitmap bitmap) {
            photo = bitmap;
            if (bitmap != null) photoPaint.setShader(new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float radius = Math.min(getWidth(), getHeight()) / 2f - getPaddingLeft();
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            if (photo == null) {
                monster(canvas, cx, cy, radius, playerColor(monster), monsterSeed(monster), paint, path);
                if (monster >= DRESSED) dress(canvas, cx, cy, radius, monster % 4, paint, path);
                return;
            }
            float inner = radius * 0.94f;
            Matrix matrix = new Matrix();
            matrix.setScale(inner * 2 / photo.getWidth(), inner * 2 / photo.getHeight());
            matrix.postTranslate(cx - inner, cy - inner);
            photoPaint.getShader().setLocalMatrix(matrix);
            canvas.drawCircle(cx, cy, inner, photoPaint);
            ink(paint);
            paint.setStrokeWidth(Math.max(dp(2), radius * 0.07f));
            canvas.drawCircle(cx, cy, inner - paint.getStrokeWidth() / 2, paint);
        }
    }

    static int seed(String name) {
        return (name.hashCode() * 0x9E3779B1) >>> 7;
    }

    /** Draws a monster whose shape, eyes, mouth and hair all come from the seed. */
    static void monster(Canvas canvas, float cx, float cy, float r, int color, int seed, Paint paint, Path path) {
        int shape = seed % 4;
        int eyes = seed / 4 % 3;
        int mouth = seed / 12 % 4;
        int top = seed / 48 % 4;
        float line = r * 0.09f;
        float bodyY = cy + r * 0.16f;
        float bodyR = r * 0.74f;
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(line);

        if (top == 0) {
            ink(paint);
            canvas.drawLine(cx, bodyY - bodyR, cx + r * 0.12f, cy - r * 0.78f, paint);
            disc(canvas, cx + r * 0.12f, cy - r * 0.8f, r * 0.13f, Color.WHITE, paint);
        } else if (top == 3) {
            ink(paint);
            for (int i = -1; i <= 1; i++) {
                canvas.drawLine(cx + i * r * 0.1f, bodyY - bodyR * 0.95f, cx + i * r * 0.28f, cy - r * 0.86f, paint);
            }
        } else {
            for (int side = -1; side <= 1; side += 2) {
                if (top == 1) {
                    path.reset();
                    path.moveTo(cx + side * r * 0.62f, cy - r * 0.18f);
                    path.lineTo(cx + side * r * 0.66f, cy - r * 0.9f);
                    path.lineTo(cx + side * r * 0.18f, cy - r * 0.5f);
                    path.close();
                    shape(canvas, path, color, paint);
                } else {
                    disc(canvas, cx + side * r * 0.52f, cy - r * 0.48f, r * 0.26f, color, paint);
                }
            }
        }

        path.reset();
        if (shape == 1) {
            path.addRoundRect(cx - bodyR, bodyY - bodyR, cx + bodyR, bodyY + bodyR * 0.98f,
                    bodyR * 0.55f, bodyR * 0.55f, Path.Direction.CW);
        } else {
            for (int angle = 0; angle < 360; angle += 5) {
                double a = Math.toRadians(angle);
                double bump = shape == 2 ? 1 + 0.06 * Math.cos(9 * a) : 1;
                float x = cx + (float) (Math.cos(a) * bodyR * bump * (shape == 3 ? 1.08 : 1));
                float y = bodyY + (float) (Math.sin(a) * bodyR * bump * (shape == 3 ? 0.9 : 1));
                if (angle == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            path.close();
        }
        shape(canvas, path, color, paint);

        float eyeY = bodyY - r * 0.2f;
        float look = (seed / 192 % 3 - 1) * 0.3f;
        if (eyes == 1) {
            eye(canvas, cx, eyeY, r * 0.31f, look, paint);
        } else {
            float size = eyes == 0 ? r * 0.21f : r * 0.16f;
            eye(canvas, cx - r * 0.29f, eyeY, size, look, paint);
            eye(canvas, cx + r * 0.29f, eyeY, eyes == 0 ? size * 1.2f : size, look, paint);
            if (eyes == 2) eye(canvas, cx, eyeY - r * 0.18f, size, look, paint);
        }

        float mouthY = bodyY + r * 0.24f;
        if (mouth == 1) {
            path.reset();
            path.addArc(cx - r * 0.34f, mouthY - r * 0.3f, cx + r * 0.34f, mouthY + r * 0.32f, 0, 180);
            path.close();
            shape(canvas, path, INK, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            canvas.drawRect(cx - r * 0.22f, mouthY, cx - r * 0.03f, mouthY + r * 0.12f, paint);
            canvas.drawRect(cx + r * 0.03f, mouthY, cx + r * 0.22f, mouthY + r * 0.12f, paint);
        } else if (mouth == 3) {
            disc(canvas, cx, mouthY + r * 0.1f, r * 0.12f, INK, paint);
        } else {
            if (mouth == 2) {
                path.reset();
                path.addRoundRect(cx, mouthY + r * 0.08f, cx + r * 0.24f, mouthY + r * 0.4f,
                        r * 0.12f, r * 0.12f, Path.Direction.CW);
                shape(canvas, path, 0xFFFF5470, paint);
            }
            ink(paint);
            canvas.drawArc(cx - r * 0.32f, mouthY - r * 0.22f, cx + r * 0.32f, mouthY + r * 0.18f, 10, 160, false, paint);
        }
    }

    /** 0: crown, 1: glasses, 2: party hat, 3: bow tie. */
    private static void dress(Canvas canvas, float cx, float cy, float r, int kind, Paint paint, Path path) {
        path.reset();
        paint.setStrokeWidth(r * 0.08f);
        float top = cy - r * 0.5f;
        if (kind == 0) {
            path.moveTo(cx - r * 0.42f, top + r * 0.06f);
            path.lineTo(cx - r * 0.48f, top - r * 0.38f);
            path.lineTo(cx - r * 0.2f, top - r * 0.16f);
            path.lineTo(cx, top - r * 0.46f);
            path.lineTo(cx + r * 0.2f, top - r * 0.16f);
            path.lineTo(cx + r * 0.48f, top - r * 0.38f);
            path.lineTo(cx + r * 0.42f, top + r * 0.06f);
            path.close();
            shape(canvas, path, YELLOW, paint);
        } else if (kind == 1) {
            float y = cy - r * 0.04f;
            for (int side = -1; side <= 1; side += 2) {
                path.addRoundRect(cx + side * r * 0.32f - r * 0.27f, y - r * 0.2f, cx + side * r * 0.32f + r * 0.27f, y + r * 0.2f,
                        r * 0.1f, r * 0.1f, Path.Direction.CW);
            }
            shape(canvas, path, INK, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            canvas.drawCircle(cx - r * 0.42f, y - r * 0.07f, r * 0.05f, paint);
            canvas.drawCircle(cx + r * 0.22f, y - r * 0.07f, r * 0.05f, paint);
        } else if (kind == 2) {
            path.moveTo(cx - r * 0.32f, top + r * 0.06f);
            path.lineTo(cx + r * 0.05f, top - r * 0.46f);
            path.lineTo(cx + r * 0.36f, top + r * 0.02f);
            path.close();
            shape(canvas, path, LILAC, paint);
            disc(canvas, cx + r * 0.05f, top - r * 0.4f, r * 0.1f, Color.WHITE, paint);
        } else {
            float y = cy + r * 0.82f;
            path.moveTo(cx, y);
            path.lineTo(cx - r * 0.36f, y - r * 0.18f);
            path.lineTo(cx - r * 0.36f, y + r * 0.16f);
            path.close();
            path.moveTo(cx, y);
            path.lineTo(cx + r * 0.36f, y - r * 0.18f);
            path.lineTo(cx + r * 0.36f, y + r * 0.16f);
            path.close();
            shape(canvas, path, 0xFFFF5470, paint);
            disc(canvas, cx, y, r * 0.09f, Color.WHITE, paint);
        }
    }

    private static void ink(Paint paint) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(INK);
    }

    private static void shape(Canvas canvas, Path path, int color, Paint paint) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(path, paint);
        ink(paint);
        canvas.drawPath(path, paint);
    }

    private static void disc(Canvas canvas, float x, float y, float r, int color, Paint paint) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawCircle(x, y, r, paint);
        ink(paint);
        canvas.drawCircle(x, y, r, paint);
    }

    private static void eye(Canvas canvas, float x, float y, float r, float look, Paint paint) {
        disc(canvas, x, y, r, Color.WHITE, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(INK);
        canvas.drawCircle(x + r * look, y + r * 0.1f, r * 0.5f, paint);
    }

    /** Game logo with thick cartoon lettering. */
    static final class Logo extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float size;

        Logo(Context context) {
            super(context);
            setContentDescription("Photo Roulette");
            paint.setTypeface(display);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            paint.setTextSize(100);
            size = Math.min(dp(84), 100 * width * 0.88f / paint.measureText("ROULETTE"));
            setMeasuredDimension(width, (int) (size * 2));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.rotate(-4, getWidth() / 2f, getHeight() / 2f);
            word(canvas, "PHOTO", size * 0.8f, size * 0.8f, Color.WHITE);
            word(canvas, "ROULETTE", size, size * 1.66f, PINK);
        }

        private void word(Canvas canvas, String word, float textSize, float y, int color) {
            float x = getWidth() / 2f;
            paint.setTextSize(textSize);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(size * 0.17f);
            paint.setColor(INK);
            canvas.drawText(word, x, y + size * 0.07f, paint);
            canvas.drawText(word, x, y, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawText(word, x, y, paint);
        }
    }

    /** Roulette full of monsters: turns slowly, and spins when tapped. */
    static final class Wheel extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int[] seeds = new int[6];
        private float angle = 12;
        private float speed = 10;
        private long last;

        Wheel(Context context) {
            super(context);
            setContentDescription(T.s("Roulette, touche pour la faire tourner", "Roulette, tap to spin it"));
            Random random = new Random();
            for (int i = 0; i < seeds.length; i++) seeds[i] = random.nextInt(1 << 20);
            setOnClickListener(v -> {
                speed = 700 + random.nextInt(500);
                invalidate();
            });
        }

        @Override
        protected void onDraw(Canvas canvas) {
            long now = SystemClock.uptimeMillis();
            float elapsed = last == 0 ? 0 : Math.min(50, now - last) / 1000f;
            last = now;
            angle = (angle + speed * elapsed) % 360;
            speed = 10 + (speed - 10) * (float) Math.exp(-elapsed * 1.1f);

            float cx = getWidth() / 2f;
            float pin = dp(16);
            float r = Math.min(getWidth(), getHeight() - pin) / 2f - dp(4);
            float cy = pin + r;
            float line = dp(3);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(INK);
            canvas.drawCircle(cx, cy + dp(6), r, paint);
            canvas.drawCircle(cx, cy, r, paint);

            canvas.save();
            canvas.rotate(angle, cx, cy);
            float inner = r - dp(18);
            for (int i = 0; i < 6; i++) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(PLAYER_COLORS[i]);
                canvas.drawArc(cx - inner, cy - inner, cx + inner, cy + inner, -120 + i * 60, 60, true, paint);
                ink(paint);
                paint.setStrokeWidth(line);
                canvas.drawArc(cx - inner, cy - inner, cx + inner, cy + inner, -120 + i * 60, 60, true, paint);
            }
            for (int i = 0; i < 6; i++) {
                canvas.save();
                canvas.rotate(i * 60, cx, cy);
                monster(canvas, cx, cy - inner * 0.65f, inner * 0.27f, PLAYER_COLORS[(i + 3) % 6], seeds[i], paint, path);
                canvas.restore();
            }
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 18; i++) {
                double a = Math.toRadians(i * 20);
                paint.setColor(i % 2 == 0 ? YELLOW : Color.WHITE);
                canvas.drawCircle(cx + (float) Math.cos(a) * (r - dp(9)), cy + (float) Math.sin(a) * (r - dp(9)), dp(3.5f), paint);
            }
            canvas.restore();

            paint.setStrokeWidth(line);
            disc(canvas, cx, cy, inner * 0.26f, Color.WHITE, paint);
            disc(canvas, cx, cy, inner * 0.17f, BLUE, paint);
            disc(canvas, cx, cy, inner * 0.08f, INK, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            canvas.drawCircle(cx + inner * 0.08f, cy - inner * 0.08f, inner * 0.035f, paint);

            path.reset();
            path.moveTo(cx - dp(16), dp(3));
            path.lineTo(cx + dp(16), dp(3));
            path.lineTo(cx, dp(38));
            path.close();
            paint.setStrokeWidth(line);
            shape(canvas, path, Color.WHITE, paint);

            if (animated()) postInvalidateOnAnimation();
        }
    }

    /** Countdown that empties smoothly and changes color near the end. */
    static final class TimerBar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private long deadline;
        private long total = 1;

        TimerBar(Context context) {
            super(context);
            setContentDescription(T.s("Temps restant", "Time left"));
        }

        void set(long deadline, long total) {
            this.deadline = deadline;
            this.total = Math.max(1, total);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            long remaining = Math.max(0, deadline - System.currentTimeMillis());
            float part = Math.min(1, remaining / (float) total);
            float half = dp(1.5f);
            float r = getHeight() / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(LIGHT);
            canvas.drawRoundRect(half, half, getWidth() - half, getHeight() - half, r, r, paint);
            clip.reset();
            clip.addRoundRect(half, half, getWidth() - half, getHeight() - half, r, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            paint.setColor(part > 0.5f ? GREEN : part > 0.25f ? YELLOW : ORANGE);
            canvas.drawRect(0, 0, getWidth() * part, getHeight(), paint);
            canvas.restore();
            ink(paint);
            paint.setStrokeWidth(half * 2);
            canvas.drawRoundRect(half, half, getWidth() - half, getHeight() - half, r, r, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(display);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(getHeight() * 0.58f);
            canvas.drawText((remaining + 999) / 1000 + " s", getWidth() / 2f, getHeight() * 0.71f, paint);
            if (remaining > 0) postInvalidateDelayed(animated() ? 33 : 250);
        }
    }

    /** Emoji sent by a player: rises, then fades. Drawn above the screen without catching touches. */
    static void fly(android.app.Activity activity, String emoji, String name) {
        TextView view = text(activity, emoji + " " + name, 20);
        sticker(view, YELLOW, 16, 0);
        view.setPadding(dp(12), dp(6), dp(14), dp(6));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        int width = activity.getResources().getDisplayMetrics().widthPixels;
        params.setMargins(dp(16) + new Random().nextInt(Math.max(1, width - dp(230))), 0, 0, dp(110));
        activity.addContentView(view, params);
        Runnable remove = () -> {
            if (view.getParent() != null) ((android.view.ViewGroup) view.getParent()).removeView(view);
        };
        if (animated()) view.animate().translationY(-dp(320)).alpha(0).setStartDelay(250).setDuration(1900).withEndAction(remove).start();
        else view.postDelayed(remove, 1800);
    }

    /** QR code on a light card, whatever the theme: phones read it better. */
    static final class Code extends View {
        private final boolean[][] modules;
        private final Paint paint = new Paint();

        Code(Context context, String text) {
            super(context);
            modules = Qr.encode(text);
            setContentDescription(T.s("QR code de l'invitation", "QR code of the invitation"));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.WHITE);
            paint.setColor(INK);
            int cell = Math.min(getWidth(), getHeight()) / (modules.length + 8);
            int left = (getWidth() - cell * modules.length) / 2;
            int top = (getHeight() - cell * modules.length) / 2;
            for (int y = 0; y < modules.length; y++) {
                for (int x = 0; x < modules.length; x++) {
                    if (modules[y][x]) canvas.drawRect(left + x * cell, top + y * cell, left + (x + 1) * cell, top + (y + 1) * cell, paint);
                }
            }
        }
    }

    /** Short burst of paper, drawn above the screen without catching touches. */
    static final class Confetti extends View {
        private static final int COUNT = 90;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[][] pieces = new float[COUNT][5];
        private final long start = SystemClock.uptimeMillis();

        Confetti(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            Random random = new Random();
            for (float[] piece : pieces) {
                piece[0] = random.nextFloat();
                piece[1] = random.nextFloat() * 0.6f;
                piece[2] = 0.45f + random.nextFloat() * 0.5f;
                piece[3] = random.nextFloat() * 360;
                piece[4] = dp(5 + random.nextInt(6));
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float time = (SystemClock.uptimeMillis() - start) / 1000f;
            if (time > 3.6f || !animated()) return;
            for (int i = 0; i < COUNT; i++) {
                float[] piece = pieces[i];
                float x = piece[0] * getWidth() + (float) Math.sin(time * 3 + i) * dp(14);
                float y = (piece[2] * time - piece[1]) * getHeight();
                paint.setColor(i % 7 == 0 ? Color.WHITE : PLAYER_COLORS[i % 6]);
                canvas.save();
                canvas.rotate(piece[3] + time * 220, x, y);
                canvas.drawRect(x - piece[4], y - piece[4] / 2, x + piece[4], y + piece[4] / 2, paint);
                canvas.restore();
            }
            postInvalidateOnAnimation();
        }
    }
}
