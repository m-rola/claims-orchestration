# Migrating the payout from Camunda 7 to Camunda 8

The worked example of M10: the `payment` process, written in typical Camunda 7 style
([ADR 0008](../adr/0008-payment-on-camunda-7-alongside-camunda-8.md)), moved to Camunda 8 **with the payouts that
were running**, using Camunda's official tooling. Decisions: [ADR 0009](../adr/0009-migrating-payment-to-camunda-8.md).

| | Before | After |
|---|---|---|
| Module | `payment-service` | `payment-service-c8` |
| Runtime | Spring Boot 3.5, Java 21, embedded Camunda 7.24 | Spring Boot 4, Java 25, Camunda 8.10 cluster (job workers) |
| Model | [`payment-service/.../payment.bpmn`](../../payment-service/src/main/resources/bpmn/payment.bpmn) | [`payment-service-c8/.../payment.bpmn`](../../payment-service-c8/src/main/resources/bpmn/payment.bpmn) — same process id, element ids and layout |
| Forms | generated (`camunda:formData`) | Camunda Forms (`collect-bank-details.form`, `approve-payout.form`) |
| Database | `payments`: engine tables, ledger, outbox, inbox | `payments`: the same ledger, outbox and inbox (+ `job_key` columns for tracing, `payment_attempt` in the ledger) |
| Kafka | consumer group `payment-service` | the same group: continues from the same offsets |
| Users | Camunda 7 identity (`marta`, group `treasury`) | Camunda 8 identity (`marta`), candidate group `treasury` |

## 1. Analysis: the Diagram Converter

`camunda-7-to-8-diagram-converter-cli-8.10.3.jar local payment.bpmn --add-data-migration-execution-listener --md`
— its output is kept as it came: [`converter-output/converted-c8-payment.bpmn`](converter-output/converted-c8-payment.bpmn)
and the [findings](converter-output/analysis-results.md). What it did, and what was left:

| Camunda 7 | Converter | Final model / code |
|---|---|---|
| `camunda:delegateExpression="${validateBankAccount}"` (and 4 more delegates) | job type `validateBankAccount`, the expression kept as a header — REVIEW | job workers `validate-bank-account`, `book-payout`, `reverse-booking`, `execute-transfer` ([`PaymentWorkers`](../../payment-service-c8/src/main/java/it/rolaconsulting/payment/process/PaymentWorkers.java)) |
| `camunda:expression="${paymentEvents.publish(execution, 'PaymentCompleted')}"` | job type `paymentEventsPublish` for both events — REVIEW | one worker `publish-payment-event`, event type as a **task header** |
| `${approvalReminder.send(execution)}` | job type `approvalReminderSend` | worker `remind-treasury` |
| start event execution listener `${execution.setVariable('paymentId', paymentIds.forClaim(execution.processBusinessKey))}` | copied as a job type (not executable) — TASK | FEEL output mapping on the start event; keeps a `paymentId` brought by a migrated instance |
| `${accountValid}`, `${approved}` | `=accountValid`, `=approved` — REVIEW | as converted |
| `${paymentPolicy.needsApproval(amountMinor) and execution.getVariable('approved') == null}` | left as is: "method invocation is not possible in FEEL" — TASK | `=amountMinor > 2000000 and approved = null`; the threshold moved from Spring configuration into the model (see ADR 0009) |
| `camunda:formData` on both user tasks | dropped — TASK: "migrate this generated task form to a Camunda 8 form" | two Camunda Forms, with a summary of the payout and the bank's rejection |
| `asyncBefore` + `failedJobRetryTimeCycle R3/PT10S` | `retries="3"`, asyncBefore removed — "the 10 s between retries has to be defined by your worker" | `@JobWorker(retryBackoff = 10_000)` |
| `camunda:errorMessageVariable="transferRejection"` | WARNING: not supported | the worker sends the message as an error variable; an **output mapping on the boundary event** brings it into the process (error variables are local to the catch event) |
| `historyTimeToLive` | removed — INFO | — (history retention is cluster configuration) |
| none start event | `migrator` execution listener added | `=if legacyId != null then "migrator" else "noop"` and a `noop` worker: payouts started on Camunda 8 do not wait for the migrator |
| compensation boundary event, compensation throw event, non-interrupting timer cycle, error boundary event | unchanged | unchanged — all supported by Camunda 8.10 |

