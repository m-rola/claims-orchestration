package it.rolaconsulting.claims.events;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** The outbox table: events are written here by the process and published to Kafka by {@link OutboxRelay}. */
@Repository
public class Outbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Outbox(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Event id for the event written by a job: the same job, retried, gives the same id. */
    public static UUID eventId(long jobKey) {
        return UUID.nameUUIDFromBytes(("claims-job-" + jobKey).getBytes(StandardCharsets.UTF_8));
    }

    /** @return false when the event was already there (a retried job) */
    public boolean append(long jobKey, ClaimEvent event) {
        int inserted = jdbc.sql("""
                        INSERT INTO outbox_event (event_id, job_key, claim_number, event_type, payload, created_at)
                        VALUES (:eventId, :jobKey, :claimNumber, :eventType, CAST(:payload AS json), :createdAt)
                        ON CONFLICT (job_key) DO NOTHING
                        """)
                .param("eventId", event.eventId())
                .param("jobKey", jobKey)
                .param("claimNumber", event.claimNumber())
                .param("eventType", event.eventType())
                .param("payload", json.writeValueAsString(event))
                .param("createdAt", Timestamp.from(event.occurredAt()))
                .update();
        return inserted == 1;
    }

    /** Oldest unpublished events, locked for the current transaction; other relay instances skip them. */
    List<PendingEvent> lockPending(int limit) {
        return jdbc.sql("""
                        SELECT event_id, claim_number, event_type, payload::text AS payload
                        FROM outbox_event
                        WHERE published_at IS NULL
                        ORDER BY created_at, job_key
                        LIMIT :limit
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("limit", limit)
                .query((rs, row) -> new PendingEvent(rs.getObject("event_id", UUID.class),
                        rs.getString("claim_number"), rs.getString("event_type"), rs.getString("payload")))
                .list();
    }

    void markPublished(UUID eventId, Instant publishedAt) {
        jdbc.sql("UPDATE outbox_event SET published_at = :publishedAt WHERE event_id = :eventId")
                .param("publishedAt", Timestamp.from(publishedAt))
                .param("eventId", eventId)
                .update();
    }

    record PendingEvent(UUID eventId, String claimNumber, String eventType, String payload) {
    }
}
