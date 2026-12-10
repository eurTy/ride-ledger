package com.rideledger;

import android.content.Context;
import android.graphics.Bitmap;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Exercises production backup serialization, import, SQLite, totals, revisions and receipt restoration. */
final class BackupRoleRegressionChecks {
    private static final String OFFICIAL_MEMBER_BACKUP = """
            {"format":"ride-ledger-backup","version":1,"tripId":"652b90a6-9d4a-41c5-8dab-f17980bce14d","tripName":"QA217BLE","members":{"m1":"LeiQA","m2":"LinQA"},"localMember":"m2","operations":2}
            {"id":"86a962e0-a356-45e5-a24b-42aabc590875","tripId":"652b90a6-9d4a-41c5-8dab-f17980bce14d","kind":"expense","at":1796891342193,"data":{"currency":"CNY","amount":617,"mode":"shared","note":"BtOnlyA217","payer":"m1","shares":{"m1":309,"m2":308}}}
            {"id":"812b1402-629d-4fca-bea5-2a2e6f3a7922","tripId":"652b90a6-9d4a-41c5-8dab-f17980bce14d","kind":"expense","at":1796891381128,"data":{"currency":"CNY","amount":817,"mode":"shared","note":"BtOnlyB217","payer":"m2","shares":{"m1":409,"m2":408}}}
            {"sha256":"033cb0181b484c351dc72873b4ec7f9e4386ea0fea1f7ef58da6ee6642392efe"}
            """;

    static void run(Context context) throws Exception {
        try (Fixture fixture = new Fixture(context)) {
            officialMember(fixture.store);
            fixture.populate();
            for (String member : Arrays.asList("m1", "m2", "m3")) {
                verifyRoundTrip(fixture, member, false);
                verifyRoundTrip(fixture, member, true);
            }
            fiveMembers(fixture.store);
            solo(fixture.store);
            requireIssuerSeatZero(fixture.context, fixture.store);
        }
    }

    private static void officialMember(LedgerStore store) throws Exception {
        LedgerBackup.ParsedBackup backup = LedgerBackup.read(new ByteArrayInputStream(OFFICIAL_MEMBER_BACKUP.getBytes(StandardCharsets.UTF_8)));
        LedgerStore.Trip trip = store.importBackup(backup);
        require(store.teamReady(trip) && "m1".equals(trip.localPerson) && "LinQA".equals(trip.nameOf("m1")),
                "the official teammate backup did not restore its local member into the issuer seat");
        LedgerStore.Summary summary = store.summary(trip.id);
        require(summary.visible.size() == 2 && summary.spent.get("CNY") == 1434L,
                "the actual teammate export changed its records or total");
        LedgerStore.Event first = visible(summary, "BtOnlyA217"), second = visible(summary, "BtOnlyB217");
        require(first.at == 1796891342193L && "m2".equals(first.data.getString("payer")) &&
                        first.data.getJSONObject("shares").getLong("m1") == 308 &&
                        second.at == 1796891381128L && "m1".equals(second.data.getString("payer")),
                "the official teammate restore changed the original people, rounding shares or times");
    }

