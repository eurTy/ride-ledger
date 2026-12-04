package com.rideledger;

import android.app.Activity;
import android.app.Dialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

/** Focused sheet for either multi-payer amounts or custom split shares, without duplicating main-screen controls. */
final class PaymentSplitSheet {
    enum Mode { MULTI_PAYER, CUSTOM_SPLIT }

    static final class Result {
        final String payerId;
        final boolean personal;
        final LedgerActions.CustomSplit custom;
        final ExpensePayments payments;
        final String currency;

        Result(String payerId, boolean personal, LedgerActions.CustomSplit custom,
               ExpensePayments payments, String currency) {
            this.payerId = payerId;
            this.personal = personal;
            this.custom = custom;
            this.payments = payments;
            this.currency = currency;
        }
    }

    private final Activity activity;
    private final LedgerForms forms;
    private final LedgerStyle style;
    private final Mode sheetMode;
    private final Consumer<Result> apply;
    private final String currencyCode;
    private final String initialPayer;
    private final boolean initialPersonal;
    private final LedgerActions.CustomSplit originalCustom;
    private final ExpensePayments initialPayments;
    private final String initialPaymentCurrency;
    private final LinearLayout content;
    private final ExpensePaymentFields paymentFields;
    private final TextView[] shareNames;
    private EditText[] shares;
    private LedgerStore.Trip trip;
    private String splitCurrency;
    private Dialog dialog;

    PaymentSplitSheet(Activity activity, LedgerForms forms, LedgerStore.Trip trip, Mode sheetMode,
                      String payerId, boolean personal, LedgerActions.CustomSplit custom, String currencyCode,
                      ExpensePayments payments, String paymentCurrency,
                      Consumer<Result> apply, Consumer<Exception> showError) {
        this.activity = activity;
        this.forms = forms;
        this.trip = trip;
        this.sheetMode = sheetMode;
        this.initialPayer = trip.indexOf(payerId) < 0 ? trip.localPerson : payerId;
        this.initialPersonal = personal;
        this.originalCustom = custom;
        this.currencyCode = currencyCode;
        this.initialPayments = payments;
        this.initialPaymentCurrency = paymentCurrency == null ? "" : paymentCurrency;
        this.apply = apply;
        style = new LedgerStyle(activity);
        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(4), dp(20), dp(8));
        content.setFocusableInTouchMode(true);
        content.setDescendantFocusability(LinearLayout.FOCUS_BEFORE_DESCENDANTS);
        shareNames = new TextView[trip.people()];

