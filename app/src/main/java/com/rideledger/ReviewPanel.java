package com.rideledger;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.math.BigInteger;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.List;

/** Review UI renders a snapshot and reports actions. It never opens the database. */
final class ReviewPanel extends ListView {
    interface Actions {
        void filter(String key);
        void delete(List<String> ids);
        void edit(LedgerReview.Row row);
        void thumbnail(LedgerReview.Row row, ImageView view);
        void openReceipt(LedgerReview.Row row);
        void openAll();
        void reconnect();
        void showConnectionDetails();
        void convertSettlement();
        default void openQuickEntry() {}
    }

    private static final int PREVIEW_SIZE = 5;
    private static final int EMPTY_STATE_TEXT_SIZE = 15;
    private static final int RECORD_RADIUS = LedgerStyle.CONTROL_RADIUS;
    private static final String[] KEYS = {"all", "shared", LedgerReview.CASH_FILTER, "exchange"};
    private static final String[] LABELS = {"全部", "共同支出", LedgerReview.CASH_LABEL, "换汇记录"};

    private final LedgerReview model;
    private final boolean editable;
    private final LedgerStyle style;
    private final SimpleDateFormat checkTime = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
    private final Actions actions;
    private final TextView count;
    private final TextView pullIndicator;
    final TextView syncStatus;
    private final Button syncDetailsButton;
    private final ConnectionBadge connection;
    private final LinearLayout preview;
    private final List<TextView> chips = new ArrayList<>();
    private final List<LedgerReview.Row> filtered = new ArrayList<>();
    private long confirmedThrough;
    private LedgerStore.Trip lastTrip;
    private SyncEngine.Status lastSyncState;
    private RecordsOverlay records;
    private boolean canPullReconnect, pulling, pullArmed;
    private float pullStartY;
    private ValueAnimator pullReset;
    ReviewPanel(Context context, String tripName, LedgerReview model, String initialFilter,
                long confirmedThrough, boolean editable, Actions actions) {
        super(context);
        style = new LedgerStyle(context);
        this.model = model;
        this.editable = editable;
        this.actions = actions;
        this.confirmedThrough = confirmedThrough;
        int inset = style.contentInset(style.windowWidth(), LedgerStyle.PAGE_INSET, LedgerStyle.FORM_MAX_WIDTH);
        setPadding(inset, 0, inset, 0);
        setDivider(null);
        setSelector(new ColorDrawable(Color.TRANSPARENT));
        LinearLayout header = column();
        pullIndicator = style.text("", LedgerStyle.CAPTION, style.muted);
        pullIndicator.setTypeface(LedgerStyle.MEDIUM);
        pullIndicator.setGravity(Gravity.CENTER);
        pullIndicator.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(pullIndicator, new LinearLayout.LayoutParams(-1, 0));
        LinearLayout ending = column();
        ending.setPadding(0, 0, 0, dp(30));
        connection = new ConnectionBadge(context, actions::reconnect, actions::showConnectionDetails);
        int availableWidth = style.windowWidth() - getPaddingLeft() - getPaddingRight();
        connection.setMaxWidth(Math.max(dp(60), availableWidth / 2));
        header.addView(style.tripTitleRow(tripName, connection),
                new LinearLayout.LayoutParams(-1, -2));
        if (model.incomplete) text(header, "部分记录超出金额范围，合计不完整。", LedgerStyle.LABEL, style.warning);
        LinearLayout spending = card(header, "总支出", R.drawable.ic_ledger_receipt);
        LinearLayout heroBox = column();
        heroBox.setPadding(0, dp(4), 0, 0);
        LinearLayout.LayoutParams heroParams = fullMargin();
        heroParams.topMargin = dp(2);
        spending.addView(heroBox, heroParams);
        if (model.hasSpending) {
            String[] parts = model.spending.split("、");
            if (parts.length == 2) {
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView total = style.text(style.styledMoney(parts[0], 0.80f, 0.68f), 25, style.title);
                total.setFontFeatureSettings("tnum");
                total.setTypeface(total.getTypeface(), Typeface.BOLD);
                row.addView(total, new LinearLayout.LayoutParams(0, -2, 1));
                TextView sub = currencyPill(parts[1], false);
                sub.setPadding(dp(12), dp(6), dp(12), dp(6));
                LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-2, -2);
                subParams.setMarginStart(dp(8));
                row.addView(sub, subParams);
                heroBox.addView(row, new LinearLayout.LayoutParams(-1, -2));
            } else {
                TextView total = style.text(style.styledMoney(parts[0], 0.80f, 0.68f), 26, style.title);
                total.setFontFeatureSettings("tnum");
                total.setTypeface(total.getTypeface(), Typeface.BOLD);
                heroBox.addView(total, new LinearLayout.LayoutParams(-1, -2));
                if (parts.length > 2) {
                    List<String> subItems = new ArrayList<>(parts.length - 1);
                    List<Boolean> subNegs = new ArrayList<>(parts.length - 1);
                    for (int i = 1; i < parts.length; i++) {
                        subItems.add(parts[i]);
                        subNegs.add(false);
                    }
                    addCurrencyPillGrid(heroBox, subItems, subNegs, dp(8));
                }
            }
            TextView summaryMeta = style.text(model.records.size() + " 笔记录"
                    + (model.settlement.isEmpty() ? " · 已结清" : " · " + model.settlement.size() + " 笔待结算"),
                    LedgerStyle.CAPTION, style.muted);
            LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(-1, -2);
            metaParams.topMargin = dp(8);
            heroBox.addView(summaryMeta, metaParams);
        } else {
            TextView total = style.text(model.spending, LedgerStyle.BODY, style.muted);
            heroBox.addView(total, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout balances = card(header, "现金余额", R.drawable.ic_ledger_balance);
        buildCashBalances(balances, model);
        LinearLayout history = card(header, "旅行记录", R.drawable.ic_ledger_book);
        count = text(history, "", LedgerStyle.CAPTION, style.muted);
        buildFilters(history);
        preview = column();
        history.addView(preview, fullMargin());
        Button convert = null;
        if (!model.incomplete && !model.settlement.isEmpty()) {
            convert = style.button("汇率结算", LedgerStyle.Action.QUIET, actions::convertSettlement);
            convert.setTextSize(LedgerStyle.LABEL);
            convert.setPadding(dp(LedgerStyle.CONTROL_GAP), 0, 0, 0);
            convert.setMaxWidth(Math.max(dp(96), availableWidth / 2));
        }
        buildSettlement(card(ending, "小队结算", R.drawable.ic_ledger_reconcile, convert));
        LinearLayout syncRow = new LinearLayout(context);
        syncRow.setGravity(Gravity.CENTER_VERTICAL);
        syncRow.setBaselineAligned(false);
        syncStatus = style.text("", LedgerStyle.CAPTION, style.muted);
        syncStatus.setPadding(0, dp(8), 0, dp(8));
        syncRow.addView(syncStatus, new LinearLayout.LayoutParams(0, -2, 1));
        syncDetailsButton = style.button("同步详情", LedgerStyle.Action.QUIET, actions::showConnectionDetails);
        syncDetailsButton.setTextSize(LedgerStyle.CAPTION);
        syncDetailsButton.setVisibility(GONE);
        syncRow.addView(syncDetailsButton, new LinearLayout.LayoutParams(-2, -2));
        ending.addView(syncRow, fullMargin());
        header.addView(ending);
        selectFilter(initialFilter);
        addHeaderView(header, null, false);
        setAdapter(new ArrayAdapter<String>(context, android.R.layout.simple_list_item_1));
    }

    private void buildCashBalances(LinearLayout card, LedgerReview model) {
        java.util.LinkedHashSet<String> currencySet = new java.util.LinkedHashSet<>(model.cashTotal.keySet());
        for (LedgerReview.Balance b : model.balances) currencySet.addAll(b.amounts.keySet());
        if (currencySet.isEmpty()) {
            text(card, "暂无现金记录", LedgerStyle.LABEL, style.muted);
            return;
        }
        List<String> currencies = new ArrayList<>(currencySet);
        String[] selected = {currencies.get(0)};
        LinearLayout content = column();
        if (currencies.size() > 1) {
            android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(getContext());
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.setOverScrollMode(OVER_SCROLL_NEVER);
            LinearLayout tabRow = new LinearLayout(getContext());
            tabRow.setOrientation(LinearLayout.HORIZONTAL);
            List<TextView> tabs = new ArrayList<>(currencies.size());
            for (int i = 0; i < currencies.size(); i++) {
                String cur = currencies.get(i);
                TextView tab = style.text(cur, LedgerStyle.CAPTION, style.muted);
                tab.setTypeface(LedgerStyle.MEDIUM);
                tab.setIncludeFontPadding(false);
                tab.setPadding(dp(12), dp(6), dp(12), dp(6));
                tab.setFocusable(true);
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
                if (i + 1 < currencies.size()) tp.setMarginEnd(dp(6));
                tabRow.addView(tab, tp);
                tabs.add(tab);
            }
            scroll.addView(tabRow, new android.widget.HorizontalScrollView.LayoutParams(-2, -2));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
            sp.topMargin = dp(4);
            sp.bottomMargin = dp(10);
            card.addView(scroll, sp);

            Runnable renderTabs = () -> {
                for (int i = 0; i < currencies.size(); i++) {
                    boolean active = currencies.get(i).equals(selected[0]);
                    TextView tab = tabs.get(i);
                    tab.setBackground(style.ripple(style.rounded(active ? style.selected : style.soft, 0, 14), 14));
                    tab.setTextColor(active ? style.primary : style.muted);
                }
            };
            Runnable renderContent = () -> populateBalanceCurrency(content, model, selected[0]);
            for (int i = 0; i < currencies.size(); i++) {
                String cur = currencies.get(i);
                tabs.get(i).setOnClickListener(v -> {
                    LedgerStyle.hapticTick(v);
                    selected[0] = cur;
                    renderTabs.run();
                    renderContent.run();
                });
            }
            renderTabs.run();
        } else {
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
            cp.topMargin = dp(4);
            content.setLayoutParams(cp);
        }
        card.addView(content, fullMargin());
        populateBalanceCurrency(content, model, selected[0]);
    }

    private void populateBalanceCurrency(LinearLayout content, LedgerReview model, String cur) {
        content.removeAllViews();
        BigInteger totalVal = model.cashTotal.getOrDefault(cur, BigInteger.ZERO).max(BigInteger.ZERO);
        LinearLayout totalRow = new LinearLayout(getContext());
        totalRow.setOrientation(LinearLayout.HORIZONTAL);
        totalRow.setGravity(Gravity.CENTER_VERTICAL);
        totalRow.addView(style.text("全队总计", LedgerStyle.CAPTION, style.muted), new LinearLayout.LayoutParams(-2, -2));
        TextView totalAmt = style.text(style.styledMoney(Money.format(totalVal, cur), 0.80f, 0.68f), 18, style.title);
        totalAmt.setFontFeatureSettings("tnum");
        totalAmt.setTypeface(totalAmt.getTypeface(), Typeface.BOLD);
        totalAmt.setGravity(Gravity.END);
        totalRow.addView(totalAmt, new LinearLayout.LayoutParams(0, -2, 1));
        content.addView(totalRow, fullMargin());

        View sep = new View(getContext());
        sep.setBackgroundColor(style.divider);
        LinearLayout.LayoutParams sepParams = new LinearLayout.LayoutParams(-1, dp(1));
        sepParams.topMargin = dp(4);
        sepParams.bottomMargin = dp(8);
        content.addView(sep, sepParams);

        for (int i = 0; i < model.balances.size(); i++) {
            LedgerReview.Balance balance = model.balances.get(i);
            BigInteger val = balance.amounts.getOrDefault(cur, BigInteger.ZERO).max(BigInteger.ZERO);
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(style.text(balance.name, LedgerStyle.LABEL, style.ink), new LinearLayout.LayoutParams(-2, -2));
            TextView amt = style.text(style.styledMoney(Money.format(val, cur), 0.84f, 0.72f), LedgerStyle.LABEL, style.title);
            amt.setFontFeatureSettings("tnum");
            amt.setTypeface(LedgerStyle.MEDIUM);
            amt.setGravity(Gravity.END);
            row.addView(amt, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            if (i + 1 < model.balances.size()) rp.bottomMargin = dp(6);
            content.addView(row, rp);
        }
    }

    private void addCurrencyPillGrid(LinearLayout parent, List<String> items, List<Boolean> negatives, int topMargin) {
        LinearLayout grid = column();
        LinearLayout.LayoutParams gridParams = new LinearLayout.LayoutParams(-1, -2);
        gridParams.topMargin = topMargin;
        gridParams.bottomMargin = dp(6);
        for (int i = 0; i < items.size(); i += 2) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setBaselineAligned(false);
            row.addView(currencyPill(items.get(i), negatives.get(i)), new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, -2, 1);
            rightParams.setMarginStart(dp(8));
            if (i + 1 < items.size()) {
                row.addView(currencyPill(items.get(i + 1), negatives.get(i + 1)), rightParams);
            } else {
                View spacer = new View(getContext());
                row.addView(spacer, rightParams);
            }
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            if (i + 2 < items.size()) rowParams.bottomMargin = dp(6);
            grid.addView(row, rowParams);
        }
        parent.addView(grid, gridParams);
    }

    private TextView currencyPill(String formatted, boolean negative) {
        TextView pill = style.text(style.styledMoney(formatted, 0.84f, 0.72f), 13,
                negative ? style.danger : style.title);
        pill.setFontFeatureSettings("tnum");
        pill.setTypeface(LedgerStyle.MEDIUM);
        pill.setGravity(Gravity.CENTER);
        pill.setSingleLine(true);
        pill.setIncludeFontPadding(false);
        pill.setPadding(dp(10), dp(7), dp(10), dp(7));
        pill.setBackground(style.rounded(android.graphics.Color.TRANSPARENT, style.stroke, 16));
        return pill;
    }

    void updateSync(LedgerStore.Trip trip, SyncEngine.Status state, long lastCheckedAt) {
        lastTrip = trip;
        lastSyncState = state;
        connection.update(trip, state);
        if (records != null) records.updateSync(trip, state);
        StringBuilder status = new StringBuilder("本机已保存");
        boolean teamTrip = trip.people() > 1;
        if (teamTrip) {
            if (state.phase == SyncEngine.Phase.SYNCING) status.append("\n正在与同伴核对");
            if (state.pending > 0) status.append("\n").append("待同伴确认 ").append(state.pending).append(" 条");
        }
        if (model.pendingReceipts > 0) status.append("\n小票待补传 ").append(model.pendingReceipts).append(" 张");
        if (teamTrip) {
            if (lastCheckedAt > 0) status.append("\n上次与同伴核对  ").append(checkTime.format(new Date(lastCheckedAt)));
            else status.append("\n暂无同伴核对时间");
        }
        if (!status.toString().contentEquals(syncStatus.getText())) syncStatus.setText(status.toString());
        canPullReconnect = teamTrip;
        syncDetailsButton.setVisibility(teamTrip ? VISIBLE : GONE);
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        boolean atTop = getFirstVisiblePosition() == 0
                && (getChildCount() == 0 || getChildAt(0).getTop() >= getPaddingTop());
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pulling = false;
            pullArmed = false;
            pullStartY = ev.getY();
        } else if (action == MotionEvent.ACTION_MOVE && canPullReconnect && atTop) {
            if (!pulling && ev.getY() - pullStartY > dp(10)) {
                pulling = true;
                pullStartY = ev.getY();
                if (pullReset != null) pullReset.cancel();
            }
            if (pulling) {
                float dy = Math.max(0, ev.getY() - pullStartY);
                int height = Math.min(dp(64), Math.round(dy * 0.45f));
                setPullHeight(height);
                int trigger = dp(44);
                if (height >= trigger && !pullArmed) {
                    pullArmed = true;
                    LedgerStyle.hapticTick(this);
                    pullIndicator.setText("松手搜索附近队友");
                } else if (height < trigger && (pullArmed || height > 0)) {
                    pullArmed = false;
                    pullIndicator.setText("下拉搜索附近队友");
                }
                if (height > 0) return true;
            }
        } else if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && pulling) {
            boolean fire = action == MotionEvent.ACTION_UP && pullArmed;
            pulling = false;
            pullArmed = false;
            if (fire) {
                pullIndicator.setText("正在搜索附近队友…");
                actions.reconnect();
            }
            collapsePullIndicator();
            return true;
        }
        return super.onTouchEvent(ev);
    }

    private void setPullHeight(int height) {
        ViewGroup.LayoutParams params = pullIndicator.getLayoutParams();
        if (params.height != height) {
            params.height = height;
            pullIndicator.setLayoutParams(params);
        }
    }

    private void collapsePullIndicator() {
        int current = pullIndicator.getLayoutParams().height;
        if (current <= 0) return;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            setPullHeight(0);
            return;
        }
        pullReset = ValueAnimator.ofInt(current, 0);
        pullReset.setDuration(180);
        pullReset.addUpdateListener(anim -> setPullHeight((int) anim.getAnimatedValue()));
        pullReset.start();
    }

    int pendingReceipts() { return model.pendingReceipts; }

    private void buildSettlement(LinearLayout card) {
        if (model.financialConflict)
            text(card, "有账目待核对，结算暂按当前显示版本计算", LedgerStyle.CAPTION, style.warning);
        if (model.settlement.isEmpty()) {
            LinearLayout settled = new LinearLayout(getContext());
            settled.setGravity(Gravity.CENTER_VERTICAL);
            settled.setPadding(dp(12), dp(10), dp(12), dp(10));
            settled.setBackground(style.rounded(style.soft, 0, LedgerStyle.CONTROL_RADIUS));
            TextView mark = style.text("✓ ", EMPTY_STATE_TEXT_SIZE, style.primary);
            mark.setTypeface(mark.getTypeface(), Typeface.BOLD);
            mark.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            settled.addView(mark, new LinearLayout.LayoutParams(-2, -2));
            TextView label = style.text("目前已结清", EMPTY_STATE_TEXT_SIZE, style.muted);
            settled.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout.LayoutParams settledParams = fullMargin();
            settledParams.topMargin = dp(6);
            card.addView(settled, settledParams);
            return;
        }
        for (int i = 0; i < model.settlement.size(); i++) {
            if (i > 0) divider(card);
            LedgerSettlement.Debt debt = model.settlement.get(i);
            TextView direction = text(card, debt.payer + " → " + debt.recipient, LedgerStyle.LABEL, style.muted);
            direction.setContentDescription(debt.payer + " 应还 " + debt.recipient);
            direction.setPadding(0, dp(10), 0, 0);
            ((LinearLayout.LayoutParams) direction.getLayoutParams()).bottomMargin = dp(2);
            String amounts = String.join("　", debt.amounts).replace(' ', '\u00a0');
            TextView amount = text(card, amounts, 17, style.title);
            amount.setTypeface(amount.getTypeface(), Typeface.BOLD);
            amount.setFontFeatureSettings("tnum");
            amount.setText(style.styledMoney(amounts, 0.82f, 0.70f));
            amount.setPadding(0, 0, 0, dp(8));
        }
    }

    private void buildFilters(LinearLayout history) {
        LinearLayout filters = new LinearLayout(getContext());
        filters.setOrientation(LinearLayout.VERTICAL);
        filters.setPadding(0, dp(8), 0, dp(6));
        history.addView(filters, fullMargin());
        int available = style.windowWidth()
                - getPaddingStart() - getPaddingEnd() - history.getPaddingStart() - history.getPaddingEnd();
        TextView sample = style.text("", LedgerStyle.LABEL, style.muted);
        int chipWidth = 0;
        for (String label : LABELS)
            chipWidth = Math.max(chipWidth, LedgerStyle.textWidth(sample, label) + dp(4));
        int perRow = chipWidth * LABELS.length + dp(5) * (LABELS.length - 1) <= available ? LABELS.length : 2;
        LinearLayout row = null;
        for (int i = 0; i < KEYS.length; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(getContext());
                filters.addView(row, fullMargin());
            }
            String key = KEYS[i];
            TextView chip = new TextView(getContext());
            chip.setText(LABELS[i]);
            chip.setTextSize(LedgerStyle.LABEL);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(2), dp(8), dp(2), dp(8));
            chip.setMinHeight(dp(LedgerStyle.COMPACT_HEIGHT));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            if (i % perRow != perRow - 1) params.setMarginEnd(dp(5));
            row.addView(chip, params);
            chips.add(chip);
            chip.setOnClickListener(view -> {
                actions.filter(key);
                selectFilter(key);
            });
        }
    }

    private void selectFilter(String key) {
        boolean all = "all".equals(key);
        String label = "";
        for (int i = 0; i < chips.size(); i++) {
            boolean selected = KEYS[i].equals(key);
            TextView chip = chips.get(i);
            chip.setBackground(style.ripple(style.rounded(selected ? style.selected : style.surface,
                    style.stroke, LedgerStyle.CONTROL_RADIUS), LedgerStyle.CONTROL_RADIUS));
            chip.setTextColor(selected ? style.primary : style.muted);
            chip.setSelected(selected);
            if (selected) label = LABELS[i];
        }
        filtered.clear();
        for (LedgerReview.Row record : model.records) if (all || key.equals(record.filter)) filtered.add(record);
        preview.removeAllViews();
        count.setText(all ? filtered.size() + " 笔" : filtered.size() + " / " + model.records.size() + " 笔");
        if (filtered.isEmpty()) {
            if (all && model.records.isEmpty()) {
                preview.addView(style.emptyState(R.drawable.ic_ledger_receipt, "还没有记录",
                        "记下第一笔开销，系统会自动汇总分摊与结算", "去记一笔", actions::openQuickEntry), fullMargin());
            } else {
                preview.addView(style.emptyState(R.drawable.ic_ledger_book,
                        "暂无" + label + "。可切换到“全部”查看完整流水。", null, null, null), fullMargin());
            }
        } else {
            int end = Math.min(PREVIEW_SIZE, filtered.size());
            for (int i = 0; i < end; i++) {
                RecordCard card = new RecordCard(false);
                preview.addView(card, fullMargin());
                bindRecord(card, filtered.get(i), true);
            }
        }
        if (!model.records.isEmpty())
            preview.addView(style.button(model.records.size() > PREVIEW_SIZE ? "显示更多" : "查看全部",
                    LedgerStyle.Action.TINT, actions::openAll), fullMargin());
    }

    View allRecords(Runnable close, Runnable export) {
        records = new RecordsOverlay(close, export);
        return records;
    }

    boolean cancelRecordSelection() {
        return records != null && records.cancelSelection();
    }

    void recordsClosed() { records = null; }

    void restoreRecordsPosition(ReviewPanel previous) {
        if (records != null && previous.records != null) records.restore(previous.records);
    }

    private final class RecordsOverlay extends LinearLayout {
        private final ListView list;
        private final TextView title, syncPill, totalCount, clearSearch;
        private final EditText searchInput;
        private final ImageButton trash;
        private final Button exportButton, closeButton, cancel, delete;
        private final BaseAdapter adapter;
        private final List<LedgerReview.Row> visibleRecords = new ArrayList<>();
        private final List<TextView> overlayFilters = new ArrayList<>();
        private final Set<String> selected = new LinkedHashSet<>();
        private String overlayFilter = "all";
        private boolean selecting;
        private AlertDialog confirmation;

        RecordsOverlay(Runnable close, Runnable export) {
            super(ReviewPanel.this.getContext());
            setOrientation(VERTICAL);
            setBackgroundColor(style.surface);
            int inset = style.contentInset(style.windowWidth(), LedgerStyle.PAGE_INSET, LedgerStyle.PAGE_MAX_WIDTH);
            setPadding(inset, dp(LedgerStyle.ITEM_GAP), inset, 0);
            setClickable(true);
            if (android.os.Build.VERSION.SDK_INT >= 28) setAccessibilityPaneTitle("全部旅行记录");

            title = style.heading("全部旅行记录", 16);
            LinearLayout controls = new LinearLayout(getContext());
            controls.setGravity(Gravity.CENTER_VERTICAL);
            trash = new ImageButton(getContext());
            trash.setImageResource(android.R.drawable.ic_menu_delete);
            trash.setColorFilter(style.danger);
            trash.setContentDescription("选择要删除的记录");
            trash.setOnClickListener(view -> {
                selecting = true;
                updateToolbar();
                adapterChanged();
            });
            trash.setBackground(style.ripple(null, LedgerStyle.CONTROL_RADIUS));
            trash.setPadding(dp(10), dp(10), dp(10), dp(10));
            trash.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            int target = dp(LedgerStyle.COMPACT_HEIGHT);
            controls.addView(trash, new LinearLayout.LayoutParams(target, target));
            exportButton = recordAction("日志导出", LedgerStyle.Action.QUIET, export);
            closeButton = recordAction("退出", LedgerStyle.Action.QUIET, close);
            cancel = recordAction("取消", LedgerStyle.Action.QUIET, this::cancelSelection);
            delete = recordAction("删除", LedgerStyle.Action.DANGER, this::confirmSelection);
            controls.addView(exportButton);
            controls.addView(closeButton);
            controls.addView(cancel);
            controls.addView(delete);
            addView(recordsToolbar(controls), new LinearLayout.LayoutParams(-1, -2));
            LinearLayout metaRow = new LinearLayout(getContext());
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            metaRow.setPadding(0, 0, 0, dp(5));
            totalCount = style.text(model.records.size() + " 笔", 12, style.muted);
            metaRow.addView(totalCount, new LinearLayout.LayoutParams(0, -2, 1));
            syncPill = style.text("", 12, style.muted);
            syncPill.setTypeface(LedgerStyle.MEDIUM);
            syncPill.setIncludeFontPadding(false);
            syncPill.setPadding(dp(10), dp(4), dp(10), dp(4));
            syncPill.setMinHeight(dp(32));
            syncPill.setGravity(Gravity.CENTER);
            syncPill.setSingleLine(true);
            syncPill.setFocusable(true);
            syncPill.setContentDescription("查看同步详情");
            syncPill.setVisibility(GONE);
            syncPill.setOnClickListener(v -> {
                LedgerStyle.hapticTick(v);
                actions.showConnectionDetails();
            });
            metaRow.addView(syncPill, new LinearLayout.LayoutParams(-2, -2));
            addView(metaRow, new LinearLayout.LayoutParams(-1, -2));
            if (lastTrip != null && lastSyncState != null) updateSync(lastTrip, lastSyncState);

            LinearLayout searchRow = new LinearLayout(getContext());
            searchRow.setOrientation(HORIZONTAL);
            searchRow.setGravity(Gravity.CENTER_VERTICAL);
            searchRow.setBackground(style.rounded(style.soft, style.stroke, LedgerStyle.CONTROL_RADIUS));
            searchRow.setPadding(dp(12), dp(2), dp(6), dp(2));
            searchInput = new EditText(getContext());
            searchInput.setSingleLine(true);
            searchInput.setHint("搜索备注、成员或金额");
            searchInput.setTextColor(style.ink);
            searchInput.setHintTextColor(style.hint);
            searchInput.setTextSize(LedgerStyle.LABEL);
            searchInput.setBackground(null);
            searchInput.setMinHeight(dp(40));
            searchInput.setPadding(0, dp(4), dp(4), dp(4));
            searchRow.addView(searchInput, new LinearLayout.LayoutParams(0, -2, 1));
            clearSearch = style.text("×", 18, style.muted);
            clearSearch.setGravity(Gravity.CENTER);
            clearSearch.setContentDescription("清空搜索");
            clearSearch.setBackground(style.ripple(null, LedgerStyle.CONTROL_RADIUS));
            clearSearch.setVisibility(GONE);
            searchRow.addView(clearSearch, new LinearLayout.LayoutParams(dp(38), dp(38)));
            LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, -2);
            searchParams.bottomMargin = dp(6);
            addView(searchRow, searchParams);

            LinearLayout filterRow = new LinearLayout(getContext());
            filterRow.setOrientation(HORIZONTAL);
            filterRow.setBaselineAligned(false);
            for (int i = 0; i < KEYS.length; i++) {
                String key = KEYS[i];
                TextView chip = style.text(LABELS[i], 12, style.muted);
                chip.setGravity(Gravity.CENTER);
                chip.setSingleLine(true);
                chip.setIncludeFontPadding(false);
                chip.setMinHeight(dp(34));
                chip.setPadding(dp(2), dp(4), dp(2), dp(4));
                chip.setFocusable(true);
                chip.setOnClickListener(v -> {
                    LedgerStyle.hapticTick(v);
                    overlayFilter = key;
                    applyOverlayFilter();
                });
                LayoutParams chipParams = new LayoutParams(0, -2, 1);
                if (i + 1 < KEYS.length) chipParams.setMarginEnd(dp(5));
                filterRow.addView(chip, chipParams);
                overlayFilters.add(chip);
            }
            LinearLayout.LayoutParams filterParams = new LinearLayout.LayoutParams(-1, -2);
            filterParams.bottomMargin = dp(6);
            addView(filterRow, filterParams);

            list = new ListView(getContext());
            list.setSelector(new ColorDrawable(Color.TRANSPARENT));
            list.setDivider(new ColorDrawable(style.surface));
            list.setDividerHeight(dp(3));
            list.setItemsCanFocus(true);
            adapter = new BaseAdapter() {
                @Override public int getCount() { return visibleRecords.size(); }
                @Override public LedgerReview.Row getItem(int position) { return visibleRecords.get(position); }
                @Override public long getItemId(int position) { return position; }
                // The card and checkbox own their touch targets.
                @Override public boolean areAllItemsEnabled() { return false; }
                @Override public boolean isEnabled(int position) { return false; }
                @Override public View getView(int position, View convertView, ViewGroup parent) {
                    LinearLayout row = (LinearLayout) convertView;
                    if (row == null) row = newSelectableRecord();
                    CheckBox box = (CheckBox) row.getChildAt(0);
                    RecordCard card = (RecordCard) row.getChildAt(1);
                    LedgerReview.Row record = getItem(position);
                    bindRecord(card, record, !selecting);
                    box.setOnCheckedChangeListener(null);
                    box.setChecked(selected.contains(record.id));
                    box.setVisibility(selecting ? VISIBLE : GONE);
                    box.setContentDescription("选择这笔记录：" + record.label);
                    box.setOnCheckedChangeListener((view, checked) -> {
                        if (checked) selected.add(record.id);
                        else selected.remove(record.id);
                        updateToolbar();
                    });
                    return row;
                }
            };
            list.setAdapter(adapter);
            addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
            clearSearch.setOnClickListener(v -> searchInput.setText(""));
            searchInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable s) {
                    clearSearch.setVisibility(s.length() > 0 ? VISIBLE : GONE);
                    applyOverlayFilter();
                }
            });
            applyOverlayFilter();
            updateToolbar();
        }

        private void applyOverlayFilter() {
            String query = searchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
            boolean all = "all".equals(overlayFilter);
            for (int i = 0; i < overlayFilters.size(); i++) {
                boolean active = KEYS[i].equals(overlayFilter);
                TextView chip = overlayFilters.get(i);
                chip.setBackground(style.ripple(style.rounded(active ? style.selected : style.surface,
                        style.stroke, LedgerStyle.CONTROL_RADIUS), LedgerStyle.CONTROL_RADIUS));
                chip.setTextColor(active ? style.primary : style.muted);
                chip.setSelected(active);
            }
            visibleRecords.clear();
            for (LedgerReview.Row row : model.records) {
                if (!all && !overlayFilter.equals(row.filter)) continue;
                if (!query.isEmpty() && !matchesRow(row, query)) continue;
                visibleRecords.add(row);
            }
            totalCount.setText(all && query.isEmpty() ? visibleRecords.size() + " 笔"
                    : visibleRecords.size() + " / " + model.records.size() + " 笔");
            if (adapter != null) adapter.notifyDataSetChanged();
        }

        private boolean matchesRow(LedgerReview.Row row, String query) {
            return containsLower(row.type, query) || containsLower(row.amount, query)
                    || containsLower(row.received, query) || containsLower(row.people, query)
                    || containsLower(row.split, query) || containsLower(row.note, query)
                    || containsLower(ExpenseCategory.visibleNote(row.note), query);
        }

        private boolean containsLower(String value, String query) {
            return value != null && !value.isEmpty() && value.toLowerCase(Locale.ROOT).contains(query);
        }

        private LinearLayout recordsToolbar(LinearLayout controls) {
            LinearLayout.LayoutParams titleSize = new LinearLayout.LayoutParams(0, -2, 1);
            int gap = dp(LedgerStyle.ITEM_GAP);
            LinearLayout toolbar = new LinearLayout(getContext()) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    controls.measure(0, 0);
                    int needed = LedgerStyle.textWidth(title) + gap + controls.getMeasuredWidth();
                    boolean stack = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                            && MeasureSpec.getSize(widthSpec) < needed;
                    setOrientation(stack ? VERTICAL : HORIZONTAL);
                    titleSize.width = stack ? -1 : 0;
                    titleSize.weight = stack ? 0 : 1;
                    titleSize.setMarginEnd(stack ? 0 : gap);
                    super.onMeasure(widthSpec, heightSpec);
                }
            };
            toolbar.setGravity(Gravity.CENTER_VERTICAL);
            toolbar.addView(title, titleSize);
            LinearLayout.LayoutParams controlsSize = new LinearLayout.LayoutParams(-2, -2);
            controlsSize.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
            toolbar.addView(controls, controlsSize);
            return toolbar;
        }

        private Button recordAction(String label, LedgerStyle.Action action, Runnable click) {
            Button button = style.button(label, action, click);
            int target = dp(LedgerStyle.COMPACT_HEIGHT);
            button.setTextSize(LedgerStyle.CAPTION);
            button.setMinWidth(target);
            button.setMinHeight(target);
            button.setMinimumHeight(target);
            button.setPadding(dp(6), dp(4), dp(6), dp(4));
            return button;
        }

        private void updateSync(LedgerStore.Trip trip, SyncEngine.Status state) {
            if (trip.people() <= 1 || state == null) {
                syncPill.setVisibility(GONE);
                return;
            }
            if (state.phase == SyncEngine.Phase.SYNCING) {
                syncPill.setText("● 同步中");
                syncPill.setTextColor(style.accentBlue);
                syncPill.setBackground(style.ripple(style.rounded(style.accentBlueBg, 0, LedgerStyle.PILL_RADIUS),
                        LedgerStyle.PILL_RADIUS));
                syncPill.setVisibility(VISIBLE);
            } else if (state.pending > 0) {
                syncPill.setText("● 待确认 " + state.pending);
                syncPill.setTextColor(style.accentAmber);
                syncPill.setBackground(style.ripple(style.rounded(style.accentAmberBg, style.accentAmberStroke, LedgerStyle.PILL_RADIUS),
                        LedgerStyle.PILL_RADIUS));
                syncPill.setVisibility(VISIBLE);
            } else if (!state.links.isEmpty()) {
                syncPill.setText("● 附近队友");
                syncPill.setTextColor(style.accentBlue);
                syncPill.setBackground(style.ripple(style.rounded(style.accentBlueBg, 0, LedgerStyle.PILL_RADIUS),
                        LedgerStyle.PILL_RADIUS));
                syncPill.setVisibility(VISIBLE);
            } else if (state.searching) {
                syncPill.setText("● 搜索队友");
                syncPill.setTextColor(style.muted);
                syncPill.setBackground(style.ripple(style.rounded(style.soft, style.stroke, LedgerStyle.PILL_RADIUS),
                        LedgerStyle.PILL_RADIUS));
                syncPill.setVisibility(VISIBLE);
            } else {
                syncPill.setVisibility(GONE);
            }
        }

        private void updateToolbar() {
            title.setText(selecting ? "已选 " + selected.size() + " 笔" : "全部旅行记录");
            trash.setVisibility(editable && !selecting && !model.records.isEmpty() ? VISIBLE : GONE);
            exportButton.setVisibility(selecting ? GONE : VISIBLE);
            closeButton.setVisibility(selecting ? GONE : VISIBLE);
            cancel.setVisibility(selecting ? VISIBLE : GONE);
            delete.setVisibility(selecting ? VISIBLE : GONE);
            delete.setEnabled(!selected.isEmpty());
        }

        private void adapterChanged() { adapter.notifyDataSetChanged(); }

        boolean cancelSelection() {
            if (!selecting) return false;
            selecting = false;
            selected.clear();
            updateToolbar();
            adapterChanged();
            return true;
        }

        private void confirmSelection() {
            if (selected.isEmpty()) return;
            List<String> ids = new ArrayList<>(selected);
            confirmation = new AlertDialog.Builder(getContext()).setTitle("删除所选记录？")
                    .setMessage("将删除 " + ids.size() + " 笔记录。删除会在下次与队友同步时传到对方的账本。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认删除", (dialog, which) -> actions.delete(ids)).show();
            style.alertActions(confirmation, LedgerStyle.Action.DANGER);
        }

        void restore(RecordsOverlay previous) {
            overlayFilter = previous.overlayFilter;
            CharSequence prevQuery = previous.searchInput.getText();
            if (prevQuery.length() > 0) searchInput.setText(prevQuery);
            else applyOverlayFilter();
            if (previous.selecting && !model.records.isEmpty()) {
                selecting = true;
                for (LedgerReview.Row record : model.records)
                    if (previous.selected.contains(record.id)) selected.add(record.id);
                updateToolbar();
                adapterChanged();
            }
            int position = previous.list.getFirstVisiblePosition();
            View first = previous.list.getChildAt(0);
            if (position == 0 || first == null || position >= previous.list.getCount()) return;
            LedgerReview.Row anchor = (LedgerReview.Row) previous.list.getItemAtPosition(position);
            for (int i = 0; i < visibleRecords.size(); i++) {
                if (visibleRecords.get(i).id.equals(anchor.id)) {
                    list.setSelectionFromTop(i, first.getTop());
                    return;
                }
            }
            if (!visibleRecords.isEmpty()) list.setSelectionFromTop(Math.min(position, visibleRecords.size() - 1), first.getTop());
        }

        @Override protected void onDetachedFromWindow() {
            if (confirmation != null) confirmation.dismiss();
            super.onDetachedFromWindow();
        }
    }

    void confirmThrough(long row) {
        if (row <= confirmedThrough) return;
        long previous = confirmedThrough;
        confirmedThrough = row;
        if (records != null) records.list.invalidateViews();
        for (int i = 0; i < preview.getChildCount(); i++) {
            View view = preview.getChildAt(i);
            if (view != null && view.getTag() instanceof LedgerReview.Row) {
                LedgerReview.Row record = (LedgerReview.Row) view.getTag();
                if (record.localRow > previous && record.localRow <= row) styleRecord(view, record);
            }
        }
    }

    private void styleRecord(View item, LedgerReview.Row record) {
        boolean pending = record.localRow > confirmedThrough;
        boolean attention = pending || record.event.conflicted();
        item.setBackground(style.rounded(pending ? style.pendingRecord : style.confirmedRecord, style.stroke, RECORD_RADIUS));
        if (item instanceof RecordCard) {
            RecordCard card = (RecordCard) item;
            int semanticColor = recordSemanticColor(record);
            card.type.setTextColor(semanticColor);
            card.statusStripe.setBackground(style.rounded(attention ? style.warning : semanticColor, 0, 2));
            card.statusStripe.setAlpha(attention ? 1f : 0.72f);
        }
        item.setContentDescription(record.label + (record.event.conflicted() ? "，有并发修改" : "") +
                (pending ? "，待同步" : ""));
    }

    private int recordSemanticColor(LedgerReview.Row record) {
        if ("shared".equals(record.filter) || "transfer".equals(record.event.kind)) return style.accentBlue;
        if ("exchange".equals(record.filter)) return style.accentAmber;
        return style.primary;
    }

    private final class RecordCard extends LinearLayout {
        final boolean compact;
        final View statusStripe;
        final TextView type, time, details, arrow, note, receiptStatus;
        final LinearLayout receipt;
        final ImageView thumbnail;

        RecordCard(boolean compact) {
            super(ReviewPanel.this.getContext());
            this.compact = compact;
            setOrientation(HORIZONTAL);
            int horizontalPadding = dp(compact ? 10 : 12);
            int verticalPadding = dp(compact ? 6 : 10);
            setPadding(dp(compact ? 8 : 10), verticalPadding, horizontalPadding, verticalPadding);
            statusStripe = new View(getContext());
            statusStripe.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams stripeSize = new LinearLayout.LayoutParams(dp(3), -1);
            stripeSize.setMarginEnd(dp(compact ? 8 : 10));
            stripeSize.topMargin = dp(2);
            stripeSize.bottomMargin = dp(2);
            addView(statusStripe, stripeSize);
            LinearLayout content = column();
            addView(content, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout typeGroup = new LinearLayout(getContext());
            typeGroup.setGravity(Gravity.CENTER_VERTICAL);
            type = new TextView(getContext());
            type.setTextSize(12);
            type.setIncludeFontPadding(!compact);
            type.setTypeface(type.getTypeface(), Typeface.BOLD);
            type.setTextColor(style.primary);
            typeGroup.addView(type, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout timeAndArrow = new LinearLayout(getContext());
            timeAndArrow.setGravity(Gravity.TOP | Gravity.END);
            time = new TextView(getContext());
            time.setTextSize(12);
            time.setIncludeFontPadding(!compact);
            time.setTextColor(style.muted);
            time.setGravity(Gravity.END);
            timeAndArrow.addView(time, new LinearLayout.LayoutParams(-2, -2));
            arrow = new TextView(getContext());
            arrow.setText("›");
            arrow.setTextSize(compact ? 14 : 16);
            arrow.setIncludeFontPadding(false);
            arrow.setTextColor(style.muted);
            LinearLayout.LayoutParams arrowSize = new LinearLayout.LayoutParams(-2, -2);
            arrowSize.setMarginStart(dp(8));
            timeAndArrow.addView(arrow, arrowSize);
            LinearLayout meta = fittingRow(typeGroup, timeAndArrow);
            LinearLayout.LayoutParams metaSize = new LinearLayout.LayoutParams(-1, -2);
            metaSize.bottomMargin = dp(compact ? 2 : 3);
            content.addView(meta, metaSize);
            LinearLayout body = new LinearLayout(getContext());
            body.setGravity(Gravity.CENTER_VERTICAL);
            content.addView(body, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout copy = column();
            body.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
            details = new TextView(getContext());
            details.setTextSize(15);
            details.setFontFeatureSettings("tnum");
            details.setIncludeFontPadding(!compact);
            details.setLineSpacing(compact ? 0 : dp(2), 1f);
            copy.addView(details, new LinearLayout.LayoutParams(-1, -2));
            note = new TextView(getContext());
            note.setTextSize(compact ? 12 : 13);
            note.setIncludeFontPadding(!compact);
            note.setTextColor(style.ink);
            note.setMaxLines(2);
            note.setEllipsize(TextUtils.TruncateAt.END);
            copy.addView(note, new LinearLayout.LayoutParams(-1, -2));
            receipt = column();
            receipt.setGravity(Gravity.CENTER);
            receipt.setMinimumHeight(dp(48));
            LinearLayout.LayoutParams receiptSize = new LinearLayout.LayoutParams(dp(48), -2);
            receiptSize.setMarginStart(dp(compact ? 8 : 10));
            body.addView(receipt, receiptSize);
            thumbnail = new ImageView(getContext());
            thumbnail.setBackground(style.rounded(style.stroke, 0, 7));
            thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbnail.setClipToOutline(true);
            receipt.addView(thumbnail, new LinearLayout.LayoutParams(dp(36), dp(36)));
            receiptStatus = new TextView(getContext());
            receiptStatus.setText("待同步");
            receiptStatus.setTextSize(12);
            receiptStatus.setTextColor(style.muted);
            receiptStatus.setGravity(Gravity.CENTER);
            receipt.addView(receiptStatus, new LinearLayout.LayoutParams(-1, -2));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            meta.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            copy.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                int radius = dp(RECORD_RADIUS);
                float dx = Math.max(0, radius - Math.min(event.getX(), getWidth() - event.getX()));
                float dy = Math.max(0, radius - Math.min(event.getY(), getHeight() - event.getY()));
                if (dx * dx + dy * dy > radius * radius) return false;
            }
            return super.onTouchEvent(event);
        }
    }

    private void bindRecord(RecordCard card, LedgerReview.Row record, boolean actionsEnabled) {
        card.type.setText(record.type);
        card.time.setText(record.time);
        CharSequence body = recordText(record, card.compact);
        card.details.setText(body);
        card.details.setVisibility(body.length() == 0 ? GONE : VISIBLE);
        card.note.setText(ExpenseCategory.visibleNote(record.note));
        card.note.setVisibility(record.note.isEmpty() ? GONE : VISIBLE);
        card.receipt.setVisibility(record.receipt == null ? GONE : VISIBLE);
        card.thumbnail.setTag(null);
        boolean canViewReceipt = actionsEnabled && record.receipt != null;
        card.receipt.setOnClickListener(canViewReceipt ? view -> actions.openReceipt(record) : null);
        card.receipt.setClickable(canViewReceipt);
        card.receipt.setFocusable(canViewReceipt);
        if (record.receipt != null) {
            card.receiptStatus.setVisibility(record.receiptPending ? VISIBLE : GONE);
            card.receipt.setContentDescription(record.receipt.available ? "查看小票" : "小票图片待同步");
            actions.thumbnail(record, card.thumbnail);
        }
        card.setTag(record);
        boolean canEdit = actionsEnabled && editable && LedgerRules.editable(record.event.kind);
        card.arrow.setVisibility(canEdit ? VISIBLE : GONE);
        card.setOnClickListener(canEdit ? view -> actions.edit(record) : null);
        card.setClickable(canEdit);
        card.setFocusable(canEdit);
        card.setForeground(canEdit ? style.ripple(null, RECORD_RADIUS) : null);
        styleRecord(card, record);
    }

    private CharSequence recordText(LedgerReview.Row record, boolean compact) {
        SpannableStringBuilder line = new SpannableStringBuilder();
        if (!record.amount.isEmpty()) {
            appendAmount(line, record.amount, compact);
            if (!record.received.isEmpty()) {
                append(line, "  →\u00a0", compact ? 13 : 15, style.muted, false);
                appendAmount(line, record.received, compact);
            }
        }
        if (!record.people.isEmpty()) {
            if (line.length() > 0) line.append('\n');
            append(line, record.people, compact ? 12 : 14, style.ink, false);
        }
        if (!record.split.isEmpty()) {
            if (line.length() > 0) line.append('\n');
            append(line, "分摊  ", compact ? 11 : 12, style.muted, true);
            append(line, record.split, compact ? 12 : 13, style.muted, false);
        }
        if (record.event.conflicted()) {
            if (line.length() > 0) line.append('\n');
            append(line, "有并发修改 · 点开核对", compact ? 12 : 13, style.warning, true);
        }
        return line;
    }

    private void appendAmount(SpannableStringBuilder line, String amount, boolean compact) {
        int size = compact ? 16 : 19;
        int currency = amount.lastIndexOf(' ');
        String numeric = currency < 0 ? amount : amount.substring(0, currency);
        int dot = numeric.indexOf('.');
        if (dot >= 0) {
            append(line, numeric.substring(0, dot), size, style.title, true);
            append(line, numeric.substring(dot), Math.max(12, size - 3), style.muted, true);
        } else {
            append(line, numeric, size, style.title, true);
        }
        if (currency >= 0) {
            append(line, "\u00a0" + amount.substring(currency + 1), compact ? 11 : 12, style.muted, false);
        }
    }

    private static void append(SpannableStringBuilder line, String value, int size, int color, boolean bold) {
        int start = line.length();
        line.append(value);
        int end = line.length();
        line.setSpan(new RelativeSizeSpan(size / 15f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        line.setSpan(new ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (bold) line.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private LinearLayout newSelectableRecord() {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipToOutline(true);
        CheckBox box = new CheckBox(getContext());
        box.setGravity(Gravity.CENTER);
        int checkTarget = dp(LedgerStyle.CONTROL_HEIGHT);
        row.addView(box, new LinearLayout.LayoutParams(checkTarget, checkTarget));
        row.addView(new RecordCard(true), new LinearLayout.LayoutParams(0, -2, 1));
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout fittingRow(View leading, View trailing) {
        int gap = dp(LedgerStyle.CONTROL_GAP);
        LinearLayout.LayoutParams leadSize = new LinearLayout.LayoutParams(0, -2, 1);
        LinearLayout.LayoutParams trailSize = new LinearLayout.LayoutParams(-2, -2);
        trailSize.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        leadSize.setMarginEnd(gap);
        LinearLayout row = new LinearLayout(getContext()) {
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
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        row.setBaselineAligned(false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(leading, leadSize);
        row.addView(trailing, trailSize);
        return row;
    }

    private LinearLayout card(LinearLayout parent, String title, int icon) {
        return card(parent, title, icon, null);
    }

    private LinearLayout card(LinearLayout parent, String title, int icon, Button action) {
        LinearLayout card = column();
        int inset = dp(LedgerStyle.CARD_INSET);
        card.setPadding(inset, dp(10), inset, dp(8));
        card.setBackground(style.card());
        card.setElevation(dp(1));
        LinearLayout.LayoutParams params = fullMargin();
        params.bottomMargin = dp(LedgerStyle.SECTION_GAP);
        parent.addView(card, params);
        TextView label = style.heading(title, LedgerStyle.SECTION_TITLE);
        label.setPadding(0, dp(8), 0, dp(8));
        if (action == null) card.addView(label, fullMargin());
        else {
            LinearLayout heading = new LinearLayout(getContext());
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.setBaselineAligned(false);
            heading.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            heading.addView(action, new LinearLayout.LayoutParams(-2, -2));
            card.addView(heading, fullMargin());
        }
        LedgerIcon.attach(label, icon);
        divider(card);
        return card;
    }

    private void divider(LinearLayout card) {
        View divider = new View(getContext());
        divider.setBackgroundColor(style.divider);
        card.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private TextView text(LinearLayout parent, String label, int size, int color) {
        TextView view = style.text(label, size, color);
        view.setPadding(0, dp(8), 0, dp(8));
        parent.addView(view, fullMargin());
        return view;
    }

    private LinearLayout.LayoutParams fullMargin() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(LedgerStyle.ITEM_GAP);
        return params;
    }

    private int dp(int value) { return style.dp(value); }
}
