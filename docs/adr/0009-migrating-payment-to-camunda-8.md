# 0009 — Migrating the payout to Camunda 8, running instances included

Status: accepted · 2026-12-06

## Context

The payout runs on Camunda 7.24 next to the Camunda 8 claims system (ADR 0008). Camunda 7 CE has had its last
release; the payout has to move, and while it moves, payouts are waiting for treasury — for days. Draining them
(letting Camunda 7 finish everything it has before switching) is the simplest option, but it needs a period in
which new payouts are not started, and a waiting task can wait indefinitely. Camunda now ships official tooling
for this: the Migration Analyzer / Diagram Converter and the Data Migrator (8.10.x for Camunda 7.24 → 8.10).

## Decision

- **Same process, same element ids, same contract.** The Camunda 8 model keeps the process id `payment`, every
  element id and the layout; only implementations change. That is what lets the Data Migrator place a running
  instance on the same element, and lets `claims-service` stay unchanged.
- **Start from the Diagram Converter, finish by hand.** Its output and findings are kept in
  `docs/migration/converter-output`; the final model is reviewed line by line (`docs/migration/payment.md`).
- **A new module, the same data.** `payment-service-c8` (Spring Boot 4, job workers) uses the same database for
  the ledger, outbox and inbox, and the same Kafka consumer group, so the cutover loses and repeats nothing.
- **Idempotency instead of a shared transaction, keyed by the business identity.** A job delivered twice keeps
  its job key, but the same step run again (an operator moving the token back in Operate, a recreated
  instance) is a new job with a new key, so the job key does not identify a payment. The bank transfer
  reference is `paymentId-paymentAttempt`, the ledger has one booking and one reversal per payment and attempt,
  and the outbox event id is derived from the payment id and the event type. `paymentAttempt` starts at 1 and
  goes up only when someone enters new bank details (output mapping of "Collect bank details"), so a new
  account after a rejection is a new transfer, and nothing else is. The job key is still stored, for tracing.
- **Running instances move with the Data Migrator** (runtime mode), after two preconditions the migrator does
  not check for us: no Camunda 7 async jobs (a payout between booking and transfer would lose its compensation
  subscription) and no incidents. The start event listener is `=if legacyId != null then "migrator" else "noop"`
  with a `noop` worker, so new payouts do not wait while it is still in the model.
- **Configuration that instances depend on moves into the model.** The approval threshold was a Spring property
  read by a bean; as a variable set at start it would be missing in migrated instances, so it is a FEEL
  constant now.

## Consequences

- Verified locally: 7 waiting payouts migrated, none skipped, completed in Camunda 8 with their claims closed;
  new claims paid by Camunda 8 from the same consumer group (docs/migration/payment.md).
- The inbox is weaker than on Camunda 7: the row and the start are not atomic. If the database commit fails after
  Camunda accepted the start, a redelivered `ClaimSettled` starts a second payout. Both would show in Operate
  under the same business id (the claim number), and nothing would stop the second one from paying again. Closing
  it needs either Camunda's business-id uniqueness check or a message start with the event id as message id
  (which the Data Migrator does not support: it needs a none start event). Accepted for now, recorded here.
- Timers restart on migration (the 48-hour reminder counts from the migration). Acceptable for a reminder; a
  deadline would need the remaining time carried in a variable.
- Camunda 7 tables and the migrator's `migration_mapping` stay until history is migrated and the listener is
  removed. `payment-service` is kept in the repository as the "before", and must not run after the cutover.