    private static void verifyRoundTrip(Fixture fixture, String localMember, boolean archive) throws Exception {
        LedgerStore store = fixture.store;
        LedgerStore.Snapshot source = store.snapshotWithReceipts(fixture.trip.id);
        LedgerStore.Trip exportTrip = new LedgerStore.Trip(source.trip.id, source.trip.name, "", "", source.trip.secret,
                localMember, source.trip.team);
        LedgerStore.Snapshot exported = new LedgerStore.Snapshot(exportTrip, source.events, source.receipts);
        byte[] originalJournal = write(exported, store, false);
        byte[] bytes = write(exported, store, archive);
        LedgerBackup.ParsedBackup parsed = read(bytes, archive);
        LedgerStore.Trip restored = store.importBackup(parsed);
        require(!restored.id.equals(fixture.trip.id) && !restored.secret.equals(fixture.trip.secret) && store.teamReady(restored),
                "the restored trip inherited the old trip's identity or lacks a valid local seat");
        require(restored.localPerson.equals("m1") && restored.nameOf("m1").equals(source.trip.nameOf(localMember)),
                "restoration assigned the user to a different person");
        LedgerStore.Summary before = source.totals(), after = store.summary(restored.id);
        require(before.spent.equals(after.spent) && before.visible.size() == after.visible.size(),
                "restore changed the expense totals or resurrected deleted records");
        for (int i = 0; i < source.trip.people(); i++) {
            String original = source.trip.member(i), imported = memberNamed(restored, source.trip.nameOf(original));
            require(before.teamCash.get(original).equals(after.teamCash.get(imported)) &&
                            before.teamNet.get(original).equals(after.teamNet.get(imported)),
                    "restore reassigned cash, repayment, payment or split amounts to another person");
        }
        Map<Long, LedgerStore.Event> importedByTime = byTime(store.events(restored.id));
        Map<String, LedgerStore.Event> originalById = new HashMap<>();
        for (LedgerStore.Event event : source.events) originalById.put(event.id, event);
        require(importedByTime.size() == source.events.size(), "the raw journal lost an operation");
        for (LedgerStore.Event original : source.events) {
            LedgerStore.Event imported = importedByTime.get(original.at);
            require(imported != null && imported.kind.equals(original.kind) && !imported.id.equals(original.id),
                    "an operation lost its kind or original time, or reused an old event ID");
            if (original.data.has("target")) {
                LedgerStore.Event target = originalById.get(original.data.getString("target"));
                require(imported.data.getString("target").equals(importedByTime.get(target.at).id),
                        "an edit or deletion points at the old event ID");
            }
            JSONArray parents = original.data.optJSONArray("parents");
            if (parents != null) {
                JSONArray importedParents = imported.data.getJSONArray("parents");
                require(importedParents.length() == parents.length(), "revision parents were omitted");
                for (int i = 0; i < parents.length(); i++) {
                    LedgerStore.Event parent = originalById.get(parents.getString(i));
                    require(importedParents.getString(i).equals(importedByTime.get(parent.at).id),
                            "a superseded revision became a conflict because its parent ID was not remapped");
                }
            }
        }
        LedgerStore.Event edited = visible(after, "final revision");
        require(!edited.conflicted() && "m1 m2 CNY".equals(visible(after, "m1 m2 CNY").data.getString("note")),
                "restore created a revision conflict or rewrote ordinary note text");
        String lin = memberNamed(restored, "LinQA"), lei = memberNamed(restored, "LeiQA");
        LedgerStore.Event numeric = visible(after, "numeric payments");
        require(numeric.data.getJSONObject("payments").getLong(lin) == 700 &&
                        numeric.data.getJSONObject("payments").getLong(lei) == 300,
                "numeric payment member keys were not remapped");
        LedgerStore.Event multi = visible(after, "nested edited");
        require(multi.data.getJSONObject("payments").getJSONObject(lin).getString("currency").equals("USD") &&
                        multi.data.getJSONObject("shares").getJSONObject("CNY").getLong(lin) == 467 &&
                        multi.data.getJSONObject("shares").getJSONObject("USD").getLong(lei) == 100,
                "an edited multi-currency payment or nested split changed person or currency");
        if (archive) {
            LedgerStore.Event receiptEvent = importedByTime.get(fixture.photoEvent.at);
            LedgerReceipts.Entry photo = store.receipts.get(restored.id, receiptEvent.id);
            require(photo != null && photo.available && photo.digest.equals(fixture.photo.digest) &&
                            Arrays.equals(fixture.photo.photo, store.receipts.bytes(restored.id, photo, false)),
                    "the receipt was lost or attached to a different event");
            LedgerReceipts.Entry removal = store.receipts.get(restored.id, numeric.id);
            require(removal != null && removal.digest.isEmpty() && removal.version == 2,
                    "the receipt removal/version was lost");
            require(store.receipts.list(restored.id).size() == source.receipts.size(),
                    "a deleted expense's receipt was resurrected");
        } else require(store.receipts.list(restored.id).isEmpty(), "plain backups acquired a photo");
        require(Arrays.equals(originalJournal, write(new LedgerStore.Snapshot(exportTrip, store.events(fixture.trip.id)), store, false)),
                "import modified the original source journal");
        // The same parsed backup can be imported again and must produce another independent trip.
        LedgerStore.Trip repeated = store.importBackup(parsed);
        require(!repeated.id.equals(restored.id) && store.summary(repeated.id).spent.equals(after.spent),
                "a repeat import merged into an existing trip or changed money");
    }

