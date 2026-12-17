package com.rideledger;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.CharacterStyle;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListPopupWindow;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.List;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Appearance shared by the app's platform views. Sizes are in dp or sp as appropriate. */
final class LedgerStyle {
    private static final Pattern MONEY_TOKEN = Pattern.compile("([+-]?[0-9,]+)(\\.[0-9]+)?([\\s\\u00a0]+([A-Z]{3}))?");
    static final int PAGE_INSET = 16, CARD_INSET = 16, SECTION_GAP = 14, CONTROL_GAP = 8, ITEM_GAP = 4;
    static final int CONTROL_HEIGHT = 48, COMPACT_HEIGHT = 48;
    static final int CARD_RADIUS = 24, CONTROL_RADIUS = 16, SHEET_RADIUS = 28, PILL_RADIUS = 64;
    static final int FORM_MAX_WIDTH = 560, PAGE_MAX_WIDTH = 600;
    static final int PAGE_TITLE = 24, SECTION_TITLE = 18, LABEL = 14, BODY = 15, CAPTION = 13;
    static final int TRIP_TITLE = 28, ENTRY_LABEL = 15, ENTRY_AMOUNT = 52;
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    enum Action { PRIMARY, OUTLINE, QUIET, DANGER, TINT }

    final int page, pageGlow, surface, ink, title, muted, hint, primary, selected, soft, stroke, fieldLine, divider;
    final int danger, warning, pressed, pendingDot, photoBackdrop, nested, onPrimary;
    final boolean night;
    private final Context context;

    LedgerStyle(Context context) {
        this.context = context;
        page = context.getColor(R.color.ledger_page);
        pageGlow = context.getColor(R.color.ledger_page_glow);
        surface = context.getColor(R.color.ledger_surface);
        ink = context.getColor(R.color.ledger_ink);
        title = context.getColor(R.color.ledger_title);
        muted = context.getColor(R.color.ledger_muted);
        hint = context.getColor(R.color.ledger_hint);
        primary = context.getColor(R.color.ledger_primary);
        selected = context.getColor(R.color.ledger_selected);
        soft = context.getColor(R.color.ledger_soft);
        stroke = context.getColor(R.color.ledger_stroke);
        fieldLine = context.getColor(R.color.ledger_field_line);
        divider = context.getColor(R.color.ledger_divider);
        night = !context.getResources().getBoolean(R.bool.ledger_light_bars);
        danger = context.getColor(R.color.ledger_danger);
        warning = context.getColor(R.color.ledger_warning);
        pressed = context.getColor(R.color.ledger_pressed);
        pendingDot = context.getColor(R.color.ledger_pending_dot);
        photoBackdrop = context.getColor(R.color.ledger_photo_backdrop);
        nested = context.getColor(R.color.ledger_nested);
        onPrimary = context.getColor(R.color.ledger_on_primary);
    }

    int dp(int value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

    int windowWidth() { return dp(context.getResources().getConfiguration().screenWidthDp); }

    int contentInset(int windowWidth, int minimumDp, int maximumContentDp) {
        return Math.max(dp(minimumDp), (windowWidth - dp(maximumContentDp)) / 2);
    }

    static int textWidth(TextView view) { return textWidth(view, view.getText()); }

    static int textWidth(TextView view, CharSequence text) {
        return (int) Math.ceil(Layout.getDesiredWidth(text, view.getPaint()))
                + view.getCompoundPaddingLeft() + view.getCompoundPaddingRight();
    }

    GradientDrawable rounded(int fill, int outline, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(radius));
        if (outline != Color.TRANSPARENT) background.setStroke(hairline(), outline);
        return background;
    }

    int hairline() { return Math.max(1, dp(1) / 2); }

    void divider(LinearLayout parent) {
        View rule = new View(context);
        rule.setBackgroundColor(divider);
        parent.addView(rule, new LinearLayout.LayoutParams(-1, hairline()));
    }

    TextView sectionHeading(CharSequence value) {
        TextView caption = heading(value, SECTION_TITLE);
        caption.setIncludeFontPadding(false);
        return caption;
    }

