package com.rideledger;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.LinearInterpolator;

/** A touch-transparent continuation of the starting window, never a second Activity. */
final class TourTabLaunch extends View {
    private static boolean started;
    private final Drawable mark;
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String brand, subtitle;
    private final int ink, muted;
    private float progress;
    private float initialSide, initialY;

    static void install(Activity activity, Bundle state) {
        if (started) return;
        started = true;
        if (state != null || !ValueAnimator.areAnimatorsEnabled()) return;
        ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= 31) {
            Platform.connect(activity, decor);
        } else {
            decor.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    decor.getViewTreeObserver().removeOnPreDrawListener(this);
                    play(activity, decor, null);
                    return true;
                }
            });
        }
    }

    private static final class Platform {
        static void connect(Activity activity, ViewGroup decor) {
            activity.getSplashScreen().setOnExitAnimationListener(splash -> {
                try {
                    play(activity, decor, splash.getIconView());
                } finally {
                    splash.remove();
                }
            });
        }
    }

    private static void play(Activity activity, ViewGroup decor, View icon) {
        if (activity.isFinishing() || activity.isDestroyed() || decor.getWidth() == 0) return;
        TourTabLaunch layer = new TourTabLaunch(activity);
        layer.layout(0, 0, decor.getWidth(), decor.getHeight());
        layer.initialSide = layer.mark.getIntrinsicWidth();
        layer.initialY = decor.getHeight() / 2f;
        if (icon != null && icon.getWidth() > 0) {
            int[] position = new int[2];
            icon.getLocationInWindow(position);
            layer.initialSide = icon.getWidth();
            layer.initialY = position[1] + icon.getHeight() / 2f;
        }
        // The overlay never participates in input, focus, or the content's layout.
        decor.getOverlay().add(layer);
        ValueAnimator exit = ValueAnimator.ofFloat(0f, 1f).setDuration(460);
        exit.setInterpolator(new LinearInterpolator());
        exit.addUpdateListener(animator -> {
            float t = animator.getAnimatedFraction();
            float remaining = Math.max(0f, 1f - 2f * t);
            layer.progress = 1f - remaining * remaining * remaining;
            layer.setAlpha(Math.min(1f, (1f - t) * 2.5f));
            layer.invalidate();
        });
        exit.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                decor.getOverlay().remove(layer);
            }
        });
        exit.start();
    }

    private TourTabLaunch(Activity activity) {
        super(activity);
        mark = activity.getDrawable(R.drawable.tourtab_mark);
        brand = activity.getString(R.string.tourtab_brand);
        subtitle = activity.getString(R.string.tourtab_subtitle);
        ink = activity.getColor(R.color.tourtab_first);
        muted = activity.getColor(R.color.tourtab_second);
        setBackgroundColor(activity.getColor(R.color.tourtab_canvas));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        label.setTextAlign(Paint.Align.CENTER);
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float span = Math.min(Math.min(w, h * .76f), 520f * getResources().getDisplayMetrics().density);
        // The two paths occupy 55% of the system icon canvas, including its mask-safe margins.
        float side = initialSide + (span * 1.05f - initialSide) * progress;
        float y = initialY + (h * .45f - initialY) * progress;
        int half = Math.round(side * .5f);
        canvas.save();
        canvas.translate(w / 2f, y);
        mark.setBounds(-half, -half, half, half);
        mark.draw(canvas);
        canvas.restore();

        float baseline = h * .92f + (1f - progress) * span * .03f;
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextSize(span * .107f);
        label.setLetterSpacing(0f);
        label.setColor(ink);
        label.setAlpha(Math.round(255 * progress));
        canvas.drawText(brand, w * .5f, baseline - span * .103f, label);
        label.setTypeface(Typeface.DEFAULT);
        label.setTextSize(span * .067f);
        label.setLetterSpacing(.16f);
        label.setColor(muted);
        label.setAlpha(Math.round(255 * progress));
        canvas.drawText(subtitle, w * .5f, baseline, label);
    }
}
