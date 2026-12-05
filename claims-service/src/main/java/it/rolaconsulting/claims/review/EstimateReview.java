package it.rolaconsulting.claims.review;

import java.util.List;

/**
 * The {@code estimateReview} process variable: what the adjuster sees and what the routing decision uses.
 * Money in grosze.
 */
public record EstimateReview(
        String source,
        String model,
        String promptVersion,
        boolean readable,
        String workshopName,
        Long totalMinor,
        List<Item> items,
        List<String> signals,
        String rationale) {

    public record Item(String description, Long amountMinor) {
    }
}
