package it.rolaconsulting.payment.bank;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class IbanTest {

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {
            "PL48109010140000000123456789, true",
            "pl47 1140 2004 0000 3402 9876 5432, true",
            "PL02124010000000000000000000, true",
            "PL00109010140000000123456789, false",
            "PL4810901014000000012345678, false",
            "DE89370400440532013000, false",
            "null, false"})
    void checksPolishIbans(String iban, boolean valid) {
        assertThat(Iban.isValidPolish(iban)).isEqualTo(valid);
    }

    @ParameterizedTest
    @CsvSource({"PL48109010140000000123456789, PL** **** 6789", "PL47 1140 2004 0000 3402 9876 5432, PL** **** 5432"})
    void masksAllButTheLastFourDigits(String iban, String masked) {
        assertThat(Iban.mask(iban)).isEqualTo(masked);
    }
}
