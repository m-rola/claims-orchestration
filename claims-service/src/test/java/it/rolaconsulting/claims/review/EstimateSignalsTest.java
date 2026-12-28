package it.rolaconsulting.claims.review;

import static org.assertj.core.api.Assertions.assertThat;

import it.rolaconsulting.claims.review.EstimateExtraction.Item;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** No signal means fast track, so every gap or absurd value in the model's answer has to leave one. */
class EstimateSignalsTest {

    private static final long DECLARED_MINOR = 145_000;
    private static final BigDecimal TOTAL = new BigDecimal("1450.00");
    private static final List<Item> ITEMS = List.of(item("Windscreen", "1050.00"), item("Labour", "400.00"));

    @Test
    void aCompleteConsistentReadingHasNoSignals() {
        var review = evaluate(ITEMS, TOTAL, "PLN", true, false);

        assertThat(review.signals()).isEmpty();
        assertThat(review.readable()).isTrue();
        assertThat(review.totalMinor()).isEqualTo(145_000);
    }

    @Test
    void aDiscountLineIsNotASignal() {
        var items = List.of(item("Windscreen", "1550.00"), item("Discount", "-100.00"));

        assertThat(evaluate(items, TOTAL, "pln", true, false).signals()).isEmpty();
    }

    @Test
    void aMissingJudgmentIsNotAnApproval() {
        assertThat(evaluate(ITEMS, TOTAL, "PLN", null, false).signals()).containsExactly("INCOMPLETE_READING");
        assertThat(evaluate(ITEMS, TOTAL, "PLN", true, null).signals()).containsExactly("INCOMPLETE_READING");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    void aMissingCurrencyIsASignal(String currency) {
        assertThat(evaluate(ITEMS, TOTAL, currency, true, false).signals()).containsExactly("INCOMPLETE_READING");
    }

    @ParameterizedTest
    @NullAndEmptySource
    void missingItemsAreASignal(List<Item> items) {
        assertThat(evaluate(items, TOTAL, "PLN", true, false).signals()).containsExactly("INCOMPLETE_READING");
    }

    @Test
    void anItemWithoutAnAmountIsASignalEvenWhenTheRestAddsUp() {
        var noAmount = List.of(item("Windscreen", "1050.00"), item("Labour", "400.00"), new Item("Sealant", null));
        var nullItem = Arrays.asList(item("Windscreen", "1050.00"), item("Labour", "400.00"), null);

        assertThat(evaluate(noAmount, TOTAL, "PLN", true, false).signals()).containsExactly("INCOMPLETE_READING");
        assertThat(evaluate(nullItem, TOTAL, "PLN", true, false).signals()).containsExactly("INCOMPLETE_READING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-10.00", "10000000.01", "99999999999999999999", "1E+1000000000", "1E-1000000000"})
    void anImplausibleTotalIsASignalNotAnException(String total) {
        // Declared 10 PLN: within the 50 PLN tolerance of zero and of -10, so no mismatch would save it.
        var review = EstimateSignals.evaluate(
                reading(new EstimateExtraction(true, "Workshop", "2026-11-18", List.of(item("Part", total)),
                        new BigDecimal(total), "PLN", true, false, "ok")), 1_000);

        assertThat(review.signals()).contains("AMOUNT_IMPLAUSIBLE");
        assertThat(review.totalMinor()).isNull();
        assertThat(review.readable()).as("the adjuster's form shows the total only when readable").isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"99999999999999999999", "-99999999999999999999", "1E+1000000000"})
    void anImplausibleItemIsASignalNotAnException(String amount) {
        var review = evaluate(List.of(item("Windscreen", "1450.00"), item("Part", amount)), TOTAL, "PLN", true, false);

        assertThat(review.signals()).containsExactly("AMOUNT_IMPLAUSIBLE");
        assertThat(review.totalMinor()).isEqualTo(145_000);
        assertThat(review.items().getLast().amountMinor()).isNull();
    }

    @Test
    void anImplausibleTotalKeepsTheOtherSignals() {
        var review = evaluate(ITEMS, new BigDecimal("99999999999999999999"), "EUR", false, true);

        assertThat(review.signals()).containsExactly("AMOUNT_IMPLAUSIBLE", "CURRENCY_NOT_PLN", "DAMAGE_INCONSISTENT",
                "ALTERATION_SUSPECTED");
    }

    @Test
    void anEmptyReadingCountsAsAiUnavailable() {
        assertThat(EstimateSignals.evaluate(reading(null), DECLARED_MINOR).signals()).containsExactly("AI_UNAVAILABLE");
    }

    @Test
    void comparisonsStillRaiseTheirOwnSignals() {
        assertThat(evaluate(ITEMS, new BigDecimal("3980.00"), "PLN", true, false).signals())
                .containsExactly("TOTAL_MISMATCH", "ITEMS_DO_NOT_ADD_UP");
    }

    private static EstimateReview evaluate(List<Item> items, BigDecimal total, String currency,
                                           Boolean matchesDescription, Boolean alterationSuspected) {
        return EstimateSignals.evaluate(reading(new EstimateExtraction(true, "Workshop", "2026-11-18", items, total,
                currency, matchesDescription, alterationSuspected, "ok")), DECLARED_MINOR);
    }

    private static EstimateReading reading(EstimateExtraction extraction) {
        return new EstimateReading(extraction, "replay", "test", EstimateReader.PROMPT_VERSION, null);
    }

    private static Item item(String description, String amount) {
        return new Item(description, new BigDecimal(amount));
    }
}
