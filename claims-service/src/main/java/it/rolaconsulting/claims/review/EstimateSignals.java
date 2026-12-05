package it.rolaconsulting.claims.review;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Turns an AI reading into review signals. Deterministic: every signal is either computed here from the
 * extracted facts or is one of the two judgments the model was explicitly asked for.
 *
 * <p>Any signal sends the claim to an adjuster (routing decision). An empty list is the only way to
 * fast track.
 */
public final class EstimateSignals {

    /** Declared and estimated totals may differ by 5% or 50 PLN, whichever is larger. */
    static final BigDecimal TOLERANCE_RATE = new BigDecimal("0.05");
    static final long TOLERANCE_MIN_MINOR = 5_000;
    /** Items may not add up to the total by more than 1 PLN (rounding on the estimate). */
    static final long ITEMS_TOLERANCE_MINOR = 100;

    private EstimateSignals() {
    }

    public static EstimateReview missingEstimate() {
        return new EstimateReview("none", null, null, false, null, null, List.of(),
                List.of("MISSING_ESTIMATE"), "No repair estimate was attached to the claim.");
    }

    public static EstimateReview evaluate(EstimateReading reading, long declaredMinor) {
        if (reading.failure() != null) {
            return new EstimateReview(reading.source(), reading.model(), reading.promptVersion(), false, null, null,
                    List.of(), List.of("AI_UNAVAILABLE"), reading.failure());
        }
        EstimateExtraction e = reading.extraction();
        if (!Boolean.TRUE.equals(e.readable()) || e.total() == null) {
            return new EstimateReview(reading.source(), reading.model(), reading.promptVersion(), false,
                    e.workshopName(), null, List.of(), List.of("UNREADABLE"), e.rationale());
        }

        long totalMinor = minor(e.total());
        List<EstimateReview.Item> items = e.items() == null ? List.of() : e.items().stream()
                .filter(Objects::nonNull)
                .map(item -> new EstimateReview.Item(item.description(),
                        item.amount() == null ? null : minor(item.amount())))
                .toList();

        List<String> signals = new ArrayList<>();
        if (e.currency() != null && !"PLN".equalsIgnoreCase(e.currency())) {
            signals.add("CURRENCY_NOT_PLN");
        }
        long tolerance = Math.max(TOLERANCE_MIN_MINOR,
                BigDecimal.valueOf(declaredMinor).multiply(TOLERANCE_RATE).setScale(0, RoundingMode.HALF_UP)
                        .longValueExact());
        if (Math.abs(totalMinor - declaredMinor) > tolerance) {
            signals.add("TOTAL_MISMATCH");
        }
        if (!items.isEmpty()) {
            long sum = items.stream().mapToLong(item -> item.amountMinor() == null ? 0 : item.amountMinor()).sum();
            if (Math.abs(sum - totalMinor) > ITEMS_TOLERANCE_MINOR) {
                signals.add("ITEMS_DO_NOT_ADD_UP");
            }
        }
        if (Boolean.FALSE.equals(e.matchesDescription())) {
            signals.add("DAMAGE_INCONSISTENT");
        }
        if (Boolean.TRUE.equals(e.alterationSuspected())) {
            signals.add("ALTERATION_SUSPECTED");
        }
        return new EstimateReview(reading.source(), reading.model(), reading.promptVersion(), true,
                e.workshopName(), totalMinor, items, List.copyOf(signals), e.rationale());
    }

    private static long minor(BigDecimal pln) {
        return pln.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }
}
