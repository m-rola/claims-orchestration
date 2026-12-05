package it.rolaconsulting.claims.process;

import org.springframework.context.annotation.Import;
import it.rolaconsulting.claims.TestInfrastructure;
import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static io.camunda.process.test.api.CamundaAssert.assertThatUserTask;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.client.api.search.enums.UserTaskState;
import io.camunda.process.test.api.CamundaProcessTestContext;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import io.camunda.process.test.api.assertions.UserTaskSelectors;
import it.rolaconsulting.claims.document.DocumentStore;
import it.rolaconsulting.claims.document.StoredDocument;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.util.List;

/** Shared setup for process tests: real workers, DMN, forms' mappings and listeners; AI from replay recordings. */
@SpringBootTest(properties = "claims.documents.directory=target/test-documents")
@CamundaSpringProcessTest
@Import(TestInfrastructure.class)
abstract class ClaimProcessTestSupport {

    static final Path SAMPLES = Path.of("../samples/estimates");

    @Autowired
    CamundaClient client;

    @Autowired
    CamundaProcessTestContext processTest;

    @Autowired
    DocumentStore documents;

    @Autowired
    JdbcClient jdbc;

    /**
     * Camunda Process Test resets the engine before each test, so job and instance keys start again from the
     * same values; the outbox (keyed by job key) is cleared with it.
     */
    @BeforeEach
    void clearOutbox() {
        jdbc.sql("DELETE FROM outbox_event").update();
    }

    // --- helpers -------------------------------------------------------------------------------------

    StoredDocument sample(String name) throws IOException {
        return documents.save(name, "application/pdf", Files.readAllBytes(SAMPLES.resolve(name)));
    }

    ProcessInstanceEvent reportClaim(String policyNumber, String damageType, long amountMinor,
                                             StoredDocument estimate) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("claimNumber", "CLM-2026-00000001");
        variables.put("policyNumber", policyNumber);
        variables.put("incidentDate", "2026-11-20");
        variables.put("damageType", damageType);
        variables.put("description", "Windscreen cracked by a stone");
        variables.put("estimatedAmountMinor", amountMinor);
        variables.put("estimateDocument", estimate);
        return client.newCreateInstanceCommand()
                .bpmnProcessId("claim-handling")
                .latestVersion()
                .variables(variables)
                .send()
                .join();
    }

    long awaitTask(ProcessInstanceEvent claim, String elementId) {
        assertThatUserTask(UserTaskSelectors.byElementId(elementId, claim.getProcessInstanceKey())).isCreated();
        return client.newUserTaskSearchRequest()
                .filter(filter -> filter.processInstanceKey(claim.getProcessInstanceKey())
                        .elementId(elementId)
                        .state(UserTaskState.CREATED))
                .send()
                .join()
                .items()
                .getFirst()
                .getUserTaskKey();
    }

    void completeAs(String adjuster, long task, Map<String, Object> formValues) {
        client.newAssignUserTaskCommand(task).assignee(adjuster).allowOverride(true).send().join();
        client.newCompleteUserTaskCommand(task).variables(formValues).send().join();
    }

    static void assertDeclined(ProcessInstanceEvent claim, String reason) {
        assertThatProcessInstance(claim)
                .isCompleted()
                .hasCompletedElements("claim-declined")
                .hasNotActivatedElements("review-estimate", "determine-route")
                .hasVariableSatisfies("coverage", Map.class, coverage -> assertThat(coverage)
                        .containsEntry("covered", false)
                        .containsEntry("declineReason", reason));
    }

    /**
     * Domain event types written to the outbox for the claim, in order, from every process that handled it
     * (the outbox is cleared before each test, and every test uses the same claim number).
     */
    List<String> eventTypes(ProcessInstanceEvent claim) {
        return jdbc.sql("""
                        SELECT event_type FROM outbox_event
                        WHERE claim_number = :claimNumber
                        ORDER BY created_at, job_key
                        """)
                .param("claimNumber", "CLM-2026-00000001")
                .query(String.class)
                .list();
    }

    /**
     * What payment-service does through Kafka once the payout is made (the Camunda 7 side has its own tests):
     * the claim waiting for payment gets the {@code payment-completed} message.
     */
    void pay(ProcessInstanceEvent claim) {
        assertThatProcessInstance(claim).hasActiveElements("wait-for-payment");
        client.newPublishMessageCommand()
                .messageName("payment-completed")
                .correlationKey("CLM-2026-00000001")
                .variables(Map.of("payment", Map.of("paymentId", "PAY-TEST-1", "paidAt", "2026-11-21T10:00:00Z")))
                .send()
                .join();
    }
}
