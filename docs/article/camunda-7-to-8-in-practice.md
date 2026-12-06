# Camunda 7 → 8 in practice: moving a process with its running instances

*December 2026 · [English] · [Polski](camunda-7-to-8-in-practice.pl.md)*

Camunda 7 Community Edition had its last release in October 2025. Enterprise customers have maintenance until
April 2030, with paid extended support to 2032. So most teams running Camunda 7 have a decision to make, and
then a migration to plan. The plan usually runs into the same question: what do we do with the processes that
are running right now? A claim waiting three weeks for an appraisal, a payout waiting for approval.

To answer that with something more than slides, I built the situation end to end. The repository is a motor
claims system on Camunda 8.10, with a payout process on **Camunda 7.24** next to it. The payout is written the
way Camunda 7 applications usually are: Java delegates, JUEL expressions calling Spring beans, generated forms,
`asyncBefore` with a retry cycle, a BPMN error and compensation. I ran the two side by side, then moved the
payout to Camunda 8 with Camunda's official tooling. Seven payouts were waiting when I switched.

This article covers what that took, and what I would check first in a real system.

## 1. First decide where you are going

Three serious options exist today. The facts below are as of December 2026.

| | Camunda 8 | CIB seven | Operaton |
|---|---|---|---|
| What it is | A new engine (Zeebe), remote cluster, job workers | A fork of Camunda 7 by CIB software | A community fork of Camunda 7 CE |
| Latest | 8.10 | 3.0 (Nov 2026) | 2.2 (Oct 2026; patch 2.2.2 in Nov) |
| Stack | Any language via REST/gRPC; Spring SDK | Java 17–25, Spring Boot 4.1 | Java 17–25, Spring Boot 4.1 |
| Your Camunda 7 code | Rewritten: delegates become job workers, JUEL becomes FEEL | Runs largely as is | Runs largely as is; packages renamed `org.camunda` → `org.operaton` (an OpenRewrite recipe does it) |
| Running instances | Data Migrator (official) | Upgrade from Camunda 7 (same engine lineage) | Same database schema as Camunda 7 CE |
| License | Production self-managed needs an Enterprise license; non-production use is free | Apache 2.0; paid editions with LTS | Apache 2.0; support from independent firms |

Staying on Camunda 7 Enterprise to 2030 is the fourth option, and for some systems a sensible one.

How I would choose:

- **A fork buys time without a rewrite.** If the processes work and the main problem is "no more patches", a fork
  is the cheapest next step. It keeps the embedded engine, so your application and the engine still share one
  database transaction. Check who will support you, for how long, and at what cadence. Operaton supports each
  minor release for about six months. CIB seven offers 18-month maintenance in its paid editions.
- **Camunda 8 is a different architecture, not a new version.** You get horizontal scale, an engine outside your
  application, Operate and Tasklist, and Camunda's roadmap (agentic orchestration included). You also lose the
  shared transaction, and that is where the real work is (section 4). Licensing for self-managed production is
  a budget line from day one.
- **It does not have to be one move.** Running both engines side by side is a legitimate state that can last
  months. That is how I set up the project.

## 2. Coexistence: let the engines meet only on a contract

The claim on Camunda 8 publishes `ClaimSettled` to Kafka and waits in a receive task. The Camunda 7 service
consumes it, pays, and publishes `PaymentCompleted` or `PaymentCancelled`. Back on the claims side, these
become Camunda 8 messages: correlation key = claim number, message id = event id, so a redelivered event does
nothing.

Two details mattered more than I expected:

- **Version mismatch is real.** Camunda 7.24 runs on Spring Boot 3 and Java 21. The rest of the system is on
  Spring Boot 4 and Java 25. Two parents in one Maven reactor, two runtime images. Small, but it is the kind of
  thing that blocks "just add the engine to the existing app".
- **The contract is what makes the migration possible later.** The claims service never knew which engine paid.
  When the payout moved, nothing on the claims side changed. If your Camunda 7 processes call each other
  through call activities or share variables, untangling that is worth doing *before* the migration.

## 3. What the Diagram Converter does, and what it leaves to you

`camunda-7-to-8-diagram-converter-cli local payment.bpmn --add-data-migration-execution-listener --md` gives a
converted model and a report. On this process:

