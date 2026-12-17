package com.rideledger;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.LinearLayout;

/** A sliding background. The real buttons retain focus, touch and accessibility semantics. */
final class SelectionTrack extends LinearLayout {
    private final Drawable highlight;
    private int selectedIndex = -1;
    private float position;
    private ValueAnimator motion;
    private boolean fitLabels;
    private int underlineHeight, underlineInset;

    SelectionTrack(Context context, Drawable highlight) {
        super(context);
        this.highlight = highlight;
        setOrientation(HORIZONTAL);
        setBaselineAligned(false);
    }

    void fitLabels() {
        fitLabels = true;
    }

    void underline(int heightPx, int insetPx) {
        underlineHeight = heightPx;
        underlineInset = insetPx;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if (fitLabels && MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
            int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            int required = 0;
            for (int i = 0; i < getChildCount(); i++) {
                android.widget.TextView label = (android.widget.TextView) getChildAt(i);
                required = Math.max(required, LedgerStyle.textWidth(label));
            }
            boolean stack = required * getChildCount() > available;
            setOrientation(stack ? VERTICAL : HORIZONTAL);
            for (int i = 0; i < getChildCount(); i++) {
                LayoutParams size = (LayoutParams) getChildAt(i).getLayoutParams();
                size.width = stack ? -1 : 0;
                size.weight = stack ? 0 : 1;
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    /** Follow a pointer without committing a choice or starting a new animation on every move. */
    void preview(float index) {
        if (motion != null) {
            motion.cancel();
            motion = null;
        }
        position = Math.max(0f, Math.min(index, getChildCount() - 1));
        invalidate();
    }

    void select(int index) {
        if (index == selectedIndex && (position == index || motion != null && motion.isRunning())) return;
        if (motion != null) motion.cancel();
        boolean animate = index >= 0 && selectedIndex >= 0 && ValueAnimator.areAnimatorsEnabled();
        selectedIndex = index;
        if (!animate) {
            position = index;
            invalidate();
            return;
        }
        motion = ValueAnimator.ofFloat(position, index);
        motion.setDuration(265);
        motion.setInterpolator(LedgerStyle.EASE);
        motion.addUpdateListener(frame -> {
            position = (float) frame.getAnimatedValue();
            invalidate();
        });
        motion.start();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (selectedIndex >= 0 && selectedIndex < getChildCount()) {
            int start = (int) position;
            View a = getChildAt(start), b = getChildAt(Math.min(start + 1, getChildCount() - 1));
            float fraction = position - start;
            int left = Math.round(a.getLeft() + fraction * (b.getLeft() - a.getLeft()));
            int right = Math.round(a.getRight() + fraction * (b.getRight() - a.getRight()));
            int top = getPaddingTop(), bottom = getHeight() - getPaddingBottom();
            if (getOrientation() == VERTICAL) {
                top = Math.round(a.getTop() + fraction * (b.getTop() - a.getTop()));
                bottom = Math.round(a.getBottom() + fraction * (b.getBottom() - a.getBottom()));
            }
            if (underlineHeight > 0 && getOrientation() == HORIZONTAL) {
                int barLeft = left + underlineInset;
                int barRight = right - underlineInset;
                if (barRight <= barLeft) {
                    barLeft = left;
                    barRight = right;
                }
                highlight.setBounds(barLeft, bottom - underlineHeight, barRight, bottom);
            } else {
                highlight.setBounds(left, top, right, bottom);
            }
            highlight.draw(canvas);
        }
        super.dispatchDraw(canvas);
    }

    @Override protected void onDetachedFromWindow() {
        if (motion != null) motion.cancel();
        position = Math.max(0, selectedIndex);
        super.onDetachedFromWindow();
    }
}
