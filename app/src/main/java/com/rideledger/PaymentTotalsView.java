package com.rideledger;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Map;

/** Displays amounts in their original currencies without using an editable amount field. */
final class PaymentTotalsView extends LinearLayout {
    private static final String LABEL = "实付合计";
    private final LedgerStyle style;
    private final boolean compact;
    private final TextView caption;

    PaymentTotalsView(Context context, LedgerStyle style, boolean compact) {
        super(context);
        this.style = style;
        this.compact = compact;
        setOrientation(VERTICAL);
        caption = style.text(LABEL, LedgerStyle.LABEL, style.muted);
        addView(caption, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
    }

    void show(Map<String, Long> totals, String fallbackCurrency) {
        clearRows();
        if (compact && totals.size() <= 1) {
            Map.Entry<String, Long> value = totals.isEmpty() ? null : totals.entrySet().iterator().next();
            String amount = value == null ? Money.format(0, fallbackCurrency) : Money.format(value.getValue(), value.getKey());
            caption.setGravity(Gravity.END);
            caption.setText(LABEL + " " + amount);
            return;
        }
        caption.setGravity(Gravity.START);
        caption.setText(LABEL);
        for (Map.Entry<String, Long> value : totals.entrySet()) {
            LinearLayout row = new LinearLayout(getContext());
            row.setGravity(Gravity.CENTER_VERTICAL);
            int maxTextSize = compact ? LedgerStyle.BODY : LedgerStyle.PAGE_TITLE;
            TextView amount = style.text(Money.amountText(value.getValue(), value.getKey()), maxTextSize, style.title);
            amount.setGravity(Gravity.END);
            amount.setTypeface(LedgerStyle.MEDIUM);
            amount.setFontFeatureSettings("tnum");
            amount.setMaxLines(2);
            amount.setAutoSizeTextTypeUniformWithConfiguration(LedgerStyle.CAPTION, maxTextSize, 1, TypedValue.COMPLEX_UNIT_SP);
            row.addView(amount, new LayoutParams(0, WRAP_CONTENT, 1));

            TextView code = style.text(value.getKey(), LedgerStyle.LABEL, style.muted);
            LayoutParams codeSize = new LayoutParams(LedgerStyle.textWidth(code, "WWW"), WRAP_CONTENT);
            codeSize.setMarginStart(style.dp(LedgerStyle.CONTROL_GAP));
            row.addView(code, codeSize);

            LayoutParams rowSize = new LayoutParams(MATCH_PARENT, WRAP_CONTENT);
            rowSize.topMargin = style.dp(LedgerStyle.ITEM_GAP);
            addView(row, rowSize);
        }
    }

    void showError(String message) {
        clearRows();
        caption.setGravity(Gravity.START);
        caption.setText(message);
    }

    private void clearRows() {
        if (getChildCount() > 1) removeViews(1, getChildCount() - 1);
    }
}
