package org.francestudent.photoroulette;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/** Full screen photo: pinch or double tap to zoom, drag to move. */
final class ZoomImage extends View {
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();
    private final RectF area = new RectF();
    private final ScaleGestureDetector pinch;
    private final GestureDetector gestures;
    private Bitmap bitmap;
    private float fit = 1;
    private float scale = 1;

    ZoomImage(Context context) {
        super(context);
        setContentDescription("Photo en grand, pince ou touche deux fois pour zoomer");
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                zoom(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent event) {
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent first, MotionEvent event, float dx, float dy) {
                matrix.postTranslate(-dx, -dy);
                settle();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent event) {
                zoom(scale > fit * 1.1f ? fit / scale : closeUp() / scale, event.getX(), event.getY());
                return true;
            }
        });
    }

    void setBitmap(Bitmap value) {
        bitmap = value;
        reset();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        reset();
    }

    private void reset() {
        if (bitmap == null || getWidth() == 0) return;
        fit = Math.min(getWidth() / (float) bitmap.getWidth(), getHeight() / (float) bitmap.getHeight());
        scale = fit;
        matrix.setScale(fit, fit);
        settle();
    }

    /** At least three times bigger, and wide enough to read long screenshots. */
    private float closeUp() {
        return Math.max(fit * 3, getWidth() / (float) bitmap.getWidth());
    }

    private void zoom(float factor, float x, float y) {
        if (bitmap == null) return;
        float target = Math.max(fit, Math.min(Math.max(closeUp() * 2, 4), scale * factor));
        matrix.postScale(target / scale, target / scale, x, y);
        scale = target;
        settle();
    }

    /** Keeps the photo centered when it fits, and inside the screen otherwise. */
    private void settle() {
        if (bitmap == null) return;
        area.set(0, 0, bitmap.getWidth(), bitmap.getHeight());
        matrix.mapRect(area);
        matrix.postTranslate(shift(area.left, area.right, getWidth()), shift(area.top, area.bottom, getHeight()));
        invalidate();
    }

    private static float shift(float start, float end, float size) {
        if (end - start <= size) return (size - end - start) / 2;
        return start > 0 ? -start : end < size ? size - end : 0;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        pinch.onTouchEvent(event);
        gestures.onTouchEvent(event);
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (bitmap != null) canvas.drawBitmap(bitmap, matrix, paint);
    }
}
