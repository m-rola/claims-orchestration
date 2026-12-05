# 0008 — Payouts on Camunda 7, alongside Camunda 8, through Kafka

Status: accepted · 2026-12-06

## Context

Most organisations moving to Camunda 8 do not start from nothing: they have Camunda 7 applications in
production, and they cannot move them all at once. For months, sometimes years, processes on both engines must
work together. Stage 3 reproduces that: the payout of a settled claim is a **Camunda 7.24** process, written
the way Camunda 7 applications typically are, and the claim on Camunda 8 depends on it. Milestone M10 then
migrates it.

Camunda 7.24 (the last Community Edition release) runs on Spring Boot 3 and Java 21 at most; the claims system
is on Spring Boot 4 and Java 25.

## Decision

- **`payment-service` is a separate Spring Boot 3.5 application** with the **embedded Camunda 7 engine**,
  Cockpit and Tasklist (port 8092), its own PostgreSQL database and its own Maven parent. It is built in the
  same reactor and CI, released as its own image.
- **Written in typical Camunda 7 style**, on purpose — these are the things a migration has to deal with:
  Java delegates referenced as `${bean}`, JUEL expressions calling Spring beans (`${paymentPolicy.needsApproval(amountMinor)}`),
  an execution listener expression, generated task forms (`camunda:formData`), `asyncBefore` with
  `failedJobRetryTimeCycle`, a non-interrupting timer cycle, a BPMN error and **compensation** (a booking is
  reversed when the bank rejects the transfer).
- **The engines meet only on Kafka.** The claim publishes `ClaimSettled` (outbox, ADR 0005) and waits in a
  receive task. `payment-service` starts the payout; when it ends it publishes `PaymentCompleted` or
  `PaymentCancelled` to **`payments.events`**. `claims-service` turns them into the Camunda 8 messages
  `payment-completed` / `payment-cancelled` (correlation key = claim number, **message id = event id**,
  TTL 1 day) — the same pattern as the fraud check (ADR 0007), so a redelivered event is ignored.
- **Inbox and outbox in the engine's transaction.** Camunda 7 runs inside the application's database
  transaction. The listener records the `ClaimSettled` event id in `processed_claim_event` and starts the
  process in one transaction: a redelivered event starts nothing, whenever it comes (unlike the 1-hour
  window of message ids in ADR 0007). Outgoing events and ledger entries are written in the transaction of the
  step that produces them — a true transactional outbox; on rollback there is neither the state change nor
  the event.
- **Business failures are modelled, technical ones are retried.** A closed account is a `TRANSFER_REJECTED`
  BPMN error: the booking is compensated and treasury asks for another account. A bank timeout fails the job;
  after three retries 10 s apart it is an incident in Cockpit.

## Consequences

- Either side can be down: settled claims wait in Camunda 8, `ClaimSettled` waits on Kafka, `PaymentCompleted`
  waits in the outbox. Verified locally with all three outcomes, including a rejected transfer.
- The two engines are coupled by the event contract only ([events.md](../events.md)). That is what makes the
  migration in M10 possible without touching `claims-service`: whatever runs the payout must consume
  `ClaimSettled` and publish the same two events.
- What M10 has to replace is now concrete: the transactional outbox and inbox (Camunda 8 is a remote cluster —
  no shared transaction), JUEL and bean expressions (FEEL and job workers), delegates (job workers), generated
  forms (Camunda Forms), compensation and the error boundary (supported, with different semantics in places),
  and the running instances with their variables.
- Two Spring Boot generations in one repository: separate parents, a Java 21 runtime image for this service.
  Tests run on the CI's Java 25.
