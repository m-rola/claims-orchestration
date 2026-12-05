# 0005 — Domain events: execution listeners, an outbox and a relay to Kafka

Status: accepted · 2026-12-05

## Context

Other systems need to know what happens to a claim: notifications to the policyholder, reporting, and from
stage 2 the fraud check and from stage 3 the payment process (first on Camunda 7, talking to Camunda 8 only
through Kafka). Every business step should publish an event — reliably, in order per claim, and without
the BPMN model becoming a diagram of messaging plumbing.

## Decision

**Where events come from: execution listeners.** Steps carry a Zeebe execution listener of job type
`publish-event` — `end` on tasks (`set-deadline` → `ClaimReported`, `determine-route` → `ClaimRouted`,
`wait-for-documents` → `DocumentsReceived`), `start` on the outcome end events and on the escalation task.
The diagram shows the process, not eleven throw events. Steps whose whole purpose is to tell someone
(*Request documents*, *Send reminder*, *Record deadline breach*) are service tasks of the same job type.

**What an event carries: code.** `PublishEventWorker` maps the BPMN element to the event type and builds
its data from process variables. The event contract lives in Java next to its tests; a test checks that
every element with `publish-event` in the model has an event definition, and an element without one fails
the job (incident) instead of silently publishing nothing.

**How it gets out: outbox + relay.**
- The worker inserts the event into `outbox_event` (PostgreSQL, `claims` database). The event id is
  derived from the Zeebe job key, `job_key` is unique, the insert is `ON CONFLICT DO NOTHING`: a job that is
  retried (Zeebe delivers at least once) writes nothing new.
- `OutboxRelay` polls every 500 ms, locks the oldest unpublished rows (`FOR UPDATE SKIP LOCKED`, so several
  instances can run), sends them to `claims.events` with the **claim number as the key** — one partition
  per claim, so a claim's events stay in order — waits for the broker's ack, then marks them published.
- Envelope: `eventId`, `eventType`, `claimNumber`, `occurredAt`, `processInstanceKey`, `data`; headers
  `eventType`, `eventId`. Money in grosze. The payload column is `json`, not `jsonb`, so the message on Kafka is
  byte for byte what was serialized.

## Consequences

- **At least once, not exactly once.** The relay can send an event and stop before marking it; it is sent
  again. Consumers deduplicate on `eventId`. The producer is idempotent, so a retried send inside one run
  does not duplicate.
- Kafka being down does not stop claims: events wait in the outbox. The database being down fails the
  `publish-event` job, which Zeebe retries and then raises as an incident in Operate.
- The event is written after the step, not in the same transaction as the engine's state — Zeebe is not
  our database. Order and completeness come from the job: the process does not move on until the event is
  in the outbox.
- Job keys are unique within one Camunda cluster. A new, empty cluster against an old `claims` database
  could reuse keys; local `docker compose down -v` removes both. (Camunda Process Test resets the engine
  per test, so the tests clear the outbox per test.)
- Why not Camunda's Kafka connector or an exporter? A connector is a step per event in the model; an
  exporter sees engine records, not business events. The listener + outbox keeps business meaning in code
  and works the same from a Camunda 7 process in stage 3.
