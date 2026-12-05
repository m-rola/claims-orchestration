package it.rolaconsulting.payment.bank;

import java.math.BigInteger;

/** Polish IBAN: PL, two check digits, 24 digits; checked with ISO 13616 mod 97. */
public final class Iban {

    private Iban() {
    }

    public static String normalize(String iban) {
        return iban == null ? null : iban.replaceAll("\\s", "").toUpperCase();
    }

    public static boolean isValidPolish(String iban) {
        String value = normalize(iban);
        if (value == null || !value.matches("PL\\d{26}")) {
            return false;
        }
        String rearranged = value.substring(4) + value.substring(0, 4);
        StringBuilder digits = new StringBuilder();
        for (char c : rearranged.toCharArray()) {
            digits.append(Character.getNumericValue(c));
        }
        return new BigInteger(digits.toString()).mod(BigInteger.valueOf(97)).intValue() == 1;
    }

    /** For logs and events: only the last four digits. */
    public static String mask(String iban) {
        String value = normalize(iban);
        return value == null || value.length() < 4 ? value : "PL** **** " + value.substring(value.length() - 4);
    }
}