    LinearLayout sectionCard(LinearLayout parent, String title, View trailing) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        panel(card, CARD_RADIUS);
        int inset = dp(CARD_INSET);
        card.setPadding(inset, dp(5), inset, dp(10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(SECTION_GAP);
        parent.addView(card, params);
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBaselineAligned(false);
        header.setMinimumHeight(dp(41));
        TextView label = sectionHeading(title);
        label.setPadding(0, dp(5), 0, dp(5));
        header.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        if (trailing != null) {
            LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(-2, -2);
            side.setMarginStart(dp(CONTROL_GAP));
            header.addView(trailing, side);
        }
        card.addView(header, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    SelectionTrack segments() {
        SelectionTrack track = choiceTrack();
        track.setBackground(rounded(soft, 0, 25));
        track.fitLabels();
        return track;
    }

    SelectionTrack choiceTrack() {
        SelectionTrack track = new SelectionTrack(context, rounded(selected, stroke, PILL_RADIUS));
        int inset = dp(3);
        track.setBackground(rounded(soft, 0, PILL_RADIUS + 2));
        track.setPadding(inset, inset, inset, inset);
        return track;
    }

    SelectionTrack underlineTrack() {
        SelectionTrack track = new SelectionTrack(context, rounded(primary, 0, 2));
        track.underline(dp(2), dp(10));
        return track;
    }

    // Keep the static ambient lights in the display list, without sampling the page on scroll.
    Drawable pageBackdrop() {
        GradientDrawable wash = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{page, pageGlow});
        GradientDrawable sky = glow(context.getColor(R.color.ledger_page_mist), .93f, .08f, 310);
        GradientDrawable reflection = glow(night ? 0x172d3847 : 0x77ffffff, .03f, .65f, 270);
        return new LayerDrawable(new Drawable[]{wash, sky, reflection});
    }

    private GradientDrawable glow(int color, float x, float y, int size) {
        GradientDrawable light = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{color, color & 0x00ffffff});
        light.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        light.setGradientCenter(x, y);
        light.setGradientRadius(dp(size));
        return light;
    }

    Drawable glass(int radius) {
        return new LedgerGlass(context, dp(radius), false);
    }

    void panel(View view, int radius) {
        panel(view, radius, false);
    }

    void panel(View view, int radius, boolean highlighted) {
        view.setBackground(new LedgerGlass(context, dp(radius), false, highlighted));
        lift(view, night ? 8 : 7);
    }

    private void lift(View view, int elevation) {
        view.setElevation(dp(elevation));
        if (Build.VERSION.SDK_INT >= 28) {
            view.setOutlineAmbientShadowColor(night ? 0x99000000 : 0x59445568);
            view.setOutlineSpotShadowColor(night ? 0xC0000000 : 0x8A374656);
        }
    }

    /** Keep the visual capsule slim without shrinking its Android touch target. */
    void floatingAction(Button button) {
        int inset = dp(6);
        Drawable face = ripple(new LedgerGlass(context, dp(PILL_RADIUS), true), PILL_RADIUS);
        button.setBackground(new android.graphics.drawable.InsetDrawable(face, 0, inset, 0, inset));
        button.setPaddingRelative(dp(14), dp(10), dp(11), dp(10));
        button.setMinHeight(dp(CONTROL_HEIGHT));
        button.setMinimumHeight(dp(CONTROL_HEIGHT));
        button.setIncludeFontPadding(false);
        lift(button, 5);
    }

    void statusMark(TextView mark, boolean count) {
        mark.setIncludeFontPadding(false);
        mark.setGravity(Gravity.CENTER);
        mark.setTypeface(MEDIUM);
        mark.setTextColor(context.getColor(R.color.ledger_chip_text));
        mark.setBackground(rounded(context.getColor(R.color.ledger_chip), night ? stroke : 0, PILL_RADIUS));
        int height = dp(count ? 21 : 28);
        mark.setMinHeight(height);
        mark.setMinWidth(height);
        int side = dp(count ? 5 : 11);
        mark.setPadding(side, dp(2), side, dp(2));
    }

    TextView icon(int glyph, String description, Runnable click) {
        TextView view = text("", BODY, primary);
        view.setMinHeight(dp(44));
        view.setMinWidth(dp(44));
        view.setGravity(Gravity.CENTER);
        view.setContentDescription(description);
        view.setBackground(ripple(null, PILL_RADIUS));
        view.setForeground(context.getDrawable(glyph));
        view.setForegroundGravity(Gravity.CENTER);
        view.setFocusable(true);
        if (click != null) view.setOnClickListener(v -> click.run());
        pressFeedback(view);
        return view;
    }

    static void appear(View view) {
        appear(view, false);
    }

    static void appear(View view, boolean fromBottom) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.setAlpha(0f);
        view.setTranslationY((fromBottom ? 8 : -8) * view.getResources().getDisplayMetrics().density);
        view.animate().alpha(1).translationY(0).setDuration(200).setInterpolator(EASE).start();
    }

