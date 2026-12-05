package it.rolaconsulting.claims.review;

import java.io.IOException;
import java.io.InputStream;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers with recorded model output, looked up by the document's SHA-256. Deterministic, free and
 * offline: the default for the demo and CI.
 *
 * <p>A document without a recording gets a failed reading, so the claim goes to an adjuster, exactly as
 * when the live model is unavailable.
 */
class ReplayEstimateReader implements EstimateReader {

    static final String DIRECTORY = "ai-replay/";

    private final JsonMapper json;

    ReplayEstimateReader(JsonMapper json) {
        this.json = json;
    }

    @Override
    public EstimateReading read(EstimateReadRequest request) {
        var resource = new ClassPathResource(DIRECTORY + request.sha256() + ".json");
        if (!resource.exists()) {
            return EstimateReading.failed("replay", null, PROMPT_VERSION,
                    "No recorded AI answer for this document (replay mode)");
        }
        try (InputStream in = resource.getInputStream()) {
            Recording recording = json.readValue(in, Recording.class);
            return new EstimateReading(recording.extraction(), "replay", recording.model(),
                    recording.promptVersion(), null);
        } catch (IOException | RuntimeException e) {
            return EstimateReading.failed("replay", null, PROMPT_VERSION,
                    "Recorded AI answer cannot be read: " + e.getClass().getSimpleName());
        }
    }
}
