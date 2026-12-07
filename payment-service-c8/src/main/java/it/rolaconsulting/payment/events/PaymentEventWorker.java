package it.rolaconsulting.payment.events;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.api.response.ActivatedJob;
import it.rolaconsulting.payment.bank.Iban;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Was {@code ${paymentEvents.publish(execution, '...')}}, which wrote the outbox row in the engine's
 * transaction. Here the row is written by a job: the event id is derived from the payment id and the event type
 * (each happens once per payout), so a retried job, or the step run again as a new job, finds its row instead
 * of adding one. The event type is a task header.
 */
@Component
public class PaymentEventWorker {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventWorker.class);

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    PaymentEventWorker(JdbcClient jdbc, JsonMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    static UUID eventId(String paymentId, String eventType) {
        return UUID.nameUUIDFromBytes(("payments-" + paymentId + "-" + eventType).getBytes(StandardCharsets.UTF_8));
    }

    @JobWorker(type = "publish-payment-event")
    public void publish(ActivatedJob job) {
        String eventType = job.getCustomHeaders().get("eventType");
        Map<String, Object> v = job.getVariablesAsMap();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("paymentId", v.get("paymentId"));
        data.put("amountMinor", v.get("amountMinor"));
        switch (eventType) {
            case "PaymentCompleted" -> {
                data.put("transferId", v.get("transferId"));
                data.put("bankAccount", Iban.mask((String) v.get("bankAccount")));
                data.put("paidAt", clock.instant().toString());
            }
            case "PaymentCancelled" -> data.put("reason", v.get("approvalComment") == null
                    || v.get("approvalComment").toString().isBlank()
                    ? "Payout not approved by treasury" : v.get("approvalComment"));
            default -> throw new IllegalStateException("Unknown payment event " + eventType);
        }
        String claimNumber = (String) v.get("claimNumber");
        UUID eventId = eventId((String) v.get("paymentId"), eventType);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId.toString());
        envelope.put("eventType", eventType);
        envelope.put("claimNumber", claimNumber);
        envelope.put("occurredAt", clock.instant().toString());
        envelope.put("processInstanceKey", job.getProcessInstanceKey());
        envelope.put("data", data);
        jdbc.sql("""
                        INSERT INTO payment_outbox (event_id, job_key, claim_number, event_type, payload)
                        VALUES (:eventId, :jobKey, :claimNumber, :eventType, CAST(:payload AS json))
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                .param("eventId", eventId).param("jobKey", job.getKey()).param("claimNumber", claimNumber)
                .param("eventType", eventType).param("payload", json.writeValueAsString(envelope))
                .update();
        log.info("Payout {}: {}", claimNumber, eventType);
    }
}
