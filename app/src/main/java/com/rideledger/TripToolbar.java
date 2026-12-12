package com.rideledger;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Stacked groups anchored above the dock, independent of the scrolling trip list. */
final class TripToolbar extends LinearLayout {
    private final LedgerStyle style;
    private final int inset, glyphSize, labelSize;
    private final boolean shortWindow;

    TripToolbar(Context context, LedgerStyle style, int gutter) {
        super(context);
        this.style = style;
        shortWindow = getResources().getConfiguration().screenHeightDp < 690;
        boolean compact = style.windowWidth() - 2 * gutter < style.dp(352);
        inset = style.dp(compact ? 15 : 17);
        labelSize = compact ? 15 : 16;
        glyphSize = style.dp(22);
        setOrientation(VERTICAL);
        setPadding(gutter, style.dp(shortWindow ? 2 : 4), gutter, style.dp(shortWindow ? 6 : 14));
        setClipChildren(false);
        setClipToPadding(false);
    }

    LinearLayout group(String title) {
        LinearLayout list = new LinearLayout(getContext());
        list.setOrientation(VERTICAL);
        style.panel(list, 19);
        list.setPadding(0, style.dp(shortWindow ? 6 : 11), 0, style.dp(shortWindow ? 1 : 4));
        TextView heading = style.heading(title, labelSize - 2);
        heading.setTypeface(LedgerStyle.MEDIUM);
        heading.setIncludeFontPadding(false);
        heading.setTextColor(getContext().getColor(R.color.ledger_tool_heading));
        heading.setPaddingRelative(inset, 0, inset, 0);
        list.addView(heading, new LayoutParams(-1, -2));
        LayoutParams size = new LayoutParams(-1, -2);
        if (getChildCount() > 0) size.topMargin = style.dp(shortWindow ? 10 : LedgerStyle.SECTION_GAP);
        addView(list, size);
        return list;
    }

    void action(LinearLayout list, int glyph, String label, TextView detail, Runnable click) {
        Context context = getContext();
        if (list.getChildCount() > 1) {
            View rule = new View(context);
            rule.setBackgroundColor(style.divider);
            LayoutParams line = new LayoutParams(-1, style.hairline());
            line.setMarginStart(inset);
            line.setMarginEnd(inset);
            list.addView(rule, line);
        }
        LinearLayout row = new LinearLayout(context);
        row.setBaselineAligned(false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(style.dp(LedgerStyle.CONTROL_HEIGHT));
        row.setPaddingRelative(inset, style.dp(5), inset, style.dp(5));
        row.setBackground(style.ripple(null, LedgerStyle.CONTROL_RADIUS));
        row.setFocusable(true);
        row.setOnClickListener(v -> click.run());
        LedgerStyle.pressFeedback(row);

        TextView name = style.text(label, labelSize, style.ink);
        name.setIncludeFontPadding(false);
        name.setTypeface(LedgerStyle.MEDIUM);
        Drawable icon = context.getDrawable(glyph).mutate();
        icon.setTint(context.getColor(R.color.ledger_tool_icon));
        icon.setBounds(0, 0, glyphSize, glyphSize);
        name.setCompoundDrawablesRelative(icon, null, null, null);
        name.setCompoundDrawablePadding(style.dp(8));
        row.addView(name, new LayoutParams(0, -2, 1));
        if (detail != null) {
            detail.setTextSize(Math.max(12, labelSize - 2));
            detail.setIncludeFontPadding(false);
            LayoutParams info = new LayoutParams(-2, -2);
            info.setMarginStart(style.dp(5));
            row.addView(detail, info);
        }
        ImageView next = new ImageView(context);
        next.setImageResource(R.drawable.ic_ledger_next);
        next.setScaleType(ImageView.ScaleType.FIT_CENTER);
        next.setColorFilter(context.getColor(R.color.ledger_chevron));
        next.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        int arrow = style.dp(18);
        LayoutParams end = new LayoutParams(arrow, arrow);
        end.setMarginStart(style.dp(3));
        row.addView(next, end);
        list.addView(row, new LayoutParams(-1, -2));
    }
}
