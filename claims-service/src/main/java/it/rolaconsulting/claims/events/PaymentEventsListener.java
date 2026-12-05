package it.rolaconsulting.claims.events;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.command.ProblemException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The payment process runs on Camunda 7 (payment-service) and cannot send a message to this Camunda 8 cluster:
 * it publishes {@code payments.events} on Kafka, and this listener turns the outcome into a message for the
 * waiting claim. Message id = event id, so a redelivered record is rejected by Zeebe instead of correlating twice;
 * the time to live covers an answer that arrives before the claim waits.
 */
@Component
class PaymentEventsListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventsListener.class);

    private static final Map<String, String> MESSAGES = Map.of(
            "PaymentCompleted", "payment-completed",
            "PaymentCancelled", "payment-cancelled");

    private final CamundaClient camunda;
    private final JsonMapper json;

    PaymentEventsListener(CamundaClient camunda, JsonMapper json) {
        this.camunda = camunda;
        this.json = json;
    }

    @KafkaListener(topics = "${claims.events.payments-topic}", groupId = "claims-service")
    void on(ConsumerRecord<String, String> record) {
        Header type = record.headers().lastHeader("eventType");
        String message = type == null ? null : MESSAGES.get(new String(type.value(), StandardCharsets.UTF_8));
        if (message == null) {
            return;
        }
        JsonNode event = json.readTree(record.value());
        String claimNumber = event.get("claimNumber").asString();
        try {
            camunda.newPublishMessageCommand()
                    .messageName(message)
                    .correlationKey(claimNumber)
                    .messageId(event.get("eventId").asString())
                    .timeToLive(Duration.ofDays(1))
                    .variables(Map.of("payment", json.convertValue(event.get("data"), Map.class)))
                    .send()
                    .join();
            log.info("Claim {}: {}", claimNumber, message);
        } catch (ProblemException e) {
            if (e.code() != 409) {
                throw e;   // retried by the container, not skipped
            }
        }
    }
}
