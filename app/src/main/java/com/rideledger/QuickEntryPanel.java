package com.rideledger;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owns the edited expense so a roster update never recreates the input fields. */
final class QuickEntryPanel extends LinearLayout {
    private static final int COMPACT_HEIGHT = 534, ROOMY_HEIGHT = 780;
    private final LedgerStyle style;
    private final QuickEntryDrafts drafts;
    private LedgerStore.Trip trip;
    private final FrameLayout amountArea;
    private final LinearLayout entryCard, cashCard, amountRow, amountBox, currencyBox;
    private final TextView exprEcho;
    private final View amountRule;
    private final PaymentTotalsView mixedTotals;
    private final LinearLayout paymentControl, payerRow, cashActions, categoryChips;
    private final SelectionTrack splitTrack;
    private final HorizontalScrollView categoryScroll;
    private final TextView paymentCaption, payerBadge, splitShared, splitPersonal, splitCustom, cashCaption;
    private final LedgerForms.CurrencyInput currencyInput;
    private final ImageButton attachment;
    private final Button save;
    private final TextView savingStatus;
    private final EditText amount, currency;
    private final NoteInput note;
    private final String defaultCurrency, defaultPayer;
    private final boolean defaultPersonal;
    private final Consumer<Boolean> showSubmitting;
    private boolean personal, customPending;
    private LedgerActions.CustomSplit custom;
    private ExpensePayments payments;
    private String paymentCurrency = "";
    private String payerId;
    private PaymentSplitSheet paymentSheet;
    private int viewportWidth;
    private int tallGap;
    private float expansion;
    private float preferredAmountSize;
    private final TextPaint measurePaint = new TextPaint();

