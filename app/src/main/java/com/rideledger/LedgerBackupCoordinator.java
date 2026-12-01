package com.rideledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;

import java.io.BufferedInputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.function.Consumer;

/** Coordinates log/CSV/backup exports and verified backup imports via SAF document pickers. */
final class LedgerBackupCoordinator {
    static final int REQUEST_EXPORT = 77;
    static final int REQUEST_IMPORT = 78;

    private enum ExportFormat {
        TEXT("旅行日志（文本）", "text/plain", "-旅行日志.txt"),
        CSV("旅行日志（CSV）", "text/csv", "-旅行日志.csv"),
        BACKUP("账本备份", "text/plain", ".rlbackup.txt"),
        ARCHIVE("账本备份（含小票）", "application/zip", ".rlbackup.zip");

        final String label, mime, suffix;

        ExportFormat(String label, String mime, String suffix) {
            this.label = label;
            this.mime = mime;
            this.suffix = suffix;
        }
    }

    private final Activity activity;
    private final LedgerStyle style;
    private final LedgerStore store;
    private final Consumer<LedgerStore.Trip> onImported;
    private final Consumer<String> toast;
    private final Consumer<Exception> showError;
    private String exportTripId;
    private ExportFormat exportFormat = ExportFormat.TEXT;

    LedgerBackupCoordinator(Activity activity, LedgerStyle style, LedgerStore store,
                            Consumer<LedgerStore.Trip> onImported,
                            Consumer<String> toast, Consumer<Exception> showError) {
        this.activity = activity;
        this.style = style;
        this.store = store;
        this.onImported = onImported;
        this.toast = toast;
        this.showError = showError;
    }

    void saveState(Bundle state) {
        state.putString("exportTripId", exportTripId);
        state.putString("exportFormat", exportFormat.name());
    }

    void restoreState(Bundle state) {
        if (state == null) return;
        exportTripId = state.getString("exportTripId");
        exportFormat = ExportFormat.valueOf(state.getString("exportFormat", ExportFormat.TEXT.name()));
    }

    void chooseExportFormat(LedgerStore.Trip trip, boolean hasReceipts) {
        ExportFormat backup = hasReceipts ? ExportFormat.ARCHIVE : ExportFormat.BACKUP;
        ExportFormat[] formats = {ExportFormat.TEXT, ExportFormat.CSV, backup};
        AlertDialog options = new AlertDialog.Builder(activity).setTitle("导出")
                .setItems(new String[]{formats[0].label, formats[1].label, formats[2].label},
                        (dialog, choice) -> chooseExportFile(trip, formats[choice]))
                .setNegativeButton("取消", null).show();
        style.alertActions(options, LedgerStyle.Action.OUTLINE);
    }

    private void chooseExportFile(LedgerStore.Trip trip, ExportFormat format) {
        String name = trip.name.replace('/', '_').replace('\\', '_');
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(format.mime).putExtra(Intent.EXTRA_TITLE, name + format.suffix);
        exportTripId = trip.id;
        exportFormat = format;
        try { activity.startActivityForResult(intent, REQUEST_EXPORT); }
        catch (android.content.ActivityNotFoundException error) {
            exportTripId = null;
            exportFormat = ExportFormat.TEXT;
            toast.accept("系统文件选择器不可用");
        }
    }

