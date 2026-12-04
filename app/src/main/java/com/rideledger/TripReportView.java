package com.rideledger;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Displays only aggregate figures from the confirmed part of a trip's ledger. */
final class TripReportView {
    private static final String TITLE = "旅行统计报告";
    private static final int FULL = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int MEMBER_TITLE_SIZE = 16;

    private final Activity activity;
    private final LedgerStyle style;
    private String convertedCurrency;
    private Map<String, String> convertedQuotes = Collections.emptyMap();
    private Map<String, BigDecimal> convertedRates = Collections.emptyMap();
    private boolean showConverted;
    private Button modeToggle;

    private TripReportView(Activity activity) {
        this.activity = activity;
        style = new LedgerStyle(activity);
    }

    static Dialog show(Activity activity, TripStatistics statistics, Executor executor,
                       Consumer<BiConsumer<String, Map<String, String>>> openSettlement) {
        return new TripReportView(activity).display(statistics, executor, openSettlement);
    }

    private Dialog display(TripStatistics statistics, Executor executor,
                           Consumer<BiConsumer<String, Map<String, String>>> openSettlement) {
        Dialog dialog = new Dialog(activity, R.style.LedgerTheme);
        dialog.setTitle(TITLE);
        LinearLayout root = column();
        root.setBackgroundColor(style.page);
        if (Build.VERSION.SDK_INT >= 28) root.setAccessibilityPaneTitle(TITLE);
        LinearLayout toolbar = style.topBar(TITLE, dialog::dismiss);
        toolbar.setBackgroundColor(style.surface);
        modeToggle = style.button("", LedgerStyle.Action.TINT, null);
        modeToggle.setTextSize(LedgerStyle.CAPTION);
        int compact = style.dp(LedgerStyle.COMPACT_HEIGHT);
        modeToggle.setMinHeight(compact);
        modeToggle.setMinimumHeight(compact);
        modeToggle.setPadding(style.dp(12), style.dp(6), style.dp(12), style.dp(6));
        modeToggle.setVisibility(View.GONE);
        LinearLayout.LayoutParams toggleSize = new LinearLayout.LayoutParams(WRAP, WRAP);
        toggleSize.setMarginStart(style.dp(LedgerStyle.CONTROL_GAP));
        toolbar.addView(modeToggle, toggleSize);
        root.addView(toolbar);
        divider(root);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout body = column();
        int inset = style.contentInset(style.windowWidth(), LedgerStyle.PAGE_INSET, LedgerStyle.PAGE_MAX_WIDTH);
        body.setPadding(inset, style.dp(LedgerStyle.PAGE_INSET), inset, style.dp(24));
        scroll.addView(body, new ScrollView.LayoutParams(FULL, WRAP));
        root.addView(scroll, new LinearLayout.LayoutParams(FULL, 0, 1));

        Runnable[] rebuild = new Runnable[1];
        BiConsumer<String, Map<String, String>> onConverted = (currency, quotes) -> {
            Map<String, BigDecimal> parsed = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : quotes.entrySet()) {
                try { parsed.put(entry.getKey(), BigDecimal.ONE.divide(Money.exchangeRate(entry.getValue()), 16, RoundingMode.HALF_UP)); }
                catch (IllegalArgumentException ignored) { }
            }
            convertedCurrency = currency;
            convertedQuotes = Collections.unmodifiableMap(new LinkedHashMap<>(quotes));
            convertedRates = Collections.unmodifiableMap(parsed);
            showConverted = true;
            rebuild[0].run();
        };
        Runnable convert = () -> openSettlement.accept(onConverted);
        rebuild[0] = () -> {
            updateModeToggle();
            body.removeAllViews();
            buildReport(body, statistics, executor, convert);
        };
        modeToggle.setOnClickListener(view -> {
            if (convertedCurrency == null) return;
            LedgerStyle.hapticTick(view);
            showConverted = !showConverted;
            rebuild[0].run();
        });
        rebuild[0].run();

