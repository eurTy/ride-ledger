package com.rideledger;

import android.app.Activity;
import android.content.SharedPreferences;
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
    private static final int ROOMY_HEIGHT = 590;
    private static final int MAX_CONTROL_GROWTH = 24;
    private final LedgerStyle style;
    private final QuickEntryDrafts drafts;
    private LedgerStore.Trip trip;
    private final FrameLayout amountArea;
    private final LinearLayout entryCard, cashCard, amountRow, amountBox, currencyBox;
    private final PaymentTotalsView mixedTotals;
    private final LinearLayout paymentControl, payerRow, splitTrack, cashActions, categoryChips;
    private final HorizontalScrollView categoryScroll;
    private final TextView amountCaption, paymentCaption, payerBadge, splitShared, splitPersonal, splitCustom, noteCaption, cashCaption;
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
    private int verticalGrowth = -1, viewportWidth;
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
        entryCard = new LinearLayout(activity);
        entryCard.setOrientation(LinearLayout.VERTICAL);
        int inset = dp(LedgerStyle.PAGE_INSET);
        entryCard.setPadding(inset, dp(16), inset, dp(16));
        entryCard.setBackground(style.card());
        entryCard.setElevation(dp(1));
        addView(entryCard, fullWidth(LedgerStyle.SECTION_GAP));

        amountArea = new FrameLayout(activity);
        amountArea.setBackground(style.rounded(style.soft, 0, 14));
        amountRow = new LinearLayout(activity);
        amountRow.setOrientation(LinearLayout.HORIZONTAL);
        amountRow.setBaselineAligned(false);
        amountBox = new LinearLayout(activity);
        amountBox.setOrientation(LinearLayout.VERTICAL);
        amount = forms.compactAmount(amountBox, "支付金额", "0.00", LedgerStyle.CAPTION);
        amountCaption = captionFor(amountBox, amount);
        amount.setTextColor(style.title);
        amount.setTypeface(LedgerStyle.MEDIUM);
        amount.setPaddingRelative(0, amount.getPaddingTop(), amount.getPaddingEnd(), amount.getPaddingBottom());
        style.inputUnderline(amount, style.stroke);
        currencyBox = forms.addAmountColumns(amountRow, amountBox);
        defaultCurrency = currencyHistory.quickDefault(trip.id);
        currencyInput = forms.quickCurrencyField(currencyBox, trip.id, defaultCurrency);
        currency = currencyInput.field;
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
        paymentControl.setPadding(0, dp(2), 0, dp(2));
        payerRow = new LinearLayout(activity);
        payerRow.setOrientation(HORIZONTAL);
        payerRow.setGravity(Gravity.CENTER_VERTICAL);
        payerRow.setBaselineAligned(true);
        payerRow.setFocusable(true);
        payerRow.setPadding(0, dp(2), 0, dp(2));
        paymentCaption = style.text("付款人：", LedgerStyle.LABEL, style.muted);
        paymentCaption.setIncludeFontPadding(false);
        payerRow.addView(paymentCaption, new LayoutParams(-2, -2));
        payerBadge = style.text("", LedgerStyle.LABEL, style.title);
        payerBadge.setTypeface(LedgerStyle.MEDIUM);
        payerBadge.setIncludeFontPadding(false);
        payerBadge.setPadding(dp(4), dp(4), dp(8), dp(4));
        payerBadge.setBackground(style.ripple(null, 8));
        payerBadge.setMaxLines(1);
        payerBadge.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams badgeParams = new LayoutParams(-2, -2);
        badgeParams.setMarginStart(dp(2));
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

        splitTrack = new LinearLayout(activity);
        splitTrack.setOrientation(HORIZONTAL);
        splitTrack.setPadding(dp(3), dp(3), dp(3), dp(3));
        splitTrack.setBackground(style.rounded(style.soft, 0, 18));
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
        noteCaption = captionFor(entryCard, note.field);
        style.inputUnderline(note.field, style.stroke);
        attachment = receipts.besideNote(note.input, trip, null, null);
        categoryChips = new LinearLayout(activity);
        categoryChips.setOrientation(HORIZONTAL);
        categoryChips.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < ExpenseCategory.SHORTCUTS.size(); i++) {
            ExpenseCategory choice = ExpenseCategory.SHORTCUTS.get(i);
            TextView chip = style.text(choice.label, LedgerStyle.CAPTION, style.muted);
            chip.setTypeface(LedgerStyle.MEDIUM);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(dp(40));
            chip.setPadding(dp(16), dp(6), dp(16), dp(6));
            chip.setFocusable(true);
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
        save = style.button("保存这笔支出", LedgerStyle.Action.PRIMARY, null);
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
        cashCard.setPadding(inset, dp(14), inset, dp(14));
        cashCard.setBackground(style.card());
        cashCard.setElevation(dp(1));
        addView(cashCard, fullWidth(0));
        cashCaption = style.heading("现金管理", LedgerStyle.CAPTION);
        cashCaption.setTextColor(style.muted);
        cashCaption.setIncludeFontPadding(false);
        cashCard.addView(cashCaption, fullWidth(LedgerStyle.ITEM_GAP));
        cashActions = new LinearLayout(activity);
        cashActions.setBaselineAligned(false);
        cashCard.addView(cashActions, fullWidth(0));
        addCashAction(LedgerReview.CASH_LABEL, R.drawable.ic_ledger_cash_in, 0xFFEAE8DC, 0xFF4B5D3F, latestTrip, forms::moneyIn);
        if (trip.people() > 1)
            addCashAction("成员还款", R.drawable.ic_ledger_cash_repayment, style.accentBlueBg, style.accentBlue, latestTrip, forms::transfer);
        addCashAction("换汇", R.drawable.ic_ledger_cash_exchange, style.accentAmberBg, style.accentAmber, latestTrip, forms::exchange);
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
        int growth = !keyboardVisible && height >= dp(ROOMY_HEIGHT)
                ? Math.min(MAX_CONTROL_GROWTH, (height - dp(ROOMY_HEIGHT)) / dp(8)) : -1;
        if (growth >= 0 && cashActionsWidth(14) > width - cashCard.getPaddingLeft() - cashCard.getPaddingRight())
            growth = -1;
        if (viewportWidth == width && verticalGrowth == growth) return;
        viewportWidth = width;
        verticalGrowth = growth;
        applyPresentation();
    }

    private void applyPresentation() {
        boolean tall = verticalGrowth >= 0;
        int growth = Math.max(verticalGrowth, 0);
        int hPad = dp(LedgerStyle.PAGE_INSET);
        int entryVPad = dp(tall ? 16 : 12);
        entryCard.setPadding(hPad, entryVPad, hPad, entryVPad);
        int cashVPad = dp(tall ? 14 : 10);
        cashCard.setPadding(hPad, cashVPad, hPad, cashVPad);
        int sectionGap = tall ? 12 + growth / 6 : LedgerStyle.CONTROL_GAP;
        int itemGap = tall ? 8 : LedgerStyle.ITEM_GAP;
        space(entryCard, 0, tall ? 12 : LedgerStyle.CONTROL_GAP);
        space(amountArea, 0, tall ? 10 : LedgerStyle.CONTROL_GAP);
        space(paymentControl, 0, sectionGap);
        space(noteCaption, 0, itemGap);
        space(categoryScroll, 0, itemGap);
        space(save, tall ? 12 : itemGap, 0);
        space(cashCaption, 0, tall ? 10 : itemGap);

        int label = tall ? 14 : LedgerStyle.CAPTION;
        amountCaption.setTextSize(label);
        currencyInput.caption.setTextSize(label);
        paymentCaption.setTextSize(label);
        noteCaption.setTextSize(label);
        cashCaption.setTextSize(label);
        amountArea.setPaddingRelative(dp(16), dp(tall ? 14 : 8), dp(16), dp(tall ? 14 : 6));
        amount.setTextSize(tall ? 42 : LedgerStyle.QUICK_AMOUNT);
        preferredAmountSize = amount.getTextSize();
        int amountHeight = tall ? 62 : LedgerStyle.COMPACT_HEIGHT;
        amount.setMinimumHeight(dp(amountHeight));
        currency.setTextSize(tall ? 18 : 16);
        int currencyHeight = amountHeight;
        currency.setMinimumHeight(dp(currencyHeight));
        currencyInput.historyButton.setTextSize(tall ? 17 : 16);
        LayoutParams historySize = (LayoutParams) currencyInput.historyButton.getLayoutParams();
        historySize.height = dp(currencyHeight);
        currencyInput.historyButton.setLayoutParams(historySize);

        paymentCaption.setTextSize(tall ? 14 : LedgerStyle.LABEL);
        payerBadge.setTextSize(tall ? 14 : LedgerStyle.LABEL);
        int segHeight = dp(tall ? 38 : 34);
        splitShared.setMinHeight(segHeight);
        splitPersonal.setMinHeight(segHeight);
        splitCustom.setMinHeight(segHeight);
        note.field.setTextSize(tall ? 16 : LedgerStyle.BODY);
        note.field.setMinimumHeight(dp(tall ? 50 : LedgerStyle.CONTROL_HEIGHT));
        resizeIcon(attachment, LedgerStyle.CONTROL_HEIGHT);
        save.setTextSize(tall ? 17 : LedgerStyle.BODY);
        buttonHeight(save, tall ? 54 : LedgerStyle.CONTROL_HEIGHT);

        for (int i = 0; i < cashActions.getChildCount(); i++) ((CashAction) cashActions.getChildAt(i)).fit(tall, growth);
        if (viewportWidth > 0) {
            int contentWidth = viewportWidth - entryCard.getPaddingLeft() - entryCard.getPaddingRight();
            fitAmountColumns(contentWidth);
            fitCashActions(contentWidth);
        }
    }

    private void fitAmountColumns(int contentWidth) {
        if (amountRow.getVisibility() != VISIBLE) return;
        int gap = dp(LedgerStyle.CONTROL_GAP);
        int available = contentWidth - amountArea.getPaddingLeft() - amountArea.getPaddingRight();
        int codeMinimum = LedgerStyle.textWidth(currency, "WWW")
                + currencyInput.historyButton.getLayoutParams().width + dp(2);
        measurePaint.set(amount.getPaint());
        measurePaint.setTextSize(preferredAmountSize);
        CharSequence entered = amount.getText();
        float amountTextWidth = Math.max(measurePaint.measureText("000.00"),
                measurePaint.measureText(entered, 0, Math.min(64, entered.length())));
        int amountPadding = amount.getCompoundPaddingLeft() + amount.getCompoundPaddingRight() + dp(3);
        int amountMinimum = (int) Math.ceil(amountTextWidth) + amountPadding;
        boolean stack = available - gap < codeMinimum + amountMinimum;
        int orientation = stack ? VERTICAL : HORIZONTAL;
        boolean changedOrientation = amountRow.getOrientation() != orientation;
        if (changedOrientation) {
            amountRow.setOrientation(orientation);
            amountBox.setLayoutParams(new LayoutParams(stack ? -1 : 0, -2, stack ? 0 : 1));
        }
        int codeWidth = stack ? -1
                : Math.min(available - gap - amountMinimum, Math.max(codeMinimum, (available - gap) * 2 / 5));
        if (changedOrientation || currencyBox.getLayoutParams().width != codeWidth) {
            LayoutParams code = new LayoutParams(codeWidth, -2);
            if (stack) code.topMargin = gap;
            else code.setMarginStart(gap);
            currencyBox.setLayoutParams(code);
        }

        // Keep shortcuts and pasted long amounts legible after using the full row for the amount.
        float scale = stack && amountMinimum > available
                ? Math.max(.74f, (available - amountPadding) / amountTextWidth) : 1f;
        float fontSize = preferredAmountSize * scale;
        if (Math.abs(fontSize - amount.getTextSize()) >= .5f)
            amount.setTextSize(TypedValue.COMPLEX_UNIT_PX, fontSize);
    }

    private int cashActionsWidth(int proposedSp) {
        int children = cashActions.getChildCount();
        int minimum = 0;
        for (int i = 0; i < children; i++) {
            CashAction action = (CashAction) cashActions.getChildAt(i);
            minimum = Math.max(minimum, action.minimumColumnWidth(proposedSp));
        }
        return minimum * children + dp(LedgerStyle.CONTROL_GAP) * (children - 1);
    }

    private void fitCashActions(int contentWidth) {
        int children = cashActions.getChildCount();
        int gap = dp(LedgerStyle.CONTROL_GAP);
        boolean stack = cashActionsWidth(0) > contentWidth;
        cashActions.setOrientation(stack ? VERTICAL : HORIZONTAL);
        for (int i = 0; i < children; i++) {
            CashAction action = (CashAction) cashActions.getChildAt(i);
            action.layoutLabel(stack);
            LayoutParams size = new LayoutParams(stack ? -1 : 0, stack ? -2 : -1, stack ? 0 : 1);
            if (i > 0) {
                if (stack) size.topMargin = dp(LedgerStyle.ITEM_GAP);
                else size.setMarginStart(gap);
            }
            action.setLayoutParams(size);
        }
    }

    private void space(View control, int topGap, int bottomGap) {
        LayoutParams params = (LayoutParams) control.getLayoutParams();
        params.topMargin = dp(topGap);
        params.bottomMargin = dp(bottomGap);
        control.setLayoutParams(params);
    }

    private void addCashAction(String label, int icon, int fillColor, int fgColor,
                               Supplier<LedgerStore.Trip> latestTrip, Consumer<LedgerStore.Trip> openForm) {
        CashAction action = new CashAction(label, icon, fillColor, fgColor, () -> {
            LedgerStore.Trip current = latestTrip.get();
            if (current != null) openForm.accept(current);
        });
        LayoutParams width = new LayoutParams(0, -1, 1);
        if (cashActions.getChildCount() > 0) width.setMarginStart(dp(LedgerStyle.CONTROL_GAP));
        cashActions.addView(action, width);
    }

    private final class CashAction extends LinearLayout {
        private final TextView label;
        private final ImageView icon;

        CashAction(String title, int glyph, int fillColor, int fgColor, Runnable open) {
            super(QuickEntryPanel.this.getContext());
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            setPadding(dp(8), dp(10), dp(8), dp(10));
            setBackground(style.ripple(style.rounded(fillColor, style.stroke, LedgerStyle.CONTROL_RADIUS),
                    LedgerStyle.CONTROL_RADIUS));
            setContentDescription(title);
            setFocusable(true);
            setOnClickListener(view -> open.run());

            icon = new ImageView(getContext());
            icon.setImageResource(glyph);
            if (fgColor != style.primary) icon.setColorFilter(fgColor);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, new LayoutParams(dp(24), dp(24)));

            label = style.text(title, LedgerStyle.CAPTION, fgColor);
            label.setTypeface(LedgerStyle.MEDIUM);
            label.setGravity(Gravity.CENTER);
            label.setIncludeFontPadding(false);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(label, new LayoutParams(-1, -2));
        }

        void fit(boolean tall, int growth) {
            setMinimumHeight(dp(tall ? 68 + growth / 5 : 54));
            resizeIcon(icon, tall ? 28 : 24);
            label.setTextSize(tall ? 14 : LedgerStyle.CAPTION);
            label.setPadding(0, dp(tall ? 8 : 4), 0, 0);
        }

        int minimumColumnWidth(int proposedSp) {
            int width = LedgerStyle.textWidth(label);
            if (proposedSp > 0) {
                measurePaint.set(label.getPaint());
                measurePaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, proposedSp,
                        getResources().getDisplayMetrics()));
                width = (int) Math.ceil(measurePaint.measureText(label.getText().toString()));
            }
            return width + getPaddingLeft() + getPaddingRight() + dp(2);
        }

        void layoutLabel(boolean stack) {
            setOrientation(stack ? HORIZONTAL : VERTICAL);
            setGravity(stack ? Gravity.CENTER_VERTICAL | Gravity.START : Gravity.CENTER);
            label.setGravity(stack ? Gravity.START : Gravity.CENTER);
            label.setLayoutParams(new LayoutParams(-1, -2));
            if (stack) label.setPaddingRelative(dp(LedgerStyle.CONTROL_GAP), 0, 0, 0);
        }

        @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
    }

    private final class PaymentSummary extends TextView {
        private String person = "", rule = "";

        PaymentSummary() { super(QuickEntryPanel.this.getContext()); }

        void setPayment(String person, String rule) {
            this.person = person;
            this.rule = rule;
            requestLayout();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec) - getCompoundPaddingLeft() - getCompoundPaddingRight();
            String summary = person + " · " + rule;
            if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && width > 0
                    && LedgerStyle.textWidth(this, summary) > MeasureSpec.getSize(widthSpec)) {
                summary = TextUtils.ellipsize(person, getPaint(), width, TextUtils.TruncateAt.END) + "\n" + rule;
            }
            if (!summary.contentEquals(getText())) setText(summary);
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private void updateCategoryChips() {
        ExpenseCategory current = note.category();
        for (int i = 0; i < categoryChips.getChildCount(); i++) {
            TextView chip = (TextView) categoryChips.getChildAt(i);
            boolean selected = chip.getTag() == current;
            chip.setSelected(selected);
            chip.setTextColor(selected ? style.primary : style.muted);
            chip.setBackground(style.ripple(style.rounded(selected ? style.selected : style.soft,
                    selected ? style.primary : style.stroke, LedgerStyle.PILL_RADIUS), LedgerStyle.PILL_RADIUS));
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
        seg.setMinHeight(dp(36));
        seg.setPadding(dp(8), dp(6), dp(8), dp(6));
        seg.setFocusable(true);
        seg.setContentDescription("分摊方式，" + label);
        seg.setOnClickListener(onClick);
        return seg;
    }

    private void styleSegment(TextView seg, boolean active) {
        seg.setSelected(active);
        seg.setBackground(active ? style.rounded(style.surface, style.stroke, 15) : null);
        seg.setTextColor(active ? style.primary : style.muted);
        seg.setElevation(active ? dp(1) : 0);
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
        boolean customPayer = !payerId.equals(trip.localPerson) || payments != null;
        payerBadge.setText(person + " ▾");
        payerBadge.setTextColor(customPayer ? style.accentAmber : style.title);
        payerRow.setContentDescription("付款人，" + person + "，点按切换");
        String personalOption = payments == null ? "仅付款人" : "各自承担";
        splitPersonal.setText(personalOption);
        splitPersonal.setContentDescription("分摊方式，" + personalOption);
        int active = (custom != null || customPending) ? 2 : personal ? 1 : 0;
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
