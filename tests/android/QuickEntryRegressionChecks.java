package com.rideledger;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

final class QuickEntryRegressionChecks {
    static void runPaymentCurrencies(LedgerStore store) throws Exception {
        LedgerStore.Trip trip = store.createTeam("实付币种回归", Arrays.asList("甲", "乙"));
        LedgerActions actions = new LedgerActions(store);
        LedgerStore.Event original = actions.addExpense(trip, "", "CNY", "", false, null,
                LedgerActions.payments(trip, new String[]{"CNY", "JPY"}, new String[]{"60", "20"}), "", null);
        LedgerStore.Event displayed = store.summary(trip.id).visible.get(0);
        ExpensePayments yen = LedgerActions.payments(trip, new String[]{"JPY", "JPY"}, new String[]{"60", "20"});
        actions.editExpense(trip, displayed, "", "CNY", "", 0, null, yen, "改为日元");

        LedgerStore.Summary summary = store.summary(trip.id);
        displayed = summary.visible.get(0);
        require(summary.visible.size() == 1 && original.id.equals(displayed.id) && original.at == displayed.at,
                "editing a mixed-currency expense changed the record identity or time");
        require("JPY".equals(displayed.data.getString("currency")) && displayed.data.getLong("amount") == 80
                        && displayed.data.getJSONObject("shares").getLong("m1") == 40
                        && summary.spent.get("JPY") == 80L && !summary.spent.containsKey("CNY")
                        && summary.teamCash.get("m1").get("JPY") == -60L,
                "changing both payer currencies to JPY did not retain JPY minor units");

        ExpensePayments dollars = LedgerActions.payments(trip, "USD", new String[]{"60", "20"});
        boolean rejected = false;
        try { actions.editExpense(trip, displayed, "", "JPY", "", 2, new String[]{"35", "45"}, dollars, ""); }
        catch (IllegalArgumentException invalid) { rejected = true; }
        require(rejected && "JPY".equals(store.summary(trip.id).visible.get(0).data.getString("currency")),
                "custom shares in a different currency changed the saved expense");
        actions.editExpense(trip, displayed, "", "USD", "", 2, new String[]{"35", "45"}, dollars, "美元自定义");
        displayed = store.summary(trip.id).visible.get(0);
        require("USD".equals(displayed.data.getString("currency")) && displayed.data.getLong("amount") == 8000
                        && displayed.data.getJSONObject("shares").getLong("m1") == 3500,
                "single-currency custom shares no longer agree with actual payments");
    }

