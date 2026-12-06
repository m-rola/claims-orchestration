# Demo guide

About 10 minutes. Everything runs locally in Docker; no API keys.

## 0. Start

```bash
scripts/demo.sh
```

Starts Camunda 8.10 (Zeebe, Operate, Tasklist), PostgreSQL, Kafka, claims-service, fraud-service and the
Camunda 7 payment-service, reports nine sample claims and prints their domain events from Kafka. The first run builds the service image (a few minutes).

| Claim | What happened |
|---|---|
| glass, 1,450 PLN, clean estimate | **fast track**: DMN routing, 950 PLN settled (1,450 minus the 500 deductible), **paid by Camunda 7**, claim closed |
| the same, to a closed bank account | settled; the **bank rejects the transfer**, the booking is reversed, treasury asks for another account |
| collision, 18,500 PLN | waits for an **adjuster**, then **four-eyes** |
| glass, estimate for a different repair | **AI signals** `TOTAL_MISMATCH`, `DAMAGE_INCONSISTENT` → adjuster |
| theft on a policy without theft cover | **declined** by the coverage DMN, `DAMAGE_NOT_COVERED` — the AI is never called |
| expired policy | **declined**, `POLICY_NOT_ACTIVE` |
| collision, 42,000 PLN | **expert appraisal**: a separate process waits for an appraisal office's report |
| theft, 60,000 PLN, no estimate | **fraud check** in `fraud-service`: score 50 → investigator |
| glass on a policy started 19 days earlier | **fraud check**: score 40, cleared automatically → adjuster |

## 1. Operate — the process

http://localhost:8088/operate (`demo` / `demo`). Search by claim number: it is the process instance's
business id. Show:

- the fast-track instance: path through coverage, AI review and routing straight to settlement;
- the variables `estimateReview` (what the AI read, its signals, `source: replay`) and `settlement`;
- the declined ones end early — no AI call, no settlement;
- the two **event subprocesses** (day 21, day 30) waiting on every open claim.

## 2. Tasklist — adjuster and four-eyes

http://localhost:8088/tasklist

