package com.prasoon.panoramastitching;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

/** Small helpers shared by the screens. Animators obey the system's animation setting. */
final class Ui {
    private Ui() {
    }

    /** Keeps the screen's content clear of the system bars. */
    static void edgeToEdge(Activity activity, View root) {
        WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
        boolean dark = (activity.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        androidx.core.view.WindowInsetsControllerCompat icons =
                WindowCompat.getInsetsController(activity.getWindow(), root);
        icons.setAppearanceLightStatusBars(!dark);
        icons.setAppearanceLightNavigationBars(!dark);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
    }

    static int dp(Context context, float dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    private static ObjectAnimator loop(ObjectAnimator animator, long millis, int mode) {
        animator.setDuration(millis);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(mode);
        if (android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()) {
            animator.start();
        }
        return animator;
    }

    static ObjectAnimator pulse(View view) {
        return loop(ObjectAnimator.ofPropertyValuesHolder(view,
                PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f)), 550, ValueAnimator.REVERSE);
    }

    static ObjectAnimator glow(View view) {
        return loop(ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0.45f), 550, ValueAnimator.REVERSE);
    }

    /** Slides the view along dx, dy (pixels) while fading in and out, in one direction. */
    static ObjectAnimator slide(View view, float dx, float dy) {
        ObjectAnimator animator = ObjectAnimator.ofPropertyValuesHolder(view,
                PropertyValuesHolder.ofFloat(View.TRANSLATION_X, -dx, dx),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, -dy, dy),
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.65f, 1f, 0.65f));
        animator.setInterpolator(new LinearInterpolator());
        return loop(animator, 1000, ValueAnimator.RESTART);
    }

    /** Back and forth between two translations. */
    static ObjectAnimator drift(View view, float fromX, float fromY, float toX, float toY) {
        return loop(ObjectAnimator.ofPropertyValuesHolder(view,
                PropertyValuesHolder.ofFloat(View.TRANSLATION_X, fromX, toX),
                PropertyValuesHolder.ofFloat(View.TRANSLATION_Y, fromY, toY)), 1600, ValueAnimator.REVERSE);
    }

    static void shake(View view) {
        float d = dp(view.getContext(), 7);
        ObjectAnimator animator = ObjectAnimator.ofFloat(view, View.TRANSLATION_X, 0, -d, d, -d, d, 0);
        animator.setDuration(450);
        animator.start();
    }
}
