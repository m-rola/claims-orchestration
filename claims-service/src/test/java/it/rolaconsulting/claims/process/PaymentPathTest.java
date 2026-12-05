package it.rolaconsulting.claims.process;

import static io.camunda.process.test.api.CamundaAssert.assertThatProcessInstance;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.client.api.response.ProcessInstanceEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The claim's side of the payout: ClaimSettled goes out, the outcome comes back from payment-service (Camunda 7)
 * through the payments.events topic. Here the test publishes what payment-service would.
 */
class PaymentPathTest extends ClaimProcessTestSupport {

    private static final String CLAIM = "CLM-2026-00000001";

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    JsonMapper json;

    @Test
    void settledClaimCarriesWhatThePaymentNeeds() throws IOException {
        ProcessInstanceEvent claim = reportClaim("POL-100-200", "GLASS", 145_000, sample("estimate-glass.pdf"));
        assertThatProcessInstance(claim).hasActiveElements("wait-for-payment");

        String data = jdbc.sql("""
                        SELECT payload->>'data' FROM outbox_event WHERE claim_number = :claim AND event_type = 'ClaimSettled'
                        """).param("claim", CLAIM).query(String.class).single();
        var settled = json.readTree(data);
        assertThat(settled.get("amountMinor").asLong()).isEqualTo(95_000);
        assertThat(settled.get("policyNumber").asString()).isEqualTo("POL-100-200");
        assertThat(settled.has("bankAccount")).isTrue();
    }

    @Test
    void paymentCompletedOnKafkaClosesTheClaimEvenWhenDeliveredTwice() throws Exception {
        ProcessInstanceEvent claim = reportClaim("POL-100-200", "GLASS", 145_000, sample("estimate-glass.pdf"));
        assertThatProcessInstance(claim).hasActiveElements("wait-for-payment");

        String eventId = UUID.randomUUID().toString();
        Map<String, Object> paid = Map.of("paymentId", "PAY-2026-0001", "amountMinor", 95_000,
                "paidAt", "2026-11-21T10:00:00Z");
        send("PaymentCompleted", eventId, paid);
        send("PaymentCompleted", eventId, paid);   // redelivered: rejected by message id

        assertThatProcessInstance(claim).isCompleted()
                .hasCompletedElements("claim-paid")
                .hasVariableSatisfies("payment", Map.class, payment ->
                        assertThat(payment.get("paymentId")).isEqualTo("PAY-2026-0001"));
        assertThat(eventTypes(claim)).endsWith("ClaimSettled", "ClaimPaid");
    }

    @Test
    void cancelledPayoutEndsTheClaim() throws Exception {
        ProcessInstanceEvent claim = reportClaim("POL-100-200", "GLASS", 145_000, sample("estimate-glass.pdf"));
        assertThatProcessInstance(claim).hasActiveElements("wait-for-payment");

        send("PaymentCancelled", UUID.randomUUID().toString(), Map.of("reason", "Payout refused by treasury"));

        assertThatProcessInstance(claim).isCompleted()
                .hasCompletedElements("payment-cancelled", "claim-payment-cancelled")
                .hasNotActivatedElements("claim-paid");
        assertThat(eventTypes(claim)).endsWith("ClaimSettled", "ClaimPaymentCancelled");
    }

    private void send(String eventType, String eventId, Map<String, Object> data) throws Exception {
        String envelope = json.writeValueAsString(Map.of("eventId", eventId, "eventType", eventType,
                "claimNumber", CLAIM, "occurredAt", "2026-11-21T10:00:00Z", "data", data));
        var record = new ProducerRecord<>("payments.events", CLAIM, envelope);
        record.headers().add("eventType", eventType.getBytes(StandardCharsets.UTF_8));
        record.headers().add("eventId", eventId.getBytes(StandardCharsets.UTF_8));
        kafka.send(record).get();
    }
}
