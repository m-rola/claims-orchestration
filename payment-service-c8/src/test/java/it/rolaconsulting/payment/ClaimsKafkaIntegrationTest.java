package it.rolaconsulting.payment;

import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static io.camunda.process.test.api.assertions.ProcessInstanceSelectors.byProcessId;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.kafka.autoconfigure.KafkaConnectionDetails;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The contract is unchanged by the migration: ClaimSettled in, PaymentCompleted out. */
class ClaimsKafkaIntegrationTest extends PaymentTestSupport {

    @Autowired
    KafkaTemplate<String, String> kafka;
    @Autowired
    KafkaConnectionDetails kafkaConnection;
    @Autowired
    JsonMapper json;

    private void sendClaimSettled(UUID eventId) throws Exception {
        String event = json.writeValueAsString(Map.of(
                "eventId", eventId.toString(), "eventType", "ClaimSettled", "claimNumber", CLAIM,
                "occurredAt", "2026-12-06T10:00:00Z",
                "data", Map.of("policyNumber", "POL-2026-0001", "bankAccount", VALID_IBAN, "route", "FAST_TRACK",
                        "amountMinor", 450_000, "currency", "PLN")));
        var record = new ProducerRecord<>("claims.events", CLAIM, event);
        record.headers().add("eventType", "ClaimSettled".getBytes(StandardCharsets.UTF_8));
        kafka.send(record).get();
    }

    @Test
    void aClaimSettledDeliveredTwiceStartsOnePayoutAndPublishesTheOutcome() throws Exception {
        UUID eventId = UUID.randomUUID();
        sendClaimSettled(eventId);
        sendClaimSettled(eventId);   // at-least-once: a redelivery

        assertThatProcessInstance(byProcessId("payment")).isCompleted();
        await().atMost(Duration.ofSeconds(30)).until(() -> outboxEvents().size() == 1);
        Thread.sleep(1000);   // give the redelivered record time to be (not) processed
        assertThat(ledger()).containsExactly("BOOKING 450000");
        assertThat(outboxEvents()).containsExactly("PaymentCompleted");

        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, String.join(",", kafkaConnection.getBootstrapServers()),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of("payments.events"));
            ConsumerRecord<String, String> published = null;
            long deadline = System.currentTimeMillis() + 30_000;
            while (published == null && System.currentTimeMillis() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    published = record;
                }
            }
            assertThat(published).isNotNull();
            assertThat(published.key()).isEqualTo(CLAIM);
            JsonNode event = json.readTree(published.value());
            assertThat(event.get("eventType").asString()).isEqualTo("PaymentCompleted");
            assertThat(event.at("/data/paymentId").asString()).isEqualTo("PAY-2026-00000001");
            assertThat(event.at("/data/bankAccount").asString()).isEqualTo("PL** **** 6789");
        }
    }
}
