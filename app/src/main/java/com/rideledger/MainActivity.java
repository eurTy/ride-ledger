package com.rideledger;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MainActivity extends LedgerActivity {
    private static final int QUICK = 0, REVIEW = 1, TRIPS = 2;
    private LedgerStyle style;
    private LedgerStore store;
    private LedgerActions ledgerActions;
    private final ExecutorService reviewReader = Executors.newSingleThreadExecutor();
    private Future<?> reviewLoad;
    private long reviewGeneration;
    private long tripsGeneration;
    private boolean reviewDirty;
    private FrameLayout reviewContent;
    private FrameLayout snackbarHost;
    private View undoBanner;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable dismissUndo;
    private View recordsOverlay;
    private LedgerBackupCoordinator backupCoordinator;
    private boolean deletingRecords;
    private ReviewPanel reviewPanel;
    private SyncDetailsDialog syncDetails;
    private TeamTransportAdapter teamTransport;
    private final Set<String> shownSyncPeers = new HashSet<>();
    private Map<String, String> renderedSeatNames = Collections.emptyMap();
    private boolean started, awaitingEnrollment;
    private SharedPreferences uiPrefs;
    private CurrencyHistory currencyHistory;
    private NoteHistory noteHistory;
    private TripReports tripReports;
    private String restoredReportTripId;
    private LedgerForms forms;
    private ReceiptUi receipts;
    private QuickEntryPanel quickEntry;
    private QuickEntryDrafts quickDrafts;
    private final QuickEntryDrafts.Listener quickWriteListener = this::onQuickWriteFinished;
    private String currentTripId;
    private String recordFilter = "all";
    private TextView syncBadge;
    private int screen = TRIPS;
    private TextView syncView;
    private int previousTab = -1;
    private View bottomBarView;
    private LedgerKeyboard ledgerKeyboard;
    private static final int REQUEST_TEAM = 74;
    private static final int REQUEST_STARTUP_PERMISSIONS = 75;
    private static final int REQUEST_BACKGROUND_BLUETOOTH = 76;
    private static final String BACKGROUND_BLUETOOTH_PROMPTED = "background_bluetooth_prompted";
    private boolean startupPermissionsInFlight;
    static final String STARTUP_PERMISSIONS_REQUESTED = "startup_permissions_requested";

    @Override public void onCreate(Bundle state) {
        setTheme(R.style.LedgerTheme);
        super.onCreate(state);
        TourTabLaunch.install(this, state);
        style = new LedgerStyle(this);
        syncDetails = new SyncDetailsDialog(this, style);
        store = LedgerStore.application(this);
        ledgerActions = new LedgerActions(store);
        Object retained = getLastNonConfigurationInstance();
        quickDrafts = retained instanceof QuickEntryDrafts ? (QuickEntryDrafts) retained : new QuickEntryDrafts(state);
        quickDrafts.listen(quickWriteListener);
        receipts = new ReceiptUi(this, store, ledgerActions, quickDrafts, trip -> afterSave(trip, false), this::error);
        teamTransport = new TeamTransportAdapter(this, store, new PeerSync.Listener() {
            @Override public void changed(int count) { onSyncChanged(count); }
            @Override public void receiptsChanged() {
                if (reviewContent != null && currentTripId != null) refreshReview(currentTripId);
            }
            @Override public void synced(String tripId, String peer, boolean exchanged) {
                if (!started || !tripId.equals(currentTripId)) return;
                boolean first = shownSyncPeers.add(tripId + "/" + peer);
                if (first || exchanged) toast("账目同步成功");
            }
        });
        uiPrefs = getSharedPreferences("ui", MODE_PRIVATE);
        currencyHistory = new CurrencyHistory(uiPrefs, store);
        noteHistory = new NoteHistory(uiPrefs);
        forms = new LedgerForms(this, ledgerActions, currencyHistory, noteHistory, receipts, reviewReader,
                trip -> afterSave(trip, false), this::error);
        tripReports = new TripReports(this, store, reviewReader, forms);
        backupCoordinator = new LedgerBackupCoordinator(this, style, store, this::selectTrip, this::toast, this::error);
        startupPermissionsInFlight = state != null && state.getBoolean("startupPermissionsInFlight");
        backupCoordinator.restoreState(state);
        restoredReportTripId = state == null ? null : state.getString("reportTripId");
        currentTripId = uiPrefs.getString("last_trip", null);
        if (currentTripId == null || store.getTrip(currentTripId) == null) {
            List<LedgerStore.Trip> trips = store.trips();
            currentTripId = trips.isEmpty() ? null : trips.get(0).id;
        }
        screen = currentTripId == null ? TRIPS : state == null ? QUICK : state.getInt("screen", QUICK);
        if (state != null) recordFilter = state.getString("recordFilter", "all");
        render();
        if (state != null) LedgerStyle.appear(findViewById(android.R.id.content));
    }

    @Override public void onStart() {
        super.onStart();
        SyncBackground.beginMainSession(this);
        SyncBackground.foregroundEntered(this);
        started = true;
        tripReports.start();
        startSelectedSync();
        updateSync();
        if (reviewContent != null && currentTripId != null) refreshReview(currentTripId);
        if (restoredReportTripId != null) {
            tripReports.show(restoredReportTripId);
            restoredReportTripId = null;
        }
    }
    @Override public void onStop() {
        started = false;
        dismissUndoBanner();
        tripReports.stop();
        rememberQuickEntry();
        cancelReviewLoad();
        forms.dismissCurrencyMenu();
        syncDetails.dismiss();
        teamTransport.stop();
        SyncBackground.foregroundLeft(this);
        super.onStop();
    }

    @Override protected void onDestroy() {
        dismissUndoBanner();
        cancelReviewLoad();
        quickDrafts.unlisten(quickWriteListener);
        tripReports.close();
        forms.close();
        receipts.close();
        reviewReader.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        teamTransport.permissionsChanged();
        if (startupPermissionsInFlight) return;
        if (!hasTeamTrip()) return;
        if (uiPrefs.getBoolean(STARTUP_PERMISSIONS_REQUESTED, false)) {
            requestBackgroundBluetoothOnce();
            return;
        }

        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29) {
            for (String permission : TeamBle.permissions()) {
                if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) missing.add(permission);
            }
        }
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            missing.add(Manifest.permission.POST_NOTIFICATIONS);

        uiPrefs.edit().putBoolean(STARTUP_PERMISSIONS_REQUESTED, true).apply();
        if (missing.isEmpty()) {
            requestBackgroundBluetoothOnce();
        } else {
            startupPermissionsInFlight = true;
            requestPermissions(missing.toArray(new String[0]), REQUEST_STARTUP_PERMISSIONS);
        }
    }

    private boolean hasTeamTrip() {
        for (LedgerStore.Trip trip : store.trips()) {
            if (trip.people() > 1) return true;
        }
        return false;
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (receipts.permissionResult(request)) return;
        if (request == REQUEST_STARTUP_PERMISSIONS) {
            startupPermissionsInFlight = false;
            teamTransport.permissionsChanged();
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("startupPermissionsInFlight", startupPermissionsInFlight);
        backupCoordinator.saveState(state);
        state.putString("reportTripId", tripReports.openTripId());
        state.putInt("screen", screen);
        state.putString("recordFilter", recordFilter);
        rememberQuickEntry();
        quickDrafts.saveState(state);
        receipts.saveState(state);
    }

    @Override public Object onRetainNonConfigurationInstance() { return quickDrafts; }

    private void requestBackgroundBluetoothOnce() {
        if (Build.VERSION.SDK_INT < 29 || Build.VERSION.SDK_INT > 30 ||
                uiPrefs.getBoolean(BACKGROUND_BLUETOOTH_PROMPTED, false)) return;
        if (!TeamBle.hasPermissions(this) || TeamBle.canScan(this, true)) return;
        uiPrefs.edit().putBoolean(BACKGROUND_BLUETOOTH_PROMPTED, true).apply();
        if (Build.VERSION.SDK_INT == 29) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, REQUEST_BACKGROUND_BLUETOOTH);
        } else {
            AlertDialog prompt = new AlertDialog.Builder(this).setTitle("后台蓝牙同步")
                    .setMessage("如需在后台自动发现附近队友，请在系统权限中将位置设为「始终允许」。")
                    .setNegativeButton("跳过", null)
                    .setPositiveButton("去授权", (dialog, which) -> openBluetoothSettings())
                    .show();
            style.alertActions(prompt, LedgerStyle.Action.OUTLINE);
        }
    }

    @Override public void onBackPressed() {
        if (ledgerKeyboard != null && ledgerKeyboard.dismiss()) return;
        if (recordsOverlay != null) {
            if (!reviewPanel.cancelRecordSelection()) closeRecords();
            return;
        }
        if (currentTripId != null && screen != QUICK) {
            screen = QUICK;
            render();
            teamTransport.recordsChanged();
        }
        else super.onBackPressed();
    }

    private void onSyncChanged(int count) {
        LedgerStore.Trip trip = currentTripId == null ? null : store.getTrip(currentTripId);
        boolean rosterChanged = trip != null && !trip.seatNames.equals(renderedSeatNames);
        if ((awaitingEnrollment && trip != null && store.teamReady(trip)) || (screen == TRIPS && rosterChanged)) {
            render();
        } else {
            if (quickEntry != null && rosterChanged) {
                quickEntry.updateRoster(trip);
                renderedSeatNames = trip.seatNames;
            }
            if (reviewContent != null && trip != null && (count > 0 || rosterChanged)) refreshReview(trip.id);
            if (reviewPanel != null) reviewPanel.confirmThrough(teamTransport.syncState().confirmedThrough);
            updateSync();
        }
    }

    private void updateSync() {
        if ((syncView == null && syncBadge == null && !syncDetails.isShowing()) || currentTripId == null) return;
        LedgerStore.Trip trip = store.getTrip(currentTripId);
        if (trip == null || trip.team == null) return;
        if (!store.teamReady(trip)) {
            String denied = teamTransport.error();
            if (syncView != null) syncView.setText(denied.isEmpty() ? "请打开登记进度继续首次登记。" : denied);
        } else {
            SyncEngine.Status state = teamTransport.syncState();
            if (syncBadge != null) {
                boolean pending = state.pending > 0;
                if (screen == TRIPS) {
                    syncBadge.setVisibility(pending ? View.VISIBLE : View.GONE);
                    syncBadge.setText(String.valueOf(state.pending));
                } else {
                    syncBadge.setForeground(null);
                    int dotColor;
                    String label;
                    android.graphics.drawable.Drawable pillBg;
                    int textColor;
                    if (state.phase == SyncEngine.Phase.SYNCING) {
                        dotColor = style.primary;
                        label = "同步中";
                        pillBg = style.glass(LedgerStyle.PILL_RADIUS);
                        textColor = style.title;
                    } else if (pending) {
                        dotColor = style.pendingDot;
                        label = "待同步 " + state.pending;
                        pillBg = style.rounded(getColor(R.color.ledger_pending_pill),
                                getColor(R.color.ledger_pending_stroke), LedgerStyle.PILL_RADIUS);
                        textColor = style.pendingDot;
                    } else if (!state.links.isEmpty()) {
                        dotColor = getColor(R.color.ledger_sync_ok);
                        label = shortPeerName(trip.nameOf(state.links.get(0).member));
                        pillBg = style.glass(LedgerStyle.PILL_RADIUS);
                        textColor = style.title;
                    } else if (state.searching) {
                        dotColor = style.muted;
                        label = "搜索中";
                        pillBg = style.glass(LedgerStyle.PILL_RADIUS);
                        textColor = style.muted;
                    } else {
                        dotColor = style.muted;
                        label = "本机已保存";
                        pillBg = style.glass(LedgerStyle.PILL_RADIUS);
                        textColor = style.muted;
                    }
                    android.graphics.drawable.GradientDrawable dot = style.rounded(dotColor, 0, 4);
                    dot.setBounds(0, 0, dp(6), dp(6));
                    syncBadge.setCompoundDrawablesRelative(dot, null, null, null);
                    syncBadge.setCompoundDrawablePadding(dp(6));
                    syncBadge.setText(label);
                    syncBadge.setTextColor(textColor);
                    int vInset = dp(6);
                    syncBadge.setBackground(new android.graphics.drawable.InsetDrawable(
                            style.ripple(pillBg, LedgerStyle.PILL_RADIUS), 0, vInset, 0, vInset));
                    syncBadge.setPaddingRelative(dp(11), dp(8), dp(11), dp(8));
                }
                syncBadge.setContentDescription(state.label());
            }
            if (reviewPanel != null) {
                reviewPanel.updateSync(trip, state, SyncEngine.lastCheckedAt(this, trip));
            } else if (syncView != null) {
                syncView.setText(state.label());
            }
            if (syncDetails.isShowing()) updateSyncDetails(trip, state);
        }
    }

    private static String shortPeerName(String name) {
        if (name == null) return "";
        if (name.codePointCount(0, name.length()) <= 6) return name;
        return name.substring(0, name.offsetByCodePoints(0, 6)) + "…";
    }

    private void updateSyncDetails(LedgerStore.Trip trip, SyncEngine.Status state) {
        List<SyncEngine.PeerDetail> peers = Collections.emptyList();
        try { peers = teamTransport.syncDetails(trip); }
        catch (org.json.JSONException | RuntimeException error) { SyncLog.write(this, SyncLog.Event.QUEUE_READ, error); }
        syncDetails.update(peers, state.searching, reviewPanel == null ? 0 : reviewPanel.pendingReceipts());
    }

    private void render() {
        LedgerStore.Trip trip = currentTripId == null ? null : store.getTrip(currentTripId);
        renderedSeatNames = trip == null ? Collections.emptyMap() : trip.seatNames;
        if (trip == null) { currentTripId = null; screen = TRIPS; renderTrips(); }
        else if (screen == TRIPS) renderTrips();
        else if (screen == REVIEW) renderReview(trip);
        else renderQuick(trip);
    }

    private LinearLayout page() {
        return page(new ScrollView(this));
    }

    private LinearLayout page(ScrollView scroll) {
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setClipToPadding(false);
        body.setClipChildren(false);
        int inset = dp(LedgerStyle.PAGE_INSET);
        body.setPadding(inset, inset, inset, dp(24));
        scroll.addView(body);
        displayPage(scroll);
        return body;
    }

    private void displayPage(View content) {
        tripsGeneration++;
        dismissUndoBanner();
        cancelReviewLoad();
        syncDetails.dismiss();
        tripReports.invalidatePendingReport();
        reviewContent = null;
        rememberQuickEntry();
        quickEntry = null;
        recordsOverlay = null;
        reviewPanel = null;
        syncView = null;
        syncBadge = null;
        bottomBarView = null;
        ledgerKeyboard = null;
        awaitingEnrollment = false;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(style.pageBackdrop());
        root.setClipChildren(false);
        root.setFocusableInTouchMode(true);
        root.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        snackbarHost = new FrameLayout(this);
        snackbarHost.addView(content, new FrameLayout.LayoutParams(-1, -1));
        root.addView(snackbarHost, new LinearLayout.LayoutParams(-1, 0, 1));
        if (previousTab >= 0 && ValueAnimator.areAnimatorsEnabled()) {
            snackbarHost.setAlpha(0f);
            snackbarHost.setTranslationY(dp(6));
            snackbarHost.animate().alpha(1f).translationY(0f).setDuration(140)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        if (currentTripId != null) {
            bottomBarView = bottomBar();
            root.addView(bottomBarView);
        }
        previousTab = -1;
        if (currentTripId != null && screen == QUICK) {
            ledgerKeyboard = new LedgerKeyboard(this, style, root, visible -> {
                if (bottomBarView != null) bottomBarView.setVisibility(visible ? View.GONE : View.VISIBLE);
            });
            root.addView(ledgerKeyboard, new LinearLayout.LayoutParams(-1, -2));
        }
        FormInput.fitActivityWindow(getWindow(), root);
        setContentView(root);
    }

    private void rememberQuickEntry() {
        if (quickEntry != null) quickEntry.rememberDraft();
    }

    private LinearLayout bottomBar() {
        SelectionTrack bar = new SelectionTrack(this, style.rounded(style.selected, style.stroke, LedgerStyle.PILL_RADIUS));
        style.panel(bar, LedgerStyle.PILL_RADIUS);
        int pad = dp(4);
        bar.setPadding(pad, pad, pad, pad);
        int inset = style.contentInset(style.windowWidth(), 20, 412);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.setMargins(inset, dp(6), inset, dp(10));
        bar.setLayoutParams(size);
        bar.setElevation(dp(7));
        navItem(bar, "记账", QUICK, R.drawable.ic_ledger_receipt);
        navItem(bar, "复盘", REVIEW, R.drawable.ic_ledger_book);
        navItem(bar, "旅行", TRIPS, R.drawable.ic_ledger_trip);
        if (previousTab >= 0) bar.select(previousTab);
        bar.select(screen);
        return bar;
    }

    private void navItem(LinearLayout bar, String title, int target, int iconRes) {
        boolean selected = screen == target;
        int tint = selected ? style.primary : style.muted;
        TextView item = style.text(title, 12, tint);
        item.setGravity(Gravity.CENTER);
        item.setSingleLine(true);
        item.setEllipsize(TextUtils.TruncateAt.END);
        item.setTypeface(LedgerStyle.MEDIUM);
        item.setSelected(selected);
        item.setMinimumHeight(dp(LedgerStyle.CONTROL_HEIGHT));
        item.setPadding(dp(4), dp(4), dp(4), dp(4));
        android.graphics.drawable.Drawable icon = getDrawable(iconRes);
        if (icon != null) {
            icon = icon.mutate();
            int size = dp(20);
            icon.setBounds(0, 0, size, size);
            icon.setTint(tint);
            item.setCompoundDrawablesRelative(null, icon, null, null);
            item.setCompoundDrawablePadding(dp(2));
        }
        item.setBackground(style.ripple(null, LedgerStyle.PILL_RADIUS));
        LedgerStyle.pressFeedback(item);
        item.setOnClickListener(v -> {
            if (target != screen) {
                LedgerStyle.hapticTick(v);
                previousTab = screen;
            }
            boolean enteringLedger = target == QUICK && screen != QUICK;
            screen = target;
            render();
            if (enteringLedger) teamTransport.recordsChanged();
        });
        item.setFocusable(true);
        bar.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void selectTrip(LedgerStore.Trip trip) {
        currentTripId = trip.id;
        recordFilter = "all";
        uiPrefs.edit().putString("last_trip", trip.id).apply();
        screen = QUICK;
        render();
        startSelectedSync();
        teamTransport.recordsChanged();
        updateSync();
    }

    private void startSelectedSync() {
        if (started && Build.VERSION.SDK_INT >= 29) {
            LedgerStore.Trip trip = currentTripId == null ? null : store.getTrip(currentTripId);
            teamTransport.select(trip);
            NearbySyncService.select(this, trip);
        }
    }

    private void openTeam(String mode, String tripId) {
        teamTransport.stop();
        startActivityForResult(new Intent(this, TeamSetupActivity.class)
                .putExtra(TeamSetupActivity.MODE, mode).putExtra(TeamSetupActivity.TRIP, tripId), REQUEST_TEAM);
    }

    private void renderTrips() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int inset = style.contentInset(style.windowWidth(), LedgerStyle.PAGE_INSET, LedgerStyle.PAGE_MAX_WIDTH);
        body.setPadding(0, 0, 0, dp(currentTripId == null ? 8 : 0));
        body.setClipChildren(false);
        displayPage(body);
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        TextView appearance = style.icon(R.drawable.ic_ledger_theme, "切换主题", null);
        appearance.setOnClickListener(v -> chooseAppearance(style, v));
        actions.addView(appearance, new LinearLayout.LayoutParams(dp(48), dp(48)));
        Button create = style.button("＋ 新建", LedgerStyle.Action.QUIET, () -> openTeam(TeamSetupActivity.CREATE, null));
        create.setContentDescription("新建小队旅行");
        create.setTextSize(15);
        create.setPadding(dp(10), 0, dp(4), 0);
        create.setEnabled(Build.VERSION.SDK_INT >= 29);
        actions.addView(create, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout header = style.tripTitleRow("我的旅行", actions);
        TextView title = (TextView) header.getChildAt(0);
        title.setAutoSizeTextTypeUniformWithConfiguration(16, 26, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        title.setMaxLines(1);
        header.setPadding(inset, header.getPaddingTop(), inset, header.getPaddingBottom() - dp(4));
        body.addView(header, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout area = new LinearLayout(this);
        area.setOrientation(LinearLayout.VERTICAL);
        body.addView(area, new LinearLayout.LayoutParams(-1, 0, 1));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.VERTICAL);
        cards.setPadding(inset, dp(4), inset, dp(12));
        cards.setClipToPadding(false);
        cards.setClipChildren(false);
        scroll.addView(cards);
        area.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        List<LedgerStore.Trip> trips = store.trips();
        if (Build.VERSION.SDK_INT < 29) text(cards, "创建和加入小队需要 Android 10 或以上", LedgerStyle.LABEL, style.muted);
        if (trips.isEmpty()) {
            LinearLayout empty = style.emptyState(R.drawable.ic_ledger_trip, "暂无旅行", null, null, null);
            empty.setGravity(Gravity.CENTER);
            cards.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        boolean compactTripList = !trips.isEmpty() && trips.size() <= 2
                && getResources().getConfiguration().screenHeightDp >= 700
                && getResources().getConfiguration().fontScale <= 1.15f;
        area.removeView(scroll);
        area.addView(scroll, new LinearLayout.LayoutParams(-1, compactTripList ? -2 : 0, compactTripList ? 0 : 1));
        List<TextView> tripStatBadges = new ArrayList<>(trips.size());
        for (LedgerStore.Trip trip : trips) tripStatBadges.add(addTripCard(cards, trip));
        if (!trips.isEmpty()) loadTripCardStats(trips, tripStatBadges);

        // Keep tools pinned above the dock. In a very short window let just the tools overflow
        // within their own area, so a full-height tool group can never displace the trip list.
        ScrollView toolHost = new ScrollView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                if (MeasureSpec.getMode(heightSpec) == MeasureSpec.AT_MOST) {
                    int height = MeasureSpec.getSize(heightSpec);
                    int firstHeight = dp(112);
                    if (cards.getChildCount() > 0 && !trips.isEmpty()) {
                        View first = cards.getChildAt(0);
                        int width = Math.max(1, MeasureSpec.getSize(widthSpec) - 2 * inset);
                        first.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                        firstHeight = first.getMeasuredHeight() + cards.getPaddingTop() + dp(4);
                    }
                    int reserved = Math.min(firstHeight, height * 2 / 5);
                    heightSpec = MeasureSpec.makeMeasureSpec(height - reserved, MeasureSpec.AT_MOST);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        toolHost.setVerticalScrollBarEnabled(false);
        TripToolbar tools = new TripToolbar(this, style, inset);
        toolHost.addView(tools);
        LinearLayout.LayoutParams docked = new LinearLayout.LayoutParams(-1, -2);
        docked.topMargin = dp(getResources().getConfiguration().screenHeightDp < 690 ? 6 : compactTripList ? 10 : 16);
        area.addView(toolHost, docked);
        LedgerStore.Trip current = currentTripId == null ? null : store.getTrip(currentTripId);
        LinearLayout storage = tools.group("备份与管理");
        tools.action(storage, R.drawable.ic_ledger_import, "导入账本备份", null, backupCoordinator::chooseImportBackup);
        if (current != null && current.team != null && current.people() > 1 && store.teamReady(current) &&
                current.team.issuer.equals(PeerIdentity.deviceId(this))) {
            tools.action(storage, R.drawable.ic_ledger_seats, "管理席位", null, () -> manageSeats(current));
        }
        long photoBytes = current == null ? 0L : store.receipts.localPhotoBytes(current.id);
        if (photoBytes > 0) {
            tools.action(storage, R.drawable.ic_ledger_bin, "清理小票缓存", style.text(formatBytes(photoBytes), 13, style.muted),
                    () -> confirmClearReceiptCache(current, photoBytes));
        }
        if (Build.VERSION.SDK_INT >= 29) {
            LinearLayout team = tools.group("同行与同步");
            tools.action(team, R.drawable.ic_ledger_join, "加入小队旅行", null, () -> openTeam(TeamSetupActivity.JOIN, null));
            if (current != null && current.team != null && current.people() > 1 && store.teamReady(current)) {
                syncBadge = style.text("", 13, style.muted);
                syncBadge.setTypeface(LedgerStyle.MEDIUM);
                syncBadge.setPadding(dp(4), 0, dp(4), 0);
                syncBadge.setVisibility(View.GONE);
                tools.action(team, R.drawable.ic_ledger_invite, "邀请同伴", syncBadge,
                        () -> openTeam(TeamSetupActivity.INVITE, current.id));
                updateSync();
            } else if (current != null && current.team != null && !store.teamReady(current)) {
                tools.action(team, R.drawable.ic_ledger_seats, "查看登记进度", null,
                        () -> openTeam(TeamSetupActivity.JOIN, current.id));
            }
        }
    }

    private void manageSeats(LedgerStore.Trip trip) {
        try {
            JSONArray seats = store.teamSeats(trip.id);
            List<Integer> occupiedSlots = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            for (int i = 0; i < seats.length(); i++) {
                JSONObject seat = seats.getJSONObject(i);
                int slot = seat.optInt("seat", -1);
                if (slot <= 0) continue;
                String member = seat.optString("member");
                String label = trip.nameOf(member) + "（席位 " + (slot + 1) + "）";
                occupiedSlots.add(slot);
                labels.add(label);
            }
            if (occupiedSlots.isEmpty()) {
                toast("暂无已登记的队友席位");
                return;
            }
            AlertDialog picker = new AlertDialog.Builder(this).setTitle("释放队友席位（换机重绑）")
                    .setItems(labels.toArray(new String[0]), (dialog, index) -> confirmReleaseSeat(trip, occupiedSlots.get(index), labels.get(index)))
                    .setNegativeButton("关闭", null).show();
            style.alertActions(picker, LedgerStyle.Action.OUTLINE);
        } catch (JSONException failure) {
            error(failure);
        }
    }

    private void confirmReleaseSeat(LedgerStore.Trip trip, int seatIndex, String label) {
        AlertDialog confirm = new AlertDialog.Builder(this).setTitle("释放 " + label + "？")
                .setMessage("释放后原设备将退出同步，队友可使用新手机重新扫码或加入并接管该席位，已有账目会保留。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认释放", (d, w) -> {
                    if (store.releaseSeat(trip, seatIndex)) {
                        toast("已释放席位，可重新邀请加入");
                        render();
                    }
                }).show();
        style.alertActions(confirm, LedgerStyle.Action.DANGER);
    }

    private void confirmClearReceiptCache(LedgerStore.Trip trip, long bytes) {
        AlertDialog confirm = new AlertDialog.Builder(this).setTitle("清理本机小票图片缓存？")
                .setMessage("将释放 " + formatBytes(bytes) + " 本地空间，所有文字账目流水与结算均完整保留。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认清理", (d, w) -> {
                    int cleared = store.receipts.clearLocalPhotos(trip.id);
                    toast(cleared > 0 ? "已清理 " + cleared + " 张本地小票图片" : "没有可清理的缓存");
                    render();
                }).show();
        style.alertActions(confirm, LedgerStyle.Action.DANGER);
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private void loadTripCardStats(List<LedgerStore.Trip> trips, List<TextView> badges) {
        long generation = tripsGeneration;
        reviewReader.submit(() -> {
            List<String> summaries = new ArrayList<>(trips.size());
            for (LedgerStore.Trip trip : trips) {
                try {
                    LedgerStore.Summary summary = store.summary(trip.id);
                    LedgerReview review = new LedgerReview(trip, summary);
                    if (review.records.isEmpty()) {
                        summaries.add("暂无记录");
                    } else {
                        int currencies = Math.max(summary.spent.size(), review.cashTotal.size());
                        String text = review.records.size() + " 笔记录"
                                + (currencies > 0 ? " · " + currencies + " 币种" : "")
                                + (review.settlement.isEmpty() ? " · 已结清" : " · " + review.settlement.size() + " 笔待结算");
                        summaries.add(text);
                    }
                } catch (RuntimeException ignored) {
                    summaries.add("");
                }
            }
            runOnUiThread(() -> {
                if (generation != tripsGeneration || isDestroyed()) return;
                for (int i = 0; i < badges.size() && i < summaries.size(); i++) {
                    String text = summaries.get(i);
                    TextView badge = badges.get(i);
                    if (text.isEmpty()) badge.setVisibility(View.GONE);
                    else {
                        badge.setText(text);
                        badge.setVisibility(View.VISIBLE);
                    }
                }
            });
        });
    }

    private TextView addTripCard(LinearLayout body, LedgerStore.Trip trip) {
        boolean current = trip.id.equals(currentTripId);
        boolean wide = style.windowWidth() >= dp(470 + 2 * LedgerStyle.PAGE_INSET);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        style.panel(card, LedgerStyle.CARD_RADIUS, current);
        boolean compact = getResources().getConfiguration().screenHeightDp < 690;
        int vertical = dp(compact ? 6 : wide ? 16 : 10);
        card.setPaddingRelative(dp(wide ? 25 : 18), vertical, dp(wide ? 15 : 9), vertical);
        card.setForeground(style.ripple(null, LedgerStyle.CARD_RADIUS));
        card.setFocusable(true);
        card.setOnClickListener(view -> selectTrip(trip));
        LedgerStyle.pressFeedback(card);
        LinearLayout.LayoutParams margin = new LinearLayout.LayoutParams(-1, -2);
        if (body.getChildCount() > 0) margin.topMargin = dp(LedgerStyle.SECTION_GAP);
        body.addView(card, margin);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setBaselineAligned(false);
        LinearLayout titleGroup = new LinearLayout(this);
        titleGroup.setOrientation(LinearLayout.HORIZONTAL);
        titleGroup.setGravity(Gravity.CENTER_VERTICAL);
        titleGroup.setBaselineAligned(false);
        if (current) {
            View dot = new View(this);
            dot.setBackground(style.rounded(getColor(R.color.ledger_sync_ok), 0, 4));
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(7), dp(7));
            dotParams.setMarginEnd(dp(8));
            titleGroup.addView(dot, dotParams);
        }
        TextView title = style.heading(trip.name, wide ? 25 : 20);
        title.setIncludeFontPadding(false);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        if (current) {
            int cardMax = Math.min(dp(LedgerStyle.PAGE_MAX_WIDTH), style.windowWidth() - dp(2 * LedgerStyle.PAGE_INSET));
            title.setMaxWidth(Math.max(dp(120), cardMax - dp(130)));
        }
        titleGroup.addView(title, new LinearLayout.LayoutParams(-2, -2));
        if (current) {
            TextView mark = style.text(" · 当前", wide ? 14 : 13, style.muted);
            mark.setTypeface(LedgerStyle.MEDIUM);
            mark.setIncludeFontPadding(false);
            mark.setSingleLine(true);
            titleGroup.addView(mark, new LinearLayout.LayoutParams(-2, -2));
        }
        LinearLayout.LayoutParams groupParams = new LinearLayout.LayoutParams(0, -2, 1);
        groupParams.setMarginEnd(dp(8));
        line.addView(titleGroup, groupParams);
        TextView more = style.icon(R.drawable.ic_ledger_more, "更多操作，" + trip.name, null);
        more.setOnClickListener(v -> style.showChoices(v, Collections.singletonList("删除旅行"), -1,
                ignored -> confirmDeleteTrip(trip)));
        line.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
        card.addView(line, new LinearLayout.LayoutParams(-1, -2));
        List<String> names = new ArrayList<>();
        for (int i = 0; i < trip.people(); i++) {
            String member = trip.member(i);
            if (trip.team != null && trip.team.openSeats && !trip.seatNames.containsKey(member) &&
                    !member.equals(trip.localPerson)) continue;
            names.add(trip.nameOf(member) + (member.equals(trip.localPerson) ? "（我）" : ""));
        }
        String teamSize = trip.people() + "人小队";
        String roster = String.join("、", names);
        String members = teamSize + (roster.isEmpty() ? "" : " · " + roster);
        TextView detail = style.text(members, wide ? 16 : 14, style.muted);
        detail.setIncludeFontPadding(false);
        android.graphics.drawable.Drawable people = getDrawable(R.drawable.ic_ledger_seats).mutate();
        people.setTint(style.muted);
        int glyph = dp(wide ? 21 : 18);
        people.setBounds(0, 0, glyph, glyph);
        detail.setCompoundDrawablesRelative(people, null, null, null);
        detail.setCompoundDrawablePadding(dp(6));
        detail.setMaxLines(2);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        detail.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        detail.setContentDescription(members);
        detail.setPaddingRelative(0, dp(2), dp(7), dp(4));
        card.addView(detail, new LinearLayout.LayoutParams(-1, -2));

        TextView statsBadge = style.text("0 笔记录", wide ? 13 : 12, style.muted);
        statsBadge.setTypeface(LedgerStyle.MEDIUM);
        statsBadge.setIncludeFontPadding(false);
        statsBadge.setSingleLine(true);
        statsBadge.setEllipsize(TextUtils.TruncateAt.END);
        statsBadge.setPadding(0, dp(2), 0, dp(2));
        statsBadge.setVisibility(View.INVISIBLE);

        Button report = style.button("查看报告", LedgerStyle.Action.OUTLINE, () -> tripReports.show(trip.id));
        report.setTextSize(wide ? 16 : LedgerStyle.LABEL);
        style.floatingAction(report);
        android.graphics.drawable.Drawable arrow = getDrawable(R.drawable.ic_ledger_next).mutate();
        arrow.setTint(style.muted);
        int arrowSize = dp(wide ? 18 : 16);
        arrow.setBounds(0, 0, arrowSize, arrowSize);
        report.setCompoundDrawablesRelative(null, null, arrow, null);
        report.setCompoundDrawablePadding(dp(6));
        FrameLayout statsHost = new FrameLayout(this);
        FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL);
        statsHost.addView(statsBadge, badgeParams);
        LinearLayout lower = style.fittingRow(statsHost, report);
        lower.setClipChildren(false);
        lower.setPaddingRelative(0, dp(wide ? 4 : 2), dp(7), 0);
        card.addView(lower, new LinearLayout.LayoutParams(-1, -2));
        return statsBadge;
    }

    private void openBluetoothSettings() {
        Intent settings = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null));
        try {
            startActivity(settings);
        } catch (android.content.ActivityNotFoundException ignored) {
            toast("请在系统设置中打开旅行账本的应用权限。");
        }
    }

    private void confirmDeleteTrip(LedgerStore.Trip trip) {
        AlertDialog confirmation = new AlertDialog.Builder(this).setTitle("删除旅行？")
                .setMessage("将从这台手机删除“" + trip.name + "”和它的全部本地记录。此操作无法撤销；同伴设备上的副本仍可在重新加入后同步。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除旅行", (dialog, which) -> {
                    if (!store.deleteTrip(trip.id)) return;
                    quickDrafts.clearForm(trip.id);
                    receipts.clearDraft(trip.id, receipts.draft(trip.id));
                    SharedPreferences.Editor prefs = uiPrefs.edit()
                            .remove("payer:" + trip.id).remove("mode:" + trip.id)
                            .remove("share:" + trip.id);
                    currencyHistory.clear(prefs, trip.id);
                    noteHistory.clear(prefs, trip.id);
                    if (trip.id.equals(currentTripId)) {
                        List<LedgerStore.Trip> remaining = store.trips();
                        currentTripId = remaining.isEmpty() ? null : remaining.get(0).id;
                        if (currentTripId == null) prefs.remove("last_trip");
                        else prefs.putString("last_trip", currentTripId);
                        screen = TRIPS;
                    }
                    prefs.apply();
                    recordFilter = "all";
                    render();
                    startSelectedSync();
                    updateSync();
                    toast("旅行及本机记录已删除");
                }).show();
        style.alertActions(confirmation, LedgerStyle.Action.DANGER);
    }

    private void renderQuick(LedgerStore.Trip trip) {
        ScrollView scroll = new ScrollView(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = MeasureSpec.getSize(widthSpec);
                int inset = style.contentInset(width, LedgerStyle.PAGE_INSET, LedgerStyle.FORM_MAX_WIDTH);
                View body = getChildAt(0);
                if (body != null && body.getPaddingStart() != inset)
                    body.setPaddingRelative(inset, body.getPaddingTop(), inset, body.getPaddingBottom());
                QuickEntryPanel panel = quickEntry;
                if (panel != null && panel.getParent() == body) {
                    boolean keyboardOpen = FormInput.keyboardVisible(this)
                            || (ledgerKeyboard != null && ledgerKeyboard.getVisibility() == View.VISIBLE);
                    panel.fitViewport(width - 2 * inset, MeasureSpec.getSize(heightSpec), keyboardOpen);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        LinearLayout body = page(scroll);
        int inset = dp(LedgerStyle.PAGE_INSET);
        body.setPadding(inset, 0, inset, dp(LedgerStyle.CONTROL_GAP));
        if (trip.team != null && trip.people() > 1 && store.teamReady(trip)) {
            syncBadge = style.text("", 12, style.muted);
            syncBadge.setTypeface(LedgerStyle.MEDIUM);
            syncBadge.setGravity(Gravity.CENTER_VERTICAL);
            syncBadge.setIncludeFontPadding(false);
            syncBadge.setSingleLine(true);
            syncBadge.setMaxLines(1);
            syncBadge.setEllipsize(TextUtils.TruncateAt.END);
            syncBadge.setMaxWidth(Math.max(dp(96), (style.windowWidth() - 2 * inset) / 2));
            syncBadge.setPaddingRelative(dp(11), dp(8), dp(11), dp(8));
            syncBadge.setMinWidth(dp(44));
            syncBadge.setMinHeight(dp(44));
            syncBadge.setFocusable(true);
            LedgerStyle.pressFeedback(syncBadge);
            syncBadge.setOnClickListener(v -> {
                syncDetails.show();
                updateSync();
            });
            updateSync();
        }
        body.addView(style.tripTitleRow(trip.name, syncBadge), new LinearLayout.LayoutParams(-1, -2));
        if (!store.teamReady(trip)) {
            waitingForTeam(body);
            return;
        }

        quickEntry = new QuickEntryPanel(this, trip, uiPrefs, currencyHistory, noteHistory, ledgerActions, forms, receipts, quickDrafts,
                () -> store.getTrip(trip.id), this::error);
        body.addView(quickEntry, new LinearLayout.LayoutParams(-1, -2));
    }

    private void waitingForTeam(LinearLayout body) {
        awaitingEnrollment = true;
        syncView = text(body, "等待首次登记", LedgerStyle.BODY, style.muted);
        body.addView(button("查看登记进度", () -> openTeam(TeamSetupActivity.JOIN, currentTripId)), fullMargin());
        updateSync();
    }

    private void renderReview(LedgerStore.Trip trip) {
        int inset = style.contentInset(style.windowWidth(), LedgerStyle.PAGE_INSET, LedgerStyle.FORM_MAX_WIDTH);
        if (!store.teamReady(trip)) {
            LinearLayout body = page();
            body.setPadding(inset, 0, inset, body.getPaddingBottom());
            body.addView(style.tripTitleRow(trip.name, null), new LinearLayout.LayoutParams(-1, -2));
            waitingForTeam(body);
            return;
        }
        FrameLayout content = new FrameLayout(this);
        displayPage(content);
        reviewContent = content;
        LinearLayout loading = new LinearLayout(this);
        loading.setOrientation(LinearLayout.VERTICAL);
        loading.setPadding(inset, 0, inset, 0);
        reviewContent.addView(loading, new FrameLayout.LayoutParams(-1, -2));
        loading.addView(style.tripTitleRow(trip.name, null), new LinearLayout.LayoutParams(-1, -2));
        text(loading, "正在读取流水…", LedgerStyle.LABEL, style.muted);
        refreshReview(trip.id);
    }

    private void cancelReviewLoad() {
        reviewGeneration++;
        reviewDirty = false;
        if (reviewLoad != null) reviewLoad.cancel(false);
        reviewLoad = null;
    }

    private void refreshReview(String tripId) {
        if (reviewLoad != null) {
            reviewDirty = true;
            return;
        }
        long generation = reviewGeneration;
        reviewLoad = reviewReader.submit(() -> {
            try {
                LedgerStore.Snapshot snapshot = store.snapshotWithReceipts(tripId);
                if (snapshot.trip == null) throw new IllegalStateException("旅行不存在");
                LedgerReview review = new LedgerReview(snapshot.trip, snapshot.totals(), snapshot.receipts);
                long confirmed = SyncEngine.confirmedThrough(this, store, snapshot.trip);
                runOnUiThread(() -> {
                    if (!acceptReview(generation)) return;
                    showReview(snapshot.trip, review, confirmed);
                    refreshIfDirty(tripId);
                });
            } catch (RuntimeException error) {
                SyncLog.write(this, SyncLog.Event.UI_REFRESH, error);
                runOnUiThread(() -> {
                    if (!acceptReview(generation)) return;
                    if (reviewPanel == null) {
                        reviewContent.removeAllViews();
                        reviewContent.addView(button("重试读取流水", () -> refreshReview(tripId)),
                                new FrameLayout.LayoutParams(-1, -2));
                    }
                    refreshIfDirty(tripId);
                });
            }
        });
    }

    private boolean acceptReview(long generation) {
        if (generation != reviewGeneration || reviewContent == null) return false;
        reviewLoad = null;
        return true;
    }

    private void refreshIfDirty(String tripId) {
        if (!reviewDirty) return;
        reviewDirty = false;
        refreshReview(tripId);
    }

    private void showReview(LedgerStore.Trip trip, LedgerReview review, long confirmed) {
        forms.updateSettlement(trip, review);
        ReviewPanel previous = reviewPanel;
        boolean keepAllRecords = recordsOverlay != null;
        if (keepAllRecords) {
            reviewContent.removeView(recordsOverlay);
            recordsOverlay = null;
        }
        View first = reviewPanel == null ? null : reviewPanel.getChildAt(0);
        int position = first == null ? 0 : reviewPanel.getFirstVisiblePosition();
        int offset = first == null ? 0 : first.getTop();
        long latest = Math.max(confirmed, teamTransport.syncState().confirmedThrough);
        reviewPanel = new ReviewPanel(this, trip.name, review, recordFilter, latest, true,
                currencyHistory.quickDefault(trip.id), new ReviewPanel.Actions() {
            @Override public void filter(String key) { recordFilter = key; }
            @Override public void openAll() { openRecords(trip, review); }
            @Override public void reconnect() {
                teamTransport.reconnect();
                updateSync();
            }
            @Override public void showConnectionDetails() {
                syncDetails.show();
                updateSync();
            }
            @Override public void convertSettlement() { forms.showSettlement(trip, review); }
            @Override public void openQuickEntry() {
                previousTab = screen;
                screen = QUICK;
                render();
                teamTransport.recordsChanged();
            }
            @Override public void edit(LedgerReview.Row row) { forms.editRecord(trip, row); }
            @Override public void thumbnail(LedgerReview.Row row, ImageView view) {
                receipts.bindThumbnail(trip.id, row.receipt, view);
            }
            @Override public void openReceipt(LedgerReview.Row row) { receipts.view(trip.id, row.receipt); }
            @Override public void delete(List<String> ids) {
                if (deletingRecords) return;
                deletingRecords = true;
                ledgerActions.submit(() -> ledgerActions.delete(trip, ids), () -> {
                    deletingRecords = false;
                    if (isDestroyed() || !trip.id.equals(currentTripId)) return;
                    if (reviewPanel != null) reviewPanel.cancelRecordSelection();
                    afterSave(trip, false);
                }, failure -> {
                    deletingRecords = false;
                    if (!isDestroyed()) error(failure);
                });
            }
        });
        renderedSeatNames = trip.seatNames;
        if (reviewContent.getChildCount() != 0) reviewContent.removeViewAt(0);
        reviewContent.addView(reviewPanel, 0, new FrameLayout.LayoutParams(-1, -1));
        if (first != null) reviewPanel.setSelectionFromTop(Math.min(position, reviewPanel.getCount() - 1), offset);
        if (keepAllRecords) {
            openRecords(trip, review);
            reviewPanel.restoreRecordsPosition(previous);
        }
        syncView = reviewPanel.syncStatus;
        updateSync();
    }

    private void openRecords(LedgerStore.Trip trip, LedgerReview review) {
        if (reviewContent == null || recordsOverlay != null) return;
        recordsOverlay = reviewPanel.allRecords(this::closeRecords, () -> backupCoordinator.chooseExportFormat(trip, review.hasReceipts));
        reviewPanel.setVisibility(View.INVISIBLE);
        reviewContent.addView(recordsOverlay, new FrameLayout.LayoutParams(-1, -1));
    }

    private void closeRecords() {
        reviewContent.removeView(recordsOverlay);
        recordsOverlay = null;
        reviewPanel.recordsClosed();
        reviewPanel.setVisibility(View.VISIBLE);
    }

    private void afterSave(LedgerStore.Trip trip, boolean resetQuickEntry) {
        if (!trip.id.equals(currentTripId)) return;
        try { teamTransport.recordsChanged(); }
        catch (RuntimeException syncError) { SyncLog.write(this, SyncLog.Event.UI_REFRESH, syncError); }
        try {
            if (reviewContent != null) refreshReview(trip.id);
            else if (resetQuickEntry) render();
        } catch (RuntimeException refreshError) {
            SyncLog.write(this, SyncLog.Event.UI_REFRESH, refreshError);
            toast("账目已保存，界面刷新失败");
        }
    }

    private void onQuickWriteFinished(String tripId, boolean undo, Exception failure) {
        QuickEntryDrafts.LastSaved saved = undo ? null : quickDrafts.consumeLastSaved(tripId);
        if (!tripId.equals(currentTripId)) return;
        boolean showingQuick = screen == QUICK;
        if (failure != null) {
            if (quickEntry != null) quickEntry.setSubmitting(false);
            if (started) error(failure);
            return;
        }
        // Don't capture the submitted values when replacing the form.
        if (showingQuick) quickEntry = null;
        LedgerStore.Trip trip = store.getTrip(tripId);
        if (trip == null) return;
        afterSave(trip, showingQuick);
        if (started) {
            LedgerStyle.hapticConfirm(getWindow().getDecorView());
            if (undo) LedgerStyle.notice(this, "已撤销，内容已恢复到表单", snackbarHost);
            else if (saved != null) showUndoBanner(saved);
            else toast("已记账");
        }
    }

    private void showUndoBanner(QuickEntryDrafts.LastSaved saved) {
        dismissUndoBanner();
        if (snackbarHost == null) return;
        LinearLayout banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        style.feedbackSurface(banner, true);
        // Block taps on the cash shortcuts underneath, keeping the undo button accessible.
        banner.setClickable(true);
        banner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        banner.setElevation(dp(4));

        TextView label = style.text("已记一笔 · " + saved.summary, LedgerStyle.LABEL, style.title);
        label.setTypeface(LedgerStyle.MEDIUM);
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        banner.addView(label, new LinearLayout.LayoutParams(0, -2, 1));

        Button undo = style.button("撤销", LedgerStyle.Action.TINT, () -> {
            LedgerStyle.hapticTick(banner);
            undoQuickEntry(saved);
        });
        undo.setTextSize(LedgerStyle.LABEL);
        undo.setMinHeight(dp(48));
        undo.setMinimumHeight(dp(48));
        LinearLayout.LayoutParams undoSize = new LinearLayout.LayoutParams(-2, -2);
        undoSize.setMarginStart(dp(12));
        banner.addView(undo, undoSize);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        int marginH = style.contentInset(style.windowWidth(), LedgerStyle.PAGE_INSET, LedgerStyle.FORM_MAX_WIDTH);
        params.setMargins(marginH, 0, marginH, dp(8));
        undoBanner = banner;
        snackbarHost.addView(banner, params);
        LedgerStyle.appear(banner, true);
        dismissUndo = this::dismissUndoBanner;
        mainHandler.postDelayed(dismissUndo, 5000);
    }

    private void undoQuickEntry(QuickEntryDrafts.LastSaved saved) {
        LedgerStore.Trip trip = store.getTrip(saved.tripId);
        if (trip == null) { dismissUndoBanner(); return; }
        if (receipts.picking() || !quickDrafts.beginUndo(trip.id)) return;
        dismissUndoBanner();
        if (quickEntry != null) quickEntry.setSubmitting(true);

        String[] stagedPhoto = new String[1];
        ledgerActions.submit(() -> {
            // Keep the recorded expense intact if the receipt cannot be staged for the restored form.
            if (saved.receipt != null) stagedPhoto[0] = receipts.writeDraft(saved.receipt.photo);
            try {
                ledgerActions.delete(trip, Collections.singletonList(saved.eventId));
            } catch (Exception failure) {
                receipts.discardDraft(stagedPhoto[0]);
                throw failure;
            }
        }, () -> {
            if (isDestroyed() && !isChangingConfigurations()) receipts.discardDraft(stagedPhoto[0]);
            else receipts.replaceDraft(trip.id, stagedPhoto[0]);
            quickDrafts.finishUndo(saved, null);
        }, failure -> quickDrafts.finishUndo(saved, failure));
    }

    private void dismissUndoBanner() {
        if (dismissUndo != null) mainHandler.removeCallbacks(dismissUndo);
        dismissUndo = null;
        if (undoBanner != null && snackbarHost != null) snackbarHost.removeView(undoBanner);
        undoBanner = null;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (receipts.activityResult(request, result, data)) return;
        if (backupCoordinator.activityResult(request, result, data)) return;
        if (request != REQUEST_TEAM) return;
        LedgerStore.Trip trip = result == RESULT_OK && data != null ? store.getTrip(data.getStringExtra(TeamSetupActivity.TRIP)) : null;
        if (trip != null) selectTrip(trip);
        else render();
    }

    private TextView text(LinearLayout body, String value, int sp, int color) {
        TextView view = style.text(value, sp, color);
        view.setPadding(0, dp(8), 0, dp(8));
        body.addView(view, fullMargin());
        return view;
    }

    private Button button(String value, Runnable onClick) {
        return style.button(value, LedgerStyle.Action.OUTLINE, onClick);
    }

    private LinearLayout.LayoutParams fullMargin() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(LedgerStyle.ITEM_GAP);
        return params;
    }

    private int dp(int value) { return style.dp(value); }
    private void toast(String value) { LedgerStyle.notice(this, value); }
    private void error(Exception e) {
        LedgerStyle.hapticReject(getWindow().getDecorView());
        toast(e.getMessage() == null ? "操作失败" : e.getMessage());
    }
}
