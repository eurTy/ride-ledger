package com.rideledger;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Activity;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Supplier;

/** Compact per-member payment fields sharing the global currency history and built-in keyboard. */
final class ExpensePaymentFields extends LinearLayout {
    private final PaymentRow[] rows;
    private final PaymentTotalsView total;
    private final LedgerStyle style;
    private final Supplier<String> currency;
    private LedgerStore.Trip trip;

    ExpensePaymentFields(Activity activity, LedgerForms forms, LedgerStyle style, LedgerStore.Trip trip,
                         Supplier<String> currency, String initialCurrency, ExpensePayments initial) {
        super(activity);
        this.trip = trip;
        this.currency = currency;
        this.style = style;
        setOrientation(VERTICAL);
        String fallbackCode = safeCode(initialCurrency, safeCode(currency.get(), "CNY"));
        rows = new PaymentRow[trip.people()];
        for (int i = 0; i < trip.people(); i++) {
            String member = trip.member(i);
            String rowCode = initial != null && initial.minor(member) > 0
                    ? safeCode(initial.currencyOf(member, fallbackCode), fallbackCode)
                    : fallbackCode;

            PaymentRow row = new PaymentRow(activity, forms, style, trip.id, rowCode);
            long value = initial == null ? 0 : initial.minor(member);
            if (value > 0) row.amount.setText(Money.amountText(value, rowCode));
            rows[i] = row;
            if (i > 0) FormInput.next(rows[i - 1].amount, row.amount);
            LayoutParams spacing = new LayoutParams(MATCH_PARENT, WRAP_CONTENT);
            spacing.bottomMargin = style.dp(LedgerStyle.CONTROL_GAP);
            addView(row, spacing);
        }
        FormInput.done(rows[rows.length - 1].amount);
        total = new PaymentTotalsView(activity, style, true);
        addView(total, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        updateRoster(trip);
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable value) { refresh(); }
        };
        for (PaymentRow row : rows) {
            row.amount.addTextChangedListener(watcher);
            row.currency.field.addTextChangedListener(watcher);
        }
        showPayments(initial != null);
    }

    private static String safeCode(String raw, String fallback) {
        try { return Money.code(raw); }
        catch (IllegalArgumentException ignored) { return fallback; }
    }

    void showPayments(boolean show) {
        setVisibility(show ? VISIBLE : GONE);
        refresh();
    }

    void updateRoster(LedgerStore.Trip latest) {
        trip = latest;
        for (int i = 0; i < rows.length; i++) {
            String member = trip.member(i);
            String name = trip.nameOf(member) + (member.equals(trip.localPerson) ? "（我）" : "");
            PaymentRow row = rows[i];
            row.name.setText(name);
            row.amount.setContentDescription("实付金额，" + name);
            row.currency.field.setContentDescription("货币，" + name);
        }
    }

    ExpensePayments read(String defaultCode) throws Exception {
        return read(defaultCode, true).requireMultiple();
    }

    private ExpensePayments read(String fallback, boolean validateCode) throws Exception {
        String[] resolved = new String[rows.length];
        String[] values = new String[rows.length];
        for (int i = 0; i < rows.length; i++) {
            PaymentRow row = rows[i];
            String rawCode = row.currency.field.getText().toString().trim();
            resolved[i] = validateCode && !rawCode.isEmpty() ? Money.code(rawCode) : safeCode(rawCode, fallback);
            values[i] = row.amount.getText().toString();
        }
        return LedgerActions.payments(trip, resolved, values);
    }

    void refresh() {
        if (getVisibility() != VISIBLE) return;
        String fallback = safeCode(currency.get(), "CNY");
        try { total.show(read(fallback, false).totalsByCurrency(), fallback); }
        catch (Exception invalid) { total.showError(invalid.getMessage()); }
        requestLayout();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int available = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
        if (available > 0) {
            int nameWidth = 0;
            int controlWidth = 0;
            int gap = style.dp(LedgerStyle.CONTROL_GAP);
            for (PaymentRow row : rows) {
                nameWidth = Math.max(nameWidth, LedgerStyle.textWidth(row.name));
                int amountWidth = Math.max(LedgerStyle.textWidth(row.amount, "000000.00"), row.amountWidth());
                controlWidth = Math.max(controlWidth, amountWidth + row.currencyWidth + gap);
            }
            boolean nameAbove = nameWidth > available / 3 || nameWidth + controlWidth > available;
            for (PaymentRow row : rows) {
                boolean currencyBelow = row.amountWidth() + row.currencyWidth + gap > available;
                row.fit(nameAbove ? MATCH_PARENT : nameWidth, currencyBelow);
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    private static final class PaymentRow extends LinearLayout {
        final TextView name;
        final EditText amount;
        final LedgerForms.CurrencyInput currency;
        final LinearLayout controls;
        final int currencyWidth, gap;

        PaymentRow(Activity activity, LedgerForms forms, LedgerStyle style, String tripId, String currencyCode) {
            super(activity);
            gap = style.dp(LedgerStyle.CONTROL_GAP);
            setGravity(Gravity.CENTER_VERTICAL);
            setBaselineAligned(false);
            name = style.text("", LedgerStyle.LABEL, style.muted);
            name.setPaddingRelative(0, 0, gap, 0);
            addView(name, new LayoutParams(WRAP_CONTENT, WRAP_CONTENT));

            controls = new LinearLayout(activity);
            controls.setGravity(Gravity.CENTER_VERTICAL);
            controls.setBaselineAligned(false);
            amount = forms.field(name, "0", true);
            amount.setTextSize(LedgerStyle.LABEL);
            amount.setFontFeatureSettings("tnum");
            amount.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            controls.addView(amount, new LayoutParams(0, WRAP_CONTENT, 1));
            currency = forms.inlineCurrencyField(controls, tripId, currencyCode);
            currencyWidth = currency.row.getLayoutParams().width;
            addView(controls, new LayoutParams(0, WRAP_CONTENT, 1));
        }

        int amountWidth() { return LedgerStyle.textWidth(amount) + gap / 2; }

        void fit(int nameWidth, boolean currencyBelow) {
            boolean nameAbove = nameWidth == MATCH_PARENT;
            int direction = nameAbove ? VERTICAL : HORIZONTAL;
            if (getOrientation() != direction || name.getLayoutParams().width != nameWidth) {
                setOrientation(direction);
                name.setLayoutParams(new LayoutParams(nameWidth, WRAP_CONTENT));
                controls.setLayoutParams(new LayoutParams(nameAbove ? MATCH_PARENT : 0, WRAP_CONTENT, nameAbove ? 0 : 1));
            }
            int controlDirection = currencyBelow ? VERTICAL : HORIZONTAL;
            if (controls.getOrientation() != controlDirection) {
                controls.setOrientation(controlDirection);
                controls.setGravity(currencyBelow ? Gravity.END : Gravity.CENTER_VERTICAL);
                amount.setLayoutParams(new LayoutParams(currencyBelow ? MATCH_PARENT : 0, WRAP_CONTENT, currencyBelow ? 0 : 1));
                LayoutParams currencySize = new LayoutParams(currencyWidth, WRAP_CONTENT);
                if (currencyBelow) currencySize.topMargin = gap / 2;
                else currencySize.setMarginStart(gap);
                currency.row.setLayoutParams(currencySize);
            }
        }
    }
}
