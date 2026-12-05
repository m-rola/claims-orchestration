package it.rolaconsulting.fraud;

import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.camunda.client.api.response.ProcessInstanceEvent;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/** From the claims.events topic to the claim's answer, through the real Kafka listener. */
class ClaimEventsListenerTest extends FraudCheckTestSupport {

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    JsonMapper json;

    @Test
    void fraudCheckRequestedOnKafkaStartsOneCheckEvenWhenDeliveredTwice() throws Exception {
        ProcessInstanceEvent claim = claimWaitingForFraudCheck();
        String eventId = UUID.randomUUID().toString();

        send("ClaimReported", UUID.randomUUID().toString(), Map.of("policyNumber", "POL-700-800"));   // ignored
        send("FraudCheckRequested", eventId, request("GLASS", "2026-11-01", 120_000, false, List.of()));
        send("FraudCheckRequested", eventId, request("GLASS", "2026-11-01", 120_000, false, List.of()));   // redelivered

        assertThatProcessInstance(claim).isCompleted()
                .hasVariableSatisfies("fraudCheck", Map.class, check -> assertThat(check.get("result")).isEqualTo("CLEARED"));
        await().pollDelay(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(client.newProcessInstanceSearchRequest()
                        .filter(f -> f.processDefinitionId("fraud-check"))
                        .send().join().items()).hasSize(1));
    }

    private void send(String eventType, String eventId, Map<String, Object> data) throws Exception {
        String envelope = json.writeValueAsString(Map.of(
                "eventId", eventId, "eventType", eventType, "claimNumber", CLAIM,
                "occurredAt", "2026-11-20T10:00:00Z", "processInstanceKey", 1, "data", data));
        var record = new ProducerRecord<>("claims.events", CLAIM, envelope);
        record.headers().add("eventType", eventType.getBytes(StandardCharsets.UTF_8));
        record.headers().add("eventId", eventId.getBytes(StandardCharsets.UTF_8));
        kafka.send(record).get();
    }
}
