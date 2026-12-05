package it.rolaconsulting.claims.process;

import org.springframework.context.annotation.Import;
import it.rolaconsulting.claims.TestInfrastructure;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.client.CamundaClient;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** The routing table on its own, deployed and evaluated by the engine. Amounts in grosze. */
@SpringBootTest(properties = "claims.documents.directory=target/test-documents")
@CamundaSpringProcessTest
@Import(TestInfrastructure.class)
class RoutingDecisionTest {

    @Autowired
    private CamundaClient client;

    @ParameterizedTest(name = "{0}, {1} grosze, signals [{2}], policy from {3} -> {4}")
    @CsvSource({
            "GLASS,      500000, '',                   2026-03-01, FAST_TRACK",
            "COLLISION,  500001, '',                   2026-03-01, ADJUSTER",
            "COLLISION,   10000, TOTAL_MISMATCH,       2026-03-01, ADJUSTER",
            "GLASS,       10000, AI_UNAVAILABLE,       2026-03-01, ADJUSTER",
            "COLLISION, 3000000, '',                   2026-03-01, ADJUSTER",
            "COLLISION, 3000001, '',                   2026-03-01, EXPERT_APPRAISAL",
            "COLLISION, 3000001, TOTAL_MISMATCH,       2026-03-01, EXPERT_APPRAISAL",
            // fraud red flags come first, whatever the amount
            "THEFT,       10000, '',                   2026-03-01, FRAUD_CHECK",
            "THEFT,     9000000, '',                   2026-03-01, FRAUD_CHECK",
            "GLASS,       10000, ALTERATION_SUSPECTED, 2026-03-01, FRAUD_CHECK",
            "GLASS,       10000, '',                   2026-11-01, FRAUD_CHECK",   // incident 19 days after the start
            "GLASS,       10000, '',                   2026-10-21, FAST_TRACK",    // 30 days: no longer a red flag
    })
    void routes(String damageType, long amountMinor, String signal, String policyValidFrom, String expectedRoute) {
        List<String> signals = signal.isBlank() ? List.of() : List.of(signal);

        String output = client.newEvaluateDecisionCommand()
                .decisionId("routing-decision")
                .variables(Map.of(
                        "damageType", damageType,
                        "incidentDate", "2026-11-20",
                        "policy", Map.of("validFrom", policyValidFrom),
                        "estimatedAmountMinor", amountMinor,
                        "estimateReview", Map.of("signals", signals)))
                .send()
                .join()
                .getDecisionOutput();

        assertThat(output).isEqualTo("\"" + expectedRoute + "\"");
    }
}
