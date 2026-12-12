package com.rideledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Renders cash and split forms. LedgerActions is the only write entry point. */
final class LedgerForms {
    private final Activity activity;
    private final LedgerStyle style;
    private final LedgerActions ledgerActions;
    private final CurrencyHistory currencyHistory;
    private final NoteHistory noteHistory;
    private final ReceiptUi receipts;
    private final Executor readExecutor;
    private final Consumer<LedgerStore.Trip> saved;
    private final Consumer<Exception> showError;
    private int currencyMenuRequest;
    private Dialog activeForm;
    private SettlementSheet settlementSheet;
    private PopupWindow historyPopup;

    LedgerForms(Activity activity, LedgerActions ledgerActions, CurrencyHistory currencyHistory, NoteHistory noteHistory, ReceiptUi receipts,
                Executor readExecutor, Consumer<LedgerStore.Trip> saved, Consumer<Exception> showError) {
        this.activity = activity;
        style = new LedgerStyle(activity);
        this.ledgerActions = ledgerActions;
        this.currencyHistory = currencyHistory;
        this.noteHistory = noteHistory;
        this.receipts = receipts;
        this.readExecutor = readExecutor;
        this.saved = saved;
        this.showError = showError;
    }

    void showCustomSplit(LedgerStore.Trip trip, String code,
                                 LedgerActions.CustomSplit draft, Consumer<LedgerActions.CustomSplit> apply) {
        LinearLayout form = form();
        EditText[] inputs = new EditText[trip.people()];
        for (int i = 0; i < inputs.length; i++) {
            String member = trip.member(i);
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            inputs[i] = compactAmount(row, personChoiceLabel(trip, member), "0");
            row.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 2));
            inputs[i].setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            inputs[i].setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            form.addView(row, fullMargin());
            if (draft != null && code.equals(draft.currency))
                inputs[i].setText(Money.amountText(draft.share(member), code));
            if (i > 0) FormInput.next(inputs[i - 1], inputs[i]);
        }
        FormInput.done(inputs[inputs.length - 1]);
        TextView total = text(form, "", 16, style.title);
        total.setTypeface(LedgerStyle.MEDIUM);
        total.setFontFeatureSettings("tnum");
        Runnable updateTotal = () -> {
            try { total.setText("合计 " + Money.format(readSplit(trip, code, inputs).total, code)); }
            catch (Exception error) { total.setText(error.getMessage()); }
        };
        for (EditText input : inputs) input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable value) { updateTotal.run(); }
        });
        updateTotal.run();
        showSheet("自定义分摊", null, form, "完成", (dialog, confirm, cancel, error) -> {
            try {
                LedgerActions.CustomSplit split = readSplit(trip, code, inputs);
                if (split.total == 0) throw new IllegalArgumentException("分摊合计必须大于零");
                apply.accept(split);
                dialog.dismiss();
            } catch (Exception failure) { editError(error, failure); }
        });
    }

    private LedgerActions.CustomSplit readSplit(LedgerStore.Trip trip, String code, EditText[] inputs) throws Exception {
        String[] values = new String[inputs.length];
        for (int i = 0; i < inputs.length; i++) values[i] = inputs[i].getText().toString();
        return LedgerActions.customSplit(trip, code, values);
    }

    EditText compactAmount(LinearLayout form, String label, String hint, int captionSize) {
        TextView caption = text(form, label, captionSize, style.muted);
        if (captionSize == LedgerStyle.CAPTION) caption.setIncludeFontPadding(false);
        caption.setPadding(0, dp(3), 0, 0);
        EditText input = field(caption, hint, true);
        form.addView(input, fullMargin());
        return input;
    }

    void editRecord(LedgerStore.Trip trip, LedgerReview.Row record) {
        if (record.event.conflicted()) {
            chooseFinancialVersion(trip, record);
            return;
        }
        switch (record.event.kind) {
            case "opening": case "topup": moneyIn(trip, record); break;
            case "transfer": transfer(trip, record); break;
            case "exchange": exchange(trip, record); break;
            case "expense": expenseEditor(trip, record); break;
        }
    }

    private void chooseFinancialVersion(LedgerStore.Trip trip, LedgerReview.Row record) {
        List<JSONObject> versions = record.event.financialOptions;
        if (versions.isEmpty()) { chooseNoteVersion(trip, record, record.event.data); return; }
        String[] labels = new String[versions.size()];
        for (int i = 0; i < versions.size(); i++) {
            LedgerReview.Row candidate = LedgerReview.withFields(trip, record, versions.get(i));
            labels[i] = candidate.type + " · " + candidate.amount +
                    (candidate.received.isEmpty() ? "" : " → " + candidate.received) +
                    "\n" + candidate.people + (candidate.split.isEmpty() ? "" : "\n" + candidate.split);
        }
        chooseVersion("选择账目版本", labels, index -> chooseNoteVersion(trip, record, versions.get(index)));
    }

    private void chooseNoteVersion(LedgerStore.Trip trip, LedgerReview.Row record, JSONObject financial) {
        List<String> notes = record.event.noteOptions;
        if (notes.isEmpty()) {
            openVersion(trip, record, financial, record.note);
            return;
        }
        String[] labels = new String[notes.size()];
        for (int i = 0; i < notes.size(); i++)
            labels[i] = notes.get(i).isEmpty() ? "（空备注）" : ExpenseCategory.visibleNote(notes.get(i));
        chooseVersion("选择备注版本", labels, index -> openVersion(trip, record, financial, notes.get(index)));
    }

    private void chooseVersion(String title, String[] choices, Consumer<Integer> select) {
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(title).setNegativeButton("取消", null)
                .setItems(choices, (ignored, index) -> select.accept(index)).create();
        activeForm = dialog;
        dialog.setOnDismissListener(ignored -> { if (activeForm == dialog) activeForm = null; });
        dialog.show();
        style.alertActions(dialog, LedgerStyle.Action.OUTLINE);
    }

    private void openVersion(LedgerStore.Trip trip, LedgerReview.Row record, JSONObject fields, String note) {
        try {
            editRecord(trip, LedgerReview.withFields(trip, record, LedgerRevisions.combine(fields, note, record.event.data.has("note"))));
        } catch (Exception failure) { showError.accept(failure); }
    }

    private void expenseEditor(LedgerStore.Trip trip, LedgerReview.Row record) {
        JSONObject data = record.event.data;
        String initialCode = data.optString("currency");
        LinearLayout form = form();
        LinearLayout amountBox = new LinearLayout(activity);
        LinearLayout currencyBox = amountColumns(form, amountBox);
        EditText amount = compactAmount(amountBox, "支付金额", "");
        setAmount(amount, data, "amount", initialCode);
        EditText currency = currencyField(currencyBox, trip.id, "货币代码", initialCode, false, false);
        TableLayout payment = new TableLayout(activity);
        payment.setColumnStretchable(1, true);
        payment.setColumnShrinkable(1, true);
        form.addView(payment, new LinearLayout.LayoutParams(-1, -2));
        ExpensePayments initialPayments;
        try {
            ExpensePayments recorded = ExpensePayments.read(data);
            initialPayments = recorded.isMultiple() ? recorded : null;
        } catch (Exception invalid) {
            showError.accept(invalid);
            return;
        }
        Spinner payer = new Spinner(activity, Spinner.MODE_DROPDOWN);
        style.spinner(payer);
        payer.setContentDescription("付款人");
        int selection = initialPayments != null ? trip.people() : Math.max(0, trip.indexOf(data.optString("payer")));
        updateExpensePayer(payer, trip, selection, false);
        addChoiceRow(payment, "谁付款", payer);
        ExpensePaymentFields actual = new ExpensePaymentFields(activity, this, style, trip,
                () -> value(currency), initialCode, initialPayments);
        payment.addView(actual, new TableLayout.LayoutParams(-1, -2));
        TextView splitCaption = text(form, "分摊规则", LedgerStyle.LABEL, style.muted);
        ((LinearLayout.LayoutParams) splitCaption.getLayoutParams()).topMargin = dp(LedgerStyle.CONTROL_GAP);
        String[] modeLabels = {"全员平摊", "仅付款人", "自定义分摊"};
        Button[] modeButtons = new Button[modeLabels.length];
        int[] selectedMode = {0};
        SelectionTrack modeRow = style.segments();
        form.addView(modeRow, fullMargin());
        LinearLayout shares = new LinearLayout(activity);
        shares.setOrientation(LinearLayout.VERTICAL);
        shares.setPadding(dp(12), 0, dp(12), 0);
        shares.setBackground(style.rounded(style.soft, 0, LedgerStyle.CONTROL_RADIUS));
        form.addView(shares, fullMargin());
        EditText[] inputs = new EditText[trip.people()];
        JSONObject originalShares = data.optJSONObject("shares");
        for (int i = 0; i < inputs.length; i++) {
            String member = trip.member(i);
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(row, personChoiceLabel(trip, member), LedgerStyle.LABEL, style.ink);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 2));
            EditText input = new FormInput.AmountField(activity);
            input.setId(View.generateViewId());
            name.setLabelFor(input.getId());
            input.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            input.setHint("0");
            style.input(input);
            if (originalShares != null && originalShares.optLong(member) != 0)
                setAmount(input, originalShares, member, initialCode);
            row.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
            shares.addView(row, fullMargin());
            inputs[i] = input;
            if (i > 0) FormInput.next(inputs[i - 1], input);
        }
        TextView total = text(shares, "", LedgerStyle.BODY, style.title);
        total.setFontFeatureSettings("tnum");
        NoteInput noteInput = expenseNote(form, trip.id, data.optString("note"), true);
        EditText note = noteInput.field;
        View receipt = receipts.besideNote(noteInput.input, trip, record.id, record.receipt);
        View noteRow = (View) receipt.getParent();
        style.noteRow(noteRow);
        ((LinearLayout.LayoutParams) noteRow.getLayoutParams()).topMargin = dp(14);
        FormInput.next(amount, currency);
        FormInput.next(inputs[inputs.length - 1], note);
        FormInput.done(note);
        Runnable updateTotal = () -> {
            try {
                String code = Money.code(value(currency));
                total.setText("合计  " + Money.format(readSplit(trip, code, inputs).total, code));
            } catch (Exception error) { total.setText("请检查货币和分摊金额"); }
        };
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { updateTotal.run(); }
        };
        currency.addTextChangedListener(watcher);
        for (EditText input : inputs) input.addTextChangedListener(watcher);
        Consumer<Integer> showMode = position -> {
            selectedMode[0] = position;
            modeRow.select(position);
            for (int i = 0; i < modeButtons.length; i++) {
                boolean active = i == position;
                modeButtons[i].setSelected(active);
                modeButtons[i].setTypeface(active ? LedgerStyle.MEDIUM : android.graphics.Typeface.DEFAULT);
            }
            boolean multiple = payer.getSelectedItemPosition() == trip.people();
            shares.setVisibility(position == 2 ? View.VISIBLE : View.GONE);
            amountBox.setVisibility(position == 2 || multiple ? View.GONE : View.VISIBLE);
            ((View) currencyBox.getParent()).setVisibility(multiple && position != 2 ? View.GONE : View.VISIBLE);
            FormInput.next(currency, position == 2 ? inputs[0] : note);
        };
        for (int i = 0; i < modeLabels.length; i++) {
            int choiceIndex = i;
            Button option = style.button(modeLabels[i], LedgerStyle.Action.OUTLINE, () -> showMode.accept(choiceIndex));
            option.setTextSize(LedgerStyle.LABEL);
            option.setContentDescription("分摊规则，" + modeLabels[i]);
            option.setIncludeFontPadding(false);
            option.setSingleLine(false);
            option.setEllipsize(null);
            option.setPadding(dp(6), dp(6), dp(6), dp(6));
            option.setBackground(style.ripple(null, LedgerStyle.PILL_RADIUS));
            option.setTextColor(new android.content.res.ColorStateList(
                    new int[][]{{android.R.attr.state_selected}, {}}, new int[]{style.primary, style.muted}));
            LinearLayout.LayoutParams width = new LinearLayout.LayoutParams(0, -2, 1);
            modeRow.addView(option, width);
            modeButtons[i] = option;
        }
        String initialMode = data.optString("mode");
        selectedMode[0] = "custom".equals(initialMode) ? 2 : "personal".equals(initialMode) ? 1 : 0;
        IntConsumer updatePayment = selected -> {
            boolean multiple = selected == trip.people();
            actual.showPayments(multiple);
            String personalOption = multiple ? "各自承担" : "仅付款人";
            modeButtons[1].setText(personalOption);
            modeButtons[1].setContentDescription("分摊规则，" + personalOption);
            showMode.accept(selectedMode[0]);
        };
        listenToSelection(payer, updatePayment);
        updatePayment.accept(selection);
        currency.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { actual.refresh(); }
        });
        updateTotal.run();
        showRecordForm(trip, record, "编辑记录", form, () -> {
            String[] values = new String[inputs.length];
            for (int i = 0; i < inputs.length; i++) values[i] = value(inputs[i]);
            int payerPosition = payer.getSelectedItemPosition();
            boolean multiple = payerPosition == trip.people();
            String member = multiple ? "" : trip.member(payerPosition), rawAmount = value(amount), rawNote = noteInput.value();
            int mode = selectedMode[0];
            String rawCode = value(currency);
            String code = Money.code(multiple && mode != 2 && CurrencyHistory.valid(rawCode).isEmpty() ? initialCode : rawCode);
            ExpensePayments payments = multiple ? actual.read(code) : null;
            return () -> {
                ledgerActions.editExpense(trip, record.event, member, code, rawAmount, mode, values, payments, rawNote);
                if (payments == null) currencyHistory.remember(trip.id, code, initialCode);
                else for (String paidCode : payments.totalsByCurrency().keySet())
                    currencyHistory.remember(trip.id, paidCode, initialCode);
            };
        });
    }

    void moneyIn(LedgerStore.Trip trip) { moneyIn(trip, null); }

    private void moneyIn(LedgerStore.Trip trip, LedgerReview.Row record) {
        LinearLayout form = form();
        Spinner person = personChoice(form, trip, "现金持有人");
        LinearLayout amountBox = new LinearLayout(activity);
        LinearLayout currencyBox = amountColumns(form, amountBox);
        EditText amount = compactAmount(amountBox, "金额", "");
        JSONObject data = record == null ? null : record.event.data;
        String initialCode = data == null ? currencyHistory.quickDefault(trip.id) : data.optString("currency");
        EditText currency = currencyField(currencyBox, trip.id, "货币代码", initialCode, false, record == null);
        if (data != null) {
            selectPerson(person, trip, data, "person");
            setAmount(amount, data, "amount", initialCode);
        }
        FormInput.next(amount, currency);
        FormInput.done(currency);
        showRecordForm(trip, record, LedgerReview.CASH_LABEL, form, () -> {
            String code = Money.code(currency.getText().toString());
            String member = trip.member(person.getSelectedItemPosition()), rawAmount = value(amount);
            return () -> {
                ledgerActions.cash(trip, member, code, rawAmount, record == null ? null : record.event);
                currencyHistory.remember(trip.id, code, code);
            };
        });
    }

    void transfer(LedgerStore.Trip trip) { transfer(trip, null); }

    private void transfer(LedgerStore.Trip trip, LedgerReview.Row record) {
        LinearLayout form = form();
        Spinner from = personChoice(form, trip, "付款人");
        Spinner to = personChoice(form, trip, "收款人");
        to.setSelection((trip.indexOf(trip.localPerson) + 1) % trip.people());
        LinearLayout amountBox = new LinearLayout(activity);
        LinearLayout currencyBox = amountColumns(form, amountBox);
        EditText amount = compactAmount(amountBox, "还款金额", "");
        JSONObject data = record == null ? null : record.event.data;
        String initialCode = data == null ? currencyHistory.quickDefault(trip.id) : data.optString("currency");
        EditText currency = currencyField(currencyBox, trip.id, "货币代码", initialCode, false, record == null);
        if (data != null) {
            selectPerson(from, trip, data, "from");
            selectPerson(to, trip, data, "to");
            setAmount(amount, data, "amount", initialCode);
        }
        FormInput.next(amount, currency);
        FormInput.done(currency);
        showRecordForm(trip, record, "记录成员还款", form, () -> {
            String code = Money.code(currency.getText().toString());
            String payer = trip.member(from.getSelectedItemPosition()), receiver = trip.member(to.getSelectedItemPosition());
            String rawAmount = value(amount);
            return () -> {
                ledgerActions.transfer(trip, payer, receiver, code, rawAmount, record == null ? null : record.event);
                currencyHistory.remember(trip.id, code, code);
            };
        });
    }

    void exchange(LedgerStore.Trip trip) { exchange(trip, null); }

    private void exchange(LedgerStore.Trip trip, LedgerReview.Row record) {
        LinearLayout form = form();
        Spinner person = personChoice(form, trip, "换汇人");
        JSONObject data = record == null ? null : record.event.data;
        String[] defaults = data == null ? ledgerActions.exchangeDefaults(trip.id)
                : new String[]{data.optString("fromCurrency"), data.optString("toCurrency")};
        LinearLayout fromBox = new LinearLayout(activity);
        LinearLayout fromCodeBox = amountColumns(form, fromBox);
        EditText fromAmount = compactAmount(fromBox, "付出金额", "");
        EditText fromCurrency = currencyField(fromCodeBox, trip.id, "付出货币", defaults[0], false, record == null);
        LinearLayout toBox = new LinearLayout(activity);
        LinearLayout toCodeBox = amountColumns(form, toBox);
        EditText toAmount = compactAmount(toBox, "得到金额", "");
        EditText toCurrency = currencyField(toCodeBox, trip.id, "得到货币", defaults[1], false, record == null);
        if (data != null) {
            selectPerson(person, trip, data, "person");
            setAmount(fromAmount, data, "fromAmount", defaults[0]);
            setAmount(toAmount, data, "toAmount", defaults[1]);
        }
        FormInput.next(fromAmount, toAmount);
        FormInput.next(fromCurrency, toAmount);
        FormInput.done(toAmount);
        FormInput.done(toCurrency);
        showRecordForm(trip, record, "记录换汇", form, () -> {
            String from = Money.code(fromCurrency.getText().toString());
            String to = Money.code(toCurrency.getText().toString());
            String member = trip.member(person.getSelectedItemPosition());
            String spent = value(fromAmount), received = value(toAmount);
            return () -> {
                ledgerActions.exchange(trip, member, from, to, spent, received, record == null ? null : record.event);
                currencyHistory.remember(trip.id, to, from);
            };
        });
    }

    private static String value(EditText input) { return input.getText().toString(); }

    private static void selectPerson(Spinner spinner, LedgerStore.Trip trip, JSONObject data, String key) {
        spinner.setSelection(Math.max(0, trip.indexOf(data.optString(key))));
    }

    private static void setAmount(EditText input, JSONObject data, String key, String code) {
        input.setText(Money.amountText(data.optLong(key), code));
    }

    private interface EditInput { LedgerActions.Write capture() throws Exception; }
    interface SheetAction { void perform(Dialog dialog, Button confirm, Button cancel, TextView error); }

    private void showRecordForm(LedgerStore.Trip trip, LedgerReview.Row record, String title, View form, EditInput input) {
        String subtitle = record == null ? null : record.type + "  ·  " + record.time;
        showSheet(record == null ? title : "编辑记录", subtitle, form, record == null ? "保存" : "保存修改",
                (dialog, confirm, cancel, error) -> submitForm(trip, dialog, confirm, cancel, input, error));
    }

    void showSettlement(LedgerStore.Trip trip, LedgerReview review) {
        showSettlement(trip, review.settlementAmounts, review.financialConflict, null, null, null);
    }

    void showReportSettlement(TripStatistics statistics) {
        showReportSettlement(statistics, null);
    }

    void showReportSettlement(TripStatistics statistics, BiConsumer<String, Map<String, String>> onConverted) {
        LedgerReport report = statistics.report;
        showSettlement(statistics.trip, report.settlement, report.financialConflict,
                statistics.settlementShareScope(), onConverted, reportCurrencies(report));
    }

    private static List<String> reportCurrencies(LedgerReport report) {
        List<String> codes = new ArrayList<>();
        for (LedgerReport.Section section : report.sections) {
            if (!"支出总计".equals(section.title)) continue;
            for (LedgerReport.Entry entry : section.entries) {
                for (LedgerReport.AmountColumn column : entry.amountColumns) codes.addAll(column.values.keySet());
            }
        }
        return codes;
    }

    private void showSettlement(LedgerStore.Trip trip, LedgerSettlement settlement, boolean financialConflict,
                                List<String> shareScope, BiConsumer<String, Map<String, String>> onConverted,
                                List<String> extraCurrencies) {
        LinearLayout form = form();
        form.setPaddingRelative(form.getPaddingStart(), 0, form.getPaddingEnd(), dp(LedgerStyle.ITEM_GAP));
        int available = Math.min(style.windowWidth(), dp(LedgerStyle.FORM_MAX_WIDTH))
                - form.getPaddingStart() - form.getPaddingEnd();
        TextView rateSample = style.text("", 16, style.ink);
        int preferred = Math.max(dp(236), LedgerStyle.textWidth(rateSample, "1 WWW = 0.00000000 WWW")
                + dp(2 * LedgerStyle.CONTROL_GAP));
        LinearLayout fields = new LinearLayout(activity);
        fields.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams fieldsSize = new LinearLayout.LayoutParams(Math.min(available, preferred), -2);
        fieldsSize.gravity = Gravity.CENTER_HORIZONTAL;
        form.addView(fields, fieldsSize);
        LinearLayout targetLine = new LinearLayout(activity);
        targetLine.setGravity(Gravity.CENTER_VERTICAL);
        targetLine.setBaselineAligned(false);
        CurrencyInput currency = currencyInput(targetLine, trip.id, "结算币种", currencyHistory.quickDefault(trip.id), false, false);
        currency.caption.setPaddingRelative(0, 0, dp(LedgerStyle.CONTROL_GAP), 0);
        currency.caption.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        targetLine.setGravity(Gravity.CENTER);
        int codeWidth = LedgerStyle.textWidth(currency.field, "WWW");
        currency.field.setLayoutParams(new LinearLayout.LayoutParams(Math.max(dp(56), codeWidth), -2));
        currency.field.setGravity(Gravity.CENTER);
        currency.row.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams targetSize = fullMargin();
        targetSize.width = -2;
        targetSize.gravity = Gravity.CENTER_HORIZONTAL;
        fields.addView(targetLine, targetSize);
        SettlementSheet sheet = new SettlementSheet(activity, trip, form, fields, currency.field, style,
                settlement, financialConflict, readExecutor, shareScope);
        sheet.setOnConverted(onConverted);
        sheet.setExtraCurrencies(extraCurrencies);
        currency.historyButton.setContentDescription("选择结算币种");
        currency.historyButton.setOnClickListener(sheet::chooseTarget);
        showSheet("汇率结算", null, form, "计算结算", (dialog, confirm, cancel, error) -> sheet.calculate(error));
        settlementSheet = shareScope == null ? sheet : null;
    }

    void updateSettlement(LedgerStore.Trip trip, LedgerReview review) {
        if (settlementSheet != null && settlementSheet.tripId.equals(trip.id)) settlementSheet.update(review);
    }

    Dialog showSheet(String title, String subtitle, View form, String confirmLabel, SheetAction action) {
        dismissCurrencyMenu();
        LedgerKeyboard[] sheetKeyboard = new LedgerKeyboard[1];
        Dialog dialog = new Dialog(activity) {
            private final FormInput.TapAway tapAway = new FormInput.TapAway();

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                boolean handled = super.dispatchTouchEvent(event);
                tapAway.observe(getWindow(), event);
                return handled;
            }

            // Back and taps on the scrim go through cancel(). The explicit buttons use dismiss().
            @Override public void cancel() {
                if (sheetKeyboard[0] != null && sheetKeyboard[0].dismiss()) return;
                View field = getCurrentFocus();
                if (field instanceof EditText && FormInput.keyboardVisible(field)) {
                    FormInput.hideSystemKeyboard(field);
                    field.clearFocus();
                    return;
                }
                super.cancel();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(activity);
        sheet.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(activity);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setFocusableInTouchMode(true);
        content.setDescendantFocusability(LinearLayout.FOCUS_BEFORE_DESCENDANTS);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(20), dp(12), dp(20), dp(4));
        content.addView(header, fullMargin());
        View handle = new View(activity);
        handle.setBackground(style.rounded(style.fieldLine, 0, LedgerStyle.PILL_RADIUS));
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams handleSize = new LinearLayout.LayoutParams(dp(36), dp(4));
        handleSize.gravity = Gravity.CENTER_HORIZONTAL;
        header.addView(handle, handleSize);
        TextView heading = style.sectionHeading(title);
        heading.setTextSize(21);
        heading.setPadding(0, dp(LedgerStyle.CONTROL_GAP), 0, dp(LedgerStyle.ITEM_GAP));
        header.addView(heading, fullMargin());
        if (subtitle != null) {
            TextView caption = text(header, subtitle, LedgerStyle.CAPTION, style.muted);
            caption.setPadding(0, 0, 0, dp(LedgerStyle.ITEM_GAP));
        }
        content.addView(form, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(dp(20), dp(8), dp(20), dp(12));
        sheet.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        TextView error = text(footer, "", LedgerStyle.LABEL, style.warning);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        error.setVisibility(View.GONE);
        LinearLayout controls = new LinearLayout(activity);
        footer.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        Button cancel = style.button("取消", LedgerStyle.Action.OUTLINE, dialog::dismiss);
        cancel.setId(android.R.id.button2);
        controls.addView(cancel, new LinearLayout.LayoutParams(0, -2, 1));
        Button confirm = style.button(confirmLabel, LedgerStyle.Action.PRIMARY, null);
        confirm.setId(android.R.id.button1);
        LinearLayout.LayoutParams confirmSize = new LinearLayout.LayoutParams(0, -2, 2.2f);
        confirmSize.setMarginStart(dp(LedgerStyle.CONTROL_GAP));
        controls.addView(confirm, confirmSize);
        confirm.setOnClickListener(view -> action.perform(dialog, confirm, cancel, error));
        LedgerKeyboard keyboard = new LedgerKeyboard(activity, style, content, visible -> sheet.requestApplyInsets());
        sheetKeyboard[0] = keyboard;
        sheet.addView(keyboard, new LinearLayout.LayoutParams(-1, -2));
        int baseBottom = footer.getPaddingBottom();
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            sheet.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets nav = insets.getInsets(
                        android.view.WindowInsets.Type.navigationBars() | android.view.WindowInsets.Type.displayCutout());
                boolean keyboardOpen = keyboard.getVisibility() == View.VISIBLE;
                footer.setPadding(footer.getPaddingLeft(), footer.getPaddingTop(), footer.getPaddingRight(),
                        keyboardOpen ? baseBottom : baseBottom + nav.bottom);
                keyboard.setPadding(0, 0, 0, keyboardOpen ? nav.bottom : 0);
                return insets;
            });
        }
        dialog.setContentView(sheet);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        style.sheet(window);
        window.setWindowAnimations(R.style.LedgerSheetMotion);
        window.setGravity(Gravity.BOTTOM);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN |
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        activeForm = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (activeForm == dialog) {
                activeForm = null;
                settlementSheet = null;
                dismissCurrencyMenu();
            }
        });
        header.setOnTouchListener(new View.OnTouchListener() {
            float start;
            @Override public boolean onTouch(View view, android.view.MotionEvent event) {
                if (!cancel.isEnabled()) return false;
                switch (event.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        start = event.getRawY();
                        view.getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE:
                        sheet.setTranslationY(Math.max(0, (event.getRawY() - start) * .5f));
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                        if (event.getRawY() - start > dp(90)) {
                            dialog.dismiss();
                            return true;
                        }
                        view.performClick();
                        break;
                    default: break;
                }
                sheet.animate().translationY(0).setDuration(180).setInterpolator(LedgerStyle.EASE).start();
                return true;
            }
        });
        dialog.show();
        int maximum = dp(LedgerStyle.FORM_MAX_WIDTH);
        window.setLayout(style.windowWidth() > maximum ? maximum : -1, -2);
        content.requestFocus();
        return dialog;
    }

    private void submitForm(LedgerStore.Trip trip, Dialog dialog, View confirm, View cancel,
                            EditInput input, TextView error) {
        if (!confirm.isEnabled()) return;
        LedgerActions.Write write;
        try { write = input.capture(); }
        catch (Exception failure) { editError(error, failure); return; }
        confirm.setEnabled(false);
        cancel.setEnabled(false);
        dialog.setCancelable(false);
        error.setTextColor(style.muted);
        error.setText("正在保存…");
        error.setVisibility(View.VISIBLE);
        ledgerActions.submit(write, () -> {
            if (activity.isDestroyed()) return;
            if (activeForm == dialog) dialog.dismiss();
            saved.accept(trip);
        }, failure -> {
            if (activity.isDestroyed() || activeForm != dialog) return;
            confirm.setEnabled(true);
            cancel.setEnabled(true);
            dialog.setCancelable(true);
            editError(error, failure);
        });
    }

    private void editError(TextView error, Exception failure) {
        error.setTextColor(style.warning);
        error.setText(failure.getMessage() == null ? "无法保存，请检查后重试" : failure.getMessage());
        error.setVisibility(View.VISIBLE);
    }

    void dismissCurrencyMenu() {
        currencyMenuRequest++;
        if (historyPopup != null) historyPopup.dismiss();
        historyPopup = null;
    }

    void close() {
        dismissCurrencyMenu();
        if (activeForm != null) activeForm.dismiss();
        activeForm = null;
        settlementSheet = null;
    }

    private LinearLayout form() {
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(LedgerStyle.ITEM_GAP), dp(20), dp(LedgerStyle.CONTROL_GAP));
        form.setFocusableInTouchMode(true);
        form.setDescendantFocusability(LinearLayout.FOCUS_BEFORE_DESCENDANTS);
        return form;
    }

    private EditText field(LinearLayout form, String label, String hint, boolean decimal) {
        TextView caption = text(form, label, LedgerStyle.LABEL, style.muted);
        EditText field = field(caption, hint, decimal);
        form.addView(field, fullMargin());
        return field;
    }

    EditText field(TextView caption, String hint, boolean decimal) {
        EditText field = decimal ? new FormInput.AmountField(activity) : new EditText(activity);
        field.setId(View.generateViewId());
        caption.setLabelFor(field.getId());
        if (!decimal) field.setSingleLine(true);
        field.setHint(hint);
        style.input(field);
        return field;
    }

    NoteInput expenseNote(LinearLayout form, String tripId, String value, boolean multipleLines) {
        EditText field = new EditText(activity);
        field.setId(View.generateViewId());
        field.setSingleLine(!multipleLines);
        style.input(field);
        field.setHint("备注");
        field.setContentDescription("备注");
        field.setHintTextColor(style.muted);
        field.setBackground(null);
        field.setPaddingRelative(dp(14), dp(6), 0, dp(6));
        if (multipleLines) {
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            field.setMinLines(1);
            field.setMaxLines(5);
        }
        NoteInput note = new NoteInput(field, style, value, () -> noteHistory.options(tripId));
        form.addView(note.input, fullMargin());
        return note;
    }

    private Spinner personChoice(LinearLayout form, LedgerStore.Trip trip, String title) {
        LinearLayout line = new LinearLayout(activity);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView caption = text(line, title, LedgerStyle.LABEL, style.muted);
        caption.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        caption.setPadding(0, 0, dp(LedgerStyle.SECTION_GAP), 0);
        Spinner spinner = personSpinner(trip, trip.localPerson);
        spinner.setId(View.generateViewId());
        caption.setLabelFor(spinner.getId());
        line.addView(spinner, new LinearLayout.LayoutParams(0, -2, 1));
        form.addView(line, fullMargin());
        return spinner;
    }

    private void addChoiceRow(TableLayout table, String title, Spinner spinner) {
        TableRow row = new TableRow(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        TextView caption = style.text(title, LedgerStyle.LABEL, style.muted);
        caption.setPaddingRelative(0, 0, dp(LedgerStyle.CONTROL_GAP), 0);
        spinner.setId(View.generateViewId());
        caption.setLabelFor(spinner.getId());
        row.addView(caption, new TableRow.LayoutParams(-2, -2));
        row.addView(spinner, new TableRow.LayoutParams(-2, -2));
        TableLayout.LayoutParams spacing = new TableLayout.LayoutParams(-1, -2);
        spacing.bottomMargin = dp(LedgerStyle.ITEM_GAP);
        table.addView(row, spacing);
    }

    Spinner personSpinner(LedgerStore.Trip trip, String selected) {
        Spinner spinner = new Spinner(activity, Spinner.MODE_DROPDOWN);
        style.spinner(spinner);
        updatePeople(spinner, trip, selected);
        return spinner;
    }

    void updatePeople(Spinner spinner, LedgerStore.Trip trip, String selected) {
        spinner.setAdapter(style.options(memberChoices(trip), spinner, -1));
        spinner.setSelection(Math.max(0, trip.indexOf(selected)));
    }

    void updateExpensePayer(Spinner spinner, LedgerStore.Trip trip, int selected, boolean alignEnd) {
        List<String> choices = memberChoices(trip);
        boolean hasChoices = trip.people() > 1;
        if (hasChoices) choices.add("多人付款");
        spinner.setAdapter(style.options(choices, spinner, -1, alignEnd, hasChoices));
        spinner.setSelection(Math.max(0, Math.min(selected, choices.size() - 1)));
        spinner.setEnabled(hasChoices);
    }

    private List<String> memberChoices(LedgerStore.Trip trip) {
        List<String> choices = new ArrayList<>();
        for (int i = 0; i < trip.people(); i++) choices.add(personChoiceLabel(trip, trip.member(i)));
        return choices;
    }

    static void listenToSelection(Spinner spinner, IntConsumer selection) {
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                selection.accept(position);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
    }

    private String personChoiceLabel(LedgerStore.Trip trip, String person) {
        return trip.nameOf(person) + (person.equals(trip.localPerson) ? "（我）" : "");
    }

    private LinearLayout amountColumns(LinearLayout form, LinearLayout amountBox) {
        LinearLayout line = new LinearLayout(activity);
        line.setBaselineAligned(false);
        line.setGravity(Gravity.BOTTOM);
        form.addView(line, fullMargin());
        return addAmountColumns(line, amountBox);
    }

    LinearLayout addAmountColumns(LinearLayout row, LinearLayout amountBox) {
        amountBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout codeBox = new LinearLayout(activity);
        codeBox.setOrientation(LinearLayout.VERTICAL);
        row.addView(amountBox, new LinearLayout.LayoutParams(0, -2, 3));
        LinearLayout.LayoutParams codeParams = new LinearLayout.LayoutParams(0, -2, 2);
        codeParams.setMarginStart(dp(LedgerStyle.CONTROL_GAP));
        row.addView(codeBox, codeParams);
        return codeBox;
    }

    private EditText compactAmount(LinearLayout box, String label, String hint) {
        return compactAmount(box, label, hint, LedgerStyle.LABEL);
    }

    static final class CurrencyInput {
        final EditText field;
        final TextView caption, historyButton;
        final LinearLayout row;

        CurrencyInput(EditText field, TextView caption, TextView historyButton, LinearLayout row) {
            this.field = field;
            this.caption = caption;
            this.historyButton = historyButton;
            this.row = row;
        }
    }

    CurrencyInput quickCurrencyField(LinearLayout box, String tripId, String initial) {
        return currencyInput(box, tripId, "货币", initial, true, true);
    }

    CurrencyInput inlineCurrencyField(LinearLayout parent, String tripId, String initial) {
        LinearLayout temp = new LinearLayout(activity);
        temp.setOrientation(LinearLayout.VERTICAL);
        CurrencyInput ci = currencyInput(temp, tripId, "货币", initial, true, true);
        ci.caption.setVisibility(View.GONE);
        ci.field.setTextSize(14);
        ci.field.setMinimumHeight(dp(44));
        ci.field.setContentDescription("货币");
        ci.field.setPaddingRelative(dp(6), dp(4), 0, dp(4));
        ci.historyButton.setTextSize(14);
        LinearLayout.LayoutParams histSize = (LinearLayout.LayoutParams) ci.historyButton.getLayoutParams();
        histSize.width = dp(44);
        histSize.height = dp(44);
        ci.historyButton.setLayoutParams(histSize);
        temp.removeView(ci.row);
        int width = LedgerStyle.textWidth(ci.field, "WWW") + histSize.width + dp(LedgerStyle.ITEM_GAP);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(width, -2);
        rowParams.setMarginStart(dp(LedgerStyle.CONTROL_GAP));
        parent.addView(ci.row, rowParams);
        return ci;
    }

    private EditText currencyField(LinearLayout box, String tripId, String label, String initial,
                                   boolean quick, boolean rememberTyping) {
        CurrencyInput code = currencyInput(box, tripId, label, initial, quick, rememberTyping);
        code.caption.setVisibility(View.GONE);
        code.field.setContentDescription(label);
        int width = LedgerStyle.textWidth(code.field, "WWW") + dp(48);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(width, -2);
        size.setMarginStart(dp(10));
        box.setLayoutParams(size);
        return code.field;
    }

    private CurrencyInput currencyInput(LinearLayout box, String tripId, String label, String initial,
                                        boolean quick, boolean rememberTyping) {
        TextView caption = text(box, label, quick ? LedgerStyle.CAPTION : LedgerStyle.LABEL, style.muted);
        if (quick) caption.setIncludeFontPadding(false);
        caption.setPadding(0, dp(3), 0, 0);
        EditText currency = new FormInput.CurrencyField(activity);
        // The whole capsule picks a currency. Keep the cursor and text selection usable in manual mode.
        LinearLayout row = new LinearLayout(activity) {
            @Override public boolean onInterceptTouchEvent(android.view.MotionEvent event) {
                return (!currency.hasFocus() && currency.isEnabled()) || super.onInterceptTouchEvent(event);
            }
        };
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        currency.setId(View.generateViewId());
        caption.setLabelFor(currency.getId());
        style.input(currency);
        currency.setTextSize(16);
        row.setBackground(style.rounded(style.nested, style.stroke, LedgerStyle.PILL_RADIUS));
        currency.setTextColor(style.title);
        currency.setTypeface(LedgerStyle.MEDIUM);
        currency.setPaddingRelative(dp(12), dp(4), 0, dp(4));
        currency.setGravity(Gravity.CENTER);
        currency.setBackground(null);
        currency.setMinWidth(dp(44));
        currency.setSelectAllOnFocus(true);
        currency.setText(initial);
        row.addView(currency, new LinearLayout.LayoutParams(0, -2, 1));

        TextView historyButton = style.icon(R.drawable.ic_ledger_down, "选择曾用" + label, null);
        int control = dp(44);
        LinearLayout.LayoutParams historySize = new LinearLayout.LayoutParams(control, control);
        row.addView(historyButton, historySize);
        row.setOnClickListener(v -> {
            if (currency.isEnabled() && historyButton.isEnabled()) historyButton.performClick();
        });
        LedgerStyle.pressFeedback(row);
        box.addView(row, fullMargin());

        if (rememberTyping) currency.addTextChangedListener(new TextWatcher() {
            private String previous = initial;
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable value) {
                String selected = CurrencyHistory.valid(value.toString());
                if (selected.isEmpty() || selected.equals(previous)) return;
                currencyHistory.remember(tripId, selected, previous);
                if (quick) currencyHistory.setQuickDefault(tripId, selected);
                previous = selected;
            }
        });
        historyButton.setOnClickListener(v -> {
            if (!currency.isEnabled()) return;
            String current = currency.getText().toString();
            int request = ++currencyMenuRequest;
            Dialog form = activeForm;
            readExecutor.execute(() -> {
                try {
                    List<String> options = currencyHistory.options(tripId, current);
                    activity.runOnUiThread(() -> {
                        if (request == currencyMenuRequest && form == activeForm && !activity.isFinishing() &&
                                !activity.isDestroyed() && historyButton.isAttachedToWindow() && historyButton.isShown() &&
                                current.contentEquals(currency.getText()))
                            showCurrencyHistory(tripId, currency, historyButton, options);
                    });
                } catch (RuntimeException error) { SyncLog.write(activity, SyncLog.Event.UI_REFRESH, error); }
            });
        });
        return new CurrencyInput(currency, caption, historyButton, row);
    }

    static void enterCurrencyCode(EditText currency) {
        currency.post(() -> {
            if (currency.isAttachedToWindow() && currency.isEnabled() && currency.requestFocus()) currency.selectAll();
        });
    }

    private void showCurrencyHistory(String tripId, EditText currency, TextView anchor, List<String> history) {
        if (history.isEmpty()) {
            enterCurrencyCode(currency);
            return;
        }
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list);
        String manualLabel = "手动输入";
        TextView sample = style.text("", LedgerStyle.LABEL, style.muted);
        int preferred = Math.max(dp(164), LedgerStyle.textWidth(sample, manualLabel)
                + dp(2 * LedgerStyle.CONTROL_GAP));
        int width = Math.min(style.windowWidth() - 2 * dp(LedgerStyle.PAGE_INSET), preferred);
        int gap = dp(LedgerStyle.ITEM_GAP);
        PopupWindow popup = new PopupWindow(scroll, width, -2, true);
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
        popup.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        popup.setBackgroundDrawable(style.menu());
        popup.setElevation(dp(6));
        popup.setOutsideTouchable(true);
        for (String code : history) {
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            boolean selected = code.contentEquals(currency.getText());
            TextView choose = style.text(code, 16, selected ? style.primary : style.ink);
            choose.setTypeface(LedgerStyle.MEDIUM);
            choose.setGravity(Gravity.CENTER_VERTICAL);
            choose.setPadding(dp(10), dp(4), 0, dp(4));
            choose.setMinHeight(dp(LedgerStyle.COMPACT_HEIGHT));
            choose.setSelected(selected);
            choose.setBackground(style.ripple(selected ? style.rounded(style.selected, 0, LedgerStyle.CONTROL_RADIUS) : null,
                    LedgerStyle.CONTROL_RADIUS));
            LedgerStyle.pressFeedback(choose);
            choose.setOnClickListener(v -> {
                currency.setText(code);
                currency.setSelection(code.length());
                popup.dismiss();
            });
            row.addView(choose, new LinearLayout.LayoutParams(0, -2, 1));
            TextView remove = style.text("×", 20, style.warning);
            remove.setGravity(Gravity.CENTER);
            remove.setContentDescription("移除曾用货币 " + code);
            remove.setBackground(style.ripple(null, LedgerStyle.CONTROL_RADIUS));
            LedgerStyle.pressFeedback(remove);
            remove.setOnClickListener(v -> {
                currencyHistory.remove(tripId, code);
                list.removeView(row);
                if (list.getChildCount() == 1) popup.dismiss();
            });
            int control = dp(LedgerStyle.COMPACT_HEIGHT);
            row.addView(remove, new LinearLayout.LayoutParams(control, control));
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        list.addView(style.button(manualLabel, LedgerStyle.Action.TINT, () -> {
            popup.dismiss();
            enterCurrencyCode(currency);
        }), new LinearLayout.LayoutParams(-1, -2));
        android.graphics.Rect padding = new android.graphics.Rect();
        popup.getBackground().getPadding(padding);
        int contentWidth = Math.max(1, width - padding.left - padding.right);
        list.measure(View.MeasureSpec.makeMeasureSpec(contentWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int available = popup.getMaxAvailableHeight(anchor, gap);
        if (available <= 0) return;
        popup.setHeight(Math.min(list.getMeasuredHeight(), available) + padding.top + padding.bottom);
        if (historyPopup != null) historyPopup.dismiss();
        historyPopup = popup;
        popup.setOnDismissListener(() -> { if (historyPopup == popup) historyPopup = null; });
        popup.showAsDropDown(anchor, anchor.getWidth() - width, gap);
        LedgerBlur.popup(scroll, anchor);
    }
    private TextView text(LinearLayout body, String value, int sp, int color) {
        TextView view = style.text(value, sp, color);
        view.setPadding(0, dp(8), 0, dp(8));
        body.addView(view, fullMargin());
        return view;
    }

    private LinearLayout.LayoutParams fullMargin() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(LedgerStyle.ITEM_GAP);
        return params;
    }

    private int dp(int value) { return style.dp(value); }
}
