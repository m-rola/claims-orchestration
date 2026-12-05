package it.rolaconsulting.claims.process;

import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static io.camunda.process.test.api.assertions.ProcessInstanceSelectors.byProcessId;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import io.camunda.client.api.response.ProcessInstanceEvent;
import it.rolaconsulting.claims.document.StoredDocument;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Claims above 30,000 PLN: the expert-appraisal call activity, its deadline and what comes back. */
class ExpertAppraisalProcessTest extends ClaimProcessTestSupport {

    private static final String CLAIM = "CLM-2026-00000001";

    @Test
    void deliveredAppraisalGoesToTheAdjusterWhoSettlesOnIt() throws IOException {
        ProcessInstanceEvent claim = reportClaim("POL-300-400", "COLLISION", 4_200_000, null);

        assertThatProcessInstance(claim).hasVariable("route", "EXPERT_APPRAISAL").hasActiveElements("expert-appraisal");
        assertThatProcessInstance(byProcessId("expert-appraisal"))
                .hasActiveElements("wait-for-report")
                .hasVariableSatisfies("appraiser", Map.class, appraiser ->
                        assertThat((String) appraiser.get("id")).startsWith("APR-"));

        StoredDocument report = sample("estimate-collision.pdf");   // stands in for the appraisal report
        deliverReport(report, 3_900_000, false);

        assertThatProcessInstance(byProcessId("expert-appraisal")).isCompleted().hasCompletedElements("appraisal-completed");
        assertThatProcessInstance(claim)
                .hasCompletedElements("expert-appraisal")
                .hasActiveElements("assess-claim")
                .hasVariableSatisfies("appraisal", Map.class, appraisal -> {
                    assertThat(appraisal.get("status")).isEqualTo("DELIVERED");
                    assertThat(((Number) appraisal.get("assessedCostMinor")).longValue()).isEqualTo(3_900_000);
                    assertThat(((Number) appraisal.get("deviationPercent")).doubleValue()).isCloseTo(-7.1, within(0.001));
                    assertThat(((Map<?, ?>) appraisal.get("report")).get("id")).isEqualTo(report.id());
                });

        completeAs("anna", awaitTask(claim, "assess-claim"), Map.of("decision", "APPROVE", "approvedCostPln", 39_000));
        completeAs("piotr", awaitTask(claim, "confirm-assessment"), Map.of("confirmation", "CONFIRM"));
        pay(claim);

        assertThatProcessInstance(claim).isCompleted()
                .hasVariableSatisfies("settlement", Map.class, settlement ->
                        assertThat(((Number) settlement.get("amountMinor")).longValue()).isEqualTo(3_900_000));
        assertThat(eventTypes(claim)).containsSubsequence("ClaimRouted", "AppraisalOrdered",
                "AppraisalReportReceived", "ClaimSettled", "ClaimPaid");
    }

    @Test
    @SuppressWarnings("unchecked")
    void officeThatMissesTheDeadlineIsReplacedThenTheClaimGoesBackWithoutAppraisal() {
        ProcessInstanceEvent claim = reportClaim("POL-300-400", "COLLISION", 4_200_000, null);
        assertThatProcessInstance(byProcessId("expert-appraisal")).hasActiveElements("wait-for-report");

        processTest.increaseTime(Duration.ofDays(7).plusHours(1));
        String[] tried = new String[2];
        // the second order is placed and its wait (with a new 7-day timer) has started; the variable alone is not
        // enough: it is set before the step's end listener has published AppraisalOrdered and the wait starts
        assertThatProcessInstance(byProcessId("expert-appraisal"))
                .hasTerminatedElements("wait-for-report")   // the first wait, ended by its timer
                .hasActiveElements("wait-for-report")       // the second one
                .hasVariableSatisfies("appraisersTried", List.class, offices -> {
                    assertThat(offices).hasSize(2).doesNotHaveDuplicates();
                    tried[0] = (String) offices.get(0);
                    tried[1] = (String) offices.get(1);
                });

        processTest.increaseTime(Duration.ofDays(7).plusHours(1));

        assertThatProcessInstance(byProcessId("expert-appraisal")).isCompleted()
                .hasCompletedElements("record-no-appraisal", "appraisal-not-delivered");
        assertThatProcessInstance(claim)
                .hasActiveElements("assess-claim")
                .hasVariableSatisfies("appraisal", Map.class, appraisal -> {
                    assertThat(appraisal.get("status")).isEqualTo("NOT_DELIVERED");
                    assertThat((List<Object>) appraisal.get("appraisersTried")).containsExactly(tried[0], tried[1]);
                });
        assertThat(eventTypes(claim))
                .containsSubsequence("AppraisalOrdered", "AppraisalOrdered", "AppraisalNotDelivered")
                .doesNotContain("AppraisalReportReceived");
    }

    @Test
    void reportForTheReplacedOfficeIsNoLongerAccepted() throws IOException {
        reportClaim("POL-300-400", "COLLISION", 4_200_000, null);
        assertThatProcessInstance(byProcessId("expert-appraisal")).hasActiveElements("wait-for-report");

        processTest.increaseTime(Duration.ofDays(7).plusHours(1));
        assertThatProcessInstance(byProcessId("expert-appraisal"))   // second office ordered, its timer running
                .hasTerminatedElements("wait-for-report")   // the first wait, ended by its timer
                .hasActiveElements("wait-for-report")       // the second one
                .hasVariableSatisfies("appraisersTried", List.class, offices -> assertThat(offices).hasSize(2));
        processTest.increaseTime(Duration.ofDays(7).plusHours(1));
        assertThatProcessInstance(byProcessId("expert-appraisal")).isCompleted();

        // nothing waits any more: the correlation finds no subscription
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> deliverReport(sample("estimate-collision.pdf"), 1, false))
                .hasMessageContaining("404");
    }

    private void deliverReport(StoredDocument report, long assessedCostMinor, boolean totalLoss) {
        Map<String, Object> appraisalReport = new HashMap<>();
        appraisalReport.put("assessedCostMinor", assessedCostMinor);
        appraisalReport.put("totalLoss", totalLoss);
        appraisalReport.put("comment", "Rear door and sill, no structural damage");
        appraisalReport.put("document", report);
        client.newCorrelateMessageCommand()
                .messageName("appraisal-report-received")
                .correlationKey(CLAIM)
                .variables(Map.of("appraisalReport", appraisalReport))
                .send()
                .join();
    }
}
