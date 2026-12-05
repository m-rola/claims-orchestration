package it.rolaconsulting.claims.review;

import java.math.BigDecimal;
import java.util.List;

/**
 * What the AI reads from a repair estimate. Its structured answer, nothing more.
 *
 * <p>Facts only (workshop, items, total), plus two judgments the model is asked for:
 * does the damage in the estimate match the policyholder's description, and does the document look altered.
 * Comparisons and arithmetic happen in code ({@link EstimateSignals}), never in the model.
 */
public record EstimateExtraction(
        Boolean readable,
        String workshopName,
        String documentDate,
        List<Item> items,
        BigDecimal total,
        String currency,
        Boolean matchesDescription,
        Boolean alterationSuspected,
        String rationale) {

    public record Item(String description, BigDecimal amount) {
    }
}
