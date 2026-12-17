package com.prasoon.panoramastitching;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;

import androidx.appcompat.widget.AppCompatImageView;

/** A picture that can be pinched, dragged and double-tapped to look at the detail. */
public class ZoomImageView extends AppCompatImageView {
    private static final float MAX_ZOOM = 8f; // times the size that fits the screen

    private final Matrix matrix = new Matrix();
    private final RectF bounds = new RectF();
    private final float[] values = new float[9];
    private final ScaleGestureDetector pinch;
    private final GestureDetector taps;
    private Bitmap shown;
    private float fit = 1;

    public ZoomImageView(Context context, AttributeSet attributes) {
        super(context, attributes);
        setScaleType(ScaleType.MATRIX);
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                zoomBy(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
        taps = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent from, MotionEvent to, float dx, float dy) {
                if (!pinch.isInProgress()) {
                    matrix.postTranslate(-dx, -dy);
                    keepInside();
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                // in to the detail where it was tapped, or back out to the whole picture
                zoomBy(scale() > fit * 1.5f ? fit / scale() : 3f, e.getX(), e.getY());
                return true;
            }
        });
    }

    @Override
    public void setImageBitmap(Bitmap bitmap) {
        boolean same = bitmap != null && bitmap == shown;
        shown = bitmap;
        super.setImageBitmap(bitmap);
        if (!same) {
            fitToView();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        fitToView();
    }

    private void fitToView() {
        if (shown == null || getWidth() == 0 || getHeight() == 0) {
            return;
        }
        fit = Math.min((float) getWidth() / shown.getWidth(), (float) getHeight() / shown.getHeight());
        matrix.setScale(fit, fit);
        keepInside();
    }

    private float scale() {
        matrix.getValues(values);
        return values[Matrix.MSCALE_X];
    }

    private void zoomBy(float factor, float x, float y) {
        float target = Math.max(fit, Math.min(fit * MAX_ZOOM, scale() * factor));
        float change = target / scale();
        matrix.postScale(change, change, x, y);
        keepInside();
    }

    /** No empty edges while zoomed in, centred while the picture is smaller than the view. */
    private void keepInside() {
        if (shown == null) {
            return;
        }
        bounds.set(0, 0, shown.getWidth(), shown.getHeight());
        matrix.mapRect(bounds);
        float dx = 0, dy = 0;
        if (bounds.width() <= getWidth()) {
            dx = (getWidth() - bounds.width()) / 2 - bounds.left;
        } else if (bounds.left > 0) {
            dx = -bounds.left;
        } else if (bounds.right < getWidth()) {
            dx = getWidth() - bounds.right;
        }
        if (bounds.height() <= getHeight()) {
            dy = (getHeight() - bounds.height()) / 2 - bounds.top;
        } else if (bounds.top > 0) {
            dy = -bounds.top;
        } else if (bounds.bottom < getHeight()) {
            dy = getHeight() - bounds.bottom;
        }
        matrix.postTranslate(dx, dy);
        setImageMatrix(matrix);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (shown == null) {
            return false;
        }
        // a zoomed picture takes the drags, so that nothing around it moves
        getParent().requestDisallowInterceptTouchEvent(true);
        pinch.onTouchEvent(event);
        taps.onTouchEvent(event);
        if (event.getAction() == MotionEvent.ACTION_UP) {
            performClick();
        }
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
