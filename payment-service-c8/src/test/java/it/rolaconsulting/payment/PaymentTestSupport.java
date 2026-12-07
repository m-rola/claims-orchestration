package it.rolaconsulting.payment;

import static org.awaitility.Awaitility.await;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.response.ProcessInstanceEvent;
import io.camunda.client.api.search.enums.UserTaskState;
import io.camunda.process.test.api.CamundaProcessTestContext;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Real workers against Camunda Process Test; the same cases as the Camunda 7 tests, on the migrated model. */
@SpringBootTest
@CamundaSpringProcessTest
@Import(TestInfrastructure.class)
public abstract class PaymentTestSupport {

    public static final String CLAIM = "CLM-2026-00000001";
    public static final String VALID_IBAN = "PL48109010140000000123456789";
    public static final String OTHER_VALID_IBAN = "PL47114020040000340298765432";

    @Autowired
    protected CamundaClient client;
    @Autowired
    protected CamundaProcessTestContext processTest;
    @Autowired
    protected JdbcClient jdbc;

    /** Camunda Process Test resets the engine per test, so payment ids and job keys repeat: the tables are cleared. */
    @BeforeEach
    void clearTables() {
        jdbc.sql("DELETE FROM ledger_entry").update();
        jdbc.sql("DELETE FROM payment_outbox").update();
        jdbc.sql("DELETE FROM processed_claim_event").update();
    }

    protected ProcessInstanceEvent startPayout(long amountMinor, String bankAccount) {
        return client.newCreateInstanceCommand()
                .bpmnProcessId("payment")
                .latestVersion()
                .variables(variables(amountMinor, bankAccount))
                .send()
                .join();
    }

    protected static Map<String, Object> variables(long amountMinor, String bankAccount) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("claimNumber", CLAIM);
        variables.put("policyNumber", "POL-2026-0001");
        variables.put("amountMinor", amountMinor);
        variables.put("currency", "PLN");
        variables.put("bankAccount", bankAccount);
        return variables;
    }

    /** The open task at the element (a loop can leave completed ones there). */
    protected long awaitTask(ProcessInstanceEvent payout, String elementId) {
        return await().atMost(Duration.ofSeconds(30)).until(() -> client.newUserTaskSearchRequest()
                        .filter(f -> f.processInstanceKey(payout.getProcessInstanceKey()).elementId(elementId)
                                .state(UserTaskState.CREATED))
                        .send().join().items(), tasks -> !tasks.isEmpty())
                .getFirst().getUserTaskKey();
    }

    protected void complete(ProcessInstanceEvent payout, String elementId, Map<String, Object> formValues) {
        long task = awaitTask(payout, elementId);
        client.newAssignUserTaskCommand(task).assignee("marta").allowOverride(true).send().join();
        client.newCompleteUserTaskCommand(task).variables(formValues).send().join();
    }

    protected List<String> ledger() {
        return jdbc.sql("SELECT kind || ' ' || amount_minor FROM ledger_entry WHERE claim_number = :c ORDER BY id")
                .param("c", CLAIM).query(String.class).list();
    }

    protected List<String> outboxEvents() {
        return jdbc.sql("SELECT event_type FROM payment_outbox WHERE claim_number = :c ORDER BY created_at")
                .param("c", CLAIM).query(String.class).list();
    }
}
