package com.rideledger;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.text.Editable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.math.BigDecimal;
import java.util.function.Consumer;

/** Built-in numeric (with 00/000 and +/-/=) and responsive currency code keyboard. */
final class LedgerKeyboard extends LinearLayout {
    private static final int KEY_HEIGHT = 48;
    private static final int ROW_GAP = 6;
    private static final int MAX_AMOUNT_LENGTH = 18;
    private enum KeyFace { INPUT, UTILITY, OPERATOR, ACTION }

    private final LedgerStyle style;
    private final View focusSink;
    private final Consumer<Boolean> onVisibilityChanged;
    private final LinearLayout numericPad;
    private final LinearLayout englishPad;
    private final TextView numericAction;
    private final TextView englishAction;
    private TextView exprPreview;
    private BigDecimal pendingLeft;
    private char pendingOp;
    private boolean freshOperand;
    private EditText lastFocusedField;
    private final ViewTreeObserver.OnGlobalFocusChangeListener focusChanged = (oldView, newView) -> updateVisibility();
    private final ViewTreeObserver.OnGlobalLayoutListener insetsChanged = this::avoidOverlappingKeyboards;
    private boolean imeOverlapping;

    LedgerKeyboard(Context context, LedgerStyle style, View focusSink) {
        this(context, style, focusSink, null);
    }

    LedgerKeyboard(Context context, LedgerStyle style, View focusSink, Consumer<Boolean> onVisibilityChanged) {
        super(context);
        this.style = style;
        this.focusSink = focusSink;
        this.onVisibilityChanged = onVisibilityChanged;
        setOrientation(VERTICAL);
        setBackground(style.glass(LedgerStyle.CARD_RADIUS));
        setVisibility(GONE);

        FrameLayout deck = new FrameLayout(context);
        deck.setPadding(style.dp(8), style.dp(8), style.dp(8), style.dp(10));
        addView(deck, new LayoutParams(-1, -2));

        numericPad = new LinearLayout(context);
        numericPad.setOrientation(VERTICAL);
        numericAction = buildActionKey();
        buildNumericPad();
        deck.addView(numericPad, new FrameLayout.LayoutParams(-1, -2));

        englishPad = new LinearLayout(context);
        englishPad.setOrientation(VERTICAL);
        englishPad.setVisibility(GONE);
        englishAction = buildActionKey();
        buildEnglishPad();
        deck.addView(englishPad, new FrameLayout.LayoutParams(-1, -2));
    }

