package it.rolaconsulting.claims.events;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * A domain event as published to Kafka ({@code claims.events}, key = claim number).
 *
 * @param eventId            stable across retries: consumers deduplicate on it
 * @param eventType          e.g. {@code ClaimSettled}
 * @param processInstanceKey the Camunda process instance, for tracing back in Operate
 * @param data               event-specific fields; money in grosze (ADR 0001)
 */
public record ClaimEvent(UUID eventId, String eventType, String claimNumber, Instant occurredAt,
                         long processInstanceKey, Map<String, Object> data) {
}
