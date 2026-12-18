package com.prasoon.panoramastitching;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.core.util.Consumer;

/** Mini map of the grid: the photos where they sit, plus a dashed box for the live view. */
public class GridMapView extends FrameLayout {
    private static final int LONG = 56, SHORT = 48, GAP = 4;
    private int cellW = SHORT, cellH = LONG;

    private final View live;
    private final GradientDrawable liveShape = new GradientDrawable();
    private int minCol, minRow;
    private String shown = "";

    public GridMapView(Context context, AttributeSet attributes) {
        super(context, attributes);
        live = new View(context);
        live.setBackground(liveShape);
        live.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClipChildren(false);
        Ui.glow(live);
    }

    private int step(int size) {
        return Ui.dp(getContext(), size + GAP);
    }

    /**
     * @param liveCol position of the live view in cells, or NaN for no box
     * @param selected the photo to ring, or null
     * @param onTap called with the tapped photo
     */
    void show(Session session, float liveCol, float liveRow, int color, Session.Shot selected,
              Consumer<Session.Shot> onTap) {
        boolean landscape = session.shots.isEmpty()
                ? getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                : session.landscape();
        cellW = landscape ? LONG : SHORT;
        cellH = landscape ? SHORT : LONG;
        boolean hasLive = !Float.isNaN(liveCol);
        float left = Float.MAX_VALUE, top = Float.MAX_VALUE, right = -Float.MAX_VALUE, bottom = -Float.MAX_VALUE;
        for (Session.Shot shot : session.shots) {
            left = Math.min(left, shot.cell.col);
            top = Math.min(top, shot.cell.row);
            right = Math.max(right, shot.cell.col);
            bottom = Math.max(bottom, shot.cell.row);
        }
        if (hasLive) {
            left = Math.min(left, liveCol);
            top = Math.min(top, liveRow);
            right = Math.max(right, liveCol);
            bottom = Math.max(bottom, liveRow);
        }
        if (left > right) {
            removeAllViews();
            shown = "";
            return;
        }
        minCol = (int) Math.floor(left);
        minRow = (int) Math.floor(top);
        int width = (int) Math.ceil((right - minCol + 1) * step(cellW));
        int height = (int) Math.ceil((bottom - minRow + 1) * step(cellH));

        StringBuilder key = new StringBuilder();
        for (Session.Shot shot : session.shots) {
            key.append(shot.id).append(shot.cell).append(shot == selected ? '*' : ' ');
        }
        key.append(minCol).append(',').append(minRow);
        if (!key.toString().equals(shown)) {
            shown = key.toString();
            removeAllViews();
            for (int i = 0; i < session.shots.size(); i++) {
                Session.Shot shot = session.shots.get(i);
                addPhoto(session, shot, i + 1, shot == selected, onTap);
            }
            addView(live, new LayoutParams(Ui.dp(getContext(), cellW), Ui.dp(getContext(), cellH)));
        }

        live.setVisibility(hasLive ? VISIBLE : GONE);
        if (hasLive) {
            liveShape.setColor(0x24FFFFFF);
            liveShape.setCornerRadius(Ui.dp(getContext(), 6));
            liveShape.setStroke(Ui.dp(getContext(), 3), color, Ui.dp(getContext(), 7), Ui.dp(getContext(), 5));
            live.setTranslationX((liveCol - minCol) * step(cellW));
            live.setTranslationY((liveRow - minRow) * step(cellH));
        }

        ViewGroup.LayoutParams size = getLayoutParams();
        if (size.width != width || size.height != height) {
            size.width = width;
            size.height = height;
            setLayoutParams(size);
        }
        // a large grid is shrunk to fit the space it is given
        View parent = (View) getParent();
        if (parent.getWidth() > 0 && parent.getHeight() > 0) {
            float scale = Math.min(1f, Math.min((float) parent.getWidth() / width,
                    (float) parent.getHeight() / height));
            setScaleX(scale);
            setScaleY(scale);
        }
    }

    private void addPhoto(Session session, Session.Shot shot, int number, boolean selected,
                          Consumer<Session.Shot> onTap) {
        Context context = getContext();
        ImageView image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImageBitmap(session.bitmap(shot, Ui.dp(context, cellH)));
        GradientDrawable ring = new GradientDrawable();
        ring.setColor(0);
        ring.setCornerRadius(Ui.dp(context, 6));
        ring.setStroke(Ui.dp(context, selected ? 3 : 1),
                context.getColor(selected ? R.color.accent : R.color.ink));
        image.setForeground(ring);
        GradientDrawable clip = new GradientDrawable();
        clip.setColor(context.getColor(R.color.surface));
        clip.setCornerRadius(Ui.dp(context, 6));
        image.setBackground(clip);
        image.setClipToOutline(true);
        image.setContentDescription(context.getString(R.string.cd_photo, number,
                shot.cell.row - minRow + 1, shot.cell.col - minCol + 1));
        image.setOnClickListener(v -> onTap.accept(shot));
        LayoutParams params = new LayoutParams(Ui.dp(context, cellW), Ui.dp(context, cellH));
        params.leftMargin = (shot.cell.col - minCol) * step(cellW);
        params.topMargin = (shot.cell.row - minRow) * step(cellH);
        addView(image, params);
    }
}