    private static void fiveMembers(LedgerStore store) throws Exception {
        LedgerStore.Trip source = store.createTeam("five seats", Arrays.asList("A", "B", "C", "D", "E"));
        new LedgerActions(store).expense(source, "m5", "JPY", "101", false, "fifth member");
        LedgerStore.Snapshot journal = store.snapshot(source.id);
        LedgerStore.Trip exporting = new LedgerStore.Trip(source.id, source.name, "", "", source.secret, "m5", source.team);
        LedgerStore.Trip imported = store.importBackup(read(write(new LedgerStore.Snapshot(exporting, journal.events), store, false), false));
        require(imported.people() == 5 && imported.nameOf(imported.localPerson).equals("E") && store.teamReady(imported),
                "the last of five members could not restore their identity");
        require(store.summary(imported.id).visible.get(0).data.getString("payer").equals(imported.localPerson),
                "the fifth member's payment was reassigned");
        require(store.summary(imported.id).teamNet.get(imported.localPerson).get("JPY") == 81L,
                "moving the fifth member to the issuer seat reassigned the original rounding remainder");
    }

    private static void solo(LedgerStore store) throws Exception {
        LedgerStore.Trip source = store.createTeam("solo", Collections.singletonList("SoloQA"));
        new LedgerActions(store).expense(source, "m1", "CNY", "5.21", true, "solo");
        LedgerStore.Trip restored = store.importBackup(read(write(store.snapshot(source.id), store, false), false));
        require(restored.people() == 1 && store.teamReady(restored) && store.summary(restored.id).spent.get("CNY") == 521L,
                "the solo/organizer backup path regressed");
    }

    private static void requireIssuerSeatZero(Context context, LedgerStore store) throws Exception {
        Team.Identity identity = Team.Identity.load(context);
        LedgerStore.Trip trip = store.createTeam("seat constraint", Arrays.asList("A", "B"));
        boolean rejected = false;
        try { trip.team.grant(identity, identity.deviceId, identity.key, "m2", 1); }
        catch (IllegalArgumentException expected) { rejected = true; }
        require(rejected, "the issuer was allowed to occupy a nonzero seat");
    }