Not visible to the converter, and the bigger part of the work: the code around the model.

| Camunda 7 relied on | Camunda 8 equivalent |
|---|---|
| **One database transaction** for engine state, ledger, outbox and inbox | the engine is remote: every write is idempotent by the **business identity**, not the job key, which changes when a step runs again as a new job: one ledger booking and reversal per payment and attempt, outbox event id derived from payment id and event type |
| Delegate called once per committed step | jobs delivered **at least once**, and a step moved back in Operate runs as a new job: the bank call is idempotent by transfer reference (`paymentId-paymentAttempt`); the attempt goes up only when new bank details are entered |
| Inbox row and `startProcessInstanceByKey` in one transaction | inbox row committed only after Camunda accepted the start; a narrow window remains (ADR 0009) |
| Generated forms rendered by Tasklist 7 | Camunda Forms deployed with the process |
| JUEL calling Spring beans | FEEL over variables; logic that needs code is a job worker |

## 2. The cutover, with running instances

[`scripts/migrate-payments.sh`](../../scripts/migrate-payments.sh), using the official
[Data Migrator](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/data-migrator/) 8.10.3
(configuration: [`infra/data-migrator/application.yml`](../../infra/data-migrator/application.yml)):

1. **Stop `payment-service`.** No payout starts or moves on Camunda 7; `ClaimSettled` events wait on Kafka.
2. **Preconditions** (from the migrator's limitations): no payout between two steps (Camunda 7 async jobs) and no
   incidents. If there are async jobs, Camunda 7 runs briefly to finish them. Why: a payout waiting before
   *Execute transfer* has a booking whose **compensation subscription does not exist in Camunda 8** — moved as is,
   a rejected transfer would leave the booking unreversed.
3. **Start `payment-service-c8`.** Deploys the model and forms, continues the Kafka consumer group.
4. **Run the Data Migrator** (`--runtime`). For every active Camunda 7 payout it creates a Camunda 8 instance with
   the variables and `legacyId`, which waits in the start event's `migrator` listener; the migrator moves it to the
   element with the same id. The id mapping is kept in `migration_mapping` (in the `payments` database).

### Result (local run, 2026-12-06)

| Camunda 7 before | Camunda 8 after |
|---|---|
| 6 payouts at *Collect bank details* — one of them after a rejected transfer (booking already compensated) | 6 at *Collect bank details*, candidate group `treasury`, variables including `transferRejection` |
| 1 payout of 39,000 PLN at *Approve payout*, with its 48-hour reminder timer | at *Approve payout*; the timer **starts again** (a documented limitation; harmless for a reminder) |
| skipped | **0** |

Then, in Camunda 8 Tasklist as `marta`: the 39,000 PLN payout approved, the rejected one given a new account, a
third given its account. All three were booked, transferred and reported on `payments.events`; the claims
waiting in `claim-handling` closed as **paid**. The ledger of the once-rejected payout shows its whole history
across both engines: `BOOKING` and `REVERSAL` written by Camunda 7, `BOOKING` written by Camunda 8. A claim
reported after the cutover was paid by Camunda 8 with no lag on the consumer group.

## 3. What is left on Camunda 7

The Camunda 7 tables stay in the `payments` database with the migrated instances still "active": the
migrator does not touch them. `payment-service` must not be started again (`scripts/demo.sh` scales it to 0 once
`payment-service-c8` exists). Next steps in a real system: migrate the history (`--history`, needs Camunda 8
on RDBMS — this project has it), then remove the `migrator` listener from the model, drop the Camunda 7 tables
and the migrator schema (`--drop-schema`).