    QuickEntryPanel(Activity activity, LedgerStore.Trip trip, SharedPreferences uiPrefs,
                    CurrencyHistory currencyHistory, NoteHistory noteHistory, LedgerActions ledgerActions, LedgerForms forms,
                    ReceiptUi receipts, QuickEntryDrafts drafts, Supplier<LedgerStore.Trip> latestTrip,
                    Consumer<Exception> showError) {
        super(activity);
        style = new LedgerStyle(activity);
        this.drafts = drafts;
        this.trip = trip;
        Bundle state = drafts.form(trip.id);
        setOrientation(LinearLayout.VERTICAL);
        setClipChildren(false);
        entryCard = new LinearLayout(activity);
        entryCard.setOrientation(LinearLayout.VERTICAL);
        int inset = dp(LedgerStyle.PAGE_INSET);
        style.panel(entryCard, LedgerStyle.CARD_RADIUS);
        entryCard.setPadding(inset, dp(16), inset, dp(16));
        addView(entryCard, fullWidth(LedgerStyle.SECTION_GAP));

        amountArea = new FrameLayout(activity);
        amountRow = new LinearLayout(activity);
        amountRow.setOrientation(LinearLayout.HORIZONTAL);
        amountRow.setBaselineAligned(false);
        amountRow.setGravity(Gravity.CENTER_VERTICAL);
        amountBox = new LinearLayout(activity);
        amountBox.setOrientation(LinearLayout.VERTICAL);
        exprEcho = style.text("", LedgerStyle.CAPTION, style.muted);
        exprEcho.setFontFeatureSettings("tnum");
        exprEcho.setSingleLine(true);
        exprEcho.setEllipsize(TextUtils.TruncateAt.START);
        exprEcho.setIncludeFontPadding(false);
        exprEcho.setPaddingRelative(0, 0, 0, dp(2));
        exprEcho.setVisibility(GONE);
        amountBox.addView(exprEcho, new LayoutParams(-1, -2));
        amount = forms.compactAmount(amountBox, "支付金额", "0.00", LedgerStyle.CAPTION);
        captionFor(amountBox, amount).setVisibility(GONE);
        amount.setContentDescription("支付金额");
        amount.setTextColor(style.title);
        amount.setHintTextColor(style.muted);
        amount.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        amount.setTypeface(LedgerStyle.MEDIUM);
        amount.setFontFeatureSettings("tnum");
        amount.setIncludeFontPadding(false);
        amount.setBackground(null);
        amount.setPaddingRelative(0, dp(1), 0, dp(4));
        amountRule = new View(activity);
        amountRule.setBackgroundColor(style.fieldLine);
        amountBox.addView(amountRule, new LayoutParams(-1, dp(1)));
        if (amount instanceof FormInput.AmountField) {
            ((FormInput.AmountField) amount).setInlinePreview(expr -> {
                exprEcho.setText(expr);
                exprEcho.setVisibility(expr.isEmpty() ? GONE : VISIBLE);
            });
            amount.setOnFocusChangeListener((v, hasFocus) -> {
                amountRule.setBackgroundColor(hasFocus ? style.primary : style.fieldLine);
                LayoutParams ruleParams = (LayoutParams) amountRule.getLayoutParams();
                ruleParams.height = dp(hasFocus ? 2 : 1);
                amountRule.setLayoutParams(ruleParams);
            });
        }
        currencyBox = forms.addAmountColumns(amountRow, amountBox);
        defaultCurrency = currencyHistory.quickDefault(trip.id);
        currencyInput = forms.quickCurrencyField(currencyBox, trip.id, defaultCurrency);
        currencyInput.row.setBackground(style.glass(LedgerStyle.PILL_RADIUS));
        currency = currencyInput.field;
        currencyInput.caption.setVisibility(GONE);
        currency.setContentDescription("货币");
        if (state != null) {
            amount.setText(state.getString("amount"));
            currency.setText(state.getString("currency"));
        }
        amountArea.addView(amountRow, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        mixedTotals = new PaymentTotalsView(activity, style, false);
        mixedTotals.setVisibility(GONE);
        amountArea.addView(mixedTotals, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        entryCard.addView(amountArea, fullWidth(LedgerStyle.CONTROL_GAP));
        defaultPayer = uiPrefs.getString("payer:" + trip.id, trip.localPerson);
        payerId = trip.member(Math.max(0, trip.indexOf(state == null ? defaultPayer : state.getString("payer"))));
        defaultPersonal = "personal".equals(uiPrefs.getString("mode:" + trip.id, "shared"));
        personal = state == null ? defaultPersonal : state.getBoolean("personal");
        if (state != null && state.getStringArray("shares") != null) {
            try { custom = LedgerActions.customSplit(trip, state.getString("shareCurrency"), state.getStringArray("shares")); }
            catch (Exception invalid) { showError.accept(invalid); }
        }
        if (state != null && state.getStringArray("payments") != null) {
            try {
                paymentCurrency = Money.code(state.getString("paymentCurrency"));
                String[] savedCurs = state.getStringArray("paymentCurrencies");
                if (savedCurs != null && savedCurs.length == trip.people()) {
                    payments = LedgerActions.payments(trip, savedCurs, state.getStringArray("payments")).requireMultiple();
                    paymentCurrency = payments.primaryCurrency();
                } else {
                    payments = LedgerActions.payments(trip, paymentCurrency, state.getStringArray("payments")).requireMultiple();
                }
                if (payments.isMultiCurrency() && amount.getText().toString().equals(payments.formattedTotal()))
                    amount.setText("");
            } catch (Exception invalid) { showError.accept(invalid); }
        }
        Consumer<PaymentSplitSheet.Mode> openPaymentSheet = mode -> {
            try {
                String code = currency.getText().toString();
                paymentSheet = new PaymentSplitSheet(activity, forms, this.trip, mode, payerId, personal, custom, code,
                        payments, paymentCurrency, selected -> {
                    payerId = selected.payerId;
                    personal = selected.personal;
                    custom = selected.custom;
                    payments = selected.payments;
                    paymentCurrency = selected.currency;
                    if (payments != null) {
                        if (payments.isMultiCurrency()) {
                            custom = null;
                        } else {
                            currency.setText(paymentCurrency);
                            amount.setText(Money.amountText(payments.total, paymentCurrency));
                        }
                    } else if (custom != null) amount.setText(Money.amountText(custom.total, custom.currency));
                    updateAmountDisplay();
                    updatePaymentSummary();
                }, showError);
                paymentSheet.show(() -> {
                    if (customPending) {
                        customPending = false;
                        updatePaymentSummary();
                    }
                });
            } catch (IllegalArgumentException invalid) {
                if (customPending) {
                    customPending = false;
                    updatePaymentSummary();
                }
                showError.accept(invalid);
            }
        };
        paymentControl = new LinearLayout(activity);
        paymentControl.setId(View.generateViewId());
        paymentControl.setOrientation(VERTICAL);
        payerRow = new LinearLayout(activity);
        payerRow.setOrientation(HORIZONTAL);
        payerRow.setGravity(Gravity.CENTER_VERTICAL);
        payerRow.setBaselineAligned(false);
        payerRow.setFocusable(true);
        payerRow.setPadding(0, dp(2), 0, dp(2));
        paymentCaption = style.text("付款人", LedgerStyle.LABEL, style.muted);
        paymentCaption.setIncludeFontPadding(false);
        payerRow.addView(paymentCaption, new LayoutParams(-2, -2));
        payerBadge = style.text("", LedgerStyle.LABEL, style.title);
        payerBadge.setTypeface(LedgerStyle.MEDIUM);
        payerBadge.setIncludeFontPadding(false);
        payerBadge.setBackground(style.glass(LedgerStyle.PILL_RADIUS));
        payerBadge.setPaddingRelative(dp(13), dp(7), dp(11), dp(7));
        LedgerStyle.pressFeedback(payerRow);
        payerBadge.setMaxLines(1);
        payerBadge.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams badgeParams = new LayoutParams(-2, -2);
        badgeParams.setMarginStart(dp(10));
        payerRow.addView(payerBadge, badgeParams);
        payerRow.setOnClickListener(v -> {
            LedgerStyle.hapticTick(v);
            List<String> choices = new ArrayList<>(this.trip.people() + 1);
            for (int i = 0; i < this.trip.people(); i++) {
                String m = this.trip.member(i);
                choices.add(this.trip.nameOf(m) + (m.equals(this.trip.localPerson) ? "（我）" : ""));
            }
            if (this.trip.people() > 1) choices.add("多人付款");
            int selectedIndex = payments != null ? this.trip.people() : Math.max(0, this.trip.indexOf(payerId));
            style.showChoices(payerBadge, choices, selectedIndex, pos -> {
                if (pos < this.trip.people()) {
                    payerId = this.trip.member(pos);
                    payments = null;
                    paymentCurrency = "";
                    updateAmountDisplay();
                    updatePaymentSummary();
                } else {
                    openPaymentSheet.accept(PaymentSplitSheet.Mode.MULTI_PAYER);
                }
            });
        });
        paymentControl.addView(payerRow, fullWidth(6));

        splitTrack = style.segments();
        splitShared = splitSegment("全员平摊", v -> {
            LedgerStyle.hapticTick(v);
            personal = false;
            custom = null;
            updatePaymentSummary();
        });
        splitPersonal = splitSegment("仅付款人", v -> {
            LedgerStyle.hapticTick(v);
            personal = true;
            custom = null;
            updatePaymentSummary();
        });
        splitCustom = splitSegment("自定义", v -> {
            LedgerStyle.hapticTick(v);
            if (payments != null && payments.isMultiCurrency()) {
                showError.accept(new IllegalArgumentException("多币种多人付款暂不支持自定义分摊，请选择全员平摊或各自承担"));
                return;
            }
            customPending = true;
            updatePaymentSummary();
            openPaymentSheet.accept(PaymentSplitSheet.Mode.CUSTOM_SPLIT);
        });
        splitTrack.addView(splitShared, new LayoutParams(0, -2, 1));
        splitTrack.addView(splitPersonal, new LayoutParams(0, -2, 1));
        splitTrack.addView(splitCustom, new LayoutParams(0, -2, 1));
        paymentControl.addView(splitTrack, fullWidth(0));
        entryCard.addView(paymentControl, fullWidth(LedgerStyle.CONTROL_GAP));
        updateAmountDisplay();
        updatePaymentSummary();
        note = forms.expenseNote(entryCard, trip.id, state == null ? "" : state.getString("note", ""), false);
        note.hideCategoryMenu();
        attachment = receipts.besideNote(note.input, trip, null, null);
        style.noteRow((View) attachment.getParent());
        categoryChips = new LinearLayout(activity);
        categoryChips.setOrientation(HORIZONTAL);
        categoryChips.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < ExpenseCategory.SHORTCUTS.size(); i++) {
            ExpenseCategory choice = ExpenseCategory.SHORTCUTS.get(i);
            TextView chip = style.text(choice.label, LedgerStyle.CAPTION, style.ink);
            chip.setTypeface(LedgerStyle.MEDIUM);
            chip.setGravity(Gravity.CENTER);
            chip.setIncludeFontPadding(false);
            chip.setMinHeight(dp(44));
            int iconId = switch (choice) {
                case TRANSPORT -> R.drawable.ic_category_train;
                case LODGING -> R.drawable.ic_category_bed;
                case MEALS -> R.drawable.ic_category_meal;
                default -> 0;
            };
            if (iconId != 0) {
                chip.setCompoundDrawablesRelativeWithIntrinsicBounds(iconId, 0, 0, 0);
                chip.setCompoundDrawablePadding(dp(5));
                chip.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(style.ink));
            }
            GradientDrawable selected = style.rounded(style.primary, 0, LedgerStyle.PILL_RADIUS);
            android.graphics.drawable.StateListDrawable faces = new android.graphics.drawable.StateListDrawable();
            faces.addState(new int[]{android.R.attr.state_selected}, selected);
            faces.addState(new int[0], style.rounded(style.soft, style.stroke, LedgerStyle.PILL_RADIUS));
            chip.setBackground(new android.graphics.drawable.InsetDrawable(
                    style.ripple(faces, LedgerStyle.PILL_RADIUS), 0, dp(4), 0, dp(4)));
            chip.setPadding(dp(11), dp(4), dp(11), dp(4));
            chip.setFocusable(true);
            LedgerStyle.pressFeedback(chip);
            chip.setTag(choice);
            chip.setContentDescription("分类快捷选择，" + choice.label);
            chip.setOnClickListener(v -> {
                LedgerStyle.hapticTick(v);
                note.toggleCategory(choice);
            });
            LayoutParams chipParams = new LayoutParams(-2, -2);
            if (i + 1 < ExpenseCategory.SHORTCUTS.size()) chipParams.setMarginEnd(dp(8));
            categoryChips.addView(chip, chipParams);
        }
        categoryScroll = new HorizontalScrollView(activity);
        categoryScroll.setHorizontalScrollBarEnabled(false);
        categoryScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        categoryScroll.addView(categoryChips, new HorizontalScrollView.LayoutParams(-2, -2));
        entryCard.addView(categoryScroll, fullWidth(LedgerStyle.ITEM_GAP));
        note.setOnCategoryChanged(this::updateCategoryChips);
        updateCategoryChips();
        FormInput.next(amount, currency);
        FormInput.next(currency, note.field);
        FormInput.done(note.field);
        save = style.button("保存", LedgerStyle.Action.PRIMARY, null);
        savingStatus = style.text("正在保存…", LedgerStyle.CAPTION, style.muted);
        savingStatus.setGravity(Gravity.CENTER_HORIZONTAL);
        savingStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        savingStatus.setVisibility(GONE);
        showSubmitting = submitting -> {
            amount.setEnabled(!submitting && custom == null && payments == null);
            currency.setEnabled(!submitting && (payments == null || !payments.isMultiCurrency()));
            note.setEnabled(!submitting);
            for (int i = 0; i < categoryChips.getChildCount(); i++) categoryChips.getChildAt(i).setEnabled(!submitting);
            payerRow.setEnabled(!submitting);
            splitShared.setEnabled(!submitting);
            splitPersonal.setEnabled(!submitting);
            splitCustom.setEnabled(!submitting);
            paymentControl.setAlpha(submitting ? .55f : 1);
            attachment.setEnabled(!submitting);
            save.setEnabled(!submitting);
            savingStatus.setVisibility(submitting ? VISIBLE : GONE);
        };
        if (drafts.isSubmitting(trip.id)) showSubmitting.accept(true);
        save.setOnClickListener(view -> {
            LedgerStore.Trip current = this.trip;
            if (drafts.isSubmitting(current.id)) return;
            try {
                ExpensePayments actualPayments = payments;
                String code = actualPayments != null && actualPayments.isMultiCurrency()
                        ? actualPayments.primaryCurrency() : Money.code(currency.getText().toString());
                String who = payerId;
                boolean personalMode = personal;
                LedgerActions.CustomSplit split = custom;
                String rawAmount = amount.getText().toString(), rawNote = note.value();
                if (receipts.picking()) throw new IllegalStateException("正在读取小票，请稍候");
                if (split != null && !code.equals(split.currency))
                    throw new IllegalArgumentException("货币已更改，请重新确认自定义分摊");
                if (actualPayments != null && !actualPayments.isMultiCurrency() && !code.equals(paymentCurrency))
                    throw new IllegalArgumentException("货币已更改，请重新确认多人付款");
                String draft = receipts.draft(current.id);
                Bundle submittedForm = snapshot();
                drafts.beginSave(current.id, submittedForm);
                showSubmitting.accept(true);
                QuickEntryDrafts.LastSaved[] saved = new QuickEntryDrafts.LastSaved[1];
                ledgerActions.submit(() -> {
                    ReceiptImage image = receipts.draftImage(draft);
                    LedgerStore.Event event = ledgerActions.addExpense(current, who, code, rawAmount,
                            personalMode, split, actualPayments, rawNote, image);
                    String summary = actualPayments != null && actualPayments.isMultiCurrency()
                            ? "多币种支出" : Money.format(event.data.optLong("amount"), event.data.optString("currency"));
                    saved[0] = new QuickEntryDrafts.LastSaved(current.id, event.id, summary, submittedForm, image);
                }, () -> {
                    try {
                        receipts.clearDraft(current.id, draft);
                        if (actualPayments != null && actualPayments.isMultiCurrency()) {
                            for (String c : actualPayments.totalsByCurrency().keySet())
                                currencyHistory.remember(current.id, c, c);
                        } else {
                            currencyHistory.remember(current.id, code, code);
                        }
                        noteHistory.remember(current.id, rawNote);
                        uiPrefs.edit().putString("payer:" + current.id, who)
                                .putString("mode:" + current.id, personalMode ? "personal" : "shared").apply();
                        drafts.recordSaved(saved[0]);
                    } catch (RuntimeException preferencesError) {
                        SyncLog.write(activity, SyncLog.Event.UI_REFRESH, preferencesError);
                    } finally { drafts.finishSave(current.id, null); }
                }, error -> drafts.finishSave(current.id, error));
            } catch (Exception e) {
                LedgerStyle.hapticReject(save);
                showError.accept(e);
            }
        });
        LayoutParams saveSpacing = fullWidth(LedgerStyle.ITEM_GAP);
        saveSpacing.topMargin = dp(LedgerStyle.ITEM_GAP);
        entryCard.addView(save, saveSpacing);
        entryCard.addView(savingStatus, fullWidth(0));

        cashCard = new LinearLayout(activity);
        cashCard.setOrientation(LinearLayout.VERTICAL);
        style.panel(cashCard, LedgerStyle.CARD_RADIUS);
        cashCard.setPadding(inset, dp(14), inset, dp(14));
        addView(cashCard, fullWidth(0));
        cashCaption = style.sectionHeading("现金管理");
        cashCard.addView(cashCaption, fullWidth(0));
        cashActions = new LinearLayout(activity);
        cashActions.setBaselineAligned(false);
        cashCard.addView(cashActions, fullWidth(0));
        addCashAction(LedgerReview.CASH_LABEL, R.drawable.ic_ledger_cash_in,
                R.color.ledger_cash_in_bg, R.color.ledger_cash_in_fg, latestTrip, forms::moneyIn);
        if (trip.people() > 1)
            addCashAction("成员还款", R.drawable.ic_ledger_cash_repayment,
                    R.color.ledger_cash_repay_bg, R.color.ledger_cash_repay_fg, latestTrip, forms::transfer);
        addCashAction("换汇", R.drawable.ic_ledger_cash_exchange,
                R.color.ledger_cash_exchange_bg, R.color.ledger_cash_exchange_fg, latestTrip, forms::exchange);
        applyPresentation();
        amount.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                if (viewportWidth > 0) fitAmountColumns(viewportWidth - entryCard.getPaddingLeft() - entryCard.getPaddingRight());
            }
            @Override public void afterTextChanged(Editable value) { }
        });
    }

    /** Resizing changes the presentation of the same inputs, including while the keyboard is open. */
    void fitViewport(int width, int height, boolean keyboardVisible) {
        float available = (height - dp(COMPACT_HEIGHT)) / (float) dp(ROOMY_HEIGHT - COMPACT_HEIGHT);
        float growth = keyboardVisible ? 0 : Math.max(0, Math.min(1, available));
        // Distribute surplus height over eight insets, keeping input sizes and the keyboard fixed.
        int extra = keyboardVisible ? 0 : Math.max(0, Math.min(12, (height - dp(ROOMY_HEIGHT)) / dp(8)));
        if (viewportWidth == width && expansion == growth && tallGap == extra) return;
        viewportWidth = width;
        expansion = growth;
        tallGap = extra;
        applyPresentation();
    }

    private int between(int compact, int roomy) {
        return compact + Math.round((roomy - compact) * expansion);
    }

    private void applyPresentation() {
        int hPad = dp(viewportWidth > 0 && viewportWidth < dp(326) ? 12 : LedgerStyle.PAGE_INSET);
        int entryVPad = dp(between(9, 20) + tallGap / 2);
        entryCard.setPadding(hPad, entryVPad, hPad, entryVPad);
        cashCard.setPadding(hPad, dp(between(8, 18) + tallGap / 2), hPad, dp(between(6, 18) + tallGap / 2));
        space(entryCard, 0, between(8, 16) + tallGap / 2);
        space(amountArea, 0, between(4, 14));
        space(payerRow, 0, between(2, 12));
        space(paymentControl, 0, between(8, 18));
        space((View) attachment.getParent(), 0, between(2, 10));
        space(categoryScroll, 0, between(6, 16) + tallGap / 2);
        space(save, 0, 0);
        space(cashCaption, 0, between(2, 12));
        space(amount, 0, 0);
        space(currencyInput.row, 0, 0);
        paymentCaption.setTextSize(between(14, LedgerStyle.ENTRY_LABEL));
        cashCaption.setTextSize(between(15, 18));
        int amountPad = dp(between(2, 12) + tallGap / 2);
        amountArea.setPaddingRelative(0, amountPad, 0, amountPad);
        amount.setTextSize(between(40, LedgerStyle.ENTRY_AMOUNT));
        preferredAmountSize = amount.getTextSize();
        amount.setMinimumHeight(dp(between(48, 72)));
        currency.setTextSize(17);
        payerBadge.setTextSize(between(15, 17));
        payerRow.setMinimumHeight(dp(44));
        int segmentSp = between(13, 15);
        for (int i = 0; i < splitTrack.getChildCount(); i++) {
            TextView option = (TextView) splitTrack.getChildAt(i);
            option.setTextSize(segmentSp);
            option.setMinHeight(dp(44));
        }
        for (int i = 0; i < categoryChips.getChildCount(); i++)
            ((TextView) categoryChips.getChildAt(i)).setTextSize(between(13, 14));
        note.field.setTextSize(between(16, 17));
        note.field.setMinimumHeight(dp(between(48, 54)));
        save.setTextSize(between(16, 18));
        buttonHeight(save, between(46, 58));
        for (int i = 0; i < cashActions.getChildCount(); i++) ((CashAction) cashActions.getChildAt(i)).fit();
        if (viewportWidth > 0) {
            int contentWidth = viewportWidth - entryCard.getPaddingLeft() - entryCard.getPaddingRight();
            fitAmountColumns(contentWidth);
            fitCategoryChips(contentWidth);
            fitCashActions(contentWidth);
        }
    }

    private void fitAmountColumns(int contentWidth) {
        if (amountRow.getVisibility() != VISIBLE) return;
        // Reserve the same end column for all codes, including while the number pad is open.
        int gap = dp(20);
        int available = Math.max(1, contentWidth - amountArea.getPaddingLeft() - amountArea.getPaddingRight());
        int codeWidth = Math.min(available / 2, LedgerStyle.textWidth(currency, "WWW")
                + currencyInput.historyButton.getLayoutParams().width + dp(4));
        if (currencyBox.getLayoutParams().width != codeWidth) {
            amountBox.setLayoutParams(new LayoutParams(0, -2, 1));
            LayoutParams code = new LayoutParams(codeWidth, -2);
            code.setMarginStart(gap);
            currencyBox.setLayoutParams(code);
        }
        measurePaint.set(amount.getPaint());
        measurePaint.setTextSize(preferredAmountSize);
        CharSequence entered = amount.getText();
        float amountTextWidth = Math.max(measurePaint.measureText("0.00"),
                measurePaint.measureText(entered, 0, Math.min(64, entered.length())));
        int amountPadding = amount.getCompoundPaddingLeft() + amount.getCompoundPaddingRight() + dp(7);
        int limit = available - codeWidth - gap - amountPadding;
        float scale = Math.max(.4f, Math.min(1f, limit / amountTextWidth));
        float fontSize = preferredAmountSize * scale;
        if (Math.abs(fontSize - amount.getTextSize()) >= .5f)
            amount.setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize);
    }

    private int cashActionsWidth() {
        int children = cashActions.getChildCount();
        int minimum = 0;
        for (int i = 0; i < children; i++) {
            CashAction action = (CashAction) cashActions.getChildAt(i);
            minimum = Math.max(minimum, action.minimumColumnWidth());
        }
        return minimum * children + dp(LedgerStyle.CONTROL_GAP) * (children - 1);
    }

    private void fitCashActions(int contentWidth) {
        int children = cashActions.getChildCount();
        int gap = dp(LedgerStyle.CONTROL_GAP);
        boolean stack = cashActionsWidth() > contentWidth;
        cashActions.setOrientation(stack ? VERTICAL : HORIZONTAL);
        for (int i = 0; i < children; i++) {
            CashAction action = (CashAction) cashActions.getChildAt(i);
            action.layoutLabel(stack);
            LayoutParams size = new LayoutParams(stack ? -1 : 0, stack ? -2 : -1, stack ? 0 : 1);
            if (i > 0) {
                if (stack) size.topMargin = dp(LedgerStyle.ITEM_GAP);
                else size.setMarginStart(gap / 2);
            }
            if (!stack && i + 1 < children) size.setMarginEnd(gap / 2);
            action.setLayoutParams(size);
        }
    }

    private void space(View control, int topGap, int bottomGap) {
        LayoutParams params = (LayoutParams) control.getLayoutParams();
        params.topMargin = dp(topGap);
        params.bottomMargin = dp(bottomGap);
        control.setLayoutParams(params);
    }

    private void addCashAction(String label, int icon, int badgeBg, int badgeFg,
                               Supplier<LedgerStore.Trip> latestTrip, Consumer<LedgerStore.Trip> openForm) {
        CashAction action = new CashAction(label, icon, badgeBg, badgeFg, () -> {
            LedgerStore.Trip current = latestTrip.get();
            if (current != null) openForm.accept(current);
        });
        LayoutParams width = new LayoutParams(0, -1, 1);
        if (cashActions.getChildCount() > 0) width.setMarginStart(dp(LedgerStyle.CONTROL_GAP));
        cashActions.addView(action, width);
    }

    private final class CashAction extends LinearLayout {
        private final TextView label;
        private final FrameLayout badge;
        private final ImageView icon;

        CashAction(String title, int glyph, int badgeBg, int badgeFg, Runnable open) {
            super(QuickEntryPanel.this.getContext());
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            setBackground(style.ripple(style.glass(LedgerStyle.CONTROL_RADIUS), LedgerStyle.CONTROL_RADIUS));
            setPadding(dp(3), dp(6), dp(3), dp(6));
            LedgerStyle.pressFeedback(this);
            setContentDescription(title);
            setFocusable(true);
            setOnClickListener(view -> open.run());

            badge = new FrameLayout(getContext());
            badge.setBackground(style.rounded(getContext().getColor(badgeBg), 0, 12));
            badge.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            icon = new ImageView(getContext());
            icon.setImageResource(glyph);
            icon.setColorFilter(getContext().getColor(badgeFg));
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            badge.addView(icon, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
            addView(badge, new LayoutParams(dp(36), dp(36)));

            label = style.text(title, LedgerStyle.BODY, style.title);
            label.setTypeface(LedgerStyle.MEDIUM);
            label.setGravity(Gravity.CENTER);
            label.setIncludeFontPadding(false);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(label, new LayoutParams(-1, -2));
        }

        void fit() {
            setMinimumHeight(dp(between(56, 88)));
            resizeIcon(badge, between(32, 38));
            int glyphSize = dp(between(18, 21));
            FrameLayout.LayoutParams iconParams = (FrameLayout.LayoutParams) icon.getLayoutParams();
            iconParams.width = iconParams.height = glyphSize;
            icon.setLayoutParams(iconParams);
            label.setTextSize(between(13, 15));
            label.setPadding(0, dp(between(5, 7)), 0, 0);
        }

        int minimumColumnWidth() {
            return LedgerStyle.textWidth(label) + 2 * dp(3) + dp(2);
        }

        void layoutLabel(boolean stack) {
            setOrientation(stack ? HORIZONTAL : VERTICAL);
            setGravity(stack ? Gravity.CENTER_VERTICAL | Gravity.START : Gravity.CENTER);
            int side = dp(stack ? 14 : 3);
            setPadding(side, dp(6), side, dp(6));
            label.setGravity(stack ? Gravity.START : Gravity.CENTER);
            label.setLayoutParams(stack ? new LayoutParams(0, -2, 1) : new LayoutParams(-1, -2));
            if (stack) label.setPaddingRelative(dp(LedgerStyle.CONTROL_GAP), 0, 0, 0);
        }

        @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
    }

    private void updateCategoryChips() {
        ExpenseCategory current = note.category();
        for (int i = 0; i < categoryChips.getChildCount(); i++) {
            TextView chip = (TextView) categoryChips.getChildAt(i);
            boolean active = chip.getTag() == current;
            chip.setSelected(active);
            int color = active ? style.onPrimary : style.ink;
            chip.setTextColor(color);
            chip.setTypeface(active ? android.graphics.Typeface.DEFAULT_BOLD : LedgerStyle.MEDIUM);
            chip.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(color));
        }
    }

    private void fitCategoryChips(int width) {
        int count = categoryChips.getChildCount();
        if (count == 0) return;
        for (int i = 0; i < count; i++) {
            TextView chip = (TextView) categoryChips.getChildAt(i);
            LayoutParams params = (LayoutParams) chip.getLayoutParams();
            width -= LedgerStyle.textWidth(chip) - chip.getPaddingLeft() - chip.getPaddingRight()
                    + params.getMarginEnd();
        }
        // Leave oversized text horizontally scrollable instead of squeezing icons or labels.
        int side = Math.max(dp(8), Math.min(dp(14), width / (2 * count)));
        for (int i = 0; i < count; i++) {
            categoryChips.getChildAt(i).setPadding(side, dp(4), side, dp(4));
        }
    }

    private void resizeIcon(View icon, int size) {
        LayoutParams square = (LayoutParams) icon.getLayoutParams();
        square.width = square.height = dp(size);
        icon.setLayoutParams(square);
    }

    private void buttonHeight(Button button, int height) {
        button.setMinHeight(dp(height));
        button.setMinimumHeight(dp(height));
    }

    private static TextView captionFor(LinearLayout group, EditText field) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof TextView && child.getLabelFor() == field.getId()) return (TextView) child;
        }
        throw new IllegalStateException("Quick entry field is missing its label");
    }

    void rememberDraft() { drafts.remember(trip.id, snapshot()); }
    void setSubmitting(boolean value) { showSubmitting.accept(value); }

    private Bundle snapshot() {
        String rawAmount = amount.getText().toString(), rawNote = note.value();
        String rawCurrency = currency.getText().toString();
        String member = payerId;
        if (rawAmount.isEmpty() && rawNote.isEmpty() && rawCurrency.equals(defaultCurrency) &&
                member.equals(defaultPayer) && personal == defaultPersonal && custom == null && payments == null) return null;
        Bundle state = new Bundle();
        state.putString("amount", rawAmount);
        state.putString("currency", rawCurrency);
        state.putString("note", rawNote);
        state.putString("payer", member);
        state.putBoolean("personal", personal);
        if (custom != null) {
            String[] shares = new String[trip.people()];
            for (int i = 0; i < shares.length; i++)
                shares[i] = Money.amountText(custom.share(trip.member(i)), custom.currency);
            state.putString("shareCurrency", custom.currency);
            state.putStringArray("shares", shares);
        }
        if (payments != null) {
            String[] values = new String[trip.people()];
            String[] curs = new String[trip.people()];
            for (int i = 0; i < values.length; i++) {
                String seat = trip.member(i);
                String mCur = payments.currencyOf(seat, paymentCurrency);
                curs[i] = mCur;
                values[i] = Money.amountText(payments.minor(seat), mCur);
            }
            state.putString("paymentCurrency", paymentCurrency);
            state.putStringArray("paymentCurrencies", curs);
            state.putStringArray("payments", values);
        }
        return state;
    }

    void updateRoster(LedgerStore.Trip latest) {
        if (!latest.id.equals(trip.id) || latest.seatNames.equals(trip.seatNames)) return;
        trip = latest;
        if (paymentSheet != null) paymentSheet.updateRoster(latest);
        updatePaymentSummary();
    }

    private TextView splitSegment(String label, OnClickListener onClick) {
        TextView seg = style.text(label, LedgerStyle.CAPTION, style.muted);
        seg.setTypeface(LedgerStyle.MEDIUM);
        seg.setGravity(Gravity.CENTER);
        seg.setIncludeFontPadding(false);
        seg.setBackground(style.ripple(null, LedgerStyle.PILL_RADIUS));
        seg.setPadding(dp(3), dp(5), dp(3), dp(5));
        seg.setFocusable(true);
        seg.setContentDescription("分摊方式，" + label);
        LedgerStyle.pressFeedback(seg);
        seg.setOnClickListener(onClick);
        return seg;
    }

    private void styleSegment(TextView seg, boolean active) {
        seg.setSelected(active);
        seg.setTextColor(active ? style.primary : style.muted);
        seg.setTypeface(active ? android.graphics.Typeface.DEFAULT_BOLD : LedgerStyle.MEDIUM);
    }

    private void updateAmountDisplay() {
        boolean mixed = payments != null && payments.isMultiCurrency();
        amountRow.setVisibility(mixed ? GONE : VISIBLE);
        mixedTotals.setVisibility(mixed ? VISIBLE : GONE);
        if (mixed) mixedTotals.show(payments.totalsByCurrency(), paymentCurrency);
        else if (viewportWidth > 0)
            fitAmountColumns(viewportWidth - entryCard.getPaddingLeft() - entryCard.getPaddingRight());
    }

    private void updatePaymentSummary() {
        String person = trip.nameOf(payerId) + (payerId.equals(trip.localPerson) ? "（我）" : "");
        if (payments != null) person = payments.amounts().size() + " 人付款";
        payerBadge.setText(person);
        android.graphics.drawable.Drawable arrow = getContext().getDrawable(R.drawable.ic_ledger_down);
        arrow.setBounds(0, 0, dp(16), dp(16));
        payerBadge.setCompoundDrawablesRelative(null, null, arrow, null);
        payerBadge.setCompoundDrawablePadding(dp(4));
        payerBadge.setTextColor(style.title);
        payerRow.setContentDescription("付款人，" + person + "，点按切换");
        String personalOption = payments == null ? "仅付款人" : "各自承担";
        splitPersonal.setText(personalOption);
        splitPersonal.setContentDescription("分摊方式，" + personalOption);
        int active = (custom != null || customPending) ? 2 : personal ? 1 : 0;
        splitTrack.select(active);
        styleSegment(splitShared, active == 0);
        styleSegment(splitPersonal, active == 1);
        styleSegment(splitCustom, active == 2);
        amount.setEnabled(!drafts.isSubmitting(trip.id) && custom == null && payments == null);
        currency.setEnabled(!drafts.isSubmitting(trip.id) && (payments == null || !payments.isMultiCurrency()));
    }

    @Override protected void onDetachedFromWindow() {
        if (paymentSheet != null) paymentSheet.dismiss();
        super.onDetachedFromWindow();
    }

    private LayoutParams fullWidth(int bottomGap) {
        LayoutParams params = new LayoutParams(-1, -2);
        params.bottomMargin = dp(bottomGap);
        return params;
    }

    private int dp(int value) { return style.dp(value); }
}