- **Done automatically:** namespaces, `${accountValid}` → `=accountValid`, the retry cycle `R3/PT10S` → three
  retries (with a note that the 10 seconds between them is now your worker's job), the `migrator` listener on the
  start event.
- **Converted, but needs review:** every delegate expression became a job type (`${bookPayout}` → `bookPayout`).
  Both `${paymentEvents.publish(execution, 'PaymentCompleted')}` and the `'PaymentCancelled'` variant became the
  same job type, so the argument that distinguished them was gone. I used one worker with the event type as a
  task header.
- **Left to you:** a JUEL condition calling a bean (`${paymentPolicy.needsApproval(amountMinor) and ...}`: "method
  invocation is not possible in FEEL"), an execution listener expression, generated forms (`camunda:formData`),
  and `camunda:errorMessageVariable` ("not supported").

The report is a good to-do list. It is not a migration. Everything it flags is local to the model; the harder
changes are in the code around it.

## 4. The real work: the transaction you lose

In Camunda 7 with an embedded engine, a step runs inside your database transaction. My payout wrote the ledger
entry, the outbox event and the engine state in one commit. A consumed Kafka event was recorded in an inbox
table and the process was started in the same commit too. Under the hood, a lot of correctness came for free.

Camunda 8 is a remote cluster. A job worker does its work and then reports completion; jobs are delivered **at
least once**. So every side effect has to be idempotent on its own:

- **Ledger and outbox rows keyed by job key** (`ON CONFLICT (job_key) DO NOTHING`), and the outbox event id
  derived from the job key. A retried job finds its own row.
- **The bank call idempotent by reference.** The transfer reference is `paymentId-jobKey`. A retry reuses it, and
  a new attempt after a rejection gets a new one. Strictly, this risk existed in Camunda 7 too, since a rollback
  after the call would repeat it. Camunda 8 just makes it impossible to ignore.
- **The inbox is weaker.** The inbox row is committed only after Camunda accepted the start. If that commit
  fails, a redelivered event starts a second payout. Closing that gap needs either a message start with the
  event id as message id, or a uniqueness check on the business id. I wrote it down in an ADR instead of hiding
  it.

If you inventory one thing before a migration, inventory this: **which of your delegates write to your own
database or call an external system, and what happens when they run twice.**

## 5. Small model details that bite

- **Error variables are local.** In Camunda 8 the variables sent with a BPMN error belong to the catching
  boundary event. `errorMessageVariable` needs an explicit output mapping there, or the next task never sees the
  bank's message.
- **Configuration that a running instance depends on must live in the model.** The approval threshold was a
  Spring property read by a bean. As a variable set at start, it would be missing in migrated instances: they
  were started by Camunda 7 and never had it. Now it is a FEEL constant.
- **The migrator listener blocks new instances** unless you plan for it. The converter adds `type="migrator"`.
  I used `=if legacyId != null then "migrator" else "noop"` and a tiny `noop` worker, so payouts started on
  Camunda 8 during and after the cutover pass straight through.
- **Timers start again.** The 48-hour approval reminder counts from the migration. That is fine for a reminder.
  A real deadline needs the remaining time carried in a variable.
- **Compensation does not move.** This is the one that would have caused a real error. A payout waiting between
  *Book payout* and *Execute transfer* has a compensation subscription in Camunda 7. In Camunda 8 the booking
  never happened, so there is nothing to compensate. A rejected transfer would leave the booking unreversed.
  The fix is a precondition: no instance may be in that window when you migrate.

## 6. The cutover

The [Data Migrator](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/data-migrator/)
reads the Camunda 7 database. For each active instance it creates a Camunda 8 instance with the variables and a
`legacyId`, and moves it to the element with the **same id**. So keep your element ids. My script:

1. Stop the Camunda 7 service. Nothing starts or moves; new `ClaimSettled` events wait on Kafka.
2. Check: no async jobs (payouts between two steps) and no incidents. If there are async jobs, let Camunda 7 run
   briefly to finish them, then check again.
3. Start the Camunda 8 service. It deploys the model and forms, and joins the **same Kafka consumer group**, so it
   continues from the exact offset where Camunda 7 stopped.
4. Run `start.sh --runtime`, then `--list-skipped`.

Result: **7 of 7 payouts migrated, none skipped**. Six were at *Collect bank details*: one of them had already
been through a rejected transfer and a compensation, and kept the bank's message. One payout of 39,000 PLN was
at *Approve payout*. In Camunda 8 Tasklist the treasury user approved it, entered accounts for two others, and
the claims closed as paid. The ledger of the once-rejected payout now reads `BOOKING`, `REVERSAL` (written by
Camunda 7), `BOOKING` (written by Camunda 8): one history across two engines. A claim reported after the cutover
was paid by Camunda 8, with zero lag on the consumer group.

What is not done by the runtime migration: history (a separate `--history` run, which needs Camunda 8 on a
relational database), removing the migrator listener, and dropping the Camunda 7 tables. Until then, the old
service must never start again: in its database the migrated instances still look active.

## 7. A checklist I would use

- [ ] Decide between Camunda 8, a fork, or staying, with licensing and support terms on the table.
- [ ] Map every interaction between processes; replace shared variables and cross-engine call activities with
      a contract (events, messages).
- [ ] Run the Diagram Converter on all models; treat its report as the backlog for the model work.
- [ ] Inventory delegates with side effects; make each one idempotent before you rely on at-least-once jobs.
- [ ] Find configuration that running instances depend on; move it into the model or into variables the old
      instances already have.
- [ ] Keep element ids stable; check boundary events, compensation, multi-instance, async continuations and
      timers against the migrator's limitations.
- [ ] Write the cutover as a script with preconditions, and rehearse it on a copy of production data.
- [ ] Plan the "after": history, removing the migrator listener, retiring the old engine.

The code, the converter's raw output, the migration guide and the ADRs are in the repository. It runs locally
with one command: `scripts/demo.sh` for the two engines side by side, then `scripts/migrate-payments.sh` for the
cutover.

*Michal Rola*
