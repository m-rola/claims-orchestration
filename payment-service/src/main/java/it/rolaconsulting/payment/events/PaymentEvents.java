package it.rolaconsulting.payment.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.rolaconsulting.payment.bank.Iban;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * {@code ${paymentEvents.publish(execution, 'PaymentCompleted')}}: writes the event to the outbox.
 *
 * <p>Unlike Camunda 8, where the engine is a separate cluster, Camunda 7 runs in this application's database
 * transaction: the outbox row commits atomically with the process state — a true transactional outbox. If the
 * transaction rolls back, there is no event. This is one of the things a migration has to replace.
 */
@Component("paymentEvents")
public class PaymentEvents {

    private static final Logger log = LoggerFactory.getLogger(PaymentEvents.class);

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    PaymentEvents(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void publish(DelegateExecution execution, String eventType) throws JsonProcessingException {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("paymentId", execution.getVariable("paymentId"));
        data.put("amountMinor", execution.getVariable("amountMinor"));
        switch (eventType) {
            case "PaymentCompleted" -> {
                data.put("transferId", execution.getVariable("transferId"));
                data.put("bankAccount", Iban.mask((String) execution.getVariable("bankAccount")));
                data.put("paidAt", Instant.now().toString());
            }
            case "PaymentCancelled" -> data.put("reason", execution.getVariable("approvalComment") == null
                    ? "Payout not approved by treasury" : execution.getVariable("approvalComment"));
            default -> throw new IllegalArgumentException("Unknown payment event " + eventType);
        }
        String claimNumber = execution.getProcessBusinessKey();
        Map<String, Object> envelope = new LinkedHashMap<>();
        UUID eventId = UUID.randomUUID();   // the row is written once: it commits with the step or not at all
        envelope.put("eventId", eventId.toString());
        envelope.put("eventType", eventType);
        envelope.put("claimNumber", claimNumber);
        envelope.put("occurredAt", Instant.now().toString());
        envelope.put("processInstanceId", execution.getProcessInstanceId());
        envelope.put("data", data);
        jdbc.update("INSERT INTO payment_outbox (event_id, claim_number, event_type, payload) VALUES (?, ?, ?, CAST(? AS json))",
                eventId, claimNumber, eventType, json.writeValueAsString(envelope));
        log.info("Payout {}: {}", claimNumber, eventType);
    }
}
