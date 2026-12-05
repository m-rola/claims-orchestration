package it.rolaconsulting.claims.process;

import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static io.camunda.process.test.api.CamundaAssert.assertThatUserTask;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.process.test.api.assertions.UserTaskSelectors;
import it.rolaconsulting.claims.document.StoredDocument;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Paths through {@code claim-handling} with the real DMN tables, job workers, forms' output mappings and
 * task listeners. AI answers come from the replay recordings of the sample estimates.
 *
 * <p>Policies: POL-100-200 (collision, glass, vandalism; deductible 500 PLN), POL-300-400 (full cover,
 * no deductible), POL-500-600 (expired 2025). Money in grosze.
 */
class ClaimHandlingProcessTest extends ClaimProcessTestSupport {

    // --- fast track and AI signals -------------------------------------------------------------------

    @Test
    void smallClaimWithMatchingEstimateIsSettledAutomaticallyMinusDeductible() throws IOException {
        ProcessInstanceEvent claim = reportClaim("POL-100-200", "GLASS", 145_000, sample("estimate-glass.pdf"));
        pay(claim);

        assertThatProcessInstance(claim)
                .isCompleted()
                .hasCompletedElementsInOrder("load-policy", "check-coverage", "review-estimate", "determine-route",
                        "calculate-settlement", "request-payment", "wait-for-payment", "claim-paid")
                .hasVariable("route", "FAST_TRACK")
                .hasVariableSatisfies("estimateReview", Map.class, review -> {
                    assertThat(review.get("signals")).isEqualTo(List.of());
                    assertThat(review.get("source")).isEqualTo("replay");
                    assertThat(((Number) review.get("totalMinor")).longValue()).isEqualTo(145_000);
                })
                .hasVariableSatisfies("settlement", Map.class, settlement ->
                        assertThat(((Number) settlement.get("amountMinor")).longValue()).isEqualTo(95_000));
    }

    @Test
    void claimWithoutEstimateGoesToAdjuster() {
        ProcessInstanceEvent claim = reportClaim("POL-100-200", "GLASS", 145_000, null);

        assertThatProcessInstance(claim).isActive().hasActiveElements("assess-claim")
                .hasVariable("route", "ADJUSTER")
                .hasVariableSatisfies("estimateReview", Map.class, review ->
                        assertThat(review.get("signals")).isEqualTo(List.of("MISSING_ESTIMATE")));
    }

    @Test
    void estimateThatDoesNotMatchTheClaimGoesToAdjuster() throws IOException {
        // declared 1,450 PLN windscreen; the estimate repairs a headlamp and bumper for 3,980 PLN
        ProcessInstanceEvent claim = reportClaim("POL-100-200", "GLASS", 145_000, sample("estimate-mismatch.pdf"));

        assertThatProcessInstance(claim).isActive().hasActiveElements("assess-claim")
                .hasVariableSatisfies("estimateReview", Map.class, review ->
                        assertThat(review.get("signals")).isEqualTo(List.of("TOTAL_MISMATCH", "DAMAGE_INCONSISTENT")));
    }

    @Test
    void estimateWithoutAiAnswerGoesToAdjusterInsteadOfFailing() {
        StoredDocument unknown = documents.save("scan.pdf", "application/pdf",
                "%PDF-1.4 not a recorded document".getBytes(StandardCharsets.UTF_8));
        ProcessInstanceEvent claim = reportClaim("POL-100-200", "GLASS", 145_000, unknown);

        assertThatProcessInstance(claim).isActive().hasActiveElements("assess-claim")
                .hasNoActiveIncidents()
                .hasVariableSatisfies("estimateReview", Map.class, review ->
                        assertThat(review.get("signals")).isEqualTo(List.of("AI_UNAVAILABLE")));
    }

    // --- declined by rules ---------------------------------------------------------------------------

    @Test
    void damageTypeOutsideCoverageIsDeclinedWithoutCallingAi() {
        assertDeclined(reportClaim("POL-100-200", "THEFT", 90_000, null), "DAMAGE_NOT_COVERED");
    }

    @Test
    void incidentOutsidePolicyPeriodIsDeclined() {
        assertDeclined(reportClaim("POL-500-600", "COLLISION", 90_000, null), "POLICY_NOT_ACTIVE");
    }

    @Test
    void unknownPolicyIsDeclined() {
        assertDeclined(reportClaim("POL-999-999", "COLLISION", 90_000, null), "POLICY_NOT_FOUND");
    }

