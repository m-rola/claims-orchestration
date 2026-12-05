package it.rolaconsulting.fraud;

import io.camunda.client.CamundaClient;
import io.camunda.client.api.command.ProblemException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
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
 * Starts a fraud check for every {@code FraudCheckRequested} event of the claims system.
 *
 * <p>The event is published as the message that starts the {@code fraud-check} process, with the event id as the
 * message id: Kafka delivers at least once, Zeebe rejects a message id it already has — so a redelivered event
 * does not start a second check.
 */
@Component
class ClaimEventsListener {

    static final String FRAUD_CHECK_REQUESTED = "fraud-check-requested";

    private static final Logger log = LoggerFactory.getLogger(ClaimEventsListener.class);

    private final CamundaClient camunda;
    private final JsonMapper json;

    ClaimEventsListener(CamundaClient camunda, JsonMapper json) {
        this.camunda = camunda;
        this.json = json;
    }

    @KafkaListener(topics = "${fraud.claims-events-topic}", groupId = "fraud-service")
    void on(ConsumerRecord<String, String> record) {
        Header type = record.headers().lastHeader("eventType");
        if (type == null || !"FraudCheckRequested".equals(new String(type.value(), StandardCharsets.UTF_8))) {
            return;   // the other claim events are not for us
        }
        JsonNode event = json.readTree(record.value());
        String claimNumber = event.get("claimNumber").asString();
        String eventId = event.get("eventId").asString();

        Map<String, Object> variables = new HashMap<>(json.convertValue(event.get("data"), Map.class));
        variables.put("claimNumber", claimNumber);
        variables.put("requestEventId", eventId);
        try {
            camunda.newPublishMessageCommand()
                    .messageName(FRAUD_CHECK_REQUESTED)
                    .correlationKey(claimNumber)
                    .messageId(eventId)
                    .timeToLive(Duration.ofHours(1))
                    .variables(variables)
                    .send()
                    .join();
            log.info("Claim {}: fraud check started", claimNumber);
        } catch (ProblemException e) {
            if (e.code() != 409) {
                throw e;   // the container retries (see KafkaConfiguration); the event is not skipped
            }
            log.info("Claim {}: event {} already handled", claimNumber, eventId);
        }
    }
}
