package com.rideledger;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Portable archive of one ledger snapshot, independent of device enrollment. */
final class LedgerBackup {
    private static final int MAX_ARCHIVE_BYTES = 32 * 1024 * 1024;
    private static final int MAX_ENTRY_BYTES = 8 * 1024 * 1024;

    static final class ParsedReceipt {
        final LedgerReceipts.Entry entry;
        final byte[] photo;

        ParsedReceipt(LedgerReceipts.Entry entry, byte[] photo) {
            this.entry = entry;
            this.photo = photo;
        }
    }

    static final class ParsedBackup {
        final String tripId, tripName, localMember;
        final List<String> memberIds, memberNames;
        final List<LedgerStore.Event> events;
        final Map<String, ParsedReceipt> receipts;

        ParsedBackup(String tripId, String tripName, String localMember, List<String> memberIds,
                     List<String> memberNames, List<LedgerStore.Event> events, Map<String, ParsedReceipt> receipts) {
            this.tripId = tripId;
            this.tripName = tripName;
            this.localMember = localMember;
            this.memberIds = Collections.unmodifiableList(memberIds);
            this.memberNames = Collections.unmodifiableList(memberNames);
            this.events = Collections.unmodifiableList(events);
            this.receipts = Collections.unmodifiableMap(receipts);
        }

        ParsedBackup withReceipts(Map<String, ParsedReceipt> attached) {
            return new ParsedBackup(tripId, tripName, localMember, memberIds, memberNames, events, attached);
        }
    }

    private LedgerBackup() { }

    static boolean isBackupName(String displayName) {
        if (displayName == null) return false;
        String name = displayName.toLowerCase(Locale.ROOT);
        return name.endsWith(".rlbackup") || name.endsWith(".rlbackup.txt") || isArchiveName(name);
    }

    static boolean isArchiveName(String displayName) {
        return displayName != null && displayName.toLowerCase(Locale.ROOT).endsWith(".rlbackup.zip");
    }

