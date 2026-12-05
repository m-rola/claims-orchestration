# 0007 — Fraud check: a separate service, started from Kafka, answering with a message

Status: accepted · 2026-12-05

## Context

Claims with red flags — theft, an estimate the AI suspects was altered, an incident within 30 days of the
policy start — need a fraud check before an adjuster sees them. In an insurer the fraud unit is another team
with its own system, release cycle and rules. The appraisal (ADR 0006) is a call activity because it is part of
the claim; the fraud check is not, and it must not be coupled to the claim process's model or deployment.

## Decision

- **`fraud-service` is a separate application** (Maven module, container) that deploys its own process
  `fraud-check`, its DMN `fraud-scoring` and its investigator form. It shares nothing with `claims-service`
  except the Kafka topic and one message name; no database, no Java code, no call activity.
- **Request: an event.** The claim's routing DMN sends red-flag claims to `FRAUD_CHECK`; the claim publishes
  `FraudCheckRequested` (through the outbox, ADR 0005) and waits in a receive task. `fraud-service` consumes
  `claims.events` and starts `fraud-check` by publishing the start message with **message id = event id** —
  a redelivered Kafka record is rejected by Zeebe (`409`) instead of starting a second check.
- **Scoring:** DMN with hit policy **COLLECT** — every indicator that applies counts, with points; 50 or more
  goes to an investigator (Tasklist, a task listener records who decided). Below 50 the claim is cleared
  automatically.
- **Answer: a published message, not a synchronous correlation.** `fraud-check-completed`, correlation key
  = claim number, message id = fraud-check instance, **time to live 1 day**. A synchronous correlate would fail
  when the answer is faster than the claim (the event can reach Kafka before the claim's subscription is
  open); a buffered message waits for it.
- `CONFIRMED` refuses the claim (terminate end event, `ClaimRefusedForFraud`); `CLEARED` sends it to the
  adjuster, who sees the score, indicators and findings in the form.
- The Kafka listener retries a failing record every 5 s without skipping it: a fraud check request is never
  dropped because Camunda was briefly unavailable.

## Consequences

- Either side can be stopped or redeployed: a claim reported while `fraud-service` is down waits; when it
  comes back it reads the topic from its committed offset and answers (verified locally). New versions of
  `fraud-check` start for new requests; running checks finish on their version.
- Duplicate handling relies on Zeebe's message id uniqueness, which holds while the first message is
  buffered (TTL 1 h for requests). A redelivery later than that would start a second check — whose answer
  would find no waiting claim and expire. Acceptable here; a production system would keep processed event ids.
- The two services are coupled by contract only: the `FraudCheckRequested` fields and the `fraudCheck`
  result. Changing them needs both sides — that contract is what stage 3 reuses for the Camunda 7 payment
  process.
- Red flags are evaluated twice: the claim's routing decides *whether* to ask, the fraud service decides *how
  serious* it is. Deliberate: the fraud unit can change its scoring without a claims release.
