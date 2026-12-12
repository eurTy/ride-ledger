package com.rideledger;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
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
    private final RecordFilters filters;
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
        setVerticalScrollBarEnabled(false);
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
        LinearLayout spending = style.sectionCard(header, "总支出", null);
        if (model.hasSpending) {
            style.spendingTotals(spending, model.spending.split("、"));
            TextView summaryMeta = style.text(model.records.size() + " 笔记录"
                    + (model.settlement.isEmpty() ? " · 已结清" : " · " + model.settlement.size() + " 笔待结算"),
                    LedgerStyle.CAPTION, style.muted);
            LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(-1, -2);
            metaParams.topMargin = dp(8);
            spending.addView(summaryMeta, metaParams);
        } else {
            TextView total = style.text(model.spending, LedgerStyle.BODY, style.muted);
            total.setPadding(0, dp(8), 0, dp(2));
            spending.addView(total, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout balances = style.sectionCard(header, "现金余额", null);
        buildCashBalances(balances, model);
        count = style.text("", LedgerStyle.CAPTION, style.muted);
        LinearLayout history = style.sectionCard(header, "旅行记录", count);
        filters = new RecordFilters(key -> {
            actions.filter(key);
            selectFilter(key);
        });
        history.addView(filters, fullMargin());
        preview = column();
        history.addView(preview, fullMargin());
        Button convert = null;
        if (!model.incomplete && !model.settlement.isEmpty()) {
            convert = style.button("汇率结算", LedgerStyle.Action.QUIET, actions::convertSettlement);
            convert.setTextSize(LedgerStyle.LABEL);
            convert.setPadding(dp(LedgerStyle.CONTROL_GAP), 0, 0, 0);
            convert.setMaxWidth(Math.max(dp(96), availableWidth / 2));
        }
        buildSettlement(style.sectionCard(ending, "小队结算", convert));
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
            SelectionTrack tabRow = style.choiceTrack();
            List<TextView> tabs = new ArrayList<>(currencies.size());
            for (int i = 0; i < currencies.size(); i++) {
                String cur = currencies.get(i);
                TextView tab = style.text(cur, LedgerStyle.CAPTION, style.muted);
                tab.setTypeface(LedgerStyle.MEDIUM);
                tab.setIncludeFontPadding(false);
                tab.setGravity(Gravity.CENTER);
                tab.setMinHeight(dp(44));
                tab.setPadding(dp(16), dp(6), dp(16), dp(6));
                tab.setBackground(style.ripple(null, LedgerStyle.PILL_RADIUS));
                tab.setFocusable(true);
                tabRow.addView(tab, new LinearLayout.LayoutParams(-2, -2));
                tabs.add(tab);
            }
            scroll.addView(tabRow, new android.widget.HorizontalScrollView.LayoutParams(-2, -2));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
            sp.topMargin = dp(7);
            sp.bottomMargin = dp(7);
            card.addView(scroll, sp);

            Runnable renderTabs = () -> {
                for (int i = 0; i < currencies.size(); i++) {
                    boolean active = currencies.get(i).equals(selected[0]);
                    TextView tab = tabs.get(i);
                    tab.setSelected(active);
                    if (active) tabRow.select(i);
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
        } else content.setPadding(0, dp(8), 0, 0);
        card.addView(content, fullMargin());
        populateBalanceCurrency(content, model, selected[0]);
    }

    private void populateBalanceCurrency(LinearLayout content, LedgerReview model, String cur) {
        content.removeAllViews();
        BigInteger totalVal = model.cashTotal.getOrDefault(cur, BigInteger.ZERO).max(BigInteger.ZERO);
        TextView totalLabel = style.text("全队总计", LedgerStyle.LABEL, style.muted);
        TextView totalAmt = style.text(style.styledMoney(Money.format(totalVal, cur), 0.80f, 0.68f), 18, style.title);
        totalAmt.setFontFeatureSettings("tnum");
        totalAmt.setTypeface(totalAmt.getTypeface(), Typeface.BOLD);
        totalAmt.setGravity(Gravity.END);
        LinearLayout totalRow = style.fittingRow(totalLabel, totalAmt);
        totalRow.setPadding(0, dp(6), 0, dp(6));
        content.addView(totalRow, fullMargin());

        for (int i = 0; i < model.balances.size(); i++) {
            LedgerReview.Balance balance = model.balances.get(i);
            BigInteger val = balance.amounts.getOrDefault(cur, BigInteger.ZERO).max(BigInteger.ZERO);
            TextView name = style.text(balance.name, LedgerStyle.LABEL, style.ink);
            TextView amt = style.text(style.styledMoney(Money.format(val, cur), 0.84f, 0.72f), LedgerStyle.LABEL, style.title);
            amt.setFontFeatureSettings("tnum");
            amt.setTypeface(LedgerStyle.MEDIUM);
            amt.setGravity(Gravity.END);
            LinearLayout row = style.fittingRow(name, amt);
            row.setPadding(0, dp(5), 0, dp(5));
            content.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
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
            text(card, "目前已结清", EMPTY_STATE_TEXT_SIZE, style.muted);
            return;
        }
        for (int i = 0; i < model.settlement.size(); i++) {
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

    /** Reuse the same four choices in the summary and the searchable list. */
    private final class RecordFilters extends android.widget.HorizontalScrollView {
        private final TextView[] buttons = new TextView[KEYS.length];
        private final SelectionTrack track = style.choiceTrack();

        RecordFilters(java.util.function.Consumer<String> choose) {
            super(ReviewPanel.this.getContext());
            setHorizontalScrollBarEnabled(false);
            setFillViewport(true);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setPadding(0, dp(4), 0, dp(4));
            // Keep the outer pill intact at either end of a scrolled row.
            android.graphics.drawable.Drawable pill = track.getBackground();
            track.setBackground(null);
            setBackground(new android.graphics.drawable.InsetDrawable(pill, 0, dp(4), 0, dp(4)));
            setClipToOutline(true);
            addView(track, new LayoutParams(-2, -2));
            for (int i = 0; i < KEYS.length; i++) {
                String key = KEYS[i];
                TextView button = style.text(LABELS[i], LedgerStyle.CAPTION, style.muted);
                button.setGravity(Gravity.CENTER);
                button.setTypeface(LedgerStyle.MEDIUM);
                button.setSingleLine();
                button.setMinHeight(dp(44));
                button.setMinWidth(dp(52));
                button.setPadding(dp(12), dp(4), dp(12), dp(4));
                button.setFocusable(true);
                button.setBackground(style.ripple(null, LedgerStyle.PILL_RADIUS));
                LedgerStyle.pressFeedback(button);
                button.setOnClickListener(v -> {
                    LedgerStyle.hapticTick(v);
                    choose.accept(key);
                });
                track.addView(button, new LinearLayout.LayoutParams(-2, -2, 1));
                buttons[i] = button;
            }
        }

        String select(String key) {
            int index = -1;
            for (int i = 0; i < buttons.length; i++) {
                boolean active = KEYS[i].equals(key);
                if (active) index = i;
                buttons[i].setTextColor(active ? style.primary : style.muted);
                buttons[i].setSelected(active);
            }
            track.select(index);
            if (index < 0) return "";
            TextView chosen = buttons[index];
            post(() -> {
                int offset = (chosen.getLeft() + chosen.getRight() - getWidth()) / 2;
                if (ValueAnimator.areAnimatorsEnabled()) smoothScrollTo(offset, 0);
                else scrollTo(offset, 0);
            });
            return LABELS[index];
        }
    }

    private void selectFilter(String key) {
        boolean all = "all".equals(key);
        String label = filters.select(key);
        filtered.clear();
        for (LedgerReview.Row record : model.records) if (all || key.equals(record.filter)) filtered.add(record);
        preview.removeAllViews();
        count.setText(all ? filtered.size() + " 笔" : filtered.size() + " / " + model.records.size() + " 笔");
        if (filtered.isEmpty()) {
            if (all && model.records.isEmpty()) {
                preview.addView(style.emptyState(R.drawable.ic_ledger_receipt, "还没有记录",
                        null, "去记一笔", actions::openQuickEntry), fullMargin());
            } else {
                preview.addView(style.emptyState(R.drawable.ic_ledger_book,
                        "暂无" + label, null, null, null), fullMargin());
            }
        } else {
            int end = Math.min(PREVIEW_SIZE, filtered.size());
            for (int i = 0; i < end; i++) {
                RecordCard card = new RecordCard(false);
                preview.addView(card, new LinearLayout.LayoutParams(-1, -2));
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
        private final TextView more;
        private final Button exportButton, cancel, delete;
        private final BaseAdapter adapter;
        private final List<LedgerReview.Row> visibleRecords = new ArrayList<>();
        private final RecordFilters overlayFilters;
        private final Set<String> selected = new LinkedHashSet<>();
        private String overlayFilter = "all";
        private boolean selecting;
        private AlertDialog confirmation;

        RecordsOverlay(Runnable close, Runnable export) {
            super(ReviewPanel.this.getContext());
            setOrientation(VERTICAL);
            setBackground(style.pageBackdrop());
            int inset = style.contentInset(style.windowWidth(), LedgerStyle.PAGE_INSET, LedgerStyle.PAGE_MAX_WIDTH);
            setPadding(inset, dp(LedgerStyle.ITEM_GAP), inset, 0);
            setClickable(true);
            if (android.os.Build.VERSION.SDK_INT >= 28) setAccessibilityPaneTitle("全部旅行记录");

            LinearLayout toolbar = style.topBar("全部旅行记录", () -> {
                if (!cancelSelection()) close.run();
            });
            toolbar.setPadding(0, 0, 0, dp(6));
            title = (TextView) toolbar.getChildAt(1);
            title.setAutoSizeTextTypeUniformWithConfiguration(14, 19, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            title.setMaxLines(2);
            more = style.icon(R.drawable.ic_ledger_more, "更多操作", null);
            more.setOnClickListener(view -> style.showChoices(view, Collections.singletonList("批量删除"), -1, ignored -> {
                selecting = true;
                updateToolbar();
                adapterChanged();
            }));
            exportButton = recordAction("导出", LedgerStyle.Action.QUIET, export);
            cancel = recordAction("取消", LedgerStyle.Action.QUIET, this::cancelSelection);
            delete = recordAction("删除", LedgerStyle.Action.QUIET, this::confirmSelection);
            toolbar.addView(exportButton);
            toolbar.addView(more);
            toolbar.addView(cancel);
            toolbar.addView(delete);
            addView(toolbar, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout metaRow = new LinearLayout(getContext());
            metaRow.setGravity(Gravity.CENTER_VERTICAL);

            totalCount = style.text(model.records.size() + " 笔", 12, style.muted);
            totalCount.setPaddingRelative(dp(8), dp(3), dp(4), dp(3));
            syncPill = style.text("", 12, style.muted);
            syncPill.setTypeface(LedgerStyle.MEDIUM);
            syncPill.setIncludeFontPadding(false);
            syncPill.setPadding(dp(10), dp(4), dp(10), dp(4));
            syncPill.setMinHeight(dp(44));
            syncPill.setGravity(Gravity.CENTER);
            syncPill.setSingleLine(true);
            syncPill.setFocusable(true);
            syncPill.setContentDescription("查看同步详情");
            syncPill.setVisibility(GONE);
            syncPill.setOnClickListener(v -> {
                LedgerStyle.hapticTick(v);
                actions.showConnectionDetails();
            });
            if (lastTrip != null && lastSyncState != null) updateSync(lastTrip, lastSyncState);

            LinearLayout searchRow = new LinearLayout(getContext());
            searchRow.setOrientation(HORIZONTAL);
            searchRow.setGravity(Gravity.CENTER_VERTICAL);
            searchRow.setBackground(style.glass(LedgerStyle.PILL_RADIUS));
            searchRow.setPadding(dp(12), dp(2), dp(6), dp(2));
            searchInput = new EditText(getContext());
            searchInput.setSingleLine(true);
            searchInput.setHint("搜索备注、成员或金额");
            searchInput.setTextColor(style.ink);
            searchInput.setHintTextColor(style.muted);
            searchInput.setTextSize(LedgerStyle.LABEL);
            searchInput.setBackground(null);
            searchInput.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_ledger_search, 0, 0, 0);
            searchInput.setCompoundDrawablePadding(dp(7));
            searchInput.setMinHeight(dp(44));
            searchInput.setPadding(0, dp(4), dp(4), dp(4));
            searchRow.addView(searchInput, new LinearLayout.LayoutParams(0, -2, 1));
            clearSearch = style.text("×", 18, style.muted);
            clearSearch.setGravity(Gravity.CENTER);
            clearSearch.setContentDescription("清空搜索");
            clearSearch.setBackground(style.ripple(null, LedgerStyle.CONTROL_RADIUS));
            clearSearch.setVisibility(GONE);
            searchRow.addView(clearSearch, new LinearLayout.LayoutParams(dp(44), dp(44)));
            LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, -2);
            addView(searchRow, searchParams);

            overlayFilters = new RecordFilters(key -> {
                overlayFilter = key;
                applyOverlayFilter();
            });
            LinearLayout.LayoutParams filterParams = new LinearLayout.LayoutParams(-1, -2);
            filterParams.topMargin = dp(6);
            filterParams.bottomMargin = dp(2);
            metaRow.addView(overlayFilters, new LinearLayout.LayoutParams(0, -2, 1));
            metaRow.addView(syncPill, new LinearLayout.LayoutParams(-2, -2));
            addView(metaRow, filterParams);
            addView(totalCount, new LinearLayout.LayoutParams(-1, -2));

            list = new ListView(getContext());
            list.setSelector(new ColorDrawable(Color.TRANSPARENT));
            list.setBackground(style.glass(LedgerStyle.CARD_RADIUS));
            list.setClipToOutline(true);
            list.setPadding(dp(12), 0, dp(12), 0);
            list.setDivider(null);
            list.setVerticalScrollBarEnabled(false);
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
            overlayFilters.select(overlayFilter);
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
            boolean syncing = state.phase == SyncEngine.Phase.SYNCING;
            boolean pending = !syncing && state.pending > 0;
            String label = syncing ? "同步中" : pending ? "待确认 " + state.pending :
                    !state.links.isEmpty() ? "附近队友" : state.searching ? "搜索中" : "";
            syncPill.setText(label);
            syncPill.setContentDescription(label + "，查看同步详情");
            android.graphics.drawable.Drawable dot = style.rounded(pending ? style.pendingDot : style.muted, 0, 4);
            dot.setBounds(0, 0, dp(5), dp(5));
            syncPill.setCompoundDrawablesRelative(dot, null, null, null);
            syncPill.setCompoundDrawablePadding(dp(5));
            syncPill.setBackground(style.ripple(null, LedgerStyle.PILL_RADIUS));
            syncPill.setVisibility(label.isEmpty() ? GONE : VISIBLE);
        }

        private void updateToolbar() {
            title.setText(selecting ? "已选 " + selected.size() + " 笔" : "全部旅行记录");
            more.setVisibility(editable && !selecting && !model.records.isEmpty() ? VISIBLE : GONE);
            exportButton.setVisibility(selecting ? GONE : VISIBLE);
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
        RecordCard card = (RecordCard) item;
        card.statusDot.setVisibility(attention ? VISIBLE : INVISIBLE);
        card.statusDot.setContentDescription(record.event.conflicted() ? "待核对" : "待同步");
        item.setContentDescription(record.label + (record.event.conflicted() ? "，有并发修改" : "") +
                (pending ? "，待同步" : ""));
    }

    /** Keep ordinary rows in two columns. Move wide values below the metadata before either can clip. */
    private final class RecordCard extends LinearLayout {
        private final android.graphics.Paint linePaint = new android.graphics.Paint();
        final View statusDot;
        final TextView type, time, details, money, note, receiptStatus;
        final LinearLayout receipt, left, right;
        final ImageView thumbnail;

        RecordCard(boolean compact) {
            super(ReviewPanel.this.getContext());
            linePaint.setColor(style.divider);
            setBaselineAligned(false);
            setGravity(Gravity.CENTER_VERTICAL);
            int gap = dp(compact ? 10 : 13);
            setPadding(0, gap, 0, gap);
            left = column();
            type = style.text("", compact ? 14 : 15, style.ink);
            type.setTypeface(LedgerStyle.MEDIUM);
            details = style.text("", compact ? 12 : 13, style.muted);
            details.setPadding(0, dp(2), 0, 0);
            note = style.text("", compact ? 12 : 13, style.ink);
            note.setMaxLines(2);
            note.setEllipsize(TextUtils.TruncateAt.END);
            time = style.text("", 11, style.muted);
            time.setPadding(0, dp(3), 0, 0);
            left.addView(type);
            left.addView(details);
            left.addView(note);
            left.addView(time);
            left.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            addView(left, new LinearLayout.LayoutParams(0, -2, 1));

            right = column();
            right.setGravity(Gravity.END);
            LinearLayout line = new LinearLayout(getContext());
            line.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            money = style.text("", compact ? 17 : 19, style.title);
            money.setGravity(Gravity.END);
            money.setTypeface(LedgerStyle.MEDIUM);
            money.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            line.addView(money, new LinearLayout.LayoutParams(0, -2, 1));
            statusDot = new View(getContext());
            statusDot.setId(R.id.ledger_pending_dot);
            statusDot.setBackground(style.rounded(style.pendingDot, 0, 4));
            statusDot.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams dotSize = new LinearLayout.LayoutParams(dp(5), dp(5));
            dotSize.setMarginStart(dp(6));
            line.addView(statusDot, dotSize);
            right.addView(line, new LinearLayout.LayoutParams(-1, -2));
            receipt = column();
            receipt.setGravity(Gravity.CENTER);
            receipt.setMinimumHeight(dp(44));
            receipt.setMinimumWidth(dp(44));
            LedgerStyle.pressFeedback(receipt);
            LinearLayout.LayoutParams receiptSize = new LinearLayout.LayoutParams(-2, -2);
            receiptSize.setMarginEnd(dp(6));
            right.addView(receipt, receiptSize);
            thumbnail = new ImageView(getContext());
            thumbnail.setBackground(style.rounded(style.stroke, 0, 8));
            thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbnail.setClipToOutline(true);
            thumbnail.setForeground(style.rounded(Color.TRANSPARENT, style.stroke, 8));
            receipt.addView(thumbnail, new LinearLayout.LayoutParams(dp(34), dp(34)));
            receiptStatus = style.text("待同步", 11, style.muted);
            receiptStatus.setGravity(Gravity.CENTER);
            receipt.addView(receiptStatus, new LinearLayout.LayoutParams(-2, -2));
            addView(right, new LinearLayout.LayoutParams(-2, -2));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            LedgerStyle.pressFeedback(this);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int desired = Math.max(dp(64), LedgerStyle.textWidth(money) + dp(14));
            int minCopy = Math.min(dp(160), Math.max(dp(108), LedgerStyle.textWidth(time) + dp(8)));
            boolean stacked = width < minCopy + desired;
            setOrientation(stacked ? VERTICAL : HORIZONTAL);
            LinearLayout.LayoutParams description = (LinearLayout.LayoutParams) left.getLayoutParams();
            description.width = stacked ? -1 : 0;
            description.weight = stacked ? 0 : 1;
            description.setMarginEnd(stacked ? 0 : dp(6));
            LinearLayout.LayoutParams amount = (LinearLayout.LayoutParams) right.getLayoutParams();
            amount.width = stacked ? -1 : desired;
            amount.topMargin = stacked ? dp(3) : 0;
            super.onMeasure(widthSpec, heightSpec);
        }

        @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
            super.dispatchDraw(canvas);
            canvas.drawRect(0, getHeight() - 1, getWidth(), getHeight(), linePaint);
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
        ExpenseCategory category = ExpenseCategory.explicit(record.note);
        card.type.setText(record.type + (category == ExpenseCategory.OTHER ? "" : " · " + category.label));
        card.time.setText(record.time);
        String amount = record.amount.replace(" + ", "\n+ ");
        if (!record.received.isEmpty()) amount += "\n→ " + record.received;
        card.money.setText(style.styledMoney(amount.replace(' ', '\u00a0'), .84f, .7f));
        String details = record.people;
        if (!record.split.isEmpty()) details += "\n分摊 " + record.split;
        if (record.event.conflicted()) details += "\n有并发修改 · 点开核对";
        card.details.setText(details);
        card.details.setVisibility(details.isEmpty() ? GONE : VISIBLE);
        String note = ExpenseCategory.details(record.note);
        card.note.setText(note);
        card.note.setVisibility(note.isEmpty() ? GONE : VISIBLE);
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
        card.setOnClickListener(canEdit ? view -> actions.edit(record) : null);
        card.setClickable(canEdit);
        card.setFocusable(canEdit);
        card.setForeground(canEdit ? style.ripple(null, RECORD_RADIUS) : null);
        styleRecord(card, record);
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
