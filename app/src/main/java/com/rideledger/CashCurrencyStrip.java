package com.rideledger;

import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

/** Drag the selected capsule to change currency. Swipe the other tabs to browse longer lists. */
final class CashCurrencyStrip extends HorizontalScrollView {
    private static final int MAX_VISIBLE = 5;
    private final LedgerStyle style;
    private final SelectionTrack track;
    private final int slop, minWidth;
    private int selected, highlighted, slots;
    private float slotWidth, downX, downY, pointerX, grabOffset;
    private boolean canDrag, dragging, touching, edgeSignalled;
    private long lastFrame;
    private final Runnable settle = this::snapViewport;
    private final Runnable edgeScroll = this::advanceAtEdge;

    CashCurrencyStrip(Context context, LedgerStyle style, List<String> codes, Consumer<String> onChange) {
        super(context);
        this.style = style;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        if (Build.VERSION.SDK_INT >= 29) setEdgeEffectColor(style.muted);
        if (codes.size() > MAX_VISIBLE) {
            setHorizontalFadingEdgeEnabled(true);
            setFadingEdgeLength(style.dp(24));
        }
        setClipToOutline(true);
        track = style.choiceTrack();
        android.graphics.drawable.Drawable pill = track.getBackground();
        track.setBackground(null);
        setBackground(pill);
        int inset = style.dp(3);
        setPadding(inset, 0, inset, 0);
        track.setPadding(0, inset, 0, inset);
        addView(track, new LayoutParams(-2, -2));
        int minimum = style.dp(48);
        for (int i = 0; i < codes.size(); i++) {
            int index = i;
            String code = codes.get(i);
            TextView tab = style.text(code, LedgerStyle.CAPTION, i == 0 ? style.primary : style.muted);
            tab.setTypeface(LedgerStyle.MEDIUM);
            tab.setIncludeFontPadding(false);
            tab.setGravity(Gravity.CENTER);
            tab.setSingleLine();
            tab.setMinHeight(style.dp(48));
            tab.setBackground(style.ripple(null, LedgerStyle.PILL_RADIUS));
            tab.setPadding(style.dp(4), 0, style.dp(4), 0);
            tab.setFocusable(true);
            tab.setSelected(i == 0);
            tab.setOnClickListener(v -> {
                highlight(index);
                track.select(index);
                if (selected == index) return;
                if (!dragging || !edgeSignalled) LedgerStyle.hapticTick(v);
                track.getChildAt(selected).setSelected(false);
                selected = index;
                v.setSelected(true);
                onChange.accept(code);
            });
            minimum = Math.max(minimum, LedgerStyle.textWidth(tab));
            track.addView(tab, new LinearLayout.LayoutParams(-2, -2));
        }
        minWidth = minimum;
        track.select(0);
    }

