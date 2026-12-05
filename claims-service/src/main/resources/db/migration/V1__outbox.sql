-- Domain events waiting to be published to Kafka (transactional outbox, ADR 0005).
-- event_id is derived from the Zeebe job key: a retried job writes the same row again and the insert is a no-op.
CREATE TABLE outbox_event (
    event_id      UUID         PRIMARY KEY,
    job_key       BIGINT       NOT NULL UNIQUE,
    claim_number  VARCHAR(32)  NOT NULL,
    event_type    VARCHAR(64)  NOT NULL,
    payload       JSON         NOT NULL,   -- json, not jsonb: kept byte for byte as serialized
    created_at    TIMESTAMPTZ  NOT NULL,
    published_at  TIMESTAMPTZ
);

CREATE INDEX outbox_event_unpublished ON outbox_event (created_at) WHERE published_at IS NULL;