    static void writeArchive(OutputStream destination, LedgerStore.Snapshot snapshot, LedgerReceipts receipts) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(destination))) {
            zip.putNextEntry(new ZipEntry("ledger.jsonl"));
            write(zip, snapshot);
            zip.closeEntry();
            JSONArray entries = new JSONArray();
            for (LedgerReceipts.Entry entry : snapshot.receipts) {
                JSONObject item = entry.json();
                if (entry.available) {
                    String path = "receipts/" + entry.eventId + ".jpg";
                    byte[] photo = receipts.bytes(snapshot.trip.id, entry, false);
                    if (photo == null) throw new IOException("备份期间小票有变动");
                    zip.putNextEntry(new ZipEntry(path));
                    zip.write(photo);
                    zip.closeEntry();
                    item.put("path", path);
                }
                entries.put(item);
            }
            zip.putNextEntry(new ZipEntry("receipts.json"));
            zip.write(line(new JSONObject().put("format", "ride-ledger-backup").put("version", 2)
                    .put("tripId", snapshot.trip.id).put("receipts", entries)));
            zip.closeEntry();
        }
    }

    static void write(OutputStream destination, LedgerStore.Snapshot snapshot) throws Exception {
        LedgerStore.Trip trip = snapshot.trip;
        if (trip == null) throw new IllegalArgumentException("旅行不存在");
        JSONObject members = new JSONObject();
        for (int i = 0; i < trip.people(); i++) {
            String member = trip.member(i);
            members.put(member, trip.nameOf(member));
        }
        JSONObject header = new JSONObject().put("format", "ride-ledger-backup").put("version", 1)
                .put("tripId", trip.id).put("tripName", trip.name).put("members", members)
                .put("localMember", trip.localPerson).put("operations", snapshot.events.size());
        BufferedOutputStream stream = new BufferedOutputStream(destination);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        writeLine(stream, digest, header);
        // The raw journal contains superseded revisions and tombstones as well as visible records.
        for (LedgerStore.Event operation : snapshot.events) writeLine(stream, digest, operation.json());
        JSONObject footer = new JSONObject().put("sha256", hex(digest.digest()));
        stream.write(line(footer));
        stream.flush();
    }

    static ParsedBackup read(InputStream source) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(source, StandardCharsets.UTF_8));
        List<String> lines = new ArrayList<>();
        String raw;
        while ((raw = reader.readLine()) != null) {
            if (!raw.isEmpty()) lines.add(raw);
        }
        if (lines.size() < 2) throw new IllegalArgumentException("备份文件格式无效");
        JSONObject footer = new JSONObject(lines.get(lines.size() - 1));
        String expectedDigest = footer.optString("sha256");
        if (expectedDigest.isEmpty()) throw new IllegalArgumentException("备份文件缺少校验摘要");

        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (int i = 0; i < lines.size() - 1; i++) {
            digest.update((lines.get(i) + "\n").getBytes(StandardCharsets.UTF_8));
        }
        if (!expectedDigest.equalsIgnoreCase(hex(digest.digest()))) {
            throw new IllegalArgumentException("备份文件校验失败，内容可能已损坏");
        }

        JSONObject header = new JSONObject(lines.get(0));
        if (!"ride-ledger-backup".equals(header.optString("format"))) {
            throw new IllegalArgumentException("不支持的备份文件格式");
        }
        String tripId = header.getString("tripId");
        String tripName = header.getString("tripName").trim();
        String localMember = header.optString("localMember", "m1");
        JSONObject membersJson = header.getJSONObject("members");
        List<String> memberIds = new ArrayList<>();
        List<String> memberNames = new ArrayList<>();
        Iterator<String> keys = membersJson.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            memberIds.add(key);
            memberNames.add(membersJson.getString(key));
        }
        List<LedgerStore.Event> events = new ArrayList<>(Math.max(0, lines.size() - 2));
        for (int i = 1; i < lines.size() - 1; i++) {
            events.add(LedgerStore.Event.from(new JSONObject(lines.get(i))));
        }
        return new ParsedBackup(tripId, tripName, localMember, memberIds, memberNames, events, Collections.emptyMap());
    }

    static ParsedBackup readArchive(InputStream source) throws Exception {
        byte[] ledgerBytes = null;
        byte[] receiptsJsonBytes = null;
        Map<String, byte[]> photos = new LinkedHashMap<>();
        int totalRead = 0;
        try (ZipInputStream zip = new ZipInputStream(source)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = zip.read(chunk)) != -1) {
                    if (buffer.size() + n > MAX_ENTRY_BYTES || totalRead + n > MAX_ARCHIVE_BYTES) {
                        throw new IllegalArgumentException("备份归档体积超出限制");
                    }
                    buffer.write(chunk, 0, n);
                    totalRead += n;
                }
                String name = entry.getName();
                if ("ledger.jsonl".equals(name)) ledgerBytes = buffer.toByteArray();
                else if ("receipts.json".equals(name)) receiptsJsonBytes = buffer.toByteArray();
                else if (name.startsWith("receipts/") && !name.contains("..")) photos.put(name, buffer.toByteArray());
                zip.closeEntry();
            }
        }
        if (ledgerBytes == null) throw new IllegalArgumentException("归档中缺少账本数据 ledger.jsonl");
        ParsedBackup parsed = read(new ByteArrayInputStream(ledgerBytes));
        if (receiptsJsonBytes == null) return parsed;

        JSONObject meta = new JSONObject(new String(receiptsJsonBytes, StandardCharsets.UTF_8));
        if (!"ride-ledger-backup".equals(meta.optString("format"))) {
            throw new IllegalArgumentException("小票清单格式无效");
        }
        JSONArray array = meta.optJSONArray("receipts");
        Map<String, ParsedReceipt> attached = new LinkedHashMap<>();
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                LedgerReceipts.Entry receiptEntry = LedgerReceipts.Entry.parse(item);
                String path = item.optString("path");
                byte[] photo = path.isEmpty() ? null : photos.get(path);
                attached.put(receiptEntry.eventId, new ParsedReceipt(receiptEntry, photo));
            }
        }
        return parsed.withReceipts(attached);
    }

    private static void writeLine(OutputStream output, MessageDigest digest, JSONObject value) throws Exception {
        byte[] bytes = line(value);
        digest.update(bytes);
        output.write(bytes);
    }

    private static byte[] line(JSONObject value) { return (value.toString() + "\n").getBytes(StandardCharsets.UTF_8); }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            result.append(Character.forDigit((value >>> 4) & 15, 16));
            result.append(Character.forDigit(value & 15, 16));
        }
        return result.toString();
    }
}