    void selectCode(String code) {
        for (int i = 0; i < track.getChildCount(); i++) {
            TextView tab = (TextView) track.getChildAt(i);
            if (code.equals(tab.getText().toString())) {
                int index = i;
                tab.performClick();
                post(() -> {
                    int target = Math.max(0, Math.round((index - slots / 2f + 0.5f) * slotWidth));
                    if (ValueAnimator.areAnimatorsEnabled()) smoothScrollTo(target, 0);
                    else scrollTo(target, 0);
                });
                return;
            }
        }
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
        int count = track.getChildCount();
        if (width > 0) {
            slots = Math.max(1, Math.min(Math.min(MAX_VISIBLE, count), width / minWidth));
            slotWidth = width / (float) slots;
            for (int i = 0; i < count; i++) {
                View tab = track.getChildAt(i);
                int target = Math.round((i + 1) * slotWidth) - Math.round(i * slotWidth);
                if (tab.getLayoutParams().width != target)
                    tab.setLayoutParams(new LinearLayout.LayoutParams(target, -2));
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            removeCallbacks(settle);
            touching = true;
            edgeSignalled = false;
            downX = event.getX();
            downY = event.getY();
            float offset = downX + getScrollX() - getPaddingLeft() - (selected + .5f) * slotWidth;
            boolean onThumb = Math.abs(offset) < slotWidth / 2;
            canDrag = onThumb || slots == track.getChildCount();
            grabOffset = onThumb ? offset : 0;
        }
        boolean handled = super.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            touching = false;
            if (dragging) finishDrag(action == MotionEvent.ACTION_CANCEL);
            else scheduleSnap();
        }
        return handled;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (canDrag && event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            float dx = Math.abs(event.getX() - downX), dy = Math.abs(event.getY() - downY);
            if (dy > slop && dy >= dx) canDrag = false;
            else if (dx > slop && dx > dy) {
                getParent().requestDisallowInterceptTouchEvent(true);
                track.animate().cancel();
                dragging = true;
                dragTo(event.getX());
                return true;
            }
        }
        return super.onInterceptTouchEvent(event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!dragging) return super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) dragTo(event.getX());
        return true;
    }

    private void highlight(int index) {
        if (highlighted == index) return;
        ((TextView) track.getChildAt(highlighted)).setTextColor(style.muted);
        ((TextView) track.getChildAt(index)).setTextColor(style.primary);
        highlighted = index;
    }

    private void dragTo(float x) {
        pointerX = x - getPaddingLeft() - grabOffset;
        preview();
        removeCallbacks(edgeScroll);
        lastFrame = getDrawingTime();
        if (slots < track.getChildCount()) postOnAnimation(edgeScroll);
    }

    private void preview() {
        float index = (pointerX + getScrollX()) / slotWidth - .5f;
        float clamped = Math.max(0f, Math.min(index, track.getChildCount() - 1));
        track.preview(clamped);
        highlight(Math.round(clamped));
        float excess = index - clamped;
        if (Math.abs(excess) > .08f) edgeFeedback();
        if (ValueAnimator.areAnimatorsEnabled())
            track.setTranslationX(style.dp(6) * (float) Math.tanh(excess * 2));
    }

    // Keep scrolling while a finger holds the thumb against a viewport edge.
    private void advanceAtEdge() {
        if (!dragging) return;
        float left = pointerX / slotWidth - .65f;
        float speed = Math.min(0, left) + Math.max(0, left - slots + 1.3f);
        if (speed == 0 || !canScrollHorizontally(speed < 0 ? -1 : 1)) return;
        long now = getDrawingTime();
        int step = Math.round(Math.min(32, now - lastFrame) * slotWidth * Math.min(1f, Math.abs(speed)) / 180f);
        lastFrame = now;
        scrollBy(speed < 0 ? -step : step, 0);
        preview();
        postOnAnimation(edgeScroll);
    }

    private void finishDrag(boolean cancelled) {
        removeCallbacks(edgeScroll);
        if (cancelled) {
            highlight(selected);
            track.select(selected);
        } else track.getChildAt(highlighted).performClick();
        dragging = false;
        if (track.getTranslationX() != 0)
            track.animate().translationX(0f).setDuration(155).setInterpolator(LedgerStyle.EASE).start();
        snapViewport();
    }

    private void edgeFeedback() {
        if (edgeSignalled) return;
        edgeSignalled = true;
        LedgerStyle.hapticTick(this);
    }

    @Override protected void onOverScrolled(int x, int y, boolean clampedX, boolean clampedY) {
        super.onOverScrolled(x, y, clampedX, clampedY);
        if (clampedX && !dragging) edgeFeedback();
    }

    @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
        super.onScrollChanged(x, y, oldX, oldY);
        if (!touching) scheduleSnap();
    }

    private void scheduleSnap() {
        removeCallbacks(settle);
        postDelayed(settle, 80);
    }

    private void snapViewport() {
        if (slotWidth <= 0 || touching) return;
        int x = Math.round(Math.round(getScrollX() / slotWidth) * slotWidth);
        if (x == getScrollX()) return;
        if (ValueAnimator.areAnimatorsEnabled()) smoothScrollTo(x, 0);
        else scrollTo(x, 0);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(settle);
        removeCallbacks(edgeScroll);
        super.onDetachedFromWindow();
    }
}
