package com.rideledger;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** A snapshot of each member's receivable (positive) or payable (negative) by currency. */
final class LedgerSettlement {
    static final class Debt {
        final String payer, recipient;
        final List<String> amounts;

        Debt(String payer, String recipient, List<String> amounts) {
            this.payer = payer;
            this.recipient = recipient;
            this.amounts = Collections.unmodifiableList(amounts);
        }
    }

    private final List<String> members = new ArrayList<>();
    private final Map<String, long[]> balances = new TreeMap<>();
    private final boolean incomplete;

    LedgerSettlement(LedgerStore.Trip trip, LedgerStore.Summary summary) {
        incomplete = summary.incomplete;
        int people = trip.people();
        for (int i = 0; i < people; i++) {
            String member = trip.member(i);
            members.add(trip.nameOf(member));
            for (Map.Entry<String, Long> entry : summary.teamNet.getOrDefault(member, Collections.emptyMap()).entrySet()) {
                if (entry.getValue() != 0)
                    balances.computeIfAbsent(entry.getKey(), code -> new long[people])[i] = entry.getValue();
            }
        }
    }

    Set<String> currencies() { return Collections.unmodifiableSet(balances.keySet()); }

    boolean isComplete() { return !incomplete; }

    boolean sameBalances(LedgerSettlement other) {
        if (incomplete != other.incomplete || !members.equals(other.members) || !currencies().equals(other.currencies()))
            return false;
        for (Map.Entry<String, long[]> entry : balances.entrySet()) {
            if (!Arrays.equals(entry.getValue(), other.balances.get(entry.getKey()))) return false;
        }
        return true;
    }

    List<Debt> byCurrency() {
        Map<Integer, List<String>> payments = new TreeMap<>();
        balances.forEach((code, amounts) -> {
            BigInteger[] remaining = Arrays.stream(amounts).mapToObj(BigInteger::valueOf).toArray(BigInteger[]::new);
            match(remaining, code, payments);
        });
        return debts(payments);
    }

    List<Debt> convert(String target, Map<String, String> quotes) {
        if (incomplete) throw new IllegalArgumentException("结算金额不完整，暂无法折算");
        CurrencyConversion conversion = new CurrencyConversion(target, quotes);
        BigInteger[] net = new BigInteger[members.size()];
        Arrays.fill(net, BigInteger.ZERO);
        for (Map.Entry<String, long[]> entry : balances.entrySet()) {
            String source = entry.getKey();
            BigInteger factor = conversion.factor(source);
            if (factor == null)
                throw new IllegalArgumentException("请输入 " + source + " 的有效汇率（大于 0）");
            long[] amounts = entry.getValue();
            for (int i = 0; i < amounts.length; i++)
                net[i] = net[i].add(factor.multiply(BigInteger.valueOf(amounts[i])));
        }
        if (Arrays.stream(net).reduce(BigInteger.ZERO, BigInteger::add).signum() != 0)
            throw new IllegalArgumentException("成员结算金额不平衡，请核对账目");
        BigInteger[] rounded = new BigInteger[net.length];
        Arrays.fill(rounded, BigInteger.ZERO);
        roundSide(conversion, net, rounded, 1);
        roundSide(conversion, net, rounded, -1);
        Map<Integer, List<String>> payments = new TreeMap<>();
        match(rounded, conversion.target, payments);
        return debts(payments);
    }

    /** Round the total once on each side, then assign minor units by the largest remainders. */
    private static void roundSide(CurrencyConversion conversion, BigInteger[] net, BigInteger[] rounded, int sign) {
        List<Integer> indices = new ArrayList<>();
        BigInteger[] fractions = new BigInteger[net.length];
        BigInteger total = BigInteger.ZERO;
        BigInteger assigned = BigInteger.ZERO;
        for (int i = 0; i < net.length; i++) {
            if (net[i].signum() != sign) continue;
            indices.add(i);
            BigInteger absolute = net[i].abs();
            total = total.add(absolute);
            BigInteger[] parts = absolute.divideAndRemainder(conversion.denominator);
            BigInteger whole = parts[0];
            fractions[i] = parts[1];
            assigned = assigned.add(whole);
            rounded[i] = sign > 0 ? whole : whole.negate();
        }
        // The unassigned amount is at most one minor unit per member.
        int remainder = conversion.roundHalfUp(total).subtract(assigned).intValue();
        indices.sort(Comparator.<Integer, BigInteger>comparing(i -> fractions[i])
                .reversed().thenComparingInt(Integer::intValue));
        for (int i = 0; i < remainder; i++) {
            int member = indices.get(i);
            rounded[member] = rounded[member].add(BigInteger.valueOf(sign));
        }
    }

    private static void match(BigInteger[] remaining, String code, Map<Integer, List<String>> payments) {
        int people = remaining.length;
        for (int debtor = 0; debtor < people; debtor++) {
            for (int creditor = 0; creditor < people && remaining[debtor].signum() < 0; creditor++) {
                if (remaining[creditor].signum() <= 0) continue;
                BigInteger amount = remaining[debtor].negate().min(remaining[creditor]);
                remaining[debtor] = remaining[debtor].add(amount);
                remaining[creditor] = remaining[creditor].subtract(amount);
                payments.computeIfAbsent(debtor * people + creditor, pair -> new ArrayList<>())
                        .add(Money.format(amount, code));
            }
        }
    }

    private List<Debt> debts(Map<Integer, List<String>> payments) {
        int people = members.size();
        List<Debt> result = new ArrayList<>();
        payments.forEach((pair, amounts) -> result.add(new Debt(members.get(pair / people), members.get(pair % people), amounts)));
        return Collections.unmodifiableList(result);
    }
}