    static void notice(android.app.Activity activity, String value) {
        notice(activity, value, null);
    }

    static void notice(android.app.Activity activity, String value, android.widget.FrameLayout bottomHost) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        android.widget.FrameLayout host = bottomHost != null ? bottomHost : activity.findViewById(android.R.id.content);
        if (host == null || !activity.hasWindowFocus()) {
            android.widget.Toast.makeText(activity, value, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        LedgerStyle style = new LedgerStyle(activity);
        View old = host.findViewWithTag("ledger-notice");
        if (old != null) host.removeView(old);
        TextView toast = style.text(value, LABEL, style.title);
        toast.setTag("ledger-notice");
        toast.setTypeface(MEDIUM);
        toast.setGravity(Gravity.CENTER);
        style.feedbackSurface(toast, false);
        toast.setElevation(style.dp(8));
        toast.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        android.widget.FrameLayout.LayoutParams size = new android.widget.FrameLayout.LayoutParams(-2, -2,
                (bottomHost == null ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL);
        int gap = style.dp(16);
        if (bottomHost != null) size.setMargins(gap, 0, gap, style.dp(8));
        else size.setMargins(gap, gap + (host.getChildCount() > 0 ? host.getChildAt(0).getPaddingTop() : 0), gap, 0);
        host.addView(toast, size);
        appear(toast, bottomHost != null);
        toast.postDelayed(() -> {
            if (toast.getParent() == host) toast.animate().alpha(0).setDuration(145)
                    .withEndAction(() -> host.removeView(toast)).start();
        }, 2450);
    }

    void sheet(Window window) {
        glassWindow(window, true);
    }

    private void glassWindow(Window window, boolean bottomSheet) {
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{context.getColor(R.color.ledger_sheet), pageGlow});
        float radius = dp(SHEET_RADIUS);
        if (bottomSheet) background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        else background.setCornerRadius(radius);
        background.setStroke(hairline(), context.getColor(R.color.ledger_glass_edge));
        background.setAlpha(night ? 219 : 222);
        window.setBackgroundDrawable(background);
        // Size the window itself so the blur and the visible rounded panel share the same edge.
        if (!bottomSheet) {
            int width = Math.min(windowWidth() - dp(2 * PAGE_INSET), dp(FORM_MAX_WIDTH));
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        window.setDimAmount(.20f);
        if (Build.VERSION.SDK_INT >= 31) window.setBackgroundBlurRadius(dp(night ? 28 : 24));
        LedgerBlur.window(context, window, dp(12));
    }

    RippleDrawable ripple(Drawable background, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(pressed), background, rounded(Color.WHITE, 0, radius));
    }

    Drawable menu() { return context.getDrawable(R.drawable.ledger_menu_background); }

    /** A menu drawable includes popup padding. Feedback always owns its final content insets. */
    void feedbackSurface(View view, boolean withAction) {
        view.setBackground(menu());
        int vertical = dp(withAction ? 9 : 11);
        view.setPaddingRelative(dp(18), vertical, dp(withAction ? 12 : 18), vertical);
    }

    TextView text(CharSequence value, int sp, int color) {
        TextView view = new TextView(context);
        view.setFontFeatureSettings("tnum");
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        return view;
    }

    TextView heading(CharSequence value, int sp) {
        TextView view = text(value, sp, title);
        view.setTypeface(view.getTypeface(), Typeface.BOLD);
        if (android.os.Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
        return view;
    }

    private static final class Subtle extends CharacterStyle {
        @Override public void updateDrawState(android.text.TextPaint paint) {
            paint.setAlpha(Math.round(paint.getAlpha() * .80f));
        }
    }

    SpannableStringBuilder styledMoney(String raw, float decimalScale, float currencyScale) {
        SpannableStringBuilder builder = new SpannableStringBuilder(raw);
        Matcher matcher = MONEY_TOKEN.matcher(raw);
        while (matcher.find()) {
            if (matcher.start(2) >= 0) {
                builder.setSpan(new RelativeSizeSpan(decimalScale), matcher.start(2), matcher.end(2),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                builder.setSpan(new Subtle(), matcher.start(2), matcher.end(2),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (matcher.start(4) >= 0) {
                builder.setSpan(new RelativeSizeSpan(currencyScale), matcher.start(4), matcher.end(4),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                builder.setSpan(new Subtle(), matcher.start(4), matcher.end(4),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                builder.setSpan(new StyleSpan(Typeface.NORMAL), matcher.start(4), matcher.end(4),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return builder;
    }

    SpannableStringBuilder styledDecimal(String number, float decimalScale) {
        SpannableStringBuilder builder = new SpannableStringBuilder(number);
        int dot = number.indexOf('.');
        if (dot >= 0) {
            builder.setSpan(new RelativeSizeSpan(decimalScale), dot, number.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            builder.setSpan(new Subtle(), dot, number.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return builder;
    }

    LinearLayout emptyState(int iconRes, String titleText, String subtitleText, String actionLabel, Runnable onAction) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(16), dp(18), dp(16), dp(18));


        ImageView badge = new ImageView(context);
        int badgeSize = dp(60);
        badge.setPadding(dp(9), dp(9), dp(9), dp(9));

        badge.setImageResource(iconRes);
        badge.setColorFilter(muted);
        badge.setScaleType(ImageView.ScaleType.FIT_CENTER);
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(badge, new LinearLayout.LayoutParams(badgeSize, badgeSize));

        TextView headline = text(titleText, BODY, title);
        headline.setTypeface(MEDIUM);
        headline.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = dp(10);
        box.addView(headline, titleParams);

        if (subtitleText != null && !subtitleText.isEmpty()) {
            TextView sub = text(subtitleText, CAPTION, muted);
            sub.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
            subParams.topMargin = dp(4);
            box.addView(sub, subParams);
        }

        if (actionLabel != null && onAction != null) {
            Button cta = button(actionLabel, Action.TINT, onAction);
            cta.setTextSize(LABEL);
            LinearLayout.LayoutParams ctaParams = new LinearLayout.LayoutParams(-2, -2);
            ctaParams.topMargin = dp(12);
            box.addView(cta, ctaParams);
        }
        return box;
    }

    static void hapticTick(View view) {
        if (view != null) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    static void hapticConfirm(View view) {
        if (view == null) return;
        view.performHapticFeedback(Build.VERSION.SDK_INT >= 30
                ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.VIRTUAL_KEY);
    }

    static void hapticReject(View view) {
        if (view == null) return;
        view.performHapticFeedback(Build.VERSION.SDK_INT >= 30
                ? HapticFeedbackConstants.REJECT : HapticFeedbackConstants.LONG_PRESS);
    }

    static final android.view.animation.Interpolator EASE = new android.view.animation.PathInterpolator(.2f, .8f, .2f, 1f);

    static void pressFeedback(View view) {
        if (view == null) return;
        view.setOnTouchListener((v, event) -> {
            if (!v.isEnabled() || !ValueAnimator.areAnimatorsEnabled()) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(.97f).scaleY(.97f).setDuration(150).setInterpolator(EASE).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(150).setInterpolator(EASE).start();
            }
            return false;
        });
    }

    LinearLayout fittingRow(View leading, View trailing) {
        return fittingRow(leading, trailing, Gravity.END);
    }

    private LinearLayout fittingRow(View leading, View trailing, int stackedGravity) {
        int gap = dp(LedgerStyle.CONTROL_GAP);
        LinearLayout.LayoutParams leadSize = new LinearLayout.LayoutParams(0, -2, 1);
        LinearLayout.LayoutParams trailSize = new LinearLayout.LayoutParams(-2, -2);
        trailSize.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        leadSize.setMarginEnd(gap);
        LinearLayout row = new LinearLayout(context) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                leading.measure(0, 0);
                trailing.measure(0, 0);
                int width = MeasureSpec.getSize(widthSpec) - getPaddingStart() - getPaddingEnd();
                boolean stacked = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                        && leading.getMeasuredWidth() + gap + trailing.getMeasuredWidth() > width;
                setOrientation(stacked ? VERTICAL : HORIZONTAL);
                leadSize.width = stacked ? -1 : 0;
                leadSize.weight = stacked ? 0 : 1;
                leadSize.setMarginEnd(stacked ? 0 : gap);
                trailSize.gravity = (stacked ? stackedGravity : Gravity.END) | Gravity.CENTER_VERTICAL;
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        row.setBaselineAligned(false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(leading, leadSize);
        row.addView(trailing, trailSize);
        return row;
    }

    void spendingTotals(LinearLayout parent, String[] amounts) {
        spendingTotals(parent, amounts, "");
    }

    void spendingTotals(LinearLayout parent, String[] amounts, String preferredCurrency) {
        if (amounts.length == 0) return;
        String[] ordered = reorderPreferred(amounts, preferredCurrency);
        TextView hero = totalAmount(ordered[0], true);
        LinearLayout.LayoutParams heroParams = new LinearLayout.LayoutParams(-1, -2);
        heroParams.topMargin = dp(4);
        if (ordered.length > 1) heroParams.bottomMargin = dp(8);
        parent.addView(hero, heroParams);
        if (ordered.length == 1) return;

        divider(parent);
        LinearLayout extra = ordered.length > 5 ? new LinearLayout(context) : null;
        if (extra != null) {
            extra.setOrientation(LinearLayout.VERTICAL);
            extra.setVisibility(View.GONE);
        }
        int colGap = dp(20);
        int rowGap = dp(4);
        for (int i = 1; i < ordered.length; i += 2) {
            LinearLayout pair = new LinearLayout(context);
            pair.setOrientation(LinearLayout.HORIZONTAL);
            pair.setBaselineAligned(false);
            View first = secondaryTotalTile(ordered[i]);
            LinearLayout.LayoutParams firstParams = new LinearLayout.LayoutParams(0, -1, 1);
            firstParams.setMarginEnd(colGap / 2);
            pair.addView(first, firstParams);

            View second = i + 1 < ordered.length ? secondaryTotalTile(ordered[i + 1]) : new View(context);
            LinearLayout.LayoutParams secondParams = new LinearLayout.LayoutParams(0, -1, 1);
            secondParams.setMarginStart(colGap / 2);
            pair.addView(second, secondParams);

            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            rowParams.topMargin = i == 1 ? dp(8) : rowGap;
            if (i >= 5 && extra != null) {
                rowParams.topMargin = rowGap;
                extra.addView(pair, rowParams);
            } else {
                parent.addView(pair, rowParams);
            }
        }
        if (extra != null) {
            parent.addView(extra, new LinearLayout.LayoutParams(-1, -2));
            int hiddenCount = ordered.length - 5;
            String collapsedLabel = "展开其余 " + hiddenCount + " 种货币 ▾";
            String expandedLabel = "收起其余货币 ▴";
            TextView toggle = text(collapsedLabel, 12, muted);
            toggle.setTypeface(MEDIUM);
            toggle.setIncludeFontPadding(false);
            toggle.setGravity(Gravity.CENTER);
            toggle.setMinHeight(dp(44));
            toggle.setPadding(dp(12), dp(8), dp(12), dp(8));
            toggle.setBackground(ripple(null, PILL_RADIUS));
            toggle.setFocusable(true);
            pressFeedback(toggle);
            toggle.setOnClickListener(v -> {
                hapticTick(v);
                boolean expand = extra.getVisibility() != View.VISIBLE;
                extra.setVisibility(expand ? View.VISIBLE : View.GONE);
                toggle.setText(expand ? expandedLabel : collapsedLabel);
            });
            LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(-2, -2);
            toggleParams.gravity = Gravity.CENTER_HORIZONTAL;
            toggleParams.topMargin = dp(4);
            parent.addView(toggle, toggleParams);
        }
    }

    private static String[] reorderPreferred(String[] amounts, String preferredCurrency) {
        if (preferredCurrency == null || preferredCurrency.isEmpty() || amounts.length <= 1) return amounts;
        String suffix = " " + preferredCurrency;
        int match = -1;
        for (int i = 0; i < amounts.length; i++) {
            if (amounts[i].endsWith(suffix)) {
                match = i;
                break;
            }
        }
        if (match <= 0) return amounts;
        String[] reordered = new String[amounts.length];
        reordered[0] = amounts[match];
        int out = 1;
        for (int i = 0; i < amounts.length; i++) {
            if (i != match) reordered[out++] = amounts[i];
        }
        return reordered;
    }

    private LinearLayout secondaryTotalTile(String raw) {
        String grouped = raw.replaceAll("(?<=\\d)(?=(?:\\d{3})+(?:\\.| ))", ",");
        int split = grouped.lastIndexOf(' ');
        String number = split > 0 ? grouped.substring(0, split) : grouped;
        String code = split > 0 ? grouped.substring(split + 1) : "";
        LinearLayout tile = new LinearLayout(context);
        tile.setOrientation(LinearLayout.HORIZONTAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setBaselineAligned(false);
        tile.setPadding(0, dp(3), 0, dp(3));
        TextView codeView = text(code, 12, muted);
        codeView.setTypeface(MEDIUM);
        codeView.setIncludeFontPadding(false);
        codeView.setSingleLine(true);
        tile.addView(codeView, new LinearLayout.LayoutParams(-2, -2));
        TextView valueView = text(styledDecimal(number, .88f), 14, title);
        valueView.setTypeface(MEDIUM);
        valueView.setFontFeatureSettings("tnum");
        valueView.setGravity(Gravity.END);
        valueView.setSingleLine(true);
        valueView.setIncludeFontPadding(false);
        valueView.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams valParams = new LinearLayout.LayoutParams(0, -2, 1);
        valParams.setMarginStart(dp(6));
        tile.addView(valueView, valParams);
        return tile;
    }

    private TextView totalAmount(String amount, boolean first) {
        // Group only the integer digits already present; never parse or round the source amount.
        amount = amount.replaceAll("(?<=\\d)(?=(?:\\d{3})+(?:\\.| ))", ",");
        TextView value = text(styledMoney(amount.replace(' ', '\u00a0'), first ? .86f : .9f, first ? .56f : .76f),
                first ? 28 : 17, title);
        value.setFontFeatureSettings("tnum");
        value.setTypeface(first ? Typeface.DEFAULT_BOLD : MEDIUM);
        value.setIncludeFontPadding(false);
        if (!first) value.setPadding(0, dp(3), 0, dp(3));
        return value;
    }

    LinearLayout tripTitleRow(String name, View trailing) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        boolean compact = context.getResources().getConfiguration().screenHeightDp < 700;
        row.setPadding(0, dp(compact ? 6 : 10), 0, dp(compact ? 8 : 12));
        TextView heading = heading(name, compact ? 24 : TRIP_TITLE);
        heading.setIncludeFontPadding(false);
        heading.setMinHeight(dp(48));
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(0, 0, 0, 0);
        LinearLayout.LayoutParams titleWidth = new LinearLayout.LayoutParams(0, -2, 1);
        titleWidth.gravity = Gravity.CENTER_VERTICAL;
        row.addView(heading, titleWidth);
        if (trailing != null) {
            LinearLayout.LayoutParams trailingSize = new LinearLayout.LayoutParams(-2, -2);
            trailingSize.setMarginStart(dp(CONTROL_GAP));
            row.addView(trailing, trailingSize);
        }
        return row;
    }

    Button button(CharSequence value, Action action, Runnable click) {
        Button button = new Button(context);
        button.setText(value);
        button.setAllCaps(false);
        styleAction(button, action);
        if (click != null) button.setOnClickListener(v -> click.run());
        return button;
    }

    void styleAction(TextView view, Action action) {
        boolean solid = action == Action.PRIMARY;
        int fill = solid ? primary : action == Action.TINT ? soft : action == Action.QUIET ? Color.TRANSPARENT : nested;
        int border = action == Action.OUTLINE ? stroke : Color.TRANSPARENT;
        int foreground = solid ? onPrimary : primary;
        int disabled = -android.R.attr.state_enabled;
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{disabled}, rounded(solid ? selected : fill, border, PILL_RADIUS));
        states.addState(new int[0], action == Action.OUTLINE
                ? new LedgerGlass(context, dp(PILL_RADIUS), true) : rounded(fill, border, PILL_RADIUS));
        view.setBackgroundTintList(null);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(solid && !night ? 0x2bffffff : pressed), states,
                rounded(Color.WHITE, 0, PILL_RADIUS)));
        view.setStateListAnimator(null);
        view.setTextColor(new ColorStateList(new int[][]{{disabled}, {}}, new int[]{hint, foreground}));
        view.setTextSize(BODY);
        view.setTypeface(MEDIUM);
        view.setGravity(Gravity.CENTER);
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        int height = dp(action == Action.QUIET ? COMPACT_HEIGHT : CONTROL_HEIGHT);
        view.setMinHeight(height);
        view.setMinimumHeight(height);
        view.setPadding(dp(CONTROL_GAP + ITEM_GAP), dp(CONTROL_GAP), dp(CONTROL_GAP + ITEM_GAP), dp(CONTROL_GAP));
        pressFeedback(view);
    }

    void alertActions(AlertDialog dialog, Action positive) {
        glassWindow(dialog.getWindow(), false);
        Button confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Button cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        if (confirm != null) {
            styleAction(confirm, positive);
            if (positive == Action.DANGER) {
                confirm.setTextColor(Color.WHITE);
                confirm.setBackground(ripple(rounded(danger, 0, PILL_RADIUS), PILL_RADIUS));
            }
        }
        if (cancel != null) styleAction(cancel, Action.QUIET);
    }

    void noteRow(View row) {
        row.setBackground(rounded(soft, 0, CONTROL_RADIUS));
        row.setPaddingRelative(0, dp(1), dp(2), dp(1));
    }

    void input(EditText input) {
        input.setTextColor(ink);
        input.setHintTextColor(hint);
        input.setTextSize(16);
        input.setMinimumHeight(dp(COMPACT_HEIGHT));
        inputUnderline(input, fieldLine);
        input.setPadding(dp(3), dp(6), dp(3), dp(7));
    }

    void boxedInput(EditText field) {
        input(field);
        field.setBackgroundTintList(null);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, rounded(nested, primary, CONTROL_RADIUS));
        states.addState(new int[0], rounded(nested, stroke, CONTROL_RADIUS));
        field.setBackground(states);
        field.setPadding(dp(12), dp(8), dp(12), dp(8));
    }

    void inputUnderline(EditText input, int idleColor) {
        input.setBackgroundTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_focused}, {-android.R.attr.state_enabled}, {}},
                new int[]{primary, divider, idleColor}));
    }

    LinearLayout topBar(String title, Runnable back) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(4), dp(ITEM_GAP), dp(PAGE_INSET), dp(ITEM_GAP));
        row.addView(icon(R.drawable.ic_ledger_back, "返回", back), new LinearLayout.LayoutParams(dp(44), dp(48)));
        TextView heading = heading(title, 19);
        heading.setIncludeFontPadding(false);
        LinearLayout.LayoutParams width = new LinearLayout.LayoutParams(0, -2, 1);
        width.setMarginStart(dp(2));
        row.addView(heading, width);
        return row;
    }

    LinearLayout option(CharSequence label, String mark, boolean current, boolean dropdown, boolean alignEnd) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(COMPACT_HEIGHT));
        row.setPadding(dp(dropdown ? 10 : ITEM_GAP), dp(ITEM_GAP), dp(CONTROL_GAP), dp(ITEM_GAP));
        TextView name = text(label, BODY, current ? primary : title);
        if (!dropdown) {
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
        }
        if (current) name.setTypeface(MEDIUM);
        if (alignEnd) name.setGravity(Gravity.END);
        LinearLayout.LayoutParams width = new LinearLayout.LayoutParams(0, -2, 1);
        if (!mark.isEmpty()) width.setMarginEnd(dp(ITEM_GAP));
        row.addView(name, width);
        if (!mark.isEmpty()) {
            TextView indicator = text(mark, BODY, current ? primary : muted);
            indicator.setGravity(Gravity.CENTER);
            indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(indicator, new LinearLayout.LayoutParams(-2, -2));
        }
        if (dropdown) row.setBackground(ripple(current ? rounded(selected, 0, CONTROL_RADIUS) : null, CONTROL_RADIUS));
        return row;
    }

