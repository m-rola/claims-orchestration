package it.rolaconsulting.payment.events;

import io.camunda.client.CamundaClient;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Starts a payout for every {@code ClaimSettled}, in the Camunda 7 service's consumer group: after the cutover
 * it continues from where that service stopped.
 *
 * <p>The inbox row and the start are no longer one transaction (the engine is remote). The row is inserted
 * first and committed only after Camunda accepted the start; if Camunda fails, the row rolls back and Kafka
 * redelivers. The remaining gap — Camunda accepted, then the commit failed — would start a second payout for a
 * redelivered event; the business id (claim number) makes it visible in Operate, and docs/adr/0009 discusses it.
 */
@Component
class ClaimEventsListener {

    private static final Logger log = LoggerFactory.getLogger(ClaimEventsListener.class);

    private final JdbcClient jdbc;
    private final CamundaClient camunda;
    private final JsonMapper json;

    ClaimEventsListener(JdbcClient jdbc, CamundaClient camunda, JsonMapper json) {
        this.jdbc = jdbc;
        this.camunda = camunda;
        this.json = json;
    }

    @KafkaListener(topics = "${payments.claims-events-topic}", groupId = "${payments.consumer-group}")
    @Transactional
    public void on(ConsumerRecord<String, String> record) {
        Header type = record.headers().lastHeader("eventType");
        if (type == null || !"ClaimSettled".equals(new String(type.value(), StandardCharsets.UTF_8))) {
            return;
        }
        JsonNode event = json.readTree(record.value());
        String eventId = event.get("eventId").asString();
        String claimNumber = event.get("claimNumber").asString();
        int inserted = jdbc.sql("INSERT INTO processed_claim_event (event_id) VALUES (:id) ON CONFLICT DO NOTHING")
                .param("id", eventId).update();
        if (inserted == 0) {
            log.info("Claim {}: event {} already handled", claimNumber, eventId);
            return;
        }
        JsonNode data = event.get("data");
        Map<String, Object> variables = new HashMap<>();
        variables.put("claimNumber", claimNumber);
        variables.put("policyNumber", data.path("policyNumber").asString(null));
        variables.put("amountMinor", data.get("amountMinor").asLong());
        variables.put("currency", data.path("currency").asString("PLN"));
        variables.put("bankAccount", data.path("bankAccount").isNull() ? null : data.path("bankAccount").asString(null));
        variables.put("claimSettledEventId", eventId);
        camunda.newCreateInstanceCommand()
                .bpmnProcessId("payment")
                .latestVersion()
                .businessId(claimNumber)
                .variables(variables)
                .send()
                .join();
        log.info("Claim {}: payout started", claimNumber);
    }
}
