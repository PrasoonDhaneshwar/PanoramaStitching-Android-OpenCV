package com.prasoon.panoramastitching;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Drawn over the camera preview: the faded edges of neighbouring photos and the coloured border. */
public class GuideOverlayView extends View {
    private static final float STRIP = GuideLogic.TARGET_OVERLAP; // how much of a neighbour is shown
    private static final int GHOST_ALPHA = 90;  // clearly see-through

    static final class Ghost {
        final Bitmap photo;
        final GuideLogic.Direction side; // where the neighbour lies

        Ghost(Bitmap photo, GuideLogic.Direction side) {
            this.photo = photo;
            this.side = side;
        }
    }

    private final Paint ghostPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ValueAnimator glow = ValueAnimator.ofInt(255, 110);
    private final List<Ghost> ghosts = new ArrayList<>();
    private int borderColor;
    private boolean dashed;

    public GuideOverlayView(Context context, AttributeSet attributes) {
        super(context, attributes);
        ghostPaint.setAlpha(GHOST_ALPHA);
        edge.setColor(0xB3FFFFFF);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Ui.dp(context, 2));
        edge.setPathEffect(new DashPathEffect(new float[]{Ui.dp(context, 8), Ui.dp(context, 6)}, 0));
        border.setStyle(Paint.Style.STROKE);
        glow.setDuration(550);
        glow.setRepeatCount(ValueAnimator.INFINITE);
        glow.setRepeatMode(ValueAnimator.REVERSE);
        glow.addUpdateListener(a -> {
            if (borderColor != 0 && !this.dashed) {
                invalidate();
            }
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        glow.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        glow.cancel();
        super.onDetachedFromWindow();
    }

    /** @param color the border, or 0 for none */
    void show(int color, boolean dashed) {
        this.borderColor = color;
        this.dashed = dashed;
        invalidate();
    }

    void setGhosts(List<Ghost> next) {
        ghosts.clear();
        ghosts.addAll(next);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        for (Ghost ghost : ghosts) {
            // the neighbour's edge that touches this view, drawn on the side where it lies
            int pw = ghost.photo.getWidth(), ph = ghost.photo.getHeight();
            int sw = Math.round(pw * STRIP), sh = Math.round(ph * STRIP);
            int dw = Math.round(w * STRIP), dh = Math.round(h * STRIP);
            switch (ghost.side) {
                case LEFT:
                    canvas.drawBitmap(ghost.photo, new Rect(pw - sw, 0, pw, ph), new Rect(0, 0, dw, h), ghostPaint);
                    canvas.drawLine(dw, 0, dw, h, edge);
                    break;
                case RIGHT:
                    canvas.drawBitmap(ghost.photo, new Rect(0, 0, sw, ph), new Rect(w - dw, 0, w, h), ghostPaint);
                    canvas.drawLine(w - dw, 0, w - dw, h, edge);
                    break;
                case UP:
                    canvas.drawBitmap(ghost.photo, new Rect(0, ph - sh, pw, ph), new Rect(0, 0, w, dh), ghostPaint);
                    canvas.drawLine(0, dh, w, dh, edge);
                    break;
                default:
                    canvas.drawBitmap(ghost.photo, new Rect(0, 0, pw, sh), new Rect(0, h - dh, w, h), ghostPaint);
                    canvas.drawLine(0, h - dh, w, h - dh, edge);
                    break;
            }
        }
        if (borderColor != 0) {
            float width = Ui.dp(getContext(), 8);
            border.setColor(borderColor);
            border.setStrokeWidth(width);
            border.setAlpha(dashed || !glow.isRunning() ? 255 : (int) glow.getAnimatedValue());
            border.setPathEffect(dashed
                    ? new DashPathEffect(new float[]{Ui.dp(getContext(), 20), Ui.dp(getContext(), 14)}, 0) : null);
            canvas.drawRect(width / 2, width / 2, w - width / 2, h - width / 2, border);
        }
    }
}
