package it.rolaconsulting.payment.events;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Unchanged from Camunda 7: publishes payment_outbox to payments.events, key = claim number, at least once. */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final String topic;

    OutboxRelay(JdbcClient jdbc, KafkaTemplate<String, String> kafka, TransactionTemplate transaction,
                @Value("${payments.topic}") String topic) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.transaction = transaction;
        this.topic = topic;
    }

    private record Pending(UUID eventId, String claimNumber, String eventType, String payload) {
    }

    @Scheduled(fixedDelayString = "${payments.relay-interval}")
    void relay() {
        try {
            transaction.executeWithoutResult(status -> {
                List<Pending> pending = jdbc.sql("""
                                SELECT event_id, claim_number, event_type, payload::text AS payload FROM payment_outbox
                                WHERE published_at IS NULL ORDER BY created_at LIMIT 100 FOR UPDATE SKIP LOCKED
                                """)
                        .query((rs, row) -> new Pending(rs.getObject("event_id", UUID.class), rs.getString("claim_number"),
                                rs.getString("event_type"), rs.getString("payload")))
                        .list();
                for (Pending event : pending) {
                    var record = new ProducerRecord<>(topic, event.claimNumber(), event.payload());
                    record.headers().add("eventType", event.eventType().getBytes(StandardCharsets.UTF_8));
                    record.headers().add("eventId", event.eventId().toString().getBytes(StandardCharsets.UTF_8));
                    try {
                        kafka.send(record).get(10, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new IllegalStateException("Could not publish " + event.eventId(), e);
                    }
                    jdbc.sql("UPDATE payment_outbox SET published_at = now() WHERE event_id = :id")
                            .param("id", event.eventId()).update();
                }
            });
        } catch (RuntimeException e) {
            log.warn("Outbox relay paused: {}", e.getMessage());
        }
    }
}