    static void runPaymentLayout(Instrumentation instrumentation) throws Exception {
        Context context = instrumentation.getTargetContext();
        try (LedgerStore store = new LedgerStore(context)) {
            LedgerStore.Trip trip = store.createTeam("实付布局回归", Arrays.asList("甲", "乙"));
            ExpensePayments paid = LedgerActions.payments(trip, new String[]{"CNY", "JPY"}, new String[]{"60000.25", "204700"});
            context.getSharedPreferences("ui", 0).edit().putString("last_trip", trip.id)
                    .putBoolean(MainActivity.STARTUP_PERMISSIONS_REQUESTED, true).commit();
            Activity activity = instrumentation.startActivitySync(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            try {
                Field manager = MainActivity.class.getDeclaredField("forms");
                manager.setAccessible(true);
                LedgerForms forms = (LedgerForms) manager.get(activity);
                instrumentation.runOnMainSync(() -> {
                    LedgerStyle style = new LedgerStyle(activity);
                    ExpensePaymentFields fields = new ExpensePaymentFields(activity, forms, style, trip, () -> "CNY", "CNY", paid);
                    fields.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                    for (int widthInDp : new int[]{190, 420}) {
                        int width = style.dp(widthInDp);
                        fields.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                        fields.layout(0, 0, width, fields.getMeasuredHeight());
                        for (String value : new String[]{"60000.25", "204700", "CNY", "JPY"}) {
                            View field = find(fields, view -> view instanceof EditText && matches(view, value));
                            require(field != null && field.getWidth() >= LedgerStyle.textWidth((EditText) field),
                                    "payment field clipped " + value + " at " + widthInDp + "dp");
                            View total = find(fields, view -> !(view instanceof EditText) && matches(view, value));
                            require(total != null && total.getWidth() >= LedgerStyle.textWidth((TextView) total),
                                    "currency total clipped " + value + " at " + widthInDp + "dp");
                        }
                        for (String[] total : new String[][]{{"60000.25", "CNY"}, {"204700", "JPY"}}) {
                            View amount = find(fields, view -> !(view instanceof EditText) && matches(view, total[0]));
                            View code = find(fields, view -> !(view instanceof EditText) && matches(view, total[1]));
                            require(amount.getParent() == code.getParent() && amount.getRight() <= code.getLeft(),
                                    "currency total did not place its amount first: " + total[1]);
                        }
                    }
                });
            } finally {
                instrumentation.runOnMainSync(activity::finish);
                instrumentation.waitForIdleSync();
            }
        }
    }

    static void runKeyboard(Instrumentation instrumentation) throws Exception {
        Context context = instrumentation.getTargetContext();
        require("com.rideledger.synctest".equals(context.getPackageName()), "keyboard test must be isolated");
        String previousTrip = context.getSharedPreferences("ui", 0).getString("last_trip", null);
        try (LedgerStore store = new LedgerStore(context)) {
            LedgerStore.Trip trip = store.createTeam("输入回归", Arrays.asList("甲", "乙"));
            context.getSharedPreferences("ui", 0).edit().putString("last_trip", trip.id)
                    .putBoolean(MainActivity.STARTUP_PERMISSIONS_REQUESTED, true).commit();
            Activity activity = instrumentation.startActivitySync(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            try {
                await(instrumentation, activity, root -> root.hasWindowFocus() && input(root, "货币") != null,
                        "quick entry keyboard failed to start");
                int[] codeOrigin = new int[2];
                instrumentation.runOnMainSync(() -> {
                    View root = activity.getWindow().getDecorView();
                    input(root, "货币").getLocationInWindow(codeOrigin);
                    View keys = find(root, view -> view instanceof LedgerKeyboard);
                    require(keys != null, "missing keyboard");
                    replaceWithKeys(keys, input(root, "货币"), "CNY", "USD");
                    replaceWithKeys(keys, input(root, "支付金额"), "75.10", "384.75");
                    checkCalculation(root, keys);
                    input(root, "支付金额").setText("123456789.50");
                });
                instrumentation.waitForIdleSync();
                instrumentation.runOnMainSync(() -> {
                    View root = activity.getWindow().getDecorView();
                    EditText amount = input(root, "支付金额");
                    int[] code = new int[2], number = new int[2];
                    input(root, "货币").getLocationInWindow(code);
                    amount.getLocationInWindow(number);
                    require(code[0] == codeOrigin[0] && code[0] - number[0] - amount.getWidth()
                                    >= new LedgerStyle(activity).dp(16),
                            "typing a long amount shifted the currency or removed its gap");
                    require(amount.hasFocus(), "long amount lost keyboard focus");
                    long now = SystemClock.uptimeMillis();
                    for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                        MotionEvent event = MotionEvent.obtain(now, now, action, 2, number[1] + amount.getHeight() / 2f, 0);
                        try { activity.dispatchTouchEvent(event); }
                        finally { event.recycle(); }
                    }
                    require(!amount.hasFocus() && !find(root, v -> v instanceof LedgerKeyboard).isShown() &&
                                    "123456789.50".contentEquals(amount.getText()),
                            "outside tap did not dismiss the pad and preserve the amount");
                });
                require(store.summary(trip.id).visible.isEmpty(), "typing created a ledger record");
                instrumentation.runOnMainSync(() -> {
                    View root = activity.getWindow().getDecorView();
                    View keys = find(root, view -> view instanceof LedgerKeyboard);
                    replaceWithKeys(keys, input(root, "支付金额"), "1", "36");
                    tapKeys(keys, "+", "7", "1");
                    require(button(root, "保存").performClick(), "save with active expression failed");
                });
                await(instrumentation, activity, root -> button(root, "撤销") != null,
                        "live result was not saved");
                require(store.summary(trip.id).visible.size() == 1 &&
                        store.summary(trip.id).visible.get(0).data.getLong("amount") == 10700,
                        "save used an operand instead of 107.00");
            } finally {
                instrumentation.runOnMainSync(activity::finish);
                instrumentation.waitForIdleSync();
                // A standalone keyboard check must not seed the next suite's empty-ledger screen.
                store.deleteTrip(trip.id);
                context.getSharedPreferences("ui", 0).edit().putString("last_trip", previousTrip).commit();
            }
        }
    }

    private static void checkCalculation(View root, View keys) {
        EditText amount = input(root, "支付金额"), currency = input(root, "货币");
        for (EditText field : new EditText[]{amount, currency}) {
            require(!field.getShowSoftInputOnFocus() && !field.onCheckIsTextEditor() &&
                    field.onCreateInputConnection(new EditorInfo()) == null, "pad field requested an IME");
        }
        require(input(root, "备注").onCheckIsTextEditor(), "note lost text input");
        require(button(keys, "=") == null, "equals is still needed");
        amount.setText("36");
        tapKeys(keys, "+", "7", "1");
        require("107".contentEquals(amount.getText()) && find(keys, v -> matches(v, "36 + 71")) != null,
                "incorrect live result or operand history");
        for (String value : new String[]{"43", "36", "36", "3", ""}) {
            tapKeys(keys, "退格，长按清空");
            require(value.contentEquals(amount.getText()), "addition backspace expected " + value);
        }
        tapKeys(keys, "1", "0", "+", "2", "-", "3", ".", "5");
        require("8.5".contentEquals(amount.getText()), "multi-step decimal result");
        tapKeys(keys, "退格，长按清空", "退格，长按清空", "退格，长按清空", "退格，长按清空", "退格，长按清空");
        require("10".contentEquals(amount.getText()) && find(keys, v -> matches(v, "10 +")) != null,
                "could not undo past a minus sign into the preceding operand");
        tapKeys(keys, "-", "1", "2");
        require("-2".contentEquals(amount.getText()), "negative result silently became a positive amount");
        tapKeys(keys, "+", "3");
        require("1".contentEquals(amount.getText()), "cannot correct a negative subtotal");
        View backspace = find(keys, v -> v.isShown() && "退格，长按清空".equals(v.getContentDescription()));
        require(backspace != null && backspace.performLongClick() && amount.length() == 0,
                "clear left a pending expression");
        tapKeys(keys, "0", ".", "1", "+", ".", "2", ".", "0");
        require("0.3".contentEquals(amount.getText()), "decimal precision or duplicate decimal");
        tapKeys(keys, "下一项");
        require(currency.hasFocus() && "0.3".contentEquals(amount.getText()), "next lost total");
        tapKeys(keys, "下一项");
        require(input(root, "备注").hasFocus() && !keys.isShown(), "currency Next did not leave the custom pad");
        require(amount.requestFocus(), "amount did not regain focus");
        amount.setSelection(amount.length());
        tapKeys(keys, "退格，长按清空", "退格，长按清空");
        require("0.1".contentEquals(amount.getText()), "reopening lost the editable expression");
        amount.setText("88");
        amount.setSelection(amount.length());
        tapKeys(keys, "1");
        require("881".contentEquals(amount.getText()), "external text replacement restored stale math");
        tapKeys(keys, "+", "2", "00", "000");
        require("200881".contentEquals(amount.getText()), "zero shortcuts changed the wrong operand");
        amount.selectAll();
        tapKeys(keys, "4");
        require("4".contentEquals(amount.getText()), "select-all did not replace a live total");
        amount.setText("999999999999999999");
        tapKeys(keys, "+", "1");
        require("999999999999999999".contentEquals(amount.getText()), "result overflowed the input limit");
        tapKeys(keys, "退格，长按清空", "退格，长按清空");
        require("99999999999999999".contentEquals(amount.getText()), "overflow broke backspace");
    }

    private static void tapKeys(View keys, String... labels) {
        for (String label : labels) {
            View key = find(keys, view -> view.isShown() && view.isClickable() &&
                    (matches(view, label) || label.equals(view.getContentDescription())));
            require(key != null && key.performClick(), "missing keyboard action " + label);
        }
    }

    private static void replaceWithKeys(View keys, EditText input, String initial, String expected) {
        input.setText(initial);
        require(input.requestFocus(), "could not focus " + initial);
        input.selectAll();
        for (int i = 0; i < expected.length(); i++) {
            View key = button(keys, expected.substring(i, i + 1));
            require(key != null && key.isShown() && key.performClick(), "missing key at " + i);
            require(expected.substring(0, i + 1).contentEquals(input.getText()) &&
                    input.getSelectionStart() == i + 1 && input.getSelectionEnd() == i + 1,
                    "key replaced previous input at " + i + " in " + expected);
        }
    }

    static void runReceiptUndo(Instrumentation instrumentation) throws Exception {
        Context context = instrumentation.getTargetContext();
        try (LedgerStore store = new LedgerStore(context)) {
            LedgerStore.Trip trip = store.createTeam("小票撤销回归", Arrays.asList("甲"));
            context.getSharedPreferences("ui", 0).edit().putString("last_trip", trip.id)
                    .putBoolean(MainActivity.STARTUP_PERMISSIONS_REQUESTED, true).commit();
            Activity activity = instrumentation.startActivitySync(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            try {
                Field manager = MainActivity.class.getDeclaredField("receipts");
                manager.setAccessible(true);
                ReceiptUi receipts = (ReceiptUi) manager.get(activity);
                byte[] photo = samplePhoto();
                String initial = receipts.writeDraft(photo);
                final String note = "附小票撤销后再保存";
                instrumentation.runOnMainSync(() -> {
                    View root = activity.getWindow().getDecorView();
                    receipts.replaceDraft(trip.id, initial);
                    input(root, "支付金额").setText("18.50");
                    input(root, "备注（可选）").setText(note);
                    require(button(root, "保存").performClick(), "could not save the attached receipt");
                });
                await(instrumentation, activity, root -> {
                    View undo = find(root, view -> matches(view, "撤销") && view.isShown());
                    if (undo == null || !undo.isLaidOut()) return false;
                    View banner = (View) undo.getParent();
                    View host = (View) banner.getParent();
                    LedgerStyle style = new LedgerStyle(activity);
                    require(banner.getPaddingStart() >= style.dp(16) && banner.getPaddingEnd() >= style.dp(12) &&
                                    banner.getPaddingTop() >= style.dp(8) && banner.getPaddingBottom() >= style.dp(8),
                            "undo banner text or action is too close to the menu drawable edge");
                    require(banner.getBottom() <= host.getHeight() &&
                                    host.getHeight() - banner.getBottom() <= style.dp(16),
                            "undo must sit right above the dock");
                    return undo.performClick();
                }, "undo was not available");
                await(instrumentation, activity, root -> {
                    EditText amount = input(root, "支付金额");
                    return amount != null && "18.50".contentEquals(amount.getText())
                            && note.contentEquals(input(root, "备注（可选）").getText())
                            && find(root, view -> "查看小票，长按管理".contentEquals(
                                    view.getContentDescription() == null ? "" : view.getContentDescription())) != null;
                }, "undo did not restore the full receipt draft");

                AtomicReference<String> restored = new AtomicReference<>();
                instrumentation.runOnMainSync(() -> restored.set(receipts.draft(trip.id)));
                require(restored.get() != null && Arrays.equals(photo, receipts.draftImage(restored.get()).photo),
                        "restored receipt was missing or did not match the submitted photo");
                require(store.summary(trip.id).visible.isEmpty()
                                && store.events(trip.id).stream().anyMatch(event -> "delete".equals(event.kind)),
                        "undo did not commit a deletion");
                instrumentation.runOnMainSync(() -> require(button(activity.getWindow().getDecorView(),
                        "保存").performClick(), "could not save the recovered draft"));
                await(instrumentation, activity, root -> find(root, view -> matches(view, "撤销") && view.isShown()) != null,
                        "saving the recovered draft did not complete");
                LedgerStore.Summary summary = store.summary(trip.id);
                require(summary.visible.size() == 1, "undo and re-save duplicated the expense");
                LedgerReceipts.Entry attachment = store.receipts.get(trip.id, summary.visible.get(0).id);
                require(attachment != null && Arrays.equals(photo, store.receipts.bytes(trip.id, attachment, false)),
                        "the re-saved expense lost its original receipt");
            } finally {
                instrumentation.runOnMainSync(activity::finish);
                instrumentation.waitForIdleSync();
            }
        }
    }

    private static byte[] samplePhoto() {
        Bitmap image = Bitmap.createBitmap(28, 20, Bitmap.Config.ARGB_8888);
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            image.eraseColor(Color.BLUE);
            require(image.compress(Bitmap.CompressFormat.JPEG, 85, bytes), "test fixture did not encode");
            return bytes.toByteArray();
        } catch (java.io.IOException error) {
            throw new AssertionError(error);
        } finally {
            image.recycle();
        }
    }

    private static EditText input(View root, String label) {
        String accessibility = "备注（可选）".equals(label) ? "备注" : label;
        View field = find(root, view -> view instanceof EditText && accessibility.equals(view.getContentDescription()));
        if (field != null) return (EditText) field;
        View caption = find(root, view -> matches(view, label));
        return caption == null ? null : root.findViewById(caption.getLabelFor());
    }

    private static View button(View root, String title) {
        return find(root, view -> matches(view, title) && view.isClickable());
    }

    private static boolean matches(View view, String value) {
        return view instanceof TextView && value.contentEquals(((TextView) view).getText());
    }

    private static View find(View root, Predicate<View> predicate) {
        if (predicate.test(root)) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = find(group.getChildAt(i), predicate);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void await(Instrumentation instrumentation, Activity activity, Predicate<View> condition, String error) {
        long deadline = SystemClock.elapsedRealtime() + 6000;
        AtomicBoolean done = new AtomicBoolean();
        do {
            instrumentation.runOnMainSync(() -> done.set(condition.test(activity.getWindow().getDecorView())));
            if (done.get()) return;
            SystemClock.sleep(35);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError(error);
    }

    private static void require(boolean result, String explanation) {
        if (!result) throw new AssertionError(explanation);
    }
}
