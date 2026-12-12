package com.rideledger;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.Arrays;

/** Apply the local appearance before Android inflates the window and its native dialogs. */
abstract class LedgerActivity extends Activity {
    private static final String PREF = "appearance", MODE = "night_mode";
    private static final int[] MODES = {0, Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES};
    private final FormInput.TapAway tapAway = new FormInput.TapAway();
    private static WeakReference<LedgerActivity> lastPage = new WeakReference<>(null);

    @Override protected void onResume() {
        super.onResume();
        lastPage = new WeakReference<>(this);
    }

    /** A separate activity stays opaque to Android, including when it owns the camera. */
    final Drawable secondaryBackdrop(LedgerStyle style) {
        LedgerActivity behind = lastPage.get();
        Drawable veil = style.pageBackdrop();
        if (behind == null || behind == this || behind.isDestroyed() || behind.isFinishing()
                || behind.getTaskId() != getTaskId()) return veil;
        View content = behind.findViewById(android.R.id.content);
        return content != null && content.isAttachedToWindow() ? LedgerBlur.page(content, veil) : veil;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        boolean handled = super.dispatchTouchEvent(event);
        tapAway.observe(getWindow(), event);
        return handled;
    }

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        int mode = base.getSharedPreferences(PREF, MODE_PRIVATE).getInt(MODE, 0);
        if (mode == 0) return;
        Configuration override = new Configuration();
        override.uiMode = mode;
        applyOverrideConfiguration(override);
    }

    final void chooseAppearance(LedgerStyle style, View anchor) {
        int mode = getSharedPreferences(PREF, MODE_PRIVATE).getInt(MODE, 0);
        int selected = mode == MODES[1] ? 1 : mode == MODES[2] ? 2 : 0;
        style.showChoices(anchor, Arrays.asList("跟随系统", "浅色", "深色"), selected, index -> {
            if (index == selected) return;
            getSharedPreferences(PREF, MODE_PRIVATE).edit().putInt(MODE, MODES[index]).apply();
            LedgerStyle.hapticTick(anchor);
            if (!ValueAnimator.areAnimatorsEnabled()) {
                recreate();
                return;
            }
            View content = findViewById(android.R.id.content);
            content.animate().alpha(.25f).setDuration(115).withEndAction(() -> {
                if (!isFinishing() && !isDestroyed()) recreate();
            }).start();
        });
    }
}
