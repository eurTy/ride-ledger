package com.rideledger;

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
    private final TextView[] names;
    private final EditText[] amounts;
    private final EditText[] currencyFields;
    private final TextView total;
    private final Supplier<String> currency;
    private LedgerStore.Trip trip;

    ExpensePaymentFields(Activity activity, LedgerForms forms, LedgerStyle style, LedgerStore.Trip trip,
                         Supplier<String> currency, String initialCurrency, ExpensePayments initial) {
        super(activity);
        this.trip = trip;
        this.currency = currency;
        setOrientation(VERTICAL);
        String fallbackCode = safeCode(initialCurrency, safeCode(currency.get(), "CNY"));
        names = new TextView[trip.people()];
        amounts = new EditText[trip.people()];
        currencyFields = new EditText[trip.people()];
        for (int i = 0; i < trip.people(); i++) {
            String member = trip.member(i);
            String rowCode = initial != null && initial.minor(member) > 0
                    ? safeCode(initial.currencyOf(member, fallbackCode), fallbackCode)
                    : fallbackCode;

            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBaselineAligned(false);
            EditText amount = forms.compactAmount(row, "", "0", LedgerStyle.LABEL);
            TextView name = (TextView) row.getChildAt(0);
            name.setLayoutParams(new LayoutParams(0, -2, 1.3f));
            amount.setLayoutParams(new LayoutParams(0, -2, 1.0f));
            amount.setGravity(Gravity.END);
            long value = initial == null ? 0 : initial.minor(member);
            if (value > 0) amount.setText(Money.amountText(value, rowCode));

            LedgerForms.CurrencyInput curInput = forms.inlineCurrencyField(row, trip.id, rowCode);
            EditText curField = curInput.field;

            names[i] = name;
            amounts[i] = amount;
            currencyFields[i] = curField;
            if (i > 0) FormInput.next(amounts[i - 1], amount);
            addView(row, new LayoutParams(-1, -2));
        }
        FormInput.done(amounts[amounts.length - 1]);
        total = style.text("", LedgerStyle.LABEL, style.title);
        total.setGravity(Gravity.END);
        total.setFontFeatureSettings("tnum");
        addView(total, new LayoutParams(-1, -2));
        updateRoster(trip);
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable value) { refresh(); }
        };
        for (EditText input : amounts) input.addTextChangedListener(watcher);
        for (EditText curField : currencyFields) curField.addTextChangedListener(watcher);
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
        for (int i = 0; i < names.length; i++) {
            String member = trip.member(i);
            String name = trip.nameOf(member) + (member.equals(trip.localPerson) ? "（我）" : "");
            names[i].setText(name);
            amounts[i].setContentDescription("实付金额，" + name);
            currencyFields[i].setContentDescription("货币，" + name);
        }
    }

    ExpensePayments read(String defaultCode) throws Exception {
        String[] resolved = new String[currencyFields.length];
        String[] values = new String[amounts.length];
        for (int i = 0; i < amounts.length; i++) {
            String rawCur = currencyFields[i].getText().toString().trim();
            resolved[i] = rawCur.isEmpty() ? defaultCode : Money.code(rawCur);
            values[i] = amounts[i].getText().toString();
        }
        return LedgerActions.payments(trip, resolved, values).requireMultiple();
    }

    void refresh() {
        if (getVisibility() == VISIBLE) {
            try {
                String fallback = safeCode(currency.get(), "CNY");
                String[] resolved = new String[currencyFields.length];
                String[] values = new String[amounts.length];
                for (int i = 0; i < amounts.length; i++) {
                    String rawCur = currencyFields[i].getText().toString().trim();
                    resolved[i] = safeCode(rawCur, fallback);
                    values[i] = amounts[i].getText().toString();
                }
                ExpensePayments parsed = LedgerActions.payments(trip, resolved, values);
                total.setText("实付合计 " + (parsed.totalsByCurrency().isEmpty()
                        ? Money.format(0L, fallback) : parsed.formattedTotal()));
            } catch (Exception invalid) { total.setText(invalid.getMessage()); }
        }
    }
}
