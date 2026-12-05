package it.rolaconsulting.payment;

import static org.camunda.bpm.engine.test.assertions.bpmn.BpmnAwareTests.init;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.camunda.bpm.engine.ProcessEngine;
import org.camunda.bpm.engine.RuntimeService;
import org.camunda.bpm.engine.runtime.ProcessInstance;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The job executor is off in tests: asynchronous continuations and timers wait until a test executes them, so
 * every step is deterministic. Each test uses its own claim number; the database is shared.
 */
@SpringBootTest(properties = "camunda.bpm.job-execution.enabled=false")
@Import(TestInfrastructure.class)
public abstract class PaymentTestSupport {

    public static final String VALID_IBAN = "PL48109010140000000123456789";
    public static final String OTHER_VALID_IBAN = "PL47114020040000340298765432";

    private static final AtomicInteger CLAIMS = new AtomicInteger();

    @Autowired
    protected ProcessEngine engine;
    @Autowired
    protected RuntimeService runtime;
    @Autowired
    protected JdbcTemplate jdbc;

    @BeforeEach
    void initAssertions() {
        init(engine);
    }

    protected static String newClaimNumber() {
        return "CLM-2026-%08d".formatted(System.nanoTime() % 100_000_000L + CLAIMS.incrementAndGet());
    }

    protected ProcessInstance startPayout(String claimNumber, long amountMinor, String bankAccount) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("claimNumber", claimNumber);
        variables.put("policyNumber", "POL-2026-0001");
        variables.put("amountMinor", amountMinor);
        variables.put("currency", "PLN");
        variables.put("bankAccount", bankAccount);
        return runtime.startProcessInstanceByKey("payment", claimNumber, variables);
    }

    protected List<String> ledger(String claimNumber) {
        return jdbc.queryForList("SELECT kind || ' ' || amount_minor FROM ledger_entry WHERE claim_number = ? ORDER BY id",
                String.class, claimNumber);
    }

    protected List<String> outboxEvents(String claimNumber) {
        return jdbc.queryForList("SELECT event_type FROM payment_outbox WHERE claim_number = ? ORDER BY created_at",
                String.class, claimNumber);
    }
}