        if (sheetMode == Mode.MULTI_PAYER) {
            TextView caption = style.text("每位成员实付金额（可分别选币种）", LedgerStyle.LABEL, style.muted);
            content.addView(caption, fullWidth(8));
            paymentFields = new ExpensePaymentFields(activity, forms, style, trip, () -> currencyCode,
                    this.initialPaymentCurrency, payments);
            paymentFields.showPayments(true);
            content.addView(paymentFields, fullWidth(4));
        } else {
            paymentFields = null;
            buildCustomFields();
        }
    }

    void show() { show(null); }

    void show(Runnable onDismiss) {
        if (dialog != null && dialog.isShowing()) return;
        String title = sheetMode == Mode.MULTI_PAYER ? "多人付款" : "自定义分摊";
        dialog = forms.showSheet(title, null, content, "完成", (sheet, confirm, cancel, error) -> {
            try {
                if (sheetMode == Mode.MULTI_PAYER) {
                    String fallbackCode = CurrencyHistory.valid(currencyCode);
                    if (fallbackCode.isEmpty()) fallbackCode = !initialPaymentCurrency.isEmpty() ? initialPaymentCurrency : "CNY";
                    ExpensePayments nextPayments = paymentFields.read(Money.code(fallbackCode));
                    LedgerActions.CustomSplit keptCustom = !nextPayments.isMultiCurrency() && originalCustom != null
                            && nextPayments.primaryCurrency().equals(originalCustom.currency)
                            && originalCustom.total == nextPayments.total
                            ? originalCustom : null;
                    apply.accept(new Result(initialPayer, initialPersonal, keptCustom, nextPayments, nextPayments.primaryCurrency()));
                } else {
                    LedgerActions.CustomSplit split = readSplit();
                    if (split.total == 0) throw new IllegalArgumentException("分摊合计必须大于零");
                    if (initialPayments != null && split.total != initialPayments.total) {
                        throw new IllegalArgumentException("分摊合计需与多人实付合计一致（"
                                + Money.format(initialPayments.total, initialPaymentCurrency) + "）");
                    }
                    apply.accept(new Result(initialPayer, false, split, initialPayments, initialPaymentCurrency));
                }
                sheet.dismiss();
            } catch (Exception failure) {
                error.setText(failure.getMessage() == null ? "请检查输入金额" : failure.getMessage());
                error.setVisibility(View.VISIBLE);
            }
        });
        if (dialog != null && onDismiss != null) dialog.setOnDismissListener(d -> onDismiss.run());
    }

    void dismiss() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    void updateRoster(LedgerStore.Trip latest) {
        if (!trip.id.equals(latest.id)) return;
        trip = latest;
        if (paymentFields != null) paymentFields.updateRoster(latest);
        for (int i = 0; i < shareNames.length; i++) {
            String member = trip.member(i);
            if (shareNames[i] != null) shareNames[i].setText(memberName(member));
            if (shares != null) shares[i].setContentDescription("分摊金额，" + memberName(member));
        }
    }

    private void buildCustomFields() {
        String code = CurrencyHistory.valid(currencyCode);
        if (code.isEmpty() && originalCustom != null) code = originalCustom.currency;
        splitCurrency = Money.code(code.isEmpty() ? currencyCode : code);
        String displayCurrency = splitCurrency;
        TextView caption = style.text("每位成员承担金额（" + displayCurrency + "）", LedgerStyle.LABEL, style.muted);
        content.addView(caption, fullWidth(initialPayments != null ? 4 : 8));
        if (initialPayments != null && initialPayments.isMultiCurrency()) {
            TextView hint = style.text("多币种多人付款暂不支持自定义分摊，请选择全员平摊或各自承担",
                    LedgerStyle.CAPTION, style.accentAmber);
            content.addView(hint, fullWidth(8));
        } else if (initialPayments != null && !initialPaymentCurrency.isEmpty()) {
            TextView hint = style.text("当前多人实付合计 " + Money.format(initialPayments.total, initialPaymentCurrency),
                    LedgerStyle.CAPTION, style.accentAmber);
            content.addView(hint, fullWidth(8));
        }
        shares = new EditText[trip.people()];
        for (int i = 0; i < shares.length; i++) {
            String member = trip.member(i);
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBaselineAligned(false);
            shares[i] = forms.compactAmount(row, memberName(member), "0", LedgerStyle.LABEL);
            shares[i].setContentDescription("分摊金额，" + memberName(member));
            shareNames[i] = (TextView) row.getChildAt(0);
            shareNames[i].setLayoutParams(new LinearLayout.LayoutParams(0, -2, 2));
            shares[i].setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            shares[i].setGravity(Gravity.END);
            if (originalCustom != null && displayCurrency.equals(originalCustom.currency))
                shares[i].setText(Money.amountText(originalCustom.share(member), displayCurrency));
            if (i > 0) FormInput.next(shares[i - 1], shares[i]);
            content.addView(row, fullWidth(4));
        }
        FormInput.done(shares[shares.length - 1]);
        TextView total = style.heading("", LedgerStyle.SECTION_TITLE);
        total.setFontFeatureSettings("tnum");
        content.addView(total, fullWidth(4));
        Runnable update = () -> {
            try { total.setText("分摊合计 " + Money.format(readSplit().total, displayCurrency)); }
            catch (Exception invalid) { total.setText(invalid.getMessage()); }
        };
        for (EditText input : shares) input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) { update.run(); }
        });
        update.run();
    }

    private LedgerActions.CustomSplit readSplit() throws Exception {
        String[] values = new String[shares.length];
        for (int i = 0; i < shares.length; i++) values[i] = shares[i].getText().toString();
        return LedgerActions.customSplit(trip, splitCurrency, values);
    }

    private String memberName(String member) {
        return trip.nameOf(member) + (member.equals(trip.localPerson) ? "（我）" : "");
    }

    private LinearLayout.LayoutParams fullWidth(int margin) {
        LinearLayout.LayoutParams width = new LinearLayout.LayoutParams(-1, -2);
        width.bottomMargin = dp(margin);
        return width;
    }

    private int dp(int value) { return style.dp(value); }
}
