package it.rolaconsulting.claims.review;

/** Reads a repair estimate. Implementations never throw for a model problem: they return a failed reading. */
public interface EstimateReader {

    String PROMPT_VERSION = "estimate-review-v1";

    EstimateReading read(EstimateReadRequest request);

    record EstimateReadRequest(String claimNumber, String damageType, String description, String contentType,
                               byte[] content, String sha256) {
    }
}
