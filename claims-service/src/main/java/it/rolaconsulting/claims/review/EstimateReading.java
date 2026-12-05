package it.rolaconsulting.claims.review;

/**
 * Result of one read of an estimate: the extraction, or why there is none.
 *
 * @param source        {@code replay}, {@code live} or {@code none}
 * @param model         model that produced the answer (for replay: the model that was recorded)
 * @param promptVersion prompt the answer was produced with
 * @param failure       set when no usable extraction exists; the claim then goes to an adjuster
 */
public record EstimateReading(EstimateExtraction extraction, String source, String model, String promptVersion,
                              String failure) {

    public static EstimateReading failed(String source, String model, String promptVersion, String failure) {
        return new EstimateReading(null, source, model, promptVersion, failure);
    }
}
