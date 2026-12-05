package it.rolaconsulting.payment.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.camunda.bpm.engine.RuntimeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Starts a payout for every {@code ClaimSettled} event of the Camunda 8 claims system.
 *
 * <p>Inbox in the same transaction as the process start: the event id is inserted into
 * {@code processed_claim_event} and the instance is started in one database transaction, so a redelivered
 * event starts nothing — exactly-once effect on an at-least-once topic.
 */
@Component
class ClaimEventsListener {

    private static final Logger log = LoggerFactory.getLogger(ClaimEventsListener.class);

    private final JdbcTemplate jdbc;
    private final RuntimeService runtime;
    private final ObjectMapper json;

    ClaimEventsListener(JdbcTemplate jdbc, RuntimeService runtime, ObjectMapper json) {
        this.jdbc = jdbc;
        this.runtime = runtime;
        this.json = json;
    }

    @KafkaListener(topics = "${payments.claims-events-topic}", groupId = "payment-service")
    @Transactional
    public void on(ConsumerRecord<String, String> record) throws Exception {
        Header type = record.headers().lastHeader("eventType");
        if (type == null || !"ClaimSettled".equals(new String(type.value(), StandardCharsets.UTF_8))) {
            return;
        }
        JsonNode event = json.readTree(record.value());
        String eventId = event.get("eventId").asText();
        String claimNumber = event.get("claimNumber").asText();
        int inserted = jdbc.update("INSERT INTO processed_claim_event (event_id) VALUES (?) ON CONFLICT DO NOTHING", eventId);
        if (inserted == 0) {
            log.info("Claim {}: event {} already handled", claimNumber, eventId);
            return;
        }
        JsonNode data = event.get("data");
        Map<String, Object> variables = new HashMap<>();
        variables.put("claimNumber", claimNumber);
        variables.put("policyNumber", data.path("policyNumber").asText(null));
        variables.put("amountMinor", data.get("amountMinor").asLong());
        variables.put("currency", data.path("currency").asText("PLN"));
        variables.put("bankAccount", data.path("bankAccount").isNull() ? null : data.path("bankAccount").asText(null));
        variables.put("claimSettledEventId", eventId);
        runtime.startProcessInstanceByKey("payment", claimNumber, variables);
        log.info("Claim {}: payout started", claimNumber);
    }
}
