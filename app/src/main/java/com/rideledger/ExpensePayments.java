package com.rideledger;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Actual payments for one expense; supports single-currency minor units or per-member multi-currency entries. */
final class ExpensePayments {
    static final class Entry {
        final String currency;
        final long amount;

        Entry(String currency, long amount) {
            this.currency = currency;
            this.amount = amount;
        }
    }

    private final Map<String, Entry> entries;
    private final Map<String, Long> amounts;
    private final Map<String, Long> totalsByCurrency;
    final long total;

    private ExpensePayments(Map<String, Entry> entries, Map<String, Long> amounts,
                            Map<String, Long> totalsByCurrency, long total) {
        this.entries = Collections.unmodifiableMap(entries);
        this.amounts = Collections.unmodifiableMap(amounts);
        this.totalsByCurrency = Collections.unmodifiableMap(totalsByCurrency);
        this.total = total;
    }

    static ExpensePayments read(JSONObject expense) throws JSONException {
        if (expense.has("payments")) {
            if (expense.has("payer")) throw new JSONException("付款记录格式有误");
            JSONObject values = expense.getJSONObject("payments");
            String fallbackCurrency = expense.optString("currency");
            Map<String, Entry> parsed = new LinkedHashMap<>();
            Iterator<String> keys = values.keys();
            while (keys.hasNext()) {
                String member = keys.next();
                Object raw = values.get(member);
                if (raw instanceof JSONObject) {
                    JSONObject obj = (JSONObject) raw;
                    String code = obj.getString("currency");
                    long amount = LedgerRules.exactLong(obj, "amount");
                    if (amount > 0) parsed.put(member, new Entry(code, amount));
                    else if (amount < 0) throw new JSONException("付款金额超出范围");
                } else {
                    long amount = LedgerRules.exactLong(values, member);
                    if (amount > 0) parsed.put(member, new Entry(fallbackCurrency, amount));
                    else if (amount < 0) throw new JSONException("付款金额超出范围");
                }
            }
            ExpensePayments payments = fromEntries(parsed);
            if (!payments.isMultiple() || payments.entries.size() != values.length())
                throw new JSONException("多人付款金额有误");
            return payments;
        }
        long amount = expense.getLong("amount");
        String code = expense.optString("currency");
        Map<String, Entry> single = Collections.singletonMap(expense.getString("payer"), new Entry(code, amount));
        Map<String, Long> singleAmt = Collections.singletonMap(expense.getString("payer"), amount);
        Map<String, Long> singleCur = code.isEmpty() ? Collections.emptyMap() : Collections.singletonMap(code, amount);
        return new ExpensePayments(single, singleAmt, singleCur, amount);
    }

    static ExpensePayments fromAmounts(JSONObject values, String currency) throws JSONException {
        Map<String, Entry> parsed = new LinkedHashMap<>();
        Iterator<String> keys = values.keys();
        while (keys.hasNext()) {
            String member = keys.next();
            long amount = LedgerRules.exactLong(values, member);
            if (amount < 0) throw new JSONException("付款金额超出范围");
            if (amount > 0) parsed.put(member, new Entry(currency, amount));
        }
        return fromEntries(parsed);
    }

    static ExpensePayments fromEntries(Map<String, Entry> rawEntries) throws JSONException {
        Map<String, Entry> clean = new LinkedHashMap<>();
        Map<String, Long> amounts = new LinkedHashMap<>();
        Map<String, Long> byCurrency = new LinkedHashMap<>();
        for (Map.Entry<String, Entry> item : rawEntries.entrySet()) {
            Entry e = item.getValue();
            if (e == null || e.amount < 0) throw new JSONException("付款金额超出范围");
            if (e.amount == 0) continue;
            long prev = byCurrency.getOrDefault(e.currency, 0L);
            if (e.amount > LedgerStore.MAX_TEAM_AMOUNT - prev)
                throw new JSONException("付款金额超出范围");
            clean.put(item.getKey(), e);
            amounts.put(item.getKey(), e.amount);
            byCurrency.put(e.currency, prev + e.amount);
        }
        long primaryTotal = byCurrency.isEmpty() ? 0L : byCurrency.values().iterator().next();
        return new ExpensePayments(clean, amounts, byCurrency, primaryTotal);
    }

    Map<String, Entry> entries() { return entries; }
    Map<String, Long> amounts() { return amounts; }
    Map<String, Long> totalsByCurrency() { return totalsByCurrency; }
    boolean isMultiCurrency() { return totalsByCurrency.size() > 1; }
    String primaryCurrency() { return totalsByCurrency.isEmpty() ? "" : totalsByCurrency.keySet().iterator().next(); }
    String currencyOf(String member, String fallback) {
        Entry e = entries.get(member);
        return e == null || e.currency.isEmpty() ? fallback : e.currency;
    }
    long minor(String member) {
        Entry e = entries.get(member);
        return e == null ? 0L : e.amount;
    }
    boolean isMultiple() { return entries.size() > 1; }

    String formattedTotal() {
        List<String> parts = new ArrayList<>(totalsByCurrency.size());
        for (Map.Entry<String, Long> item : totalsByCurrency.entrySet()) {
            parts.add(Money.format(item.getValue(), item.getKey()));
        }
        return String.join(" + ", parts);
    }

    JSONObject json() throws JSONException {
        if (!isMultiCurrency()) return new JSONObject(amounts);
        JSONObject out = new JSONObject();
        for (Map.Entry<String, Entry> item : entries.entrySet()) {
            out.put(item.getKey(), new JSONObject()
                    .put("currency", item.getValue().currency)
                    .put("amount", item.getValue().amount));
        }
        return out;
    }

    ExpensePayments requireMultiple() {
        if (!isMultiple()) throw new IllegalArgumentException("请填写至少两人的付款金额");
        return this;
    }
}
