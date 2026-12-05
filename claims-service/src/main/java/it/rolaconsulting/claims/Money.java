package it.rolaconsulting.claims;

import java.math.BigDecimal;

/**
 * Money in process variables is a whole number of grosze (ADR 0001).
 *
 * <p>Zeebe stores numbers as MessagePack floats or integers, not decimals: 950.00 PLN comes back as
 * {@code 950.0}. Integers survive exactly, and FEEL compares them like any number.
 */
public final class Money {

    private Money() {
    }

    /** PLN with at most two decimal places to grosze; throws if the amount has fractions of a grosz. */
    public static long toMinor(BigDecimal pln) {
        return pln.movePointRight(2).longValueExact();
    }

    public static BigDecimal toPln(long minor) {
        return BigDecimal.valueOf(minor, 2);
    }
}