    void spinner(Spinner spinner) {
        spinner.setBackgroundTintList(null);
        spinner.setBackground(ripple(rounded(nested, stroke, CONTROL_RADIUS), CONTROL_RADIUS));
        spinner.setPadding(dp(CONTROL_GAP), 0, dp(ITEM_GAP), 0);
        spinner.setMinimumHeight(dp(COMPACT_HEIGHT));
        spinner.setPopupBackgroundDrawable(menu());
        spinner.setDropDownVerticalOffset(dp(ITEM_GAP));
        spinner.setDropDownWidth(ViewGroup.LayoutParams.MATCH_PARENT);
    }

    ArrayAdapter<String> options(List<String> choices, Spinner spinner, int selected) {
        return options(choices, spinner, selected, false, true);
    }

    ArrayAdapter<String> options(List<String> choices, Spinner spinner, int selected, boolean alignEnd, boolean showArrow) {
        return new ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, choices) {
            @Override public View getView(int position, View convert, ViewGroup parent) {
                if (spinner == null) return getDropDownView(position, convert, parent);
                return option(getItem(position), showArrow ? "⌄" : "", false, false, alignEnd);
            }

            @Override public View getDropDownView(int position, View convert, ViewGroup parent) {
                if (spinner != null && parent instanceof android.widget.ListView) LedgerBlur.popup(parent, spinner);
                int current = spinner == null ? selected : spinner.getSelectedItemPosition();
                boolean checked = position == current;
                return option(getItem(position), checked ? "✓" : "", checked, true, false);
            }
        };
    }

    void showChoices(View anchor, List<String> items, int selected, IntConsumer choose) {
        ListPopupWindow popup = new ListPopupWindow(context);
        popup.setAnchorView(anchor);
        popup.setModal(true);
        popup.setBackgroundDrawable(menu());
        popup.setDropDownGravity(Gravity.END);
        popup.setVerticalOffset(dp(ITEM_GAP));
        int safe = context.getResources().getConfiguration().screenWidthDp - 2 * PAGE_INSET;
        popup.setContentWidth(Math.min(dp(safe), Math.max(dp(156), anchor.getWidth())));
        popup.setAdapter(options(items, null, selected));
        popup.setOnItemClickListener((parent, row, position, id) -> {
            popup.dismiss();
            choose.accept(position);
        });
        popup.show();
        LedgerBlur.popup(popup.getListView(), anchor);
    }
}
