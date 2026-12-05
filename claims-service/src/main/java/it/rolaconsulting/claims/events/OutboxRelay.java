package it.rolaconsulting.claims.events;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes outbox events to Kafka, oldest first, keyed by claim number so a claim's events stay in order
 * on one partition. At least once: if the service stops between the send and the commit, the event is sent
 * again — consumers deduplicate on {@code eventId}.
 */
@Component
class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final Outbox outbox;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final EventsProperties properties;
    private final Clock clock;

    OutboxRelay(Outbox outbox, KafkaTemplate<String, String> kafka, TransactionTemplate transaction,
                EventsProperties properties, Clock clock) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.transaction = transaction;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${claims.events.relay-interval}")
    void relay() {
        try {
            Integer published;
            do {
                published = transaction.execute(status -> publishBatch());
            } while (published != null && published == properties.batchSize());
        } catch (RuntimeException e) {
            // Kafka or the database is unavailable: the events stay in the outbox for the next run
            log.warn("Outbox relay paused: {}", e.getMessage());
        }
    }

    private int publishBatch() {
        var pending = outbox.lockPending(properties.batchSize());
        for (var event : pending) {
            var record = new ProducerRecord<>(properties.topic(), event.claimNumber(), event.payload());
            record.headers().add("eventType", event.eventType().getBytes(StandardCharsets.UTF_8));
            record.headers().add("eventId", event.eventId().toString().getBytes(StandardCharsets.UTF_8));
            try {
                kafka.send(record).get(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("Could not publish " + event.eventType() + " " + event.eventId(), e);
            }
            outbox.markPublished(event.eventId(), clock.instant());
            log.debug("Published {} for claim {}", event.eventType(), event.claimNumber());
        }
        return pending.size();
    }
}
