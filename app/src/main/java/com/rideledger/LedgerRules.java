package com.rideledger;

import com.rideledger.LedgerStore.Event;
import com.rideledger.LedgerStore.Trip;
import org.json.JSONException;
import org.json.JSONObject;

/** Shared validation for locally entered and received ledger operations. */
final class LedgerRules {
    private static final String[] CURRENCY_FIELDS = {"currency", "fromCurrency", "toCurrency"};

    private LedgerRules() { }

    static void normalizeCurrencies(JSONObject data) throws JSONException {
        for (String field : CURRENCY_FIELDS)
            if ("RMB".equalsIgnoreCase(data.optString(field))) data.put(field, "CNY");
    }

    static boolean editable(String kind) {
        return "expense".equals(kind) || "opening".equals(kind) || "topup".equals(kind) ||
                "transfer".equals(kind) || "exchange".equals(kind);
    }

    static boolean validEvent(Trip trip, Event event) {
        try {
            JSONObject d = event.data;
            switch (event.kind) {
                case "opening": case "topup":
                    return trip.indexOf(d.getString("person")) >= 0 && currency(d.getString("currency")) && validAmount(trip, d, "amount");
                case "expense":
                    if (trip.team != null) return validTeamExpense(trip, d);
                    int share = d.getInt("shareA");
                    return !d.has("payments") && person(d.getString("payer")) && currency(d.getString("currency"))
                            && d.getLong("amount") > 0 && share >= 0 && share <= 10000;
                case "transfer":
                    if (trip.team != null) return trip.indexOf(d.getString("from")) >= 0 && trip.indexOf(d.getString("to")) >= 0 &&
                            !d.getString("from").equals(d.getString("to")) && currency(d.getString("currency")) && validAmount(trip, d, "amount");
                    return person(d.getString("from")) && currency(d.getString("currency")) && d.getLong("amount") > 0;
                case "exchange":
                    return trip.indexOf(d.getString("person")) >= 0 && currency(d.getString("fromCurrency"))
                            && currency(d.getString("toCurrency")) && validAmount(trip, d, "fromAmount")
                            && validAmount(trip, d, "toAmount")
                            && (trip.team == null || !d.getString("fromCurrency").equals(d.getString("toCurrency")));
                case "delete":
                    return trip.team == null ? !d.getString("target").isEmpty() : PeerIdentity.valid(d.getString("target"));
                case "edit":
                    String kind = d.getString("kind");
                    String target = d.getString("target");
                    return trip.team != null && editable(kind) && PeerIdentity.valid(target) &&
                            !event.id.equals(target) && exactLong(d, "revision") > 0 && validEditParts(kind, d) &&
                            validEvent(trip, new Event(target, event.tripId, kind, event.at, d.getJSONObject("record")));
                default: return false;
            }
        } catch (Exception ignored) { return false; }
    }

    private static boolean validEditParts(String kind, JSONObject data) throws JSONException {
        if (!data.has("parts")) return true; // Preserve revisions already stored by 0.2.2.
        long parts = exactLong(data, "parts");
        if (parts < 1 || parts > 3 || (!"expense".equals(kind) && parts != LedgerRevisions.FINANCIAL)) return false;
        org.json.JSONArray parents = data.getJSONArray("parents");
        java.util.Set<String> unique = new java.util.HashSet<>();
        for (int i = 0; i < parents.length(); i++) {
            String id = parents.getString(i);
            if (!PeerIdentity.valid(id) || !unique.add(id)) return false;
        }
        return true;
    }

    private static boolean validTeamExpense(Trip trip, JSONObject data) throws JSONException {
        long amount = data.getLong("amount");
        ExpensePayments payments = ExpensePayments.read(data);
        JSONObject shares = data.getJSONObject("shares");
        if (!validAmount(trip, data, "amount") || !currency(data.getString("currency"))) return false;
        String mode = data.optString("mode");
        boolean personal = "personal".equals(mode);
        if (payments.isMultiCurrency()) {
            if ("custom".equals(mode)) return false;
            for (java.util.Map.Entry<String, ExpensePayments.Entry> item : payments.entries().entrySet()) {
                if (trip.indexOf(item.getKey()) < 0) return false;
                if (!currency(item.getValue().currency) || item.getValue().amount <= 0
                        || item.getValue().amount > LedgerStore.MAX_TEAM_AMOUNT) return false;
            }
            java.util.Map<String, Long> byCur = payments.totalsByCurrency();
            if (shares.length() != byCur.size()) return false;
            for (java.util.Map.Entry<String, Long> curEntry : byCur.entrySet()) {
                String cur = curEntry.getKey();
                long curTotal = curEntry.getValue();
                if (!shares.has(cur)) return false;
                JSONObject curShares = shares.getJSONObject(cur);
                if (curShares.length() == 0 || curShares.length() > trip.people()) return false;
                long sum = 0;
                java.util.Iterator<String> keys = curShares.keys();
                while (keys.hasNext()) {
                    String member = keys.next();
                    long share = exactLong(curShares, member);
                    if (trip.indexOf(member) < 0 || share < 0 || share > curTotal - sum) return false;
                    if (personal) {
                        ExpensePayments.Entry paid = payments.entries().get(member);
                        long paidInCur = paid != null && cur.equals(paid.currency) ? paid.amount : 0L;
                        if (share != paidInCur) return false;
                    }
                    sum += share;
                }
                if (sum != curTotal) return false;
            }
            return true;
        }
        if (payments.total != amount || shares.length() == 0 || shares.length() > trip.people()) return false;
        if (personal && shares.length() != payments.amounts().size()) return false;
        for (String member : payments.amounts().keySet())
            if (trip.indexOf(member) < 0) return false;
        long total = 0;
        java.util.Iterator<String> keys = shares.keys();
        while (keys.hasNext()) {
            String member = keys.next();
            long share = exactLong(shares, member);
            if (trip.indexOf(member) < 0 || share < 0 || share > amount - total ||
                    (personal && share != payments.minor(member))) return false;
            total += share;
        }
        return total == amount;
    }

    private static boolean validAmount(Trip trip, JSONObject data, String field) throws JSONException {
        if (trip.team == null) return data.getLong(field) > 0;
        long amount = exactLong(data, field);
        return amount > 0 && amount <= LedgerStore.MAX_TEAM_AMOUNT;
    }

    static long exactLong(JSONObject data, String field) throws JSONException {
        Object value = data.get(field);
        if (value instanceof Integer || value instanceof Long) return ((Number) value).longValue();
        throw new JSONException("金额应为整数最小货币单位");
    }

    private static boolean person(String value) { return "a".equals(value) || "b".equals(value); }
    private static boolean currency(String value) {
        try { return Money.code(value).equals(value); } catch (Exception ignored) { return false; }
    }

}
