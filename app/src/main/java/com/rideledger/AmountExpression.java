package com.rideledger;

import java.math.BigDecimal;
import java.util.ArrayDeque;

/** The amount field holds the total. Each link keeps the exact operand for backspace. */
final class AmountExpression {
    static final int MAX_LENGTH = 18;

    private final AmountExpression left;
    private final char operator;
    private final String operand;
    private final BigDecimal total;
    final String result;

    private AmountExpression(AmountExpression left, char operator, String operand) {
        this.left = left;
        this.operator = operator;
        this.operand = operand;
        if (operand.length() > MAX_LENGTH) throw new IllegalArgumentException("金额过长");
        BigDecimal value = operand.isEmpty() ? BigDecimal.ZERO : new BigDecimal(operand);
        if (left == null) {
            total = value;
            result = operand;
        } else {
            total = operator == '+' ? left.total.add(value) : left.total.subtract(value);
            result = total.stripTrailingZeros().toPlainString();
            if (result.length() > MAX_LENGTH) throw new IllegalArgumentException("结果过长");
        }
    }

    static AmountExpression start(String amount, char operator) {
        // An edited/pasted amount must be plain decimal before using it in arithmetic.
        if (!amount.isEmpty() && !amount.matches("-?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)"))
            throw new IllegalArgumentException("金额无效");
        return new AmountExpression(null, '\0', amount).operator(operator);
    }

    boolean hasOperator() { return left != null; }

    AmountExpression operator(char next) {
        if (next != '+' && next != '-') throw new IllegalArgumentException("运算符无效");
        return new AmountExpression(left != null && operand.isEmpty() ? left : this, next, "");
    }

    AmountExpression append(String token) {
        String digits;
        if (".".equals(token)) {
            if (operand.indexOf('.') >= 0) throw new IllegalArgumentException("小数点重复");
            digits = operand.isEmpty() ? "0." : operand + ".";
        } else if (operand.isEmpty() || "0".equals(operand)) {
            digits = token.charAt(0) == '0' ? "0" : token;
        } else {
            digits = operand + token;
        }
        return new AmountExpression(left, operator, digits);
    }

    AmountExpression backspace() {
        return operand.isEmpty() ? left
                : new AmountExpression(left, operator, operand.substring(0, operand.length() - 1));
    }

    String preview() {
        ArrayDeque<AmountExpression> terms = new ArrayDeque<>();
        for (AmountExpression term = this; term != null; term = term.left) terms.push(term);
        String first = terms.pop().operand;
        StringBuilder text = new StringBuilder(first.isEmpty() ? "0" : first);
        for (AmountExpression term : terms) {
            text.append(' ').append(term.operator);
            if (!term.operand.isEmpty()) text.append(' ').append(term.operand);
        }
        return text.toString();
    }
}
