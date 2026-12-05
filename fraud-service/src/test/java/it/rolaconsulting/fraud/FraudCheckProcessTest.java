package it.rolaconsulting.fraud;

import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static io.camunda.process.test.api.assertions.ProcessInstanceSelectors.byProcessId;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.client.api.command.ProblemException;
import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.client.api.search.enums.UserTaskState;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FraudCheckProcessTest extends FraudCheckTestSupport {

    @Test
    void lowScoreIsClearedWithoutAnInvestigator() {
        ProcessInstanceEvent claim = claimWaitingForFraudCheck();

        start(UUID.randomUUID().toString(), request("GLASS", "2026-11-01", 120_000, false, List.of()));

        assertThatProcessInstance(byProcessId("fraud-check")).isCompleted()
                .hasNotActivatedElements("investigate-claim");
        assertThatProcessInstance(claim).isCompleted()
                .hasVariableSatisfies("fraudCheck", Map.class, check -> {
                    assertThat(check.get("result")).isEqualTo("CLEARED");
                    assertThat(((Number) check.get("score")).intValue()).isEqualTo(40);
                    assertThat(check.get("reasons")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST).containsExactly("EARLY_CLAIM");
                });
    }

    @Test
    void highScoreGoesToAnInvestigatorWhoseFindingsGoBackToTheClaim() {
        ProcessInstanceEvent claim = claimWaitingForFraudCheck();

        start(UUID.randomUUID().toString(), request("THEFT", "2026-06-01", 6_000_000, false, List.of()));

        assertThatProcessInstance(byProcessId("fraud-check")).hasActiveElements("investigate-claim")
                .hasVariableSatisfies("fraudAssessment", Map.class, assessment ->
                        assertThat(((Number) assessment.get("score")).intValue()).isEqualTo(50));
        long task = investigationTask();

        Map<String, Object> findings = Map.of("investigationResult", "CONFIRMED",
                "investigationNotes", "Vehicle sold abroad a week before the reported theft");
        assertThatThrownBy(() -> client.newCompleteUserTaskCommand(task).variables(findings).send().join())
                .hasMessageContaining("Assign the task to yourself");

        client.newAssignUserTaskCommand(task).assignee("tomasz").allowOverride(true).send().join();
        client.newCompleteUserTaskCommand(task).variables(findings).send().join();

        assertThatProcessInstance(claim).isCompleted()
                .hasVariableSatisfies("fraudCheck", Map.class, check -> {
                    assertThat(check.get("result")).isEqualTo("CONFIRMED");
                    assertThat(check.get("investigatedBy")).isEqualTo("tomasz");
                    assertThat(check.get("notes")).isEqualTo("Vehicle sold abroad a week before the reported theft");
                    assertThat(check.get("reasons")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST).containsExactly("THEFT", "HIGH_AMOUNT_NO_ESTIMATE");
                });
    }

    @Test
    void sameRequestDeliveredTwiceIsRejectedByTheEngine() {
        String eventId = UUID.randomUUID().toString();
        start(eventId, request("GLASS", "2026-11-01", 120_000, false, List.of()));

        assertThatThrownBy(() -> start(eventId, request("GLASS", "2026-11-01", 120_000, false, List.of())))
                .isInstanceOfSatisfying(ProblemException.class, e -> assertThat(e.code()).isEqualTo(409));
    }

    @Test
    void resultWaitsForAClaimThatIsNotWaitingYet() {
        start(UUID.randomUUID().toString(), request("GLASS", "2026-11-01", 120_000, false, List.of()));
        assertThatProcessInstance(byProcessId("fraud-check")).isCompleted();

        ProcessInstanceEvent claim = claimWaitingForFraudCheck();   // opens its subscription only now

        assertThatProcessInstance(claim).isCompleted();
    }

    /** What ClaimEventsListener does for a FraudCheckRequested event. */
    private void start(String eventId, Map<String, Object> data) {
        Map<String, Object> variables = new HashMap<>(data);
        variables.put("claimNumber", CLAIM);
        client.newPublishMessageCommand()
                .messageName("fraud-check-requested")
                .correlationKey(CLAIM)
                .messageId(eventId)
                .timeToLive(Duration.ofHours(1))
                .variables(variables)
                .send()
                .join();
    }

    private long investigationTask() {
        return org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> client.newUserTaskSearchRequest()
                        .filter(f -> f.elementId("investigate-claim").state(UserTaskState.CREATED))
                        .send().join().items(),
                items -> !items.isEmpty()).getFirst().getUserTaskKey();
    }
}
