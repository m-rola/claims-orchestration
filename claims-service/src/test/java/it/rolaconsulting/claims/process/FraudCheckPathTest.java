package it.rolaconsulting.claims.process;

import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.client.api.response.ProcessInstanceEvent;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The claim's side of the fraud check: red flags send it to the fraud service (as the FraudCheckRequested event)
 * and it waits for the answer as a message. Here the test plays the fraud service; fraud-service has its own tests.
 */
class FraudCheckPathTest extends ClaimProcessTestSupport {

    private static final String CLAIM = "CLM-2026-00000001";

    @Test
    void theftWaitsForTheFraudCheckAndGoesToTheAdjusterWhenCleared() {
        ProcessInstanceEvent claim = reportClaim("POL-300-400", "THEFT", 6_000_000, null);

        assertThatProcessInstance(claim).hasVariable("route", "FRAUD_CHECK")
                .hasCompletedElements("request-fraud-check")
                .hasActiveElements("wait-for-fraud-result");
        assertThat(jdbc.sql("""
                        SELECT payload->'data'->>'policyValidFrom' FROM outbox_event
                        WHERE claim_number = :claim AND event_type = 'FraudCheckRequested'
                        """).param("claim", CLAIM).query(String.class).single())
                .isEqualTo("2026-06-01");

        answer(fraudCheck("CLEARED", 50, List.of("THEFT", "HIGH_AMOUNT_NO_ESTIMATE"), "Police report confirms the theft"));

        assertThatProcessInstance(claim)
                .hasCompletedElements("wait-for-fraud-result")
                .hasActiveElements("assess-claim")
                .hasVariableSatisfies("fraudCheck", Map.class, check -> assertThat(check.get("result")).isEqualTo("CLEARED"));
        assertThat(eventTypes(claim)).containsExactly("ClaimReported", "ClaimRouted", "FraudCheckRequested",
                "FraudCheckCompleted");
    }

    @Test
    void confirmedFraudRefusesTheClaim() {
        ProcessInstanceEvent claim = reportClaim("POL-300-400", "THEFT", 6_000_000, null);
        assertThatProcessInstance(claim).hasActiveElements("wait-for-fraud-result");

        answer(fraudCheck("CONFIRMED", 70, List.of("THEFT", "EARLY_CLAIM"), "Vehicle sold abroad a week before"));

        assertThatProcessInstance(claim).isCompleted()
                .hasCompletedElements("claim-refused-fraud")
                .hasNotActivatedElements("assess-claim", "calculate-settlement");
        assertThat(eventTypes(claim)).endsWith("FraudCheckCompleted", "ClaimRefusedForFraud");
    }

    @Test
    void claimSoonAfterThePolicyStartIsCheckedEvenWhenSmall() {
        ProcessInstanceEvent claim = reportClaim("POL-700-800", "GLASS", 120_000, null);

        assertThatProcessInstance(claim).hasVariable("route", "FRAUD_CHECK").hasActiveElements("wait-for-fraud-result");
    }

    @Test
    void answerThatArrivesBeforeTheClaimWaitsIsNotLost() {
        // the fraud service may answer before this process has opened its subscription: the message is buffered
        answer(fraudCheck("CLEARED", 40, List.of("EARLY_CLAIM"), null));

        ProcessInstanceEvent claim = reportClaim("POL-700-800", "GLASS", 120_000, null);

        assertThatProcessInstance(claim).hasCompletedElements("wait-for-fraud-result").hasActiveElements("assess-claim");
    }

    private static Map<String, Object> fraudCheck(String result, int score, List<String> reasons, String notes) {
        Map<String, Object> check = new HashMap<>();
        check.put("result", result);
        check.put("score", score);
        check.put("reasons", reasons);
        check.put("notes", notes);
        check.put("investigatedBy", notes == null ? null : "tomasz");
        return check;
    }

    /** What fraud-service does: publish the result with a time to live, correlated by claim number. */
    private void answer(Map<String, Object> fraudCheck) {
        client.newPublishMessageCommand()
                .messageName("fraud-check-completed")
                .correlationKey(CLAIM)
                .timeToLive(Duration.ofDays(1))
                .variables(Map.of("fraudCheck", fraudCheck))
                .send()
                .join();
    }
}
