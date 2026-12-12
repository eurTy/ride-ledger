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
    private Map<String, String> convertedQuotes = Collections.emptyMap();
    private CurrencyConversion conversion;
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
        root.setBackground(style.pageBackdrop());
        if (Build.VERSION.SDK_INT >= 28) root.setAccessibilityPaneTitle(TITLE);
        LinearLayout toolbar = style.topBar(TITLE, dialog::dismiss);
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

        ScrollView scroll = new ScrollView(activity);
        LinearLayout body = column();
        int inset = style.contentInset(style.windowWidth(), LedgerStyle.PAGE_INSET, LedgerStyle.PAGE_MAX_WIDTH);
        body.setPadding(inset, style.dp(LedgerStyle.CONTROL_GAP), inset, style.dp(24));
        scroll.addView(body, new ScrollView.LayoutParams(FULL, WRAP));
        root.addView(scroll, new LinearLayout.LayoutParams(FULL, 0, 1));

        Runnable[] rebuild = new Runnable[1];
        BiConsumer<String, Map<String, String>> onConverted = (currency, quotes) -> {
            conversion = new CurrencyConversion(currency, quotes);
            convertedQuotes = Collections.unmodifiableMap(new LinkedHashMap<>(quotes));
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
            if (conversion == null) return;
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
        if (conversion == null) {
            modeToggle.setVisibility(View.GONE);
            return;
        }
        modeToggle.setVisibility(View.VISIBLE);
        modeToggle.setText(showConverted ? "切到换算前" : "切到换算后");
        modeToggle.setContentDescription(showConverted ? "切换到换算前原币种视图" : "切换到换算后" + conversion.target + "视图");
        modeToggle.setTextColor(style.primary);
        modeToggle.setBackground(style.ripple(
                style.rounded(style.soft, 0, LedgerStyle.PILL_RADIUS),
                LedgerStyle.PILL_RADIUS));
    }

    private void buildReport(LinearLayout body, TripStatistics statistics, Executor executor, Runnable convert) {
        LinearLayout summary = summaryCard(body);
        summary.addView(style.heading(statistics.trip.name, 22));
        boolean solo = statistics.trip.people() == 1;
        if (!statistics.canVerifyTeam) {
            caption(summary, "暂无法确认同步状态", style.warning);
            return;
        }
        LedgerReport report = statistics.report;
        if (report.records.isEmpty()) {
            TextView state = style.text(statistics.pending ? "尚有账目待同步" : solo ? "暂无账目" : "暂无已同步账目",
                    LedgerStyle.BODY, style.muted);
            state.setGravity(Gravity.CENTER);
            state.setPadding(0, style.dp(36), 0, style.dp(36));
            summary.addView(state, new LinearLayout.LayoutParams(FULL, WRAP));
            return;
        }
        String scope = statistics.pending ? "待同步账目暂未计入统计"
                : solo ? "本机账目统计" : "已同步账目统计";
        caption(summary, scope, statistics.pending ? style.warning : style.muted);
        if (conversion != null) {
            String modeNote = showConverted
                    ? "已折算为 " + conversion.target + "" + rateSummary()
                    : "原币种";
            caption(summary, modeNote, style.primary);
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
        boolean convertedMode = showConverted && conversion != null;
        List<LedgerSettlement.Debt> debts = convertedMode
                ? statistics.report.settlement.convert(conversion.target, convertedQuotes)
                : statistics.report.settlement.byCurrency();
        String shareCurrency = convertedMode ? conversion.target : "";
        Map<String, String> shareQuotes = convertedMode ? convertedQuotes : Collections.emptyMap();
        if (convertedMode) {
            LinearLayout settlementCard = style.sectionCard(body, "结算预览（已折算为 " + conversion.target + "）", null);
            if (debts.isEmpty()) {
                caption(settlementCard, "折算后无需转账", style.muted);
            } else {
                for (int i = 0; i < debts.size(); i++) {
                    LedgerSettlement.Debt debt = debts.get(i);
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
        SortedMap<String, BigInteger> amounts = new TreeMap<>();
        String count = "";
        for (LedgerReport.Entry entry : totals.entries) {
            if ("支出笔数".equals(entry.label)) count = entry.value + "支出";
            for (LedgerReport.AmountColumn column : entry.amountColumns)
                column.values.forEach((code, value) -> amounts.merge(code, value, BigInteger::add));
        }
        LinearLayout title = style.fittingRow(style.sectionHeading(totals.title),
                style.text(count, LedgerStyle.CAPTION, style.muted));
        title.setPadding(0, style.dp(10), 0, 0);
        summary.addView(title, new LinearLayout.LayoutParams(FULL, WRAP));
        List<LedgerReport.AmountColumn> combined = Collections.singletonList(new LedgerReport.AmountColumn("", amounts));
        LedgerReport.AmountColumn column = convertColumns(combined).get(0);
        List<String> values = new ArrayList<>();
        for (String code : new TreeSet<>(column.values.keySet())) values.add(amount(column, code) + " " + code);
        style.spendingTotals(summary, values.toArray(new String[0]));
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
        LinearLayout card = style.sectionCard(body, section.title, null);
        for (int i = 0; i < rows.size(); i++) {
            LedgerReport.Entry entry = rows.get(i);
            if (entry.amountColumns.isEmpty()) stat(card, entry, LedgerStyle.BODY);
            else amountGroup(card, entry, false);
        }
    }

    private void amountGroup(LinearLayout card, LedgerReport.Entry entry, boolean member) {
        if (!member && entry.amountColumns.size() == 1 && entry.memberTotals.isEmpty()
                && entry.amountNote.isEmpty() && entry.amountColumns.get(0).label.isEmpty()) {
            // Category and expense-type subtotals keep the unit with each number.
            LedgerReport.AmountColumn column = convertColumns(entry.amountColumns).get(0);
            LinearLayout values = column();
            for (String code : new TreeSet<>(column.values.keySet())) {
                TextView value = style.text(style.styledMoney(amount(column, code) + " " + code, .9f, .76f),
                        16, style.title);
                value.setTypeface(LedgerStyle.MEDIUM);
                value.setFontFeatureSettings("tnum");
                value.setGravity(Gravity.END);
                values.addView(value, new LinearLayout.LayoutParams(FULL, WRAP));
            }
            LinearLayout row = style.fittingRow(style.text(entry.label, LedgerStyle.BODY, style.ink), values);
            row.setPadding(0, style.dp(8), 0, style.dp(8));
            card.addView(row, new LinearLayout.LayoutParams(FULL, WRAP));
            return;
        }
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
            sb.append("1 ").append(conversion.target).append("=").append(entry.getValue()).append(" ").append(entry.getKey());
        }
        return sb.toString();
    }

    private List<LedgerReport.AmountColumn> convertColumns(List<LedgerReport.AmountColumn> columns) {
        if (!showConverted || conversion == null) return columns;
        List<LedgerReport.AmountColumn> converted = new ArrayList<>(columns.size());
        for (LedgerReport.AmountColumn column : columns) {
            converted.add(new LedgerReport.AmountColumn(column.label, conversion.convertColumn(column.values)));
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
            heading.setPaddingRelative(inset, style.dp(12), inset, style.dp(6));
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

    private LinearLayout summaryCard(LinearLayout body) {
        LinearLayout card = column();
        int inset = style.dp(LedgerStyle.PAGE_INSET);
        card.setPadding(inset, inset, inset, inset);
        style.panel(card, LedgerStyle.CARD_RADIUS);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(FULL, WRAP);
        size.bottomMargin = style.dp(LedgerStyle.SECTION_GAP);
        body.addView(card, size);
        return card;
    }

    private void caption(LinearLayout section, String text, int color) {
        TextView label = style.text(text, LedgerStyle.CAPTION, color);
        label.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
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

    private LinearLayout column() {
        return column(activity);
    }

    private static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }
}
