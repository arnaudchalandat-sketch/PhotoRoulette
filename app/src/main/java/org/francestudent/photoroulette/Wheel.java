package org.francestudent.photoroulette;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Random;

/**
 * Roulette full of monsters. Each peg must bend the pointer to pass: it costs the wheel some speed, and the last
 * one may push it back.
 */
final class Wheel extends View {
    /** What the wheel tells the rest of the app. */
    interface Events {
        /** strength: from 0 to 1. */
        void click(float strength);

        void stopped();
    }

    private static final float STEP = 20;
    /** Position of a peg, in degrees past the pointer, when it touches it and when it slips away. */
    private static final float TOUCH = -3.5f;
    private static final float RELEASE = 5.5f;
    private static final float SPRING = 30;
    private static final float FRICTION = 10;
    private static final float DRAG = 0.12f;
    private static final float IDLE = 10;
    /** Time without any touch before the motor starts again. */
    private static final long REST_MS = 4000;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Paint smooth = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF place = new RectF();
    private final Bitmap[] monsters = new Bitmap[6];
    private Bitmap disc;
    private Bitmap hub;
    private final int[] seeds = new int[6];
    private final Random random = new Random();
    private Events events;
    private float angle = 12;
    /** Negative when a peg pushes the wheel back. */
    private float speed;
    private int direction = 1;
    /** True until the first touch: a small motor keeps it moving. */
    private boolean idle = true;
    private boolean spinning;
    private boolean held;
    private float motor = IDLE;
    private float heldAt;
    private float heldSpeed;
    private float travelled;
    private long heldTime;
    private float still;
    private float bend;
    private float bendSpeed;
    private int winner = -1;
    private long wonAt;
    private long last;

    Wheel(Context context) {
        super(context);
        setContentDescription(T.s("Roulette, touche pour la faire tourner", "Roulette, tap to spin it"));
        for (int i = 0; i < seeds.length; i++) seeds[i] = random.nextInt(1 << 20);
        setOnClickListener(v -> launch(480 + random.nextInt(300)));
    }

    void setEvents(Events events) {
        this.events = events;
    }

    /** Degrees per second, negative to turn the other way. */
    private void launch(float degrees) {
        idle = false;
        winner = -1;
        still = 0;
        direction = degrees < 0 ? -1 : 1;
        speed = Math.min(1100, Math.abs(degrees));
        spinning = Ui.animated();
        if (!spinning) {
            angle = random.nextInt(18) * STEP + 5;
            stop();
        }
        invalidate();
    }

    private void stop() {
        spinning = false;
        speed = 0;
        winner = Math.floorMod(Math.round(-angle / 60), 6);
        wonAt = SystemClock.uptimeMillis();
        if (events != null) events.stopped();
    }

    /** Nearest peg, from RELEASE - STEP (just gone) to RELEASE (about to slip). */
    private float peg() {
        float past = (direction * (angle + 90) - RELEASE) % STEP;
        return RELEASE + (past > 0 ? past - STEP : past);
    }

    private void click(float strength) {
        if (events != null && !idle) events.click(Math.min(1, strength));
    }

    private void turn(float seconds) {
        float peg = peg();
        float push = SPRING * Math.max(0, peg - TOUCH);
        float next = speed + (-Math.signum(speed) * FRICTION - speed * DRAG - push) * seconds;
        // Friction alone stops the wheel, it never starts it again.
        if (push <= FRICTION && next * speed <= 0) next = 0;
        speed = next;
        float move = speed * seconds;
        if (peg + move >= RELEASE) {
            click(0.35f + speed / 900);
        } else if (peg + move <= RELEASE - STEP) {
            // Pushed back against the previous peg.
            click(-speed / 200);
            speed *= -0.3f;
            move = 0;
        }
        angle += direction * move;
        still = Math.abs(speed) < 2 && push <= FRICTION ? still + seconds : 0;
        if (still > 0.12f) stop();
    }

    private void advance(float elapsed) {
        for (float left = elapsed; left > 0 && spinning; left -= 0.002f) turn(Math.min(0.002f, left));
        if (!idle && !spinning && !held && SystemClock.uptimeMillis() - wonAt > REST_MS) {
            idle = true;
            motor = 0;
        }
        if (idle) {
            // Gently up to its normal speed, in the direction of the last spin.
            motor = Math.min(IDLE, motor + 5 * elapsed);
            angle += direction * motor * elapsed;
        }
        angle %= 360;
        // The pointer follows the peg that pushes it, then springs back.
        float peg = peg();
        if (peg > TOUCH) {
            float radius = Math.min(getWidth(), getHeight() - Ui.dp(16)) / 2f - Ui.dp(13);
            float reach = Math.max(0, radius * (float) Math.toRadians(peg) + Ui.dp(10));
            bend = direction * (float) Math.toDegrees(Math.atan2(reach, Ui.dp(22)));
            bendSpeed = 0;
            return;
        }
        for (float left = elapsed; left > 0; left -= 0.002f) {
            float seconds = Math.min(0.002f, left);
            bendSpeed += (-2600 * bend - 16 * bendSpeed) * seconds;
            bend += bendSpeed * seconds;
        }
    }

