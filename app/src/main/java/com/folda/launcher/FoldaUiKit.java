package com.folda.launcher;

import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

/**
 * Centralized native rendering helpers reproducing CSS design fidelity:
 * variable font weights, soft colored shadows, GPU backdrop blur, cubic-bezier motion,
 * reduced-motion respect, and modern edge-to-edge WindowInsets.
 */
public final class FoldaUiKit {
    /** Smooth exponential deceleration mimicking CSS cubic-bezier(0.22, 1, 0.36, 1). */
    public static final Interpolator EASE_OUT_QUINT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private FoldaUiKit() {}

    public static boolean areAnimationsEnabled() {
        return ValueAnimator.areAnimatorsEnabled();
    }

    /** Apply exact CSS font-weight (e.g. 500, 600, 700) on variable TTF fonts (API 28+). */
    public static void applyWeight(TextView view, int weight) {
        if (view == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface base = view.getTypeface();
            if (base != null) {
                view.setTypeface(Typeface.create(base, weight, false));
            }
            view.setFontVariationSettings("'wght' " + weight);
        } else if (weight >= 600) {
            view.setTypeface(view.getTypeface(), Typeface.BOLD);
        }
    }

    /** Soften elevation shadow colors on API 28+ for more natural ambient depth. */
    public static void applySoftShadow(View view, int spotColor, int ambientColor) {
        if (view == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.setOutlineSpotShadowColor(spotColor);
            view.setOutlineAmbientShadowColor(ambientColor);
        }
    }

    /** Apply subtle frosted backdrop blur behind modal dialogs on Android 12+ (API 31+). */
    public static void setBackdropBlurred(View backdropRoot, boolean blurred) {
        if (backdropRoot == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (blurred) {
                backdropRoot.setRenderEffect(
                        RenderEffect.createBlurEffect(16f, 16f, Shader.TileMode.CLAMP));
            } else {
                backdropRoot.setRenderEffect(null);
            }
        }
    }

    /** Subtle native tactile tick for primary clicks & long-presses. */
    public static void hapticTap(View view) {
        if (view != null) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    /** Apply edge-to-edge system bar & display cutout insets as padding on scrolling content. */
    @SuppressWarnings("deprecation")
    public static void applyEdgeToEdgePadding(View target, int baseLeft, int baseTop, int baseRight, int baseBottom) {
        target.setOnApplyWindowInsetsListener((view, insets) -> {
            int left;
            int top;
            int right;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets sys = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left = sys.left;
                top = sys.top;
                right = sys.right;
                bottom = sys.bottom;
            } else {
                left = insets.getSystemWindowInsetLeft();
                top = insets.getSystemWindowInsetTop();
                right = insets.getSystemWindowInsetRight();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(baseLeft + left, baseTop + top, baseRight + right, baseBottom + bottom);
            return insets;
        });
        target.requestApplyInsets();
    }

    /** Staggered entrance animation respecting system reduced-motion setting. */
    public static void animateEntrance(View[] sections) {
        if (!areAnimationsEnabled()) return;
        float offsetPx = sections.length > 0
                ? sections[0].getResources().getDisplayMetrics().density * 10f
                : 0f;
        for (int i = 0; i < sections.length; i++) {
            View v = sections[i];
            if (v == null || v.getVisibility() != View.VISIBLE) continue;
            v.setAlpha(0f);
            v.setTranslationY(offsetPx);
            v.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(i * 30L)
                    .setDuration(180L)
                    .setInterpolator(EASE_OUT_QUINT)
                    .withLayer()
                    .start();
        }
    }

    public static int dp(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }

    /** Ensure status/navigation bar icons stay legible on Light Paper and Dark Obsidian themes. */
    @SuppressWarnings("deprecation")
    public static void applySystemBarAppearance(Window window, boolean lightBackground) {
        if (window == null) return;
        View decor = window.getDecorView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(lightBackground ? mask : 0, mask);
            }
        } else {
            int flags = decor.getSystemUiVisibility();
            int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            if (lightBackground) {
                flags |= mask;
            } else {
                flags &= ~mask;
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    /** Lightweight native layout transition for expanding/collapsing filter drawer and results. */
    public static void animateLayoutChange(ViewGroup container) {
        if (container == null || !areAnimationsEnabled()) return;
        AutoTransition transition = new AutoTransition();
        transition.setDuration(160L);
        transition.setInterpolator(EASE_OUT_QUINT);
        TransitionManager.beginDelayedTransition(container, transition);
    }

    public static int subtleShadow() {
        return Color.argb(140, 0, 0, 0);
    }
}
