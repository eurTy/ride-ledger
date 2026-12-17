package com.rideledger;

import android.content.Context;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Build;
import android.os.LocaleList;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Spanned;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import java.util.Locale;
import java.util.function.Consumer;

final class FormInput {
    private FormInput() { }

    /** Observe taps after normal dispatch, so the original button or field still gets the gesture. */
    static final class TapAway {
        private final Rect bounds = new Rect();
        private View field;
        private float downX, downY;
        private int slop;

        void observe(Window window, MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                field = null;
                View focus = window.getCurrentFocus();
                if (!(focus instanceof EditText)) return;
                downX = event.getX();
                downY = event.getY();
                if (inEditor(focus.getRootView(), (int) downX, (int) downY)) return;
                slop = ViewConfiguration.get(focus.getContext()).getScaledTouchSlop();
                field = focus;
                return;
            }
            if (field == null) return;
            float dx = event.getX() - downX, dy = event.getY() - downY;
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN
                    || dx * dx + dy * dy > slop * slop) {
                field = null;
            } else if (action == MotionEvent.ACTION_UP) {
                View original = field;
                field = null;
                if (original == window.getCurrentFocus() && original.isAttachedToWindow()) {
                    hideSystemKeyboard(original);
                    original.clearFocus();
                }
            }
        }

        private boolean inEditor(View view, int x, int y) {
            if (view.getVisibility() != View.VISIBLE || !view.getGlobalVisibleRect(bounds)
                    || !bounds.contains(x, y)) return false;
            if (view instanceof LedgerKeyboard || view instanceof EditText) return true;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = group.getChildCount() - 1; i >= 0; i--) {
                    if (inEditor(group.getChildAt(i), x, y)) return true;
                }
            }
            return false;
        }
    }

    /** The two custom pads use EditText's own key listener and filters, even with a physical keyboard. */
    private abstract static class PadField extends EditText {
        PadField(Context context) {
            super(context);
            setShowSoftInputOnFocus(false);
            if (Build.VERSION.SDK_INT >= 33) setAutoHandwritingEnabled(false);
        }

        // Keep selection, copy/paste and hardware keys, but never open an IME session for a pad.
        @Override public boolean onCheckIsTextEditor() { return false; }
        @Override public InputConnection onCreateInputConnection(EditorInfo outAttrs) { return null; }

        @Override public boolean onKeyPreIme(int code, KeyEvent event) {
            // A late-starting system IME may otherwise consume and replay part of a rapid key sequence.
            // Keep shortcuts, navigation, accessibility actions and note entry on the system path.
            boolean digit = code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9;
            boolean keypad = code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9;
            boolean decimal = code == KeyEvent.KEYCODE_PERIOD || code == KeyEvent.KEYCODE_NUMPAD_DOT;
            boolean letter = code >= KeyEvent.KEYCODE_A && code <= KeyEvent.KEYCODE_Z;
            if (event.hasNoModifiers() && (this instanceof AmountField ? digit || keypad || decimal : letter)) {
                return dispatchKeyEvent(event);
            }
            return super.onKeyPreIme(code, event);
        }
    }

    static final class AmountField extends PadField {
        private AmountExpression calculation;
        private Consumer<String> preview;
        private Consumer<String> inlinePreview;

        AmountField(Context context) {
            super(context);
            setSingleLine(true);
            // A negative subtotal must remain visibly negative until corrected. Money still validates saves.
            setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                    | InputType.TYPE_NUMBER_FLAG_SIGNED);
            setFontFeatureSettings("tnum");
        }

        void setPreview(Consumer<String> listener) {
            preview = listener;
            refreshPreview();
        }

        void setInlinePreview(Consumer<String> listener) {
            inlinePreview = listener;
            refreshPreview();
        }

        private void refreshPreview() {
            if (preview != null) preview.accept(calculation == null ? "快捷算式" : calculation.preview());
            if (inlinePreview != null) inlinePreview.accept(calculation == null ? "" : calculation.preview() + " =");
        }

        @Override protected void onTextChanged(CharSequence text, int start, int before, int count) {
            super.onTextChanged(text, start, before, count);
            // Pasting, clearing or replacing the amount starts a new calculation.
            if (calculation != null) {
                calculation = null;
                refreshPreview();
            }
        }

        /** Returns false for ordinary text edits, including editing a selection in the total. */
        boolean editCalculation(String key) {
            boolean operator = "+".equals(key) || "-".equals(key);
            if (!operator && (calculation == null || getSelectionStart() != length()
                    || getSelectionEnd() != length())) return false;
            AmountExpression next;
            try {
                if (operator) {
                    next = calculation == null ? AmountExpression.start(getText().toString(), key.charAt(0))
                            : calculation.operator(key.charAt(0));
                } else {
                    next = "⌫".equals(key) ? calculation.backspace() : calculation.append(key);
                }
            } catch (IllegalArgumentException invalid) {
                LedgerStyle.hapticReject(this);
                return true;
            }
            // Only the numeric total reaches watchers, drafts and save actions, even while typing.
            calculation = null;
            if (!next.result.contentEquals(getText())) getText().replace(0, length(), next.result);
            setSelection(length());
            if (next.hasOperator() && next.result.contentEquals(getText())) calculation = next;
            refreshPreview();
            LedgerStyle.hapticTick(this);
            return true;
        }

        @Override public boolean onKeyDown(int code, KeyEvent event) {
            if (event.hasNoModifiers() || event.hasModifiers(KeyEvent.META_SHIFT_ON)) {
                int c = event.getUnicodeChar();
                if (code == KeyEvent.KEYCODE_DEL && event.hasNoModifiers()) {
                    if (editCalculation("⌫")) return true;
                } else if (c == '+' || c == '-' || c == '.' || c >= '0' && c <= '9') {
                    if (editCalculation(String.valueOf((char) c))) return true;
                }
            }
            return super.onKeyDown(code, event);
        }
    }

    static final class CurrencyField extends PadField {
        CurrencyField(Context context) {
            super(context);
            setSingleLine(true);
            setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            setImeHintLocales(new LocaleList(Locale.US));
            setFilters(new InputFilter[]{asciiLettersFilter(), new InputFilter.AllCaps(), new InputFilter.LengthFilter(3)});
        }
    }

    private static InputFilter asciiLettersFilter() {
        return (CharSequence source, int start, int end, Spanned dest, int dstart, int dend) -> {
            boolean allAsciiLetters = true;
            for (int i = start; i < end; i++) {
                char c = source.charAt(i);
                if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'))) {
                    allAsciiLetters = false;
                    break;
                }
            }
            if (allAsciiLetters) return null;
            StringBuilder clean = new StringBuilder(end - start);
            for (int i = start; i < end; i++) {
                char c = source.charAt(i);
                if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) clean.append(c);
            }
            return clean;
        };
    }

    static void hideSystemKeyboard(View view) {
        if (view == null) return;
        if (view instanceof PadField && Build.VERSION.SDK_INT >= 30 && view.getWindowInsetsController() != null)
            view.getWindowInsetsController().hide(WindowInsets.Type.ime());
        InputMethodManager manager = view.getContext().getSystemService(InputMethodManager.class);
        if (manager != null) manager.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    static void showSystemKeyboard(View view) {
        if (view == null || view instanceof PadField) return;
        InputMethodManager manager = view.getContext().getSystemService(InputMethodManager.class);
        if (manager != null) manager.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
    }

    static void next(EditText field, EditText target) {
        if (target.getId() == View.NO_ID) target.setId(View.generateViewId());
        field.setNextFocusForwardId(target.getId());
        field.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        field.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_NEXT || !target.requestFocus(View.FOCUS_FORWARD)) return false;
            target.post(() -> {
                if (!target.hasFocus()) return;
                Rect bounds = new Rect();
                target.getDrawingRect(bounds);
                target.requestRectangleOnScreen(bounds, true);
                // The custom pad can advance to a note without opening a second keyboard.
                // A direct tap on the note still requests the normal text IME.
                if (!(field instanceof PadField) && target.getShowSoftInputOnFocus()) showSystemKeyboard(target);
            });
            return true;
        });
    }

    static void done(EditText field) {
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
    }

    static boolean keyboardVisible(View view) {
        WindowInsets insets = view.getRootWindowInsets();
        return insets != null && (Build.VERSION.SDK_INT >= 30
                ? insets.isVisible(WindowInsets.Type.ime())
                : insets.getSystemWindowInsetBottom() > insets.getStableInsetBottom());
    }

    /** Give an activity's scroll viewport the space left above the keyboard and system bars. */
    static void fitActivityWindow(Window window, View root) {
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT < 35) return;
        window.setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsets.CONSUMED;
        });
    }
}