1. Log in as **anna** / anna. Open *Assess claim* for the 18,500 PLN collision. The form shows the claim,
   what the AI read from the estimate, a link to the PDF and the statutory deadline (the task's due date).
2. Assign it to yourself, approve 18,500 PLN.
3. *Confirm assessment (four-eyes)* appears. Try to complete it as anna: denied —
   “Four-eyes: the assessment must be confirmed by someone other than anna.” The rule is a task listener
   in the engine, so the API refuses it too, not only the UI.
4. Log in as **piotr** / piotr, confirm. The claim is settled: 18,500 PLN, no deductible on this policy.

## 3. Missing documents

On the mismatch claim choose *Request documents* (e.g. “Photos of the windscreen”). The claim waits for a
message correlated by claim number:

```bash
curl -X POST localhost:8090/api/claims/<claim number>/documents \
  -F 'document=@samples/estimates/estimate-glass.pdf;type=application/pdf'
```

The task is back in Tasklist with a link to the document. Sending again returns `409`: nothing is waiting.

## 4. Expert appraisal — a second process

In Operate, the 42,000 PLN claim waits in the call activity *Expert appraisal*; click through to the
`expert-appraisal` instance: the office chosen from the panel (`appraiser`) and the wait for its report, with a
7-day timer. Send the report as the office:

```bash
curl -X POST localhost:8090/api/claims/<claim number>/appraisal \
  -F 'result={"assessedCost":39000,"totalLoss":false,"comment":"Rear door and sill"};type=application/json' \
  -F 'report=@samples/estimates/estimate-collision.pdf;type=application/pdf'
```

The appraisal instance completes; the claim is at *Assess claim*, and the form shows the office, 39,000 PLN,
−7.1 % against the declared cost and a link to the report. Only `appraisal` came back to the claim — the
interface between the processes is explicit ([ADR 0006](adr/0006-expert-appraisal-as-called-process.md)).
A late office is replaced after 7 days; that path is in `ExpertAppraisalProcessTest`.

## 5. Fraud check — another service

The theft claim waits in *Wait for fraud check*. `fraud-service` — a separate application — read
`FraudCheckRequested` from Kafka and started its own process `fraud-check` (Operate: a second process,
not linked by a call activity). Its score is 50 (theft + high amount without an estimate), so:

1. Log in to Tasklist as **tomasz** / tomasz, open *Investigate claim*: claim data, score and indicators.
2. Assign it, choose *Fraud confirmed*, write the findings. The result goes back to the claim as a message;
   the claim ends as *Refused: fraud*.

The early glass claim scored 40 and was cleared without anyone; it is with the adjuster, and the form shows the
fraud check. To show the decoupling: `docker compose stop fraud-service`, report another early claim — it waits —
then `docker compose --profile app start fraud-service`: it reads the request from Kafka and the claim moves on
([ADR 0007](adr/0007-fraud-check-through-kafka-and-messages.md)).

## 6. Payout — Camunda 7 next to Camunda 8

A settled claim waits in *Wait for payment* (Operate). The payout runs in another engine: `payment-service`,
Camunda 7.24 with its own Cockpit and Tasklist ([ADR 0008](adr/0008-payment-on-camunda-7-alongside-camunda-8.md)).

1. **Cockpit** http://localhost:8092/camunda/app/cockpit — demo / demo. Process *Claim payout*: the fast-track
   claim's payout is finished (history), the closed-account one waits in *Collect bank details*; its history
   shows *Transfer rejected*, *Undo booking* and *Reverse booking* (compensation).
2. **Tasklist** http://localhost:8092/camunda/app/tasklist — **marta** / marta (treasury). Claim *Collect bank
   details* for the rejected payout, enter `PL47114020040000340298765432`, complete. The transfer goes through,
   `PaymentCompleted` goes to Kafka, and in Operate the claim on Camunda 8 ends as *Paid*.
3. The ledger keeps the whole story — booking, reversal, booking:
   ```bash
   docker compose exec postgres psql -U postgres -d payments -c "select claim_number, kind, amount_minor from ledger_entry order by id"
   ```

The other sample claims were reported without a bank account: once an adjuster settles them, their payouts
start in *Collect bank details*. Payouts above 20,000 PLN (the 42,000 PLN appraisal claim) also wait for
*Approve payout* by treasury, with a reminder every 48 hours; declining it ends the claim as *Payment
cancelled*.

### Migrating the payouts to Camunda 8

```bash
scripts/migrate-payments.sh
```

Stops the Camunda 7 service, checks that no payout is between two steps, starts `payment-service-c8` and runs
Camunda's **Data Migrator**: every payout waiting in Camunda 7 continues in Camunda 8 at the same task, with its
variables (the first run downloads the migrator, about 60 MB). Then:

1. **Operate** — process *Claim payout*: the migrated instances, each with `legacyId` = its Camunda 7 id.
2. **Tasklist** http://localhost:8088/tasklist as **marta** / marta: the same tasks as in Camunda 7 Tasklist,
   now with Camunda Forms. Complete one — the claim closes as paid, exactly as before.
3. The ledger query above: entries written by Camunda 7 and by Camunda 8 for the same payout.

What changed and why: [migration guide](migration/payment.md).

## 7. Kafka — domain events

```bash
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 \
  --topic claims.events --from-beginning --property print.key=true --property print.headers=true
```

Key = claim number (order per claim), headers `eventType` and `eventId`. Point out `ClaimRouted` with the AI
signals, `ClaimSettled` with amounts in grosze, and that the events come from execution listeners through an
outbox ([ADR 0005](adr/0005-domain-events-execution-listeners-and-outbox.md)). The payout outcomes are on
`payments.events` — same command, other topic.

## 8. Time — reminders, escalation, deadline

Days 7, 21 and 30 are not something to wait for in a demo. The process tests move the engine clock:

```bash
mvn verify -Dtest=DeadlinesAndDocumentsProcessTest -Dsurefire.failIfNoSpecifiedTests=false
```

Covers: three reminders, claim closed after 30 days without documents, escalation to a team lead on day 21
(user `ewa`) while the adjuster keeps working, breach recorded on day 30, and — because outcome end events are
terminate end events — nothing left running after a claim is decided
([ADR 0004](adr/0004-statutory-deadline-and-terminate-end-events.md)). The coverage report
(`claims-service/target/coverage-report/`) shows every element and flow of the process covered.

## Stop

```bash
docker compose --profile app down        # add -v to delete data
```