    @Test
    void claimNotAboveDeductibleIsDeclined() {
        assertDeclined(reportClaim("POL-100-200", "GLASS", 50_000, null), "BELOW_DEDUCTIBLE");
    }

    // --- adjuster ------------------------------------------------------------------------------------

    @Test
    void adjusterApprovalBelowFourEyesLimitIsSettledAtApprovedCost() throws IOException {
        ProcessInstanceEvent claim = reportClaim("POL-300-400", "COLLISION", 1_850_000, sample("estimate-collision.pdf"));
        long task = awaitTask(claim, "assess-claim");

        completeAs("anna", task, Map.of("decision", "APPROVE", "approvedCostPln", 9000.50, "comment", "Partial"));
        pay(claim);

        assertThatProcessInstance(claim)
                .isCompleted()
                .hasCompletedElements("claim-paid")
                .hasNotActivatedElements("confirm-assessment")
                .hasVariable("assessedBy", "anna")
                .hasVariableSatisfies("settlement", Map.class, settlement ->
                        assertThat(((Number) settlement.get("amountMinor")).longValue()).isEqualTo(900_050));
    }

    @Test
    void adjusterCanDeclineTheClaim() throws IOException {
        ProcessInstanceEvent claim = reportClaim("POL-300-400", "COLLISION", 1_850_000, sample("estimate-collision.pdf"));

        completeAs("anna", awaitTask(claim, "assess-claim"), Map.of("decision", "DECLINE", "comment", "Pre-existing damage"));

        assertThatProcessInstance(claim).isCompleted().hasCompletedElements("claim-rejected")
                .hasVariableSatisfies("assessment", Map.class, assessment -> assertThat(assessment)
                        .containsEntry("decision", "DECLINE")
                        .containsEntry("approvedCostMinor", null));
    }

    @Test
    void assessmentCannotBeCompletedWithoutAnAssignee() throws IOException {
        ProcessInstanceEvent claim = reportClaim("POL-300-400", "COLLISION", 1_850_000, sample("estimate-collision.pdf"));
        long task = awaitTask(claim, "assess-claim");

        assertThatThrownBy(() -> client.newCompleteUserTaskCommand(task)
                .variables(Map.of("decision", "DECLINE")).send().join())
                .hasMessageContaining("Assign the task to yourself");

        assertThatUserTask(UserTaskSelectors.byElementId("assess-claim", claim.getProcessInstanceKey())).isCreated();
        assertThatProcessInstance(claim).isActive().hasActiveElements("assess-claim");
    }

    // --- four-eyes -----------------------------------------------------------------------------------

    @Test
    void approvalAboveLimitNeedsASecondAdjuster() throws IOException {
        ProcessInstanceEvent claim = reportClaim("POL-300-400", "COLLISION", 1_850_000, sample("estimate-collision.pdf"));
        completeAs("anna", awaitTask(claim, "assess-claim"), Map.of("decision", "APPROVE", "approvedCostPln", 18500));

        long confirm = awaitTask(claim, "confirm-assessment");
        assertThatThrownBy(() -> completeAs("anna", confirm, Map.of("confirmation", "CONFIRM")))
                .hasMessageContaining("Four-eyes");
        assertThatProcessInstance(claim).isActive().hasActiveElements("confirm-assessment");

        completeAs("piotr", confirm, Map.of("confirmation", "CONFIRM"));
        pay(claim);

        assertThatProcessInstance(claim)
                .isCompleted()
                .hasCompletedElementsInOrder("assess-claim", "confirm-assessment", "calculate-settlement", "claim-paid")
                .hasVariableSatisfies("settlement", Map.class, settlement ->
                        assertThat(((Number) settlement.get("amountMinor")).longValue()).isEqualTo(1_850_000));
    }

    @Test
    void secondAdjusterCanReturnTheAssessment() throws IOException {
        ProcessInstanceEvent claim = reportClaim("POL-300-400", "COLLISION", 1_850_000, sample("estimate-collision.pdf"));
        completeAs("anna", awaitTask(claim, "assess-claim"), Map.of("decision", "APPROVE", "approvedCostPln", 18500));

        completeAs("piotr", awaitTask(claim, "confirm-assessment"),
                Map.of("confirmation", "RETURN", "confirmationComment", "Paint cost too high"));

        assertThatProcessInstance(claim).isActive().hasActiveElements("assess-claim")
                .hasVariableSatisfies("confirmation", Map.class, confirmation ->
                        assertThat(confirmation).containsEntry("result", "RETURN"));
    }
}
