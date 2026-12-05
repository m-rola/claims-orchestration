package it.rolaconsulting.claims.process;

import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static io.camunda.process.test.api.CamundaAssert.assertThatUserTask;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.process.test.api.assertions.UserTaskSelectors;
import it.rolaconsulting.claims.document.StoredDocument;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Time-dependent paths, with the engine clock moved forward: missing documents (reminders, closing after
 * 30 days) and the statutory 30-day deadline of art. 817 KC (escalation on day 21, breach on day 30).
 */
class DeadlinesAndDocumentsProcessTest extends ClaimProcessTestSupport {

    private static final String CLAIM = "CLM-2026-00000001";

    @Test
    void assessmentIsDueAtTheEndOfTheStatutoryDeadlineDay() throws IOException {
        ProcessInstanceEvent claim = adjusterClaim();
        long task = awaitTask(claim, "assess-claim");

        LocalDate[] deadline = new LocalDate[1];
        assertThatProcessInstance(claim).hasVariableSatisfies("statutoryDeadline", String.class, value -> {
            deadline[0] = LocalDate.parse(value);
            assertThat(deadline[0]).isBetween(LocalDate.now().plusDays(29), LocalDate.now().plusDays(31));
        });
        var dueDate = client.newUserTaskGetRequest(task).send().join().getDueDate()
                .atZoneSameInstant(ZoneId.of("Europe/Warsaw"));
        assertThat(dueDate.toLocalDate()).isEqualTo(deadline[0]);
        assertThat(dueDate.toLocalTime()).isEqualTo(LocalTime.of(23, 59, 59));
    }

    @Test
    void requestedDocumentsBringTheClaimBackToTheAdjuster() throws IOException {
        ProcessInstanceEvent claim = adjusterClaim();
        requestDocuments(claim);

        processTest.increaseTime(Duration.ofDays(7).plusHours(1));
        assertThatProcessInstance(claim).hasCompletedElements("send-reminder").hasVariable("remindersSent", 1);

        StoredDocument photos = sample("estimate-glass.pdf");   // any document will do
        client.newCorrelateMessageCommand()
                .messageName("documents-received")
                .correlationKey(CLAIM)
                .variables(Map.of("document", photos))
                .send()
                .join();

        assertThatProcessInstance(claim)
                .isActive()
                .hasCompletedElements("wait-for-documents")
                .hasActiveElements("assess-claim")
                .hasVariableSatisfies("receivedDocuments", List.class, received -> {
                    assertThat(received).hasSize(1);
                    assertThat(((Map<?, ?>) received.getFirst()).get("id")).isEqualTo(photos.id());
                });
        assertThat(eventTypes(claim)).containsExactly("ClaimReported", "ClaimRouted", "DocumentsRequested",
                "DocumentsReminderSent", "DocumentsReceived");
        assertThat(jdbc.sql("""
                        SELECT payload->'data'->'document'->>'id' FROM outbox_event
                        WHERE (payload->>'processInstanceKey')::bigint = :key AND event_type = 'DocumentsReceived'
                        """).param("key", claim.getProcessInstanceKey()).query(String.class).single())
                .isEqualTo(photos.id());
    }

    @Test
    void claimWithoutDocumentsIsClosedAfter30DaysWithThreeReminders() throws IOException {
        ProcessInstanceEvent claim = adjusterClaim();
        requestDocuments(claim);

        for (int reminder = 1; reminder <= 3; reminder++) {
            processTest.increaseTime(Duration.ofDays(7));
            assertThatProcessInstance(claim).hasVariable("remindersSent", reminder);
        }
        processTest.increaseTime(Duration.ofDays(9).plusHours(1));

        assertThatProcessInstance(claim)
                .isCompleted()
                .hasCompletedElements("claim-abandoned")
                .hasVariable("remindersSent", 3);
        // the day-21 escalation still open at that moment ends with the claim (terminate end event)
        assertThatUserTask(UserTaskSelectors.byElementId("review-overdue-claim", claim.getProcessInstanceKey()))
                .isCanceled();
        assertThat(eventTypes(claim))
                .startsWith("ClaimReported", "ClaimRouted", "DocumentsRequested")
                .containsOnlyOnce("ClaimEscalated", "StatutoryDeadlineMissed", "ClaimAbandoned")
                .filteredOn("DocumentsReminderSent"::equals).hasSize(3);
    }

    @Test
    void claimStillOpenOnDay21IsEscalatedToTeamLeadWhileTheAdjusterKeepsWorking() throws IOException {
        ProcessInstanceEvent claim = adjusterClaim();
        awaitTask(claim, "assess-claim");

        processTest.increaseTime(Duration.ofDays(21).plusHours(1));

        long escalation = awaitTask(claim, "review-overdue-claim");
        assertThat(client.newUserTaskGetRequest(escalation).send().join().getCandidateGroups())
                .containsExactly("team-leads");
        assertThatProcessInstance(claim).hasActiveElements("assess-claim", "review-overdue-claim");

        completeAs("ewa", escalation, Map.of("action", "Reassigned to Piotr, policyholder called"));

        assertThatProcessInstance(claim)
                .isActive()
                .hasCompletedElements("escalation-handled")
                .hasActiveElements("assess-claim")
                .hasVariable("escalationAction", "Reassigned to Piotr, policyholder called");
    }

    @Test
    void missedDeadlineIsRecordedOnDay30() throws IOException {
        ProcessInstanceEvent claim = adjusterClaim();
        awaitTask(claim, "assess-claim");

        processTest.increaseTime(Duration.ofDays(30).plusHours(1));

        assertThatProcessInstance(claim)
                .isActive()
                .hasCompletedElements("record-deadline-breach")
                .hasActiveElements("assess-claim")
                .hasVariable("statutoryDeadlineMissed", true);
    }

    @Test
    void settledClaimLeavesNoTimersBehind() throws IOException {
        ProcessInstanceEvent claim = reportClaim("POL-100-200", "GLASS", 145_000, sample("estimate-glass.pdf"));
        pay(claim);
        assertThatProcessInstance(claim).isCompleted();

        processTest.increaseTime(Duration.ofDays(31));

        assertThatProcessInstance(claim).hasNotActivatedElements("review-overdue-claim", "record-deadline-breach");
    }

    // a covered collision of 18,500 PLN with a clean estimate: always goes to an adjuster
    private ProcessInstanceEvent adjusterClaim() throws IOException {
        return reportClaim("POL-300-400", "COLLISION", 1_850_000, sample("estimate-collision.pdf"));
    }

    private void requestDocuments(ProcessInstanceEvent claim) {
        completeAs("anna", awaitTask(claim, "assess-claim"),
                Map.of("decision", "REQUEST_DOCUMENTS", "requestedDocuments", "Photos of the damage"));
        assertThatProcessInstance(claim)
                .hasCompletedElements("request-documents")
                .hasActiveElements("wait-for-documents")
                .hasVariableSatisfies("assessment", Map.class, assessment ->
                        assertThat(assessment).containsEntry("requestedDocuments", "Photos of the damage"));
    }

}
