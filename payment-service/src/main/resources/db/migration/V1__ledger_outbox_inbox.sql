-- Tables of the payment service. The Camunda 7 engine creates its own ACT_* tables in the same database.

-- What was booked for each payout; a reversal is a new row, never an update (compensation, not deletion).
CREATE TABLE ledger_entry (
    id            BIGSERIAL    PRIMARY KEY,
    claim_number  VARCHAR(32)  NOT NULL,
    payment_id    VARCHAR(32)  NOT NULL,
    kind          VARCHAR(16)  NOT NULL CHECK (kind IN ('BOOKING', 'REVERSAL')),
    amount_minor  BIGINT       NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Events to publish to payments.events. Written by a delegate inside the engine's transaction.
CREATE TABLE payment_outbox (
    event_id      UUID         PRIMARY KEY,
    claim_number  VARCHAR(32)  NOT NULL,
    event_type    VARCHAR(64)  NOT NULL,
    payload       JSON         NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    published_at  TIMESTAMPTZ
);
CREATE INDEX payment_outbox_unpublished ON payment_outbox (created_at) WHERE published_at IS NULL;

-- Claim events already turned into payouts (inbox): the same ClaimSettled delivered twice starts one payout.
CREATE TABLE processed_claim_event (
    event_id      VARCHAR(64)  PRIMARY KEY,
    processed_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
