package com.rideledger;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/** Converts original minor units with quotes expressed as 1 target = rate source. */
final class CurrencyConversion {
    final String target;
    final BigInteger denominator;
    private final Map<String, BigInteger> factors = new HashMap<>();

    CurrencyConversion(String target, Map<String, String> quotes) {
        this.target = Money.code(target);
        Map<String, BigInteger> divisors = new HashMap<>();
        BigInteger common = BigInteger.ONE;
        for (Map.Entry<String, String> quote : quotes.entrySet()) {
            String source = quote.getKey();
            if (this.target.equals(source) || quote.getValue() == null) continue;
            BigDecimal rate;
            try { rate = Money.exchangeRate(quote.getValue()); }
            catch (IllegalArgumentException invalid) { continue; }

            // One original minor unit is 10^shift / unscaledRate target minor units.
            int shift = Money.scale(this.target) - Money.scale(source) + rate.scale();
            BigInteger numerator = BigInteger.TEN.pow(Math.max(0, shift));
            BigInteger divisor = rate.unscaledValue().multiply(BigInteger.TEN.pow(Math.max(0, -shift)));
            BigInteger gcd = numerator.gcd(divisor);
            divisor = divisor.divide(gcd);
            factors.put(source, numerator.divide(gcd));
            divisors.put(source, divisor);
            common = common.divide(common.gcd(divisor)).multiply(divisor);
        }
        denominator = common;
        factors.replaceAll((source, numerator) -> numerator.multiply(denominator.divide(divisors.get(source))));
        factors.put(this.target, denominator);
    }

    /** Exact units per original minor unit, or null when there is no valid quote. */
    BigInteger factor(String source) { return factors.get(source); }

    BigInteger roundHalfUp(BigInteger units) {
        BigInteger[] parts = units.abs().divideAndRemainder(denominator);
        BigInteger whole = parts[1].shiftLeft(1).compareTo(denominator) >= 0
                ? parts[0].add(BigInteger.ONE) : parts[0];
        return units.signum() < 0 ? whole.negate() : whole;
    }

    SortedMap<String, BigInteger> convertColumn(Map<String, BigInteger> values) {
        SortedMap<String, BigInteger> result = new TreeMap<>();
        BigInteger sum = BigInteger.ZERO;
        boolean hasConverted = false;
        for (Map.Entry<String, BigInteger> entry : values.entrySet()) {
            BigInteger factor = factor(entry.getKey());
            if (factor == null) result.put(entry.getKey(), entry.getValue());
            else {
                sum = sum.add(entry.getValue().multiply(factor));
                hasConverted = true;
            }
        }
        if (hasConverted) result.put(target, roundHalfUp(sum));
        return result;
    }
}
