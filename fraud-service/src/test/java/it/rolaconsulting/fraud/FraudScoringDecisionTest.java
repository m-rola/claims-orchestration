package it.rolaconsulting.fraud;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The scoring table on its own. Incident date 2026-11-20; amounts in grosze. */
class FraudScoringDecisionTest extends FraudCheckTestSupport {

    @ParameterizedTest(name = "{0}, policy from {1}, {2} grosze, estimate {3}, signals [{4}] -> {5}")
    @CsvSource({
            "THEFT,     2026-06-01, 6000000, false, '',                   THEFT HIGH_AMOUNT_NO_ESTIMATE",
            "THEFT,     2026-06-01, 6000000, true,  '',                   THEFT",
            "GLASS,     2026-11-01,  120000, false, '',                   EARLY_CLAIM",
            "GLASS,     2026-10-21,  120000, false, '',                   ''",
            "COLLISION, 2026-03-01,  200000, true,  ALTERATION_SUSPECTED, ALTERED_ESTIMATE",
            "COLLISION, 2026-11-15, 3500000, false, ALTERATION_SUSPECTED, EARLY_CLAIM ALTERED_ESTIMATE HIGH_AMOUNT_NO_ESTIMATE",
    })
    void indicators(String damageType, String policyValidFrom, long amountMinor, boolean estimateAttached,
                    String signal, String expected) {
        var variables = request(damageType, policyValidFrom, amountMinor, estimateAttached,
                signal.isBlank() ? List.of() : List.of(signal));

        String output = client.newEvaluateDecisionCommand()
                .decisionId("fraud-scoring")
                .variables(variables)
                .send()
                .join()
                .getDecisionOutput();

        List<String> reasons = new ArrayList<>();
        JsonNode result = JsonMapper.builder().build().readTree(output);
        if (result.isArray()) {
            result.forEach(indicator -> reasons.add(indicator.get("reason").asString()));
        }
        assertThat(reasons).containsExactlyElementsOf(
                expected.isBlank() ? List.of() : Arrays.asList(expected.split(" ")));
    }
}