    void chooseImportBackup() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "text/plain", "application/octet-stream"});
        try { activity.startActivityForResult(intent, REQUEST_IMPORT); }
        catch (android.content.ActivityNotFoundException error) {
            toast.accept("系统文件选择器不可用");
        }
    }

    boolean activityResult(int request, int result, Intent data) {
        if (request == REQUEST_EXPORT) {
            String tripId = exportTripId;
            ExportFormat format = exportFormat;
            exportTripId = null;
            exportFormat = ExportFormat.TEXT;
            if (tripId != null && result == Activity.RESULT_OK && data != null && data.getData() != null)
                exportRecords(data.getData(), tripId, format);
            return true;
        }
        if (request == REQUEST_IMPORT) {
            if (result == Activity.RESULT_OK && data != null && data.getData() != null)
                importFromUri(data.getData());
            return true;
        }
        return false;
    }

    private void exportRecords(Uri destination, String tripId, ExportFormat selected) {
        new Thread(() -> {
            String status;
            try {
                ExportFormat format = selected;
                if (format == ExportFormat.TEXT) {
                    String name = displayName(destination);
                    if (LedgerBackup.isArchiveName(name)) format = ExportFormat.ARCHIVE;
                    else if (LedgerBackup.isBackupName(name)) format = ExportFormat.BACKUP;
                }
                if (format == ExportFormat.ARCHIVE) {
                    LedgerStore.Snapshot snapshot = store.snapshotWithReceipts(tripId);
                    if (snapshot.trip == null) throw new IOException("旅行不存在");
                    writeReceiptBackup(destination, snapshot);
                    status = snapshot.receipts.stream().anyMatch(entry -> !entry.digest.isEmpty() && !entry.available)
                            ? "已备份，部分图片待同步" : "账本备份已保存";
                } else if (format == ExportFormat.BACKUP) {
                    LedgerStore.Snapshot snapshot = store.snapshot(tripId);
                    if (snapshot.trip == null) throw new IOException("旅行不存在");
                    try (OutputStream stream = activity.getContentResolver().openOutputStream(destination, "wt")) {
                        if (stream == null) throw new IOException("无法打开文件");
                        LedgerBackup.write(stream, snapshot);
                    }
                    status = "账本备份已保存";
                } else {
                    writeVisibleRecords(destination, tripId, format);
                    status = "旅行日志已导出";
                }
            } catch (Exception error) { status = "导出失败，请重试"; }
            String message = status;
            activity.runOnUiThread(() -> { if (!activity.isDestroyed()) toast.accept(message); });
        }, "ledger-export").start();
    }

    private void importFromUri(Uri source) {
        new Thread(() -> {
            try {
                String name = displayName(source);
                LedgerBackup.ParsedBackup parsed;
                try (InputStream raw = activity.getContentResolver().openInputStream(source)) {
                    if (raw == null) throw new IOException("无法读取所选文件");
                    BufferedInputStream buffered = new BufferedInputStream(raw);
                    buffered.mark(4);
                    int b0 = buffered.read(), b1 = buffered.read();
                    buffered.reset();
                    boolean isZip = (b0 == 'P' && b1 == 'K') || LedgerBackup.isArchiveName(name);
                    parsed = isZip ? LedgerBackup.readArchive(buffered) : LedgerBackup.read(buffered);
                }
                LedgerStore.Trip imported = store.importBackup(parsed);
                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed()) return;
                    onImported.accept(imported);
                    toast.accept("已导入旅行「" + imported.name + "」");
                });
            } catch (Exception failure) {
                activity.runOnUiThread(() -> {
                    if (!activity.isDestroyed()) showError.accept(failure);
                });
            }
        }, "ledger-import").start();
    }

    private void writeReceiptBackup(Uri destination, LedgerStore.Snapshot snapshot) throws Exception {
        File archive = File.createTempFile("ledger-backup-", ".zip", activity.getCacheDir());
        try {
            LedgerBackup.writeArchive(new FileOutputStream(archive), snapshot, store.receipts);
            try (OutputStream stream = activity.getContentResolver().openOutputStream(destination, "wt")) {
                if (stream == null) throw new IOException("无法打开文件");
                Files.copy(archive.toPath(), stream);
            }
        } finally { archive.delete(); }
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = activity.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) return cursor.getString(index);
            }
        } catch (RuntimeException ignored) { }
        return uri.getLastPathSegment();
    }

    private void writeVisibleRecords(Uri destination, String tripId, ExportFormat format)
            throws IOException, org.json.JSONException {
        LedgerStore.Snapshot snapshot = store.snapshotWithReceipts(tripId);
        if (snapshot.trip == null) throw new IOException("旅行不存在");
        LedgerReport report = format == ExportFormat.TEXT ? LedgerReport.from(snapshot) : null;
        try (OutputStream stream = activity.getContentResolver().openOutputStream(destination, "wt")) {
            if (stream == null) throw new IOException("无法打开文件");
            try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8))) {
                if (report == null) LedgerCsv.write(writer, snapshot);
                else report.write(writer);
            }
        }
    }
}
