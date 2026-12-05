package it.rolaconsulting.claims.process;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.annotation.Variable;
import it.rolaconsulting.claims.document.DocumentStore;
import it.rolaconsulting.claims.document.StoredDocument;
import it.rolaconsulting.claims.review.EstimateReader;
import it.rolaconsulting.claims.review.EstimateReader.EstimateReadRequest;
import it.rolaconsulting.claims.review.EstimateReview;
import it.rolaconsulting.claims.review.EstimateSignals;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * AI review of the repair estimate. Recommends, never decides: its signals feed the routing decision,
 * and any signal sends the claim to an adjuster.
 *
 * <p>Only covered claims reach this step, so the model is not paid for claims declined by rules.
 * A model failure is a signal ({@code AI_UNAVAILABLE}), not an incident: the claim continues to an adjuster.
 */
@Component
public class ReviewEstimateWorker {

    private static final Logger log = LoggerFactory.getLogger(ReviewEstimateWorker.class);

    private final EstimateReader reader;
    private final DocumentStore documents;

    public ReviewEstimateWorker(EstimateReader reader, DocumentStore documents) {
        this.reader = reader;
        this.documents = documents;
    }

    @JobWorker(type = "review-estimate", timeout = 120_000)
    public Map<String, Object> reviewEstimate(@Variable String claimNumber,
                                              @Variable String damageType,
                                              @Variable String description,
                                              @Variable long estimatedAmountMinor,
                                              @Variable(optional = true) StoredDocument estimateDocument) {
        EstimateReview review;
        if (estimateDocument == null) {
            review = EstimateSignals.missingEstimate();
        } else {
            byte[] content = documents.content(estimateDocument.id());
            var reading = reader.read(new EstimateReadRequest(claimNumber, damageType, description,
                    estimateDocument.contentType(), content, estimateDocument.sha256()));
            review = EstimateSignals.evaluate(reading, estimatedAmountMinor);
        }
        log.info("Claim {}: estimate review ({}) signals {}", claimNumber, review.source(), review.signals());
        return Map.of("estimateReview", review);
    }
}