    private void buildNumericPad() {
        int gap = style.dp(ROW_GAP);
        LinearLayout exprBar = new LinearLayout(getContext());
        exprBar.setOrientation(HORIZONTAL);
        exprBar.setGravity(Gravity.CENTER_VERTICAL);
        exprBar.setBaselineAligned(false);
        exprPreview = style.text("快捷算式", LedgerStyle.CAPTION, style.muted);
        exprPreview.setFontFeatureSettings("tnum");
        exprPreview.setSingleLine(true);
        exprPreview.setEllipsize(TextUtils.TruncateAt.START);
        exprPreview.setPaddingRelative(style.dp(10), 0, style.dp(6), 0);
        exprBar.addView(exprPreview, new LayoutParams(0, -2, 1f));

        int opW = style.dp(44), opH = style.dp(44);
        String[] ops = {"+", "-", "="};
        for (int i = 0; i < ops.length; i++) {
            String op = ops[i];
            TextView key = keyView(op, 21, KeyFace.OPERATOR);
            if ("+".equals(op)) {
                key.setContentDescription("加");
                key.setOnClickListener(v -> applyOperator('+'));
            } else if ("-".equals(op)) {
                key.setContentDescription("减");
                key.setOnClickListener(v -> applyOperator('-'));
            } else {
                key.setContentDescription("等于");
                key.setOnClickListener(v -> evaluateEquals(true));
            }
            LayoutParams opParams = new LayoutParams(opW, opH);
            opParams.setMarginStart(gap);
            exprBar.addView(key, opParams);
        }
        LayoutParams barParams = new LayoutParams(-1, opH);
        barParams.bottomMargin = gap;
        numericPad.addView(exprBar, barParams);

        String[][] rows = {
                {"1", "2", "3", "⌫"},
                {"4", "5", "6", "00"},
                {"7", "8", "9", "000"},
                {".", "0", "⌄", "ACTION"}
        };
        int keyHeight = style.dp(KEY_HEIGHT);
        for (int r = 0; r < rows.length; r++) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(HORIZONTAL);
            row.setBaselineAligned(false);
            LayoutParams rowParams = new LayoutParams(-1, keyHeight);
            if (r > 0) rowParams.topMargin = gap;
            for (int c = 0; c < rows[r].length; c++) {
                String label = rows[r][c];
                View key;
                if ("ACTION".equals(label)) {
                    key = numericAction;
                } else if ("⌫".equals(label) || "⌄".equals(label) || "00".equals(label) || "000".equals(label)) {
                    TextView button = keyView(label, 17, KeyFace.UTILITY);
                    if ("00".equals(label) || "000".equals(label)) button.setFontFeatureSettings("tnum");
                    if ("⌫".equals(label)) {
                        button.setContentDescription("退格，长按清空");
                        button.setOnClickListener(v -> backspace());
                        button.setOnLongClickListener(v -> clearField());
                    } else if ("⌄".equals(label)) {
                        button.setContentDescription("收起键盘");
                        button.setOnClickListener(v -> {
                            LedgerStyle.hapticTick(v);
                            dismiss();
                        });
                    } else {
                        button.setContentDescription("00".equals(label) ? "输入两个零" : "输入三个零");
                        button.setOnClickListener(v -> insertNumeric(label));
                    }
                    key = button;
                } else {
                    TextView digit = keyView(label, 21, KeyFace.INPUT);
                    digit.setFontFeatureSettings("tnum");
                    digit.setOnClickListener(v -> insertNumeric(label));
                    key = digit;
                }
                LayoutParams params = new LayoutParams(0, -1, 1f);
                if (c > 0) params.setMarginStart(gap);
                row.addView(key, params);
            }
            numericPad.addView(row, rowParams);
        }
    }

    private void buildEnglishPad() {
        int rowGap = style.dp(ROW_GAP);
        int keyGap = style.dp(4);
        int keyHeight = style.dp(KEY_HEIGHT);
        // Keep QWERTY where ten 44dp targets fit. Reflow the full alphabet on narrow phones.
        int width = Math.min(style.windowWidth(), style.dp(LedgerStyle.FORM_MAX_WIDTH)) - style.dp(16);
        int columns = Math.max(1, Math.min(10, (width + keyGap) / (style.dp(44) + keyGap)));
        boolean wide = columns == 10;
        String symbols = "ABCDEFGHIJKLMNOPQRSTUVWXYZ⌫";
        String[] qwerty = {"QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM⌫"};
        int rows = wide ? qwerty.length : (symbols.length() + columns - 1) / columns;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(HORIZONTAL);
            row.setBaselineAligned(false);
            LayoutParams rowParams = new LayoutParams(-1, keyHeight);
            if (r > 0) rowParams.topMargin = rowGap;
            String line = wide ? qwerty[r] : symbols.substring(r * columns, Math.min(symbols.length(), (r + 1) * columns));
            float indent = wide && r == 2 ? 1.25f : (columns - line.length()) / 2f;
            if (indent > 0) addSpacer(row, indent);
            for (int i = 0; i < line.length(); i++) {
                String ch = String.valueOf(line.charAt(i));
                boolean back = "⌫".equals(ch);
                TextView key = keyView(ch, 17, back ? KeyFace.UTILITY : KeyFace.INPUT);
                if (back) {
                    key.setContentDescription("退格，长按清空");
                    key.setOnClickListener(v -> backspace());
                    key.setOnLongClickListener(v -> clearField());
                } else {
                    key.setOnClickListener(v -> insertLetter(ch));
                }
                LayoutParams params = new LayoutParams(0, -1, wide && back ? 1.75f : 1f);
                if (i > 0) params.setMarginStart(keyGap);
                row.addView(key, params);
            }
            if (indent > 0 && !(wide && r == 2)) addSpacer(row, indent);
            englishPad.addView(row, rowParams);
        }

        LinearLayout bottomRow = new LinearLayout(getContext());
        bottomRow.setOrientation(HORIZONTAL);
        bottomRow.setBaselineAligned(false);
        LayoutParams bottomParams = new LayoutParams(-1, keyHeight);
        bottomParams.topMargin = rowGap;

        TextView collapse = keyView("⌄", 18, KeyFace.UTILITY);
        collapse.setContentDescription("收起键盘");
        collapse.setOnClickListener(v -> {
            LedgerStyle.hapticTick(v);
            dismiss();
        });
        bottomRow.addView(collapse, new LayoutParams(0, -1, 1f));

        TextView clear = keyView("清空", 15, KeyFace.UTILITY);
        clear.setContentDescription("清空货币代码");
        clear.setOnClickListener(v -> clearField());
        LayoutParams clearParams = new LayoutParams(0, -1, 1.2f);
        clearParams.setMarginStart(rowGap);
        bottomRow.addView(clear, clearParams);

        LayoutParams actionParams = new LayoutParams(0, -1, 1.8f);
        actionParams.setMarginStart(rowGap);
        bottomRow.addView(englishAction, actionParams);
        englishPad.addView(bottomRow, bottomParams);
    }

    private void addSpacer(LinearLayout row, float weight) {
        row.addView(new View(getContext()), new LayoutParams(0, -1, weight));
    }

    private TextView buildActionKey() {
        TextView action = keyView("完成", 15, KeyFace.ACTION);
        action.setOnClickListener(v -> performAction());
        return action;
    }

    private TextView keyView(String label, int sp, KeyFace face) {
        boolean icon = "⌫".equals(label) || "⌄".equals(label);
        int color = face == KeyFace.ACTION ? style.onPrimary : style.title;
        TextView view = style.text(icon ? "" : label, sp, color);
        view.setTypeface(LedgerStyle.MEDIUM);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setIncludeFontPadding(false);
        if (!icon && getResources().getConfiguration().fontScale > 1.2f) {
            view.setAutoSizeTextTypeUniformWithConfiguration(10, sp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        }
        LedgerStyle.pressFeedback(view);
        view.setFocusable(false);
        view.setFocusableInTouchMode(false);
        int radius = face == KeyFace.OPERATOR || face == KeyFace.ACTION
                ? LedgerStyle.PILL_RADIUS : LedgerStyle.CONTROL_RADIUS;
        int fill = face == KeyFace.ACTION ? style.primary : face == KeyFace.INPUT ? style.selected : style.soft;
        view.setBackground(style.ripple(style.rounded(fill, face == KeyFace.INPUT ? style.stroke : 0, radius), radius));
        view.setPadding(0, 0, 0, 0);
        if (icon) {
            view.setForeground("⌫".equals(label) ? backspaceIcon() : getContext().getDrawable(R.drawable.ic_ledger_down));
            view.setForegroundGravity(Gravity.CENTER);
        }
        return view;
    }

    private ShapeDrawable backspaceIcon() {
        Path path = new Path();
        path.moveTo(2, 12);
        path.lineTo(8, 5);
        path.lineTo(20, 5);
        path.quadTo(22, 5, 22, 7);
        path.lineTo(22, 17);
        path.quadTo(22, 19, 20, 19);
        path.lineTo(8, 19);
        path.close();
        path.moveTo(11, 9);
        path.lineTo(17, 15);
        path.moveTo(17, 9);
        path.lineTo(11, 15);
        ShapeDrawable icon = new ShapeDrawable(new PathShape(path, 24, 24));
        icon.setIntrinsicWidth(style.dp(24));
        icon.setIntrinsicHeight(style.dp(24));
        Paint pen = icon.getPaint();
        pen.setColor(style.primary);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(1.5f);
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setStrokeCap(Paint.Cap.ROUND);
        return icon;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnGlobalFocusChangeListener(focusChanged);
        getViewTreeObserver().addOnGlobalLayoutListener(insetsChanged);
        updateVisibility();
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnGlobalFocusChangeListener(focusChanged);
        getViewTreeObserver().removeOnGlobalLayoutListener(insetsChanged);
        imeOverlapping = false;
        super.onDetachedFromWindow();
    }

    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        updateVisibility();
    }

    // A physical key can summon the IME after focus has already moved to a custom field.
    // React once per appearance. The note and other ordinary text fields keep their own IME.
    private void avoidOverlappingKeyboards() {
        boolean overlap = getVisibility() == VISIBLE && hasWindowFocus() && FormInput.keyboardVisible(this);
        if (overlap && !imeOverlapping) {
            EditText field = activeField();
            if (field != null) FormInput.hideSystemKeyboard(field);
        }
        imeOverlapping = overlap;
    }

    private void updateVisibility() {
        View focused = getRootView().findFocus();
        boolean numeric = focused instanceof FormInput.AmountField && focused.isEnabled() && hasWindowFocus();
        boolean english = focused instanceof FormInput.CurrencyField && focused.isEnabled() && hasWindowFocus();
        boolean show = numeric || english;
        if (focused != lastFocusedField) {
            resetCalculator();
            lastFocusedField = focused instanceof EditText ? (EditText) focused : null;
        }
        if (!show) {
            if (getVisibility() == VISIBLE) {
                setVisibility(GONE);
                if (onVisibilityChanged != null) onVisibilityChanged.accept(false);
            }
            return;
        }
        FormInput.hideSystemKeyboard(focused);
        numericPad.setVisibility(numeric ? VISIBLE : GONE);
        englishPad.setVisibility(english ? VISIBLE : GONE);
        EditText field = (EditText) focused;
        boolean isNext = (field.getImeOptions() & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_NEXT;
        String actionText = isNext ? "下一项" : "完成";
        numericAction.setText(actionText);
        englishAction.setText(actionText);
        if (getVisibility() != VISIBLE) {
            setVisibility(VISIBLE);
            if (onVisibilityChanged != null) onVisibilityChanged.accept(true);
            if (ValueAnimator.areAnimatorsEnabled()) {
                setAlpha(0f);
                animate().alpha(1f).setDuration(110).start();
            } else {
                setAlpha(1f);
            }
            focused.post(() -> {
                if (!focused.hasFocus()) return;
                Rect bounds = new Rect();
                focused.getDrawingRect(bounds);
                focused.requestRectangleOnScreen(bounds, true);
            });
        }
    }

    private EditText activeField() {
        View focused = getRootView().findFocus();
        if ((focused instanceof FormInput.AmountField || focused instanceof FormInput.CurrencyField) && focused.isEnabled()) {
            return (EditText) focused;
        }
        return null;
    }

    private void insertNumeric(String token) {
        EditText target = activeField();
        if (!(target instanceof FormInput.AmountField)) return;
        Editable text = target.getText();
        if (pendingOp != 0 && freshOperand) {
            freshOperand = false;
            if (".".equals(token)) {
                text.replace(0, text.length(), "0.");
            } else if ("0".equals(token) || "00".equals(token) || "000".equals(token)) {
                text.replace(0, text.length(), "0");
            } else {
                text.replace(0, text.length(), token);
            }
            target.setSelection(text.length());
            updateExprPreview(target);
            LedgerStyle.hapticTick(this);
            return;
        }
        int rawStart = target.getSelectionStart();
        int rawEnd = target.getSelectionEnd();
        int start = rawStart < 0 ? text.length() : Math.min(rawStart, rawEnd);
        int end = rawEnd < 0 ? text.length() : Math.max(rawStart, rawEnd);
        String before = text.subSequence(0, start).toString();
        String after = text.subSequence(end, text.length()).toString();

        String insert = token;
        if (".".equals(token)) {
            if ((before + after).indexOf('.') >= 0) {
                LedgerStyle.hapticReject(this);
                return;
            }
            if (before.isEmpty()) insert = "0.";
        } else {
            boolean zeros = "0".equals(token) || "00".equals(token) || "000".equals(token);
            if (before.isEmpty() && after.isEmpty() && zeros) {
                text.replace(0, text.length(), "0");
                target.setSelection(1);
                updateExprPreview(target);
                LedgerStyle.hapticTick(this);
                return;
            }
            if ("0".equals(before) && after.isEmpty()) {
                if (zeros) {
                    text.replace(0, text.length(), "0");
                    target.setSelection(1);
                } else {
                    text.replace(0, text.length(), token);
                }
                updateExprPreview(target);
                LedgerStyle.hapticTick(this);
                return;
            }
        }

        if (before.length() + insert.length() + after.length() > MAX_AMOUNT_LENGTH) {
            LedgerStyle.hapticReject(this);
            return;
        }
        text.replace(start, end, insert);
        target.setSelection(Math.min(start + insert.length(), target.length()));
        updateExprPreview(target);
        LedgerStyle.hapticTick(this);
    }

    private void insertLetter(String letter) {
        EditText target = activeField();
        if (!(target instanceof FormInput.CurrencyField)) return;
        Editable text = target.getText();
        int rawStart = target.getSelectionStart();
        int rawEnd = target.getSelectionEnd();
        int start = rawStart < 0 ? text.length() : Math.min(rawStart, rawEnd);
        int end = rawEnd < 0 ? text.length() : Math.max(rawStart, rawEnd);
        if (start == end && text.length() >= 3) {
            LedgerStyle.hapticReject(this);
            return;
        }
        // Editable.replace can leave the replacement selected after selectAll().
        text.replace(start, end, letter);
        target.setSelection(Math.min(start + letter.length(), target.length()));
        LedgerStyle.hapticTick(this);
    }

    private void backspace() {
        EditText target = activeField();
        if (target == null) return;
        Editable text = target.getText();
        int rawStart = target.getSelectionStart();
        int rawEnd = target.getSelectionEnd();
        int start = rawStart < 0 ? text.length() : Math.min(rawStart, rawEnd);
        int end = rawEnd < 0 ? text.length() : Math.max(rawStart, rawEnd);
        if (start != end) text.delete(start, end);
        else if (start > 0) text.delete(start - 1, start);
        freshOperand = false;
        if (target instanceof FormInput.AmountField) updateExprPreview(target);
        LedgerStyle.hapticTick(this);
    }

    private boolean clearField() {
        EditText target = activeField();
        if (target == null) return false;
        target.getText().clear();
        resetCalculator();
        LedgerStyle.hapticTick(this);
        return true;
    }

    private void applyOperator(char op) {
        EditText target = activeField();
        if (!(target instanceof FormInput.AmountField)) return;
        if (pendingOp != 0 && !freshOperand) {
            if (!evaluateEquals(false)) return;
        }
        BigDecimal current = parseField(target);
        if (current == null) current = BigDecimal.ZERO;
        pendingLeft = current;
        pendingOp = op;
        freshOperand = true;
        updateExprPreview(target);
        LedgerStyle.hapticTick(this);
    }

    private boolean evaluateEquals(boolean resetAfter) {
        EditText target = activeField();
        if (!(target instanceof FormInput.AmountField)) return false;
        if (pendingOp == 0 || pendingLeft == null) {
            if (resetAfter) LedgerStyle.hapticTick(this);
            return true;
        }
        BigDecimal right = freshOperand ? BigDecimal.ZERO : parseField(target);
        if (right == null) right = BigDecimal.ZERO;
        BigDecimal result = pendingOp == '+' ? pendingLeft.add(right) : pendingLeft.subtract(right);
        if (result.signum() < 0) {
            LedgerStyle.hapticReject(this);
            if (exprPreview != null) exprPreview.setText("结果不能为负");
            return false;
        }
        String formatted = result.compareTo(BigDecimal.ZERO) == 0 ? "0" : result.stripTrailingZeros().toPlainString();
        if (formatted.length() > MAX_AMOUNT_LENGTH) {
            LedgerStyle.hapticReject(this);
            return false;
        }
        target.getText().replace(0, target.getText().length(), formatted);
        target.setSelection(formatted.length());
        if (resetAfter) {
            resetCalculator();
            LedgerStyle.hapticConfirm(this);
        } else {
            pendingLeft = result;
            freshOperand = true;
        }
        return true;
    }

    private void updateExprPreview(EditText target) {
        if (exprPreview == null) return;
        if (pendingOp == 0 || pendingLeft == null) {
            exprPreview.setText("快捷算式");
            return;
        }
        String leftStr = pendingLeft.compareTo(BigDecimal.ZERO) == 0 ? "0" : pendingLeft.stripTrailingZeros().toPlainString();
        if (freshOperand) {
            exprPreview.setText(leftStr + " " + pendingOp + " ");
            return;
        }
        BigDecimal right = parseField(target);
        if (right == null) {
            exprPreview.setText(leftStr + " " + pendingOp + " ");
            return;
        }
        BigDecimal sum = pendingOp == '+' ? pendingLeft.add(right) : pendingLeft.subtract(right);
        String rightStr = right.compareTo(BigDecimal.ZERO) == 0 ? "0" : right.stripTrailingZeros().toPlainString();
        if (sum.signum() < 0) {
            exprPreview.setText(leftStr + " " + pendingOp + " " + rightStr + "（负）");
        } else {
            String resStr = sum.compareTo(BigDecimal.ZERO) == 0 ? "0" : sum.stripTrailingZeros().toPlainString();
            exprPreview.setText(leftStr + " " + pendingOp + " " + rightStr + " = " + resStr);
        }
    }

    private static BigDecimal parseField(EditText field) {
        String raw = field.getText().toString().trim();
        if (raw.isEmpty() || ".".equals(raw)) return null;
        try { return new BigDecimal(raw); }
        catch (NumberFormatException ignored) { return null; }
    }

    private void resetCalculator() {
        pendingLeft = null;
        pendingOp = 0;
        freshOperand = false;
        if (exprPreview != null) exprPreview.setText("快捷算式");
    }

    private void performAction() {
        EditText target = activeField();
        if (target == null) {
            dismiss();
            return;
        }
        if (target instanceof FormInput.AmountField && pendingOp != 0) {
            if (!evaluateEquals(true)) return;
        }
        LedgerStyle.hapticConfirm(this);
        int action = target.getImeOptions() & EditorInfo.IME_MASK_ACTION;
        if (action == EditorInfo.IME_ACTION_NEXT) target.onEditorAction(EditorInfo.IME_ACTION_NEXT);
        else dismiss();
    }

    boolean dismiss() {
        if (getVisibility() != VISIBLE) return false;
        resetCalculator();
        setVisibility(GONE);
        if (onVisibilityChanged != null) onVisibilityChanged.accept(false);
        View focused = getRootView().findFocus();
        if (focusSink != null) focusSink.requestFocus();
        if (focused instanceof EditText) focused.clearFocus();
        return true;
    }
}