    private static byte[] write(LedgerStore.Snapshot snapshot, LedgerStore store, boolean archive) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (archive) LedgerBackup.writeArchive(bytes, snapshot, store.receipts);
        else LedgerBackup.write(bytes, snapshot);
        return bytes.toByteArray();
    }

    private static LedgerBackup.ParsedBackup read(byte[] bytes, boolean archive) throws Exception {
        ByteArrayInputStream input = new ByteArrayInputStream(bytes);
        return archive ? LedgerBackup.readArchive(input) : LedgerBackup.read(input);
    }

    private static Map<Long, LedgerStore.Event> byTime(List<LedgerStore.Event> events) {
        Map<Long, LedgerStore.Event> result = new HashMap<>();
        for (LedgerStore.Event event : events) result.put(event.at, event);
        return result;
    }

    private static String memberNamed(LedgerStore.Trip trip, String name) {
        for (int i = 0; i < trip.people(); i++) if (name.equals(trip.nameOf(trip.member(i)))) return trip.member(i);
        throw new AssertionError("a named member disappeared");
    }

    private static LedgerStore.Event visible(LedgerStore.Summary summary, String note) {
        return summary.visible.stream().filter(event -> note.equals(event.data.optString("note"))).findFirst().orElseThrow();
    }

    private static JSONObject json(String source) throws Exception { return new JSONObject(source); }
    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }

    private static final class Fixture implements AutoCloseable {
        final PeerProtocolChecks.Ctx context;
        final LedgerStore store;
        final LedgerStore.Trip trip;
        ReceiptImage photo;
        LedgerStore.Event photoEvent;
        int sequence;

        Fixture(Context base) throws Exception {
            context = new PeerProtocolChecks.Ctx(base);
            store = new LedgerStore(context);
            trip = store.createTeam("backup semantics", Arrays.asList("LeiQA", "LinQA", "ThirdQA"));
        }

        LedgerStore.Event add(String kind, JSONObject data) throws Exception {
            LedgerStore.Event event = new LedgerStore.Event(UUID.randomUUID().toString(), trip.id, kind,
                    1700000000000L + sequence++ * 60000L, data);
            require(store.mergeStrict(trip.id, new JSONArray().put(event.json())) == 1, "invalid regression fixture");
            return event;
        }

        void populate() throws Exception {
            add("opening", json("{'person':'m1','currency':'CNY','amount':20000}"));
            add("topup", json("{'person':'m2','currency':'USD','amount':2000}"));
            add("exchange", json("{'person':'m2','fromCurrency':'CNY','fromAmount':3000,'toCurrency':'USD','toAmount':420}"));
            add("transfer", json("{'from':'m2','to':'m1','currency':'USD','amount':123}"));
            photoEvent = add("expense", json("{'currency':'CNY','amount':1137,'mode':'shared','payer':'m2','shares':{'m1':379,'m2':379,'m3':379},'note':'m1 m2 CNY'}"));
            LedgerStore.Event revised = add("expense", json("{'currency':'CNY','amount':1137,'mode':'shared','payer':'m2','shares':{'m1':379,'m2':379,'m3':379},'note':'before revision'}"));
            JSONObject changed = json("{'currency':'CNY','amount':1237,'mode':'custom','payer':'m3','shares':{'m1':400,'m2':500,'m3':337},'note':'first revision'}");
            LedgerStore.Event firstEdit = add("edit", new JSONObject().put("target", revised.id).put("kind", "expense")
                    .put("revision", 1).put("parts", 3).put("parents", new JSONArray()).put("record", changed));
            changed = json("{'currency':'CNY','amount':1337,'mode':'custom','payer':'m2','shares':{'m1':400,'m2':600,'m3':337},'note':'final revision'}");
            add("edit", new JSONObject().put("target", revised.id).put("kind", "expense").put("revision", 2)
                    .put("parts", 3).put("parents", new JSONArray().put(firstEdit.id)).put("record", changed));
            LedgerStore.Event deleted = add("expense", json("{'currency':'JPY','amount':333,'mode':'shared','payer':'m3','shares':{'m1':111,'m2':111,'m3':111},'note':'deleted'}"));
            photo = makePhoto();
            store.receipts.change(trip.id, deleted.id, photo);
            add("delete", new JSONObject().put("target", deleted.id));
            LedgerStore.Event numeric = add("expense", json("{'currency':'CNY','amount':1000,'mode':'custom','payments':{'m1':300,'m2':700},'shares':{'m1':100,'m2':400,'m3':500},'note':'numeric payments'}"));
            JSONObject multi = json("{'currency':'CNY','amount':1400,'mode':'shared','payments':{'m1':{'currency':'CNY','amount':1000},'m2':{'currency':'USD','amount':300},'m3':{'currency':'CNY','amount':400}},'shares':{'CNY':{'m1':467,'m2':467,'m3':466},'USD':{'m1':100,'m2':100,'m3':100}},'note':'nested shared'}");
            LedgerStore.Event nested = add("expense", multi);
            JSONObject nestedEdit = new JSONObject(multi.toString()).put("note", "nested edited");
            add("edit", new JSONObject().put("target", nested.id).put("kind", "expense").put("revision", 1)
                    .put("parts", 2).put("parents", new JSONArray()).put("record", nestedEdit));
            multi = new JSONObject(multi.toString()).put("mode", "personal").put("note", "nested personal")
                    .put("shares", json("{'CNY':{'m1':1000,'m3':400},'USD':{'m2':300}}"));
            add("expense", multi);
            LedgerStore.Event oldCash = add("topup", json("{'person':'m3','currency':'JPY','amount':1000}"));
            add("edit", new JSONObject().put("target", oldCash.id).put("kind", "topup").put("revision", 1)
                    .put("record", json("{'person':'m1','currency':'JPY','amount':1500}")));
            store.receipts.change(trip.id, photoEvent.id, photo);
            store.receipts.change(trip.id, numeric.id, photo);
            store.receipts.change(trip.id, numeric.id, null);
        }

        private static ReceiptImage makePhoto() throws Exception {
            Bitmap bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
            try {
                bitmap.eraseColor(0xff336633);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                require(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bytes), "photo fixture failed");
                return ReceiptImage.fromJpeg(bytes.toByteArray());
            } finally { bitmap.recycle(); }
        }

        @Override public void close() throws Exception {
            store.close();
            KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
            keys.load(null);
            keys.deleteEntry("ride-ledger-team-" + PeerIdentity.deviceId(context));
            context.cleanup();
        }
    }
}
