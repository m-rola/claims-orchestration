package it.rolaconsulting.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.camunda.bpm.engine.ManagementService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.kafka.KafkaConnectionDetails;
import org.springframework.kafka.core.KafkaTemplate;

/** The contract with the Camunda 8 claims system: ClaimSettled in, PaymentCompleted out. */
class ClaimsKafkaIntegrationTest extends PaymentTestSupport {

    @Autowired
    KafkaTemplate<String, String> kafka;
    @Autowired
    KafkaConnectionDetails kafkaConnection;
    @Autowired
    ManagementService management;
    @Autowired
    ObjectMapper json;

    private void sendClaimSettled(String claim, UUID eventId) throws Exception {
        String event = json.writeValueAsString(Map.of(
                "eventId", eventId.toString(),
                "eventType", "ClaimSettled",
                "claimNumber", claim,
                "occurredAt", "2026-12-06T10:00:00Z",
                "data", Map.of("policyNumber", "POL-2026-0001", "bankAccount", VALID_IBAN, "route", "FAST_TRACK",
                        "amountMinor", 450_000, "currency", "PLN")));
        var record = new ProducerRecord<>("claims.events", claim, event);
        record.headers().add("eventType", "ClaimSettled".getBytes(StandardCharsets.UTF_8));
        kafka.send(record).get();
    }

    @Test
    void aClaimSettledDeliveredTwiceStartsOnePayout() throws Exception {
        String claim = newClaimNumber();
        UUID eventId = UUID.randomUUID();

        sendClaimSettled(claim, eventId);
        sendClaimSettled(claim, eventId);   // at-least-once: a redelivery

        await().atMost(Duration.ofSeconds(30)).until(() ->
                jdbc.queryForObject("SELECT count(*) FROM processed_claim_event WHERE event_id = ?", Integer.class,
                        eventId.toString()) == 1
                        && runtime.createProcessInstanceQuery().processInstanceBusinessKey(claim).count() == 1);
        // give the redelivered record time to be (not) processed
        Thread.sleep(1000);
        assertThat(runtime.createProcessInstanceQuery().processInstanceBusinessKey(claim).count()).isEqualTo(1);
        var payout = runtime.createProcessInstanceQuery().processInstanceBusinessKey(claim).singleResult();
        assertThat(runtime.getVariables(payout.getId()))
                .containsEntry("amountMinor", 450_000L)
                .containsEntry("bankAccount", VALID_IBAN)
                .containsEntry("claimSettledEventId", eventId.toString());
    }

    @Test
    void ignoresOtherClaimEvents() throws Exception {
        String claim = newClaimNumber();
        var record = new ProducerRecord<>("claims.events", claim, "{\"eventType\":\"ClaimReported\"}");
        record.headers().add("eventType", "ClaimReported".getBytes(StandardCharsets.UTF_8));
        kafka.send(record).get();
        sendClaimSettled(claim, UUID.randomUUID());   // same partition (same key), after the other one

        await().atMost(Duration.ofSeconds(30)).until(() ->
                runtime.createProcessInstanceQuery().processInstanceBusinessKey(claim).count() == 1);
    }

    @Test
    void publishesPaymentCompletedToPaymentsEvents() throws Exception {
        String claim = newClaimNumber();
        var payout = startPayout(claim, 450_000L, VALID_IBAN);
        String job = management.createJobQuery().processInstanceId(payout.getId()).singleResult().getId();
        management.executeJob(job);

        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, String.join(",", kafkaConnection.getBootstrapServers()),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of("payments.events"));
            ConsumerRecord<String, String> published = null;
            long deadline = System.currentTimeMillis() + 30_000;
            while (published == null && System.currentTimeMillis() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (claim.equals(record.key())) {
                        published = record;
                    }
                }
            }
            assertThat(published).as("PaymentCompleted for " + claim).isNotNull();
            assertThat(new String(published.headers().lastHeader("eventType").value(), StandardCharsets.UTF_8))
                    .isEqualTo("PaymentCompleted");
            JsonNode event = json.readTree(published.value());
            assertThat(event.get("claimNumber").asText()).isEqualTo(claim);
            assertThat(event.at("/data/paymentId").asText()).isEqualTo("PAY-" + claim.substring(4));
            assertThat(event.at("/data/amountMinor").asLong()).isEqualTo(450_000L);
            assertThat(event.at("/data/bankAccount").asText()).isEqualTo("PL** **** 6789");
            assertThat(event.at("/data/paidAt").asText()).isNotBlank();
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "SELECT published_at IS NOT NULL FROM payment_outbox WHERE claim_number = ?", Boolean.class, claim));
    }
}