    /** The wheel can be thrown with the finger. */
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX() - getWidth() / 2f;
        float y = event.getY() - (getHeight() + Ui.dp(16)) / 2f;
        float now = (float) Math.toDegrees(Math.atan2(y, x));
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (Math.hypot(x, y) > getWidth() / 2f) return false;
                getParent().requestDisallowInterceptTouchEvent(true);
                idle = false;
                held = true;
                spinning = false;
                winner = -1;
                speed = 0;
                heldAt = now;
                heldSpeed = 0;
                travelled = 0;
                heldTime = event.getEventTime();
                break;
            case MotionEvent.ACTION_MOVE:
                float moved = (now - heldAt + 540) % 360 - 180;
                long time = Math.max(1, event.getEventTime() - heldTime);
                heldAt = now;
                heldTime = event.getEventTime();
                travelled += Math.abs(moved);
                if (Math.abs(moved) > 0.2f) direction = moved < 0 ? -1 : 1;
                double before = Math.floor((direction * (angle + 90) - RELEASE) / STEP);
                angle += moved;
                if (Math.floor((direction * (angle + 90) - RELEASE) / STEP) != before) click(0.5f);
                heldSpeed += (moved * 1000 / time - heldSpeed) * 0.5f;
                break;
            case MotionEvent.ACTION_UP:
                held = false;
                // A finger that stopped before leaving throws nothing.
                if (travelled < 6) performClick();
                else launch(event.getEventTime() - heldTime > 120 ? direction : heldSpeed);
                break;
            case MotionEvent.ACTION_CANCEL:
                held = false;
                launch(direction);
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        // Drawn once: turning pictures costs almost nothing, drawing every line again does.
        float r = Math.min(width, height - Ui.dp(16)) / 2f - Ui.dp(4);
        if (r <= Ui.dp(20)) return;
        float inner = r - Ui.dp(18);
        float line = Ui.dp(3);
        int side = (int) Math.ceil(2 * r) + 4;
        disc = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(disc);
        float c = side / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.INK);
        canvas.drawCircle(c, c, r, paint);
        for (int i = 0; i < 6; i++) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.PLAYER_COLORS[i]);
            canvas.drawArc(c - inner, c - inner, c + inner, c + inner, -120 + i * 60, 60, true, paint);
            Ui.ink(paint);
            paint.setStrokeWidth(line);
            canvas.drawArc(c - inner, c - inner, c + inner, c + inner, -120 + i * 60, 60, true, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 18; i++) {
            double a = Math.toRadians(i * STEP);
            paint.setColor(i % 2 == 0 ? Ui.YELLOW : Color.WHITE);
            canvas.drawCircle(c + (float) Math.cos(a) * (r - Ui.dp(9)), c + (float) Math.sin(a) * (r - Ui.dp(9)), Ui.dp(4), paint);
        }
        float size = inner * 0.27f;
        int box = (int) Math.ceil(size * 2.4f);
        for (int i = 0; i < 6; i++) {
            monsters[i] = Bitmap.createBitmap(box, box, Bitmap.Config.ARGB_8888);
            Ui.monster(new Canvas(monsters[i]), box / 2f, box / 2f, size, Ui.PLAYER_COLORS[(i + 3) % 6], seeds[i], paint, path);
        }
        int center = (int) Math.ceil(inner * 0.52f + line) + 4;
        hub = Bitmap.createBitmap(center, center, Bitmap.Config.ARGB_8888);
        canvas = new Canvas(hub);
        c = center / 2f;
        paint.setStrokeWidth(line);
        Ui.disc(canvas, c, c, inner * 0.26f, Color.WHITE, paint);
        Ui.disc(canvas, c, c, inner * 0.17f, Ui.BLUE, paint);
        Ui.disc(canvas, c, c, inner * 0.08f, Ui.INK, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(c + inner * 0.08f, c - inner * 0.08f, inner * 0.035f, paint);
    }

    private void centered(Canvas canvas, Bitmap bitmap, float x, float y, float size) {
        float half = bitmap.getWidth() / 2f * size;
        place.set(x - half, y - half, x + half, y + half);
        canvas.drawBitmap(bitmap, null, place, smooth);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (disc == null) return;
        // Time of the frame, steadier than the time at which it is drawn.
        long now = getDrawingTime();
        boolean moving = Ui.animated();
        advance(last == 0 || !moving ? 0 : Math.max(0, Math.min(50, now - last)) / 1000f);
        last = now;

        float cx = getWidth() / 2f;
        float r = Math.min(getWidth(), getHeight() - Ui.dp(16)) / 2f - Ui.dp(4);
        float cy = Ui.dp(16) + r;
        float inner = r - Ui.dp(18);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.INK);
        canvas.drawCircle(cx, cy + Ui.dp(6), r, paint);
        canvas.save();
        canvas.rotate(angle, cx, cy);
        centered(canvas, disc, cx, cy, 1);
        float since = (now - wonAt) / 1000f;
        for (int i = 0; i < 6; i++) {
            // The monster under the pointer jumps for joy.
            float size = i == winner && moving && since < 1.5f ? 1 + 0.35f * (float) (Math.exp(-2.5 * since) * Math.abs(Math.sin(9 * since))) : 1;
            canvas.save();
            canvas.rotate(i * 60, cx, cy);
            centered(canvas, monsters[i], cx, cy - inner * 0.65f, size);
            canvas.restore();
        }
        canvas.restore();
        centered(canvas, hub, cx, cy, 1);

        canvas.save();
        canvas.rotate(-bend, cx, Ui.dp(4));
        float line = Ui.dp(3);
        path.reset();
        path.moveTo(cx - Ui.dp(16), Ui.dp(3));
        path.lineTo(cx + Ui.dp(16), Ui.dp(3));
        path.lineTo(cx, Ui.dp(34));
        path.close();
        paint.setStrokeWidth(line);
        Ui.shape(canvas, path, Color.WHITE, paint);
        canvas.restore();

        if (moving) postInvalidateOnAnimation();
    }
}