        Window window = dialog.getWindow();
        FormInput.fitActivityWindow(window, root);
        dialog.setContentView(root);
        dialog.show();
        window.setLayout(FULL, FULL);
        return dialog;
    }

    private void updateModeToggle() {
        if (modeToggle == null) return;
        if (convertedCurrency == null) {
            modeToggle.setVisibility(View.GONE);
            return;
        }
        modeToggle.setVisibility(View.VISIBLE);
        modeToggle.setText(showConverted ? "切到换算前" : "切到换算后");
        modeToggle.setContentDescription(showConverted ? "切换到换算前原币种视图" : "切换到换算后" + convertedCurrency + "视图");
        modeToggle.setTextColor(showConverted ? style.accentBlue : style.primary);
        modeToggle.setBackground(style.ripple(
                style.rounded(showConverted ? style.accentBlueBg : style.selected, 0, LedgerStyle.PILL_RADIUS),
                LedgerStyle.PILL_RADIUS));
    }

    private void buildReport(LinearLayout body, TripStatistics statistics, Executor executor, Runnable convert) {
        LinearLayout summary = card(body, true);
        summary.addView(style.heading(statistics.trip.name, 22));
        boolean solo = statistics.trip.people() == 1;
        if (!statistics.canVerifyTeam) {
            caption(summary, "暂无法确认同步状态", style.warning);
            return;
        }
        LedgerReport report = statistics.report;
        if (report.records.isEmpty()) {
            caption(summary, solo ? "暂无账目" : "暂无已同步账目", style.muted);
            if (statistics.pending) caption(summary, "还有账目待同步", style.warning);
            return;
        }
        String scope = statistics.pending ? "仅统计已同步账目 · 还有账目待同步"
                : solo ? "本机账目统计" : "已同步账目统计";
        caption(summary, scope, statistics.pending ? style.warning : style.muted);
        if (convertedCurrency != null) {
            String modeNote = showConverted
                    ? "当前视图：换算后（" + convertedCurrency + "）" + rateSummary()
                    : "当前视图：换算前（原币种），点右上角可一键切回换算后";
            caption(summary, modeNote, showConverted ? style.accentBlue : style.primary);
        }

        LedgerReport.Section totals = section(report, "支出总计");
        if (totals == null || totals.entries.size() <= 1) {
            caption(summary, solo ? "暂无支出" : "暂无已同步支出", style.muted);
        } else {
            addTotals(summary, totals);
            addSection(body, section(report, "消费分类"));
            addSection(body, section(report, "支出类型"));
            addSection(body, section(report, "成员付款与承担"));
        }
        addSection(body, section(report, "资金往来"));
        addSection(body, section(report, "账本提醒"));
        if (report.settlement.isComplete()) addSettlementActions(body, statistics, executor, convert);
    }

    private void addSettlementActions(LinearLayout body, TripStatistics statistics, Executor executor, Runnable convert) {
        boolean convertedMode = showConverted && convertedCurrency != null;
        List<LedgerSettlement.Debt> debts = convertedMode
                ? statistics.report.settlement.convert(convertedCurrency, convertedQuotes)
                : statistics.report.settlement.byCurrency();
        String shareCurrency = convertedMode ? convertedCurrency : "";
        Map<String, String> shareQuotes = convertedMode ? convertedQuotes : Collections.emptyMap();
        if (convertedMode) {
            LinearLayout settlementCard = card(body, false);
            settlementCard.addView(style.heading("结算预览（已折算为 " + convertedCurrency + "）", LedgerStyle.SECTION_TITLE));
            if (debts.isEmpty()) {
                caption(settlementCard, "折算后无需转账", style.muted);
            } else {
                for (LedgerSettlement.Debt debt : debts) {
                    divider(settlementCard);
                    stat(settlementCard, new LedgerReport.Entry(debt.payer + " 应还 " + debt.recipient, debt.amounts.get(0)), 18);
                }
            }
        }
        if (!debts.isEmpty() || !statistics.report.settlement.currencies().isEmpty()) {
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(WRAP, WRAP);
            size.gravity = Gravity.END;
            body.addView(style.button("汇率结算", LedgerStyle.Action.QUIET, convert), size);
        }
        Button share = style.button("一键分享结算", LedgerStyle.Action.PRIMARY, null);
        body.addView(share, new LinearLayout.LayoutParams(FULL, WRAP));
        share.setOnClickListener(view -> SettlementShare.send(activity, executor, share, statistics.trip.name, shareCurrency,
                debts, shareQuotes, statistics.settlementShareScope()));
    }

    private void addTotals(LinearLayout summary, LedgerReport.Section totals) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(FULL, WRAP);
        size.topMargin = style.dp(LedgerStyle.CONTROL_GAP);
        summary.addView(style.heading(totals.title, LedgerStyle.SECTION_TITLE), size);
        SortedMap<String, BigInteger> merged = showConverted && convertedCurrency != null ? new TreeMap<>() : null;
        for (LedgerReport.Entry entry : totals.entries) {
            if ("支出笔数".equals(entry.label)) {
                caption(summary, entry.value + "支出", style.muted);
            } else if (merged != null) {
                for (LedgerReport.AmountColumn column : entry.amountColumns) {
                    for (Map.Entry<String, BigInteger> item : column.values.entrySet()) {
                        merged.merge(item.getKey(), item.getValue(), BigInteger::add);
                    }
                }
            } else {
                addAmountTable(summary, style, entry.amountColumns, 20, false);
            }
        }
        if (merged != null && !merged.isEmpty()) {
            List<LedgerReport.AmountColumn> combined = Collections.singletonList(new LedgerReport.AmountColumn("", merged));
            addAmountTable(summary, style, convertColumns(combined), 20, false);
        }
    }

    private void addSection(LinearLayout body, LedgerReport.Section section) {
        if (section == null) return;
        List<LedgerReport.Entry> rows = new ArrayList<>();
        for (LedgerReport.Entry entry : section.entries) {
            if ("统计口径".equals(entry.label) || "汇总范围".equals(entry.label) || "0 笔".equals(entry.value))
                continue;
            rows.add(entry);
        }
        if (rows.isEmpty()) return;
        LinearLayout card = card(body, false);
        card.addView(style.heading(section.title, LedgerStyle.SECTION_TITLE));
        for (LedgerReport.Entry entry : rows) {
            divider(card);
            if (entry.amountColumns.isEmpty()) stat(card, entry, LedgerStyle.BODY);
            else amountGroup(card, entry, false);
        }
    }

    private void amountGroup(LinearLayout card, LedgerReport.Entry entry, boolean member) {
        boolean singleMember = entry.memberTotals.size() == 1;
        addAmountHeading(card, style, entry.label, singleMember ? "" : entry.amountNote, member);
        if (!singleMember) addAmountTable(card, style, convertColumns(entry.amountColumns), LedgerStyle.LABEL, member);
        for (LedgerReport.Entry subtotal : entry.memberTotals) amountGroup(card, subtotal, true);
    }

    private String rateSummary() {
        if (convertedQuotes.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(" · 汇率 ");
        int count = 0;
        for (Map.Entry<String, String> entry : convertedQuotes.entrySet()) {
            if (count++ > 0) sb.append("、");
            sb.append("1 ").append(convertedCurrency).append("=").append(entry.getValue()).append(" ").append(entry.getKey());
        }
        return sb.toString();
    }

    private List<LedgerReport.AmountColumn> convertColumns(List<LedgerReport.AmountColumn> columns) {
        if (!showConverted || convertedCurrency == null) return columns;
        int targetScale = Money.scale(convertedCurrency);
        List<LedgerReport.AmountColumn> converted = new ArrayList<>(columns.size());
        for (LedgerReport.AmountColumn column : columns) {
            BigDecimal sum = BigDecimal.ZERO;
            boolean hasConverted = false;
            SortedMap<String, BigInteger> nextValues = new TreeMap<>();
            for (Map.Entry<String, BigInteger> item : column.values.entrySet()) {
                String source = item.getKey();
                if (source.equals(convertedCurrency)) {
                    sum = sum.add(new BigDecimal(item.getValue()));
                    hasConverted = true;
                } else {
                    BigDecimal rate = convertedRates.get(source);
                    if (rate != null) {
                        BigDecimal factor = rate.scaleByPowerOfTen(targetScale - Money.scale(source));
                        sum = sum.add(factor.multiply(new BigDecimal(item.getValue())));
                        hasConverted = true;
                    } else {
                        nextValues.put(source, item.getValue());
                    }
                }
            }
            if (hasConverted) {
                nextValues.put(convertedCurrency, sum.setScale(0, RoundingMode.HALF_UP).toBigInteger());
            }
            converted.add(new LedgerReport.AmountColumn(column.label, nextValues));
        }
        return converted;
    }

    static void addAmountHeading(LinearLayout card, LedgerStyle style, String label, String detail, boolean member) {
        LinearLayout heading = new LinearLayout(card.getContext());
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setBaselineAligned(false);
        int inset = member ? style.dp(LedgerStyle.CONTROL_GAP) : 0;
        int gap = style.dp(LedgerStyle.ITEM_GAP);
        int vertical = member ? style.dp(2) : gap;
        heading.setPaddingRelative(inset, member ? vertical : style.dp(LedgerStyle.CONTROL_GAP), inset, vertical);
        LinearLayout.LayoutParams headingSize = new LinearLayout.LayoutParams(FULL, WRAP);
        if (member) {
            heading.setBackground(style.rounded(style.soft, 0, LedgerStyle.CONTROL_RADIUS));
            headingSize.topMargin = gap;
        }
        TextView title = style.heading(label, member ? MEMBER_TITLE_SIZE : LedgerStyle.LABEL);
        heading.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1));
        if (!detail.isEmpty()) {
            TextView note = style.text(detail, LedgerStyle.CAPTION, style.muted);
            note.setPadding(style.dp(LedgerStyle.CONTROL_GAP), 0, 0, 0);
            heading.addView(note, new LinearLayout.LayoutParams(WRAP, WRAP));
        }
        card.addView(heading, headingSize);
    }

    static void addAmountTable(LinearLayout card, LedgerStyle style, List<LedgerReport.AmountColumn> columns,
                               int valueSize, boolean member) {
        AmountTable amounts = new AmountTable(card.getContext(), style, columns, valueSize);
        int inset = member ? style.dp(LedgerStyle.CONTROL_GAP) : 0;
        amounts.setPaddingRelative(inset, 0, 0, 0);
        card.addView(amounts, new LinearLayout.LayoutParams(FULL, WRAP));
    }

    /** Keeps metric columns aligned, with a per-currency layout when those columns cannot fit. */
    private static final class AmountTable extends LinearLayout {
        private final LedgerStyle style;
        private final List<LedgerReport.AmountColumn> columns;
        private final SortedSet<String> currencies = new TreeSet<>();
        private final int valueSize, tableWidth;
        private final HorizontalScrollView table;
        private Boolean stacked;

        AmountTable(Context context, LedgerStyle style, List<LedgerReport.AmountColumn> columns, int valueSize) {
            super(context);
            setOrientation(VERTICAL);
            this.style = style;
            this.columns = columns;
            this.valueSize = valueSize;
            for (LedgerReport.AmountColumn column : columns) currencies.addAll(column.values.keySet());
            TableLayout grid = grid();
            int natural = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            grid.measure(natural, natural);
            tableWidth = grid.getMeasuredWidth();
            table = overflow(grid);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            boolean useStack = columns.size() > 1 && MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                    && tableWidth > width;
            if (stacked == null || stacked != useStack) {
                stacked = useStack;
                removeAllViews();
                addView(useStack ? stacked() : table, new LinearLayout.LayoutParams(FULL, WRAP));
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        private TableLayout grid() {
            TableLayout grid = new TableLayout(getContext());
            for (int i = 1; i <= columns.size(); i++) grid.setColumnStretchable(i, true);
            List<TableRow> rows = new ArrayList<>();
            if (columns.size() > 1) {
                List<String> headers = new ArrayList<>();
                headers.add("币种");
                for (LedgerReport.AmountColumn column : columns) headers.add(column.label);
                rows.add(amountRow(getContext(), style, headers, true, valueSize));
            }
            for (String code : currencies) {
                List<String> values = new ArrayList<>();
                values.add(code);
                for (LedgerReport.AmountColumn column : columns) values.add(amount(column, code));
                TableRow row = amountRow(getContext(), style, values, false, valueSize);
                describe(row, description(code));
                rows.add(row);
            }
            // Equal metric widths also align separate member tables within the same card.
            int metricWidth = 0;
            int natural = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            for (TableRow row : rows) {
                for (int i = 1; i < row.getChildCount(); i++) {
                    View cell = row.getChildAt(i);
                    cell.measure(natural, natural);
                    metricWidth = Math.max(metricWidth, cell.getMeasuredWidth());
                }
            }
            TextView currency = style.text("WWW", LedgerStyle.LABEL, style.muted);
            int currencyWidth = LedgerStyle.textWidth(currency);
            for (TableRow row : rows) {
                ((TextView) row.getChildAt(0)).setMinWidth(currencyWidth);
                for (int i = 1; i < row.getChildCount(); i++) ((TextView) row.getChildAt(i)).setMinWidth(metricWidth);
                grid.addView(row);
            }
            return grid;
        }

        private LinearLayout stacked() {
            LinearLayout stack = column(getContext());
            for (String code : currencies) {
                LinearLayout group = column(getContext());
                TextView currency = style.heading(code, LedgerStyle.LABEL);
                currency.setTextColor(style.muted);
                currency.setPadding(0, style.dp(LedgerStyle.ITEM_GAP), 0, style.dp(LedgerStyle.ITEM_GAP));
                group.addView(currency);
                TableLayout metrics = new TableLayout(getContext());
                metrics.setColumnStretchable(1, true);
                for (LedgerReport.AmountColumn column : columns) {
                    List<String> values = new ArrayList<>();
                    values.add(column.label);
                    values.add(amount(column, code));
                    metrics.addView(amountRow(getContext(), style, values, false, valueSize));
                }
                group.addView(overflow(metrics), new LinearLayout.LayoutParams(FULL, WRAP));
                describe(group, description(code));
                stack.addView(group, new LinearLayout.LayoutParams(FULL, WRAP));
            }
            return stack;
        }

        private String description(String code) {
            StringBuilder text = new StringBuilder(code);
            for (LedgerReport.AmountColumn column : columns)
                text.append("，").append(column.label.isEmpty() ? "金额" : column.label)
                        .append(' ').append(amount(column, code));
            return text.toString();
        }
    }

    private static TableRow amountRow(Context context, LedgerStyle style, List<String> values, boolean header, int valueSize) {
        TableRow row = new TableRow(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int gap = style.dp(LedgerStyle.ITEM_GAP);
        row.setPadding(0, gap, 0, gap);
        for (int i = 0; i < values.size(); i++) {
            boolean numeric = !header && i > 0;
            TextView cell = style.text(values.get(i), header ? LedgerStyle.CAPTION : numeric ? valueSize : LedgerStyle.LABEL,
                    numeric ? style.title : style.muted);
            cell.setSingleLine(true);
            cell.setIncludeFontPadding(false);
            cell.setGravity(i == 0 ? Gravity.START : Gravity.END);
            if (numeric) {
                cell.setTypeface(LedgerStyle.MEDIUM);
                cell.setFontFeatureSettings("tnum");
                cell.setText(style.styledDecimal(values.get(i), 0.84f));
            }
            TableRow.LayoutParams size = new TableRow.LayoutParams(WRAP, WRAP);
            if (i > 0) size.setMarginStart(style.dp(LedgerStyle.CONTROL_GAP));
            row.addView(cell, size);
        }
        return row;
    }

    private static HorizontalScrollView overflow(TableLayout table) {
        // Normal figures fill the available width; only exceptionally long integers need scrolling.
        HorizontalScrollView scroll = new HorizontalScrollView(table.getContext());
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(table, new HorizontalScrollView.LayoutParams(WRAP, WRAP));
        return scroll;
    }

    private static String amount(LedgerReport.AmountColumn column, String code) {
        int scale = Money.scale(code);
        DecimalFormat format = new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.US));
        format.setMinimumFractionDigits(scale);
        format.setMaximumFractionDigits(scale);
        return format.format(new BigDecimal(column.values.getOrDefault(code, BigInteger.ZERO), scale));
    }

    private static void describe(ViewGroup group, String text) {
        group.setContentDescription(text);
        group.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        if (Build.VERSION.SDK_INT >= 28) group.setScreenReaderFocusable(true);
        for (int i = 0; i < group.getChildCount(); i++)
            group.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    private static LedgerReport.Section section(LedgerReport report, String title) {
        for (LedgerReport.Section section : report.sections) if (title.equals(section.title)) return section;
        return null;
    }

    private LinearLayout card(LinearLayout body, boolean highlighted) {
        LinearLayout card = column();
        int inset = style.dp(LedgerStyle.CARD_INSET);
        card.setPadding(inset, inset, inset, inset);
        card.setBackground(highlighted ? style.rounded(style.soft, style.stroke, LedgerStyle.CARD_RADIUS) : style.card());
        card.setElevation(style.dp(1));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(FULL, WRAP);
        size.bottomMargin = style.dp(LedgerStyle.SECTION_GAP);
        body.addView(card, size);
        return card;
    }

    private void caption(LinearLayout section, String text, int color) {
        TextView label = style.text(text, LedgerStyle.CAPTION, color);
        label.setPadding(0, style.dp(LedgerStyle.ITEM_GAP), 0, 0);
        section.addView(label);
    }

    private void stat(LinearLayout card, LedgerReport.Entry entry, int valueSize) {
        LinearLayout row = new LinearLayout(activity);
        int gap = style.dp(LedgerStyle.ITEM_GAP);
        row.setPadding(0, gap, 0, gap);
        row.setGravity(Gravity.TOP);
        card.addView(row, new LinearLayout.LayoutParams(FULL, WRAP));
        if (!entry.label.isEmpty()) {
            LinearLayout.LayoutParams labelSize = new LinearLayout.LayoutParams(0, WRAP, 2);
            labelSize.setMarginEnd(style.dp(LedgerStyle.CONTROL_GAP));
            row.addView(style.text(entry.label, LedgerStyle.LABEL, style.muted), labelSize);
        }
        TextView value = style.text(entry.value, valueSize, style.title);
        value.setGravity(entry.label.isEmpty() ? Gravity.START : Gravity.END);
        value.setTypeface(LedgerStyle.MEDIUM);
        row.addView(value, new LinearLayout.LayoutParams(0, WRAP, 3));
    }

    private void divider(LinearLayout parent) {
        View rule = new View(activity);
        rule.setBackgroundColor(style.divider);
        parent.addView(rule, new LinearLayout.LayoutParams(FULL, style.dp(1)));
    }

    private LinearLayout column() {
        return column(activity);
    }

    private static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }
}
