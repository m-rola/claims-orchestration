package it.rolaconsulting.claims.review;

/**
 * A model answer saved for replay: {@code ai-replay/<sha256 of the document>.json} on the classpath.
 * Produced by the live reader when {@code claims.ai.record-directory} is set.
 */
public record Recording(String model, String promptVersion, String recordedAt, EstimateExtraction extraction) {
}
