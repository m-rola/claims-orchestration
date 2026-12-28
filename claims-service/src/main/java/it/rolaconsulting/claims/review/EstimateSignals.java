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
 * fast track, so an answer the model left out is a signal too: silence is not a "no". An amount no estimate
 * could show is a signal as well, never an exception: the claim must reach a person, not an incident.
 */
public final class EstimateSignals {

    /** Declared and estimated totals may differ by 5% or 50 PLN, whichever is larger. */
    static final BigDecimal TOLERANCE_RATE = new BigDecimal("0.05");
    static final long TOLERANCE_MIN_MINOR = 5_000;
    /** Items may not add up to the total by more than 1 PLN (rounding on the estimate). */
    static final long ITEMS_TOLERANCE_MINOR = 100;
    /** Far above any car repair; anything larger is a misreading, not a price. */
    static final BigDecimal MAX_PLAUSIBLE_PLN = new BigDecimal("10000000");
    /** Printed amounts have two decimals; the margin only keeps absurd exponents out of the arithmetic. */
    static final int MAX_PLAUSIBLE_SCALE = 10;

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
        if (e == null) {
            return new EstimateReview(reading.source(), reading.model(), reading.promptVersion(), false, null, null,
                    List.of(), List.of("AI_UNAVAILABLE"), "The AI reading is empty.");
        }
        if (!Boolean.TRUE.equals(e.readable()) || e.total() == null) {
            return new EstimateReview(reading.source(), reading.model(), reading.promptVersion(), false,
                    e.workshopName(), null, List.of(), List.of("UNREADABLE"), e.rationale());
        }

        List<EstimateExtraction.Item> readItems = e.items() == null ? List.of() : e.items().stream()
                .filter(Objects::nonNull)
                .toList();
        // A total is never zero or negative. A single item may be: a discount line.
        boolean totalPlausible = plausible(e.total()) && e.total().signum() > 0;
        boolean itemsPlausible = readItems.stream().allMatch(item -> item.amount() == null || plausible(item.amount()));
        Long totalMinor = totalPlausible ? minor(e.total()) : null;
        List<EstimateReview.Item> items = readItems.stream()
                .map(item -> new EstimateReview.Item(item.description(),
                        item.amount() == null || !plausible(item.amount()) ? null : minor(item.amount())))
                .toList();

        List<String> signals = new ArrayList<>();
        if (!totalPlausible || !itemsPlausible) {
            signals.add("AMOUNT_IMPLAUSIBLE");
        }
        if (incomplete(e)) {
            signals.add("INCOMPLETE_READING");
        }
        if (e.currency() != null && !e.currency().isBlank() && !"PLN".equalsIgnoreCase(e.currency().strip())) {
            signals.add("CURRENCY_NOT_PLN");
        }
        long tolerance = Math.max(TOLERANCE_MIN_MINOR,
                BigDecimal.valueOf(declaredMinor).multiply(TOLERANCE_RATE).setScale(0, RoundingMode.HALF_UP)
                        .longValueExact());
        if (totalPlausible && Math.abs(totalMinor - declaredMinor) > tolerance) {
            signals.add("TOTAL_MISMATCH");
        }
        if (totalPlausible && itemsPlausible && !items.isEmpty()) {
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
        return new EstimateReview(reading.source(), reading.model(), reading.promptVersion(), totalPlausible,
                e.workshopName(), totalMinor, items, List.copyOf(signals), e.rationale());
    }

    /** The model skipped something the prompt asks for, so a check below could not be made. */
    private static boolean incomplete(EstimateExtraction e) {
        return e.matchesDescription() == null
                || e.alterationSuspected() == null
                || e.currency() == null || e.currency().isBlank()
                || e.items() == null || e.items().isEmpty()
                || e.items().stream().anyMatch(item -> item == null || item.amount() == null);
    }

    private static boolean plausible(BigDecimal pln) {
        return pln.abs().compareTo(MAX_PLAUSIBLE_PLN) <= 0 && pln.scale() <= MAX_PLAUSIBLE_SCALE;
    }

    private static long minor(BigDecimal pln) {
        return pln.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }
}
