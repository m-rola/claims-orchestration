# Claims Orchestration

**English** · [Polski](README.pl.md)

A multi-process insurance claims system on **Camunda 8**, and a worked example of migrating from
**Camunda 7** without stopping running processes.

[![CI](https://github.com/m-rola/claims-orchestration/actions/workflows/ci.yml/badge.svg)](https://github.com/m-rola/claims-orchestration/actions/workflows/ci.yml)

Status: **stages 1–3 done** — four processes: three on a Camunda 8.10 cluster, and the payout, which starts
on **Camunda 7.24** next to them (through Kafka) and is then **migrated to Camunda 8 with its running
instances** using Camunda's official tooling — [migration guide](docs/migration/payment.md). Runnable with one
command each. Article: [Camunda 7 → 8 in practice](docs/article/camunda-7-to-8-in-practice.md). Plan:
[docs/spec.md](docs/spec.md).

![claim-handling process](docs/images/claim-handling.svg)

## What this shows

| | Where |
|---|---|
| BPMN on Camunda 8: call activity, receive tasks, boundary and cycle timers, event subprocesses, terminate end events | [`claim-handling`](docs/images/claim-handling.svg), [`expert-appraisal`](docs/images/expert-appraisal.svg) |
| DMN with hit policies FIRST (routing, coverage) and COLLECT (fraud scoring) | `claims-service/src/main/resources/dmn`, `fraud-service/src/main/resources/dmn` |
| Rules people cannot bypass: four-eyes and "assign first" as **task listeners** | [ADR 0003](docs/adr/0003-four-eyes-with-task-listeners.md) |
| Domain events from **execution listeners** through a transactional outbox to Kafka | [ADR 0005](docs/adr/0005-domain-events-execution-listeners-and-outbox.md), [event contract](docs/events.md) |
| Process-to-process communication across services: Kafka in, Camunda messages out, idempotent both ways | [ADR 0007](docs/adr/0007-fraud-check-through-kafka-and-messages.md) |
| **Camunda 7 and Camunda 8 side by side**: a Camunda 7.24 payout (delegates, JUEL, compensation) driven by and reporting to Camunda 8 through Kafka; inbox and outbox in the engine's transaction | [ADR 0008](docs/adr/0008-payment-on-camunda-7-alongside-camunda-8.md), [`payment`](docs/images/payment.svg) |
| **Camunda 7 → 8 migration with running instances**: Diagram Converter findings worked through, delegates and JUEL to job workers and FEEL, a shared transaction replaced by idempotency, then the Data Migrator moving waiting payouts to the same task in Camunda 8 | [migration guide](docs/migration/payment.md), [ADR 0009](docs/adr/0009-migrating-payment-to-camunda-8.md), `scripts/migrate-payments.sh` |
| Legal deadline (art. 817 KC) over the whole claim, tested by moving the engine clock | [ADR 0004](docs/adr/0004-statutory-deadline-and-terminate-end-events.md) |
| AI that reads documents but only recommends; deterministic replay for tests and demos | [ADR 0002](docs/adr/0002-ai-recommends-replay-by-default.md) |
| Camunda Process Test: every element and flow of every Camunda 8 process covered, against a real engine; camunda-bpm-assert for Camunda 7 | `mvn verify` |

Architecture: [docs/architecture.md](docs/architecture.md) · demo: [docs/demo.md](docs/demo.md) · [Migration Cockpit](cockpit/README.md)

## What happens to a claim

1. **First notice of loss** through the REST API, optionally with the workshop's repair estimate (PDF/PNG/JPEG).
2. **Coverage (DMN)** — policy found, active on the incident date, damage type covered, amount above the deductible.
3. **AI reads the estimate** — the model extracts workshop, items and total; code compares them with the
   declared amount. The AI only recommends ([ADR 0002](docs/adr/0002-ai-recommends-replay-by-default.md)).
4. **Routing (DMN)** — claims with fraud red flags (theft, an altered estimate, an incident within 30 days of
   the policy start) go to the **fraud check** first; small claims without AI signals are settled automatically;
   above 30,000 PLN an **independent appraiser** inspects the vehicle first; the rest go to an adjuster.
5. **Adjuster** approves or declines in Tasklist. Above 10,000 PLN a **second adjuster** confirms — enforced by
   task listeners, so it cannot be bypassed through the API ([ADR 0003](docs/adr/0003-four-eyes-with-task-listeners.md)).
6. **Missing documents** — the adjuster can request documents instead of deciding. The claim waits for them
   (sent through the API), reminds the policyholder every 7 days and is closed as abandoned after 30.
7. **Statutory deadline** — 30 days from the notification (art. 817 KC). Every task is due on that day; on
   day 21 the claim is escalated to a team lead, on day 30 a breach is recorded
   ([ADR 0004](docs/adr/0004-statutory-deadline-and-terminate-end-events.md)).
8. **Settlement** — approved cost minus the deductible. Money is in grosze ([ADR 0001](docs/adr/0001-money-in-minor-units.md)).
9. **Payout** — on Camunda 7 (below). The claim waits for the outcome and closes as paid or payment cancelled.

**Expert appraisal** (`expert-appraisal`, called from the claim): an appraisal office from the panel is ordered,
its report (PDF and cost) comes in through the API; an office that misses its 7-day deadline is replaced, and
after two the claim goes back to the adjuster without an appraisal. The adjuster sees the appraised cost and its
deviation from the declared one ([ADR 0006](docs/adr/0006-expert-appraisal-as-called-process.md)).

**Fraud check** (`fraud-service`, a separate application): it hears `FraudCheckRequested` on Kafka, scores the
indicators (DMN, hit policy COLLECT) and, at 50 points or more, gives the claim to an investigator in Tasklist.
The result goes back to the claim as a message: confirmed fraud refuses the claim, cleared goes to the adjuster
([ADR 0007](docs/adr/0007-fraud-check-through-kafka-and-messages.md)).

**Payout** (`payment-service`, Camunda 7.24): it hears `ClaimSettled` on Kafka and pays the claim — checks the
IBAN (a missing or wrong one goes to treasury in Camunda 7 Tasklist), asks treasury to approve payouts above
20,000 PLN, books the payout and orders the transfer. When the bank rejects it, the booking is reversed by
**compensation** and treasury asks for another account. The outcome goes back on `payments.events`
([ADR 0008](docs/adr/0008-payment-on-camunda-7-alongside-camunda-8.md)).

![payment process on Camunda 7](docs/images/payment.svg)

Every step publishes a **domain event** to Kafka (`claims.events`, key = claim number) through an outbox:
`ClaimReported`, `ClaimRouted`, `ClaimDeclined`, `DocumentsRequested`, `DocumentsReminderSent`,
`DocumentsReceived`, `ClaimEscalated`, `StatutoryDeadlineMissed`, `ClaimRejected`, `ClaimAbandoned`,
`ClaimSettled`, `ClaimPaid`, `ClaimPaymentCancelled`, `ClaimRefusedForFraud`, `FraudCheckRequested`, `FraudCheckCompleted`, and from the appraisal
`AppraisalOrdered`, `AppraisalReportReceived`, `AppraisalNotDelivered`
([ADR 0005](docs/adr/0005-domain-events-execution-listeners-and-outbox.md)).

## Demo in one command

Requirements: Docker.

```bash
scripts/demo.sh
```

Starts Camunda 8, PostgreSQL, Kafka and the three services, reports nine sample claims and prints their events.
Then `scripts/migrate-payments.sh` moves the payouts, running ones included, to Camunda 8.
Follow the [demo guide](docs/demo.md): Operate, adjuster and four-eyes in Tasklist, missing documents,
expert appraisal, fraud check, the payout in Camunda 7 Cockpit and Tasklist, Kafka, and the time-dependent paths.

## Migration Cockpit

The cutover replayed from a real run, in the browser: payouts waiting in Camunda 7 move to the same task in
Camunda 8, treasury carries on there, a duplicate event and a worker crash after the bank call are injected on
purpose, and the double-payouts counter stays at zero. A recorder drives the real system once; the page is a static
player for what it recorded. [cockpit/README.md](cockpit/README.md)

```bash
cd cockpit && npm install && npm run dev
```

## Run for development

Requirements: Java 25, Maven, Docker. (`payment-service` targets Java 21 for Camunda 7 and runs on 25 as well.)

```bash
docker compose up -d --wait                  # Camunda 8.10, PostgreSQL 18, Kafka
mvn -f claims-service spring-boot:run        # deploys process, decisions and forms; starts the job workers
mvn -f fraud-service spring-boot:run         # second terminal: the fraud check (port 8091)
mvn -f payment-service spring-boot:run       # third terminal: payouts on Camunda 7 (port 8092)
```

The `payments` database is created on the first start of the PostgreSQL container
(`infra/postgres/init.sql`); a container created before stage 3 needs it once:
`docker compose exec postgres psql -U postgres -c "CREATE USER payments PASSWORD 'payments'" -c "CREATE DATABASE payments OWNER payments"`.

Report a claim with a repair estimate:

```bash
curl -X POST localhost:8090/api/claims \
  -F 'claim={"policyNumber":"POL-300-400","incidentDate":"2026-11-21","damageType":"COLLISION",
             "description":"Rear-ended at traffic lights","estimatedAmount":18500,
             "bankAccount":"PL48109010140000000123456789"};type=application/json' \
  -F 'estimate=@samples/estimates/estimate-collision.pdf;type=application/pdf'
# {"claimNumber":"CLM-2026-47835674","processInstanceKey":2251799813685552}
```

or without one (JSON only — the claim then goes to an adjuster with the signal `MISSING_ESTIMATE`):

```bash
curl -X POST localhost:8090/api/claims -H 'Content-Type: application/json' -d '{
  "policyNumber": "POL-100-200", "incidentDate": "2026-11-20", "damageType": "GLASS",
  "description": "Windscreen cracked by a stone on the motorway", "estimatedAmount": 1450.00 }'
```

### Things to try

| Claim | Estimate | What happens |
|---|---|---|
| `POL-100-200`, `GLASS`, 1450 | `estimate-glass.pdf` | Fast track: 950 PLN settled (1,450 minus 500 deductible) and paid by Camunda 7 |
| the same, `bankAccount` `PL02124010000000000000000000` | `estimate-glass.pdf` | Settled; the fake bank rejects the transfer (closed account) → booking reversed, treasury enters another account |
| `POL-300-400`, `COLLISION`, 18500 | `estimate-collision.pdf` | Adjuster, then four-eyes confirmation |
| `POL-100-200`, `GLASS`, 1450 | `estimate-mismatch.pdf` | Adjuster: `TOTAL_MISMATCH`, `DAMAGE_INCONSISTENT` |
| `POL-300-400`, `COLLISION`, 42000 | — | Expert appraisal: send the report (below), then adjuster and four-eyes |
| `POL-300-400`, `THEFT`, 60000 | — | Fraud check, score 50 → investigator (`tomasz`) in Tasklist |
| `POL-700-800`, `GLASS`, 1200 | — | Fraud check (19 days after the policy start), score 40 → cleared, adjuster |
| `POL-100-200`, `THEFT`, any | — | Declined: `DAMAGE_NOT_COVERED` (the AI is never called) |
| `POL-500-600`, any | — | Declined: `POLICY_NOT_ACTIVE` |

Fictional policies:

| Policy | Covers | Deductible | Period |
|---|---|---|---|
| `POL-100-200` | collision, glass, vandalism | 500 PLN | 2026-03-01 – 2027-02-28 |
| `POL-300-400` | collision, glass, theft, vandalism, natural event | none | 2026-06-01 – 2027-05-31 |
| `POL-500-600` | everything | 300 PLN | expired 2025-12-31 |
| `POL-700-800` | everything | 500 PLN | 2026-11-01 – 2027-10-31 (new: claims in November are early) |

### Adjuster work in Tasklist

Open **Tasklist** at http://localhost:8088/tasklist. Users: `anna` / `anna` and `piotr` / `piotr` (adjusters),
`ewa` / `ewa` (team lead), `tomasz` / `tomasz` (fraud investigator), `demo` / `demo` (admin).

1. Log in as `anna`, assign *Assess claim* to yourself, approve 18,500 PLN.
2. *Confirm assessment (four-eyes)* appears. As `anna` the completion is denied:
   “Four-eyes: the assessment must be confirmed by someone other than anna.”
3. Log in as `piotr`, assign it to yourself and confirm. The claim is settled.

Missing documents: in *Assess claim* choose *Request documents*. The claim then waits; send a document
with the claim number and it is back with the adjuster, with a link to the file in the form:

```bash
curl -X POST localhost:8090/api/claims/CLM-2026-47835674/documents \
  -F 'document=@samples/estimates/estimate-glass.pdf;type=application/pdf'
# 202 Accepted — or 409 if the claim is not waiting for documents
```

Expert appraisal: the office sends its report for a claim above 30,000 PLN:

```bash
curl -X POST localhost:8090/api/claims/CLM-2026-47772605/appraisal \
  -F 'result={"assessedCost":39000,"totalLoss":false,"comment":"Rear door and sill"};type=application/json' \
  -F 'report=@samples/estimates/estimate-collision.pdf;type=application/pdf'
# 202 Accepted — or 409 if no appraisal is waiting for the claim
```

Payouts: **Camunda 7** Cockpit and Tasklist at http://localhost:8092/camunda — `demo` / `demo` (admin),
`marta` / `marta` (treasury: bank details, approvals). Sample IBANs (fictional, valid check digits):
`PL48109010140000000123456789`, `PL47114020040000340298765432`.

**Operate** (http://localhost:8088/operate) shows every claim; search by the claim number — it is the
process instance's business id.

### AI: replay or live

By default the AI step **replays recorded answers** (`claims-service/src/main/resources/ai-replay/`, keyed by
the document's SHA-256): no API key, deterministic, free. Documents without a recording get the signal
`AI_UNAVAILABLE` and go to an adjuster.

The recordings for the three sample estimates are **hand-written fixtures** (their `model` field says so),
not real model output. To use a real vision model and record its answers:

```bash
CLAIMS_AI_MODE=live CLAIMS_AI_PROVIDER=openai OPENAI_API_KEY=... \
CLAIMS_AI_RECORD_DIRECTORY=claims-service/src/main/resources/ai-replay \
mvn -f claims-service spring-boot:run
```

The prompt is [`prompts/estimate-review-v1.md`](claims-service/src/main/resources/prompts/estimate-review-v1.md).

| Service | Address |
|---|---|
| Camunda REST API, Operate, Tasklist | http://localhost:8088 |
| Camunda gRPC (job workers) | localhost:26500 |
| claims-service | http://localhost:8090 |
| fraud-service | http://localhost:8091 (no API; Kafka in, Camunda messages out) |
| payment-service — Camunda 7 Cockpit, Tasklist, REST | http://localhost:8092/camunda, http://localhost:8092/engine-rest |
| payment-service-c8 — after the migration (job workers; tasks in Camunda 8 Tasklist) | http://localhost:8093 |
| PostgreSQL | localhost:5434 |
| Kafka | localhost:29094 |

Camunda's secondary storage (what Operate and Tasklist read) is PostgreSQL, not Elasticsearch.
The services' own databases are in the same PostgreSQL: `claims` (outbox) and `payments` (Camunda 7 engine
tables, ledger, outbox and inbox — one transaction). Uploaded documents are kept in
`claims-service/data/documents` (in Docker: a volume).

## Security scope

This is a local demo with fictional data, not a hardened deployment. Deliberately left out:

- **No authentication on the services' REST APIs.** In production, reporting a claim, sending documents and
  above all the appraisal result (`POST /api/claims/{number}/appraisal`, the appraiser's role) would need
  OIDC sign-in and a role check.
- **Camunda runs with `unprotectedApi: true` and authorizations off**, and every demo user is an admin.
  The four-eyes rule therefore trusts the assignee ([ADR 0003](docs/adr/0003-four-eyes-with-task-listeners.md));
  production needs Camunda authorizations so the assignee is the signed-in user.
- **Kafka is plaintext without authentication.** Production needs TLS and SASL with ACLs per topic:
  whoever can write `ClaimSettled` can trigger a payout.
- **Passwords are demo values** (`postgres/postgres`, users named after their password).
- **Live AI reads documents the customer sends**, so a document could try to steer the model (prompt
  injection). The model only recommends: totals and currency are checked in code, any signal sends the claim
  to a person, and only small, clean claims are settled automatically. Replay mode (the default) uses no model.

Every port is published on `127.0.0.1` only, so the stack is not reachable from the local network.

## Architecture decisions

| ADR | |
|---|---|
| [0001](docs/adr/0001-money-in-minor-units.md) | Money in minor units (grosze) |
| [0002](docs/adr/0002-ai-recommends-replay-by-default.md) | AI recommends, never decides; replay by default |
| [0003](docs/adr/0003-four-eyes-with-task-listeners.md) | Four-eyes enforced by task listeners |
| [0004](docs/adr/0004-statutory-deadline-and-terminate-end-events.md) | Statutory deadline as event subprocesses; terminate end events |
| [0005](docs/adr/0005-domain-events-execution-listeners-and-outbox.md) | Domain events: execution listeners, outbox, Kafka |
| [0006](docs/adr/0006-expert-appraisal-as-called-process.md) | Expert appraisal as a called process with an explicit contract |
| [0007](docs/adr/0007-fraud-check-through-kafka-and-messages.md) | Fraud check: a separate service, started from Kafka, answering with a message |
| [0008](docs/adr/0008-payment-on-camunda-7-alongside-camunda-8.md) | Payouts on Camunda 7, alongside Camunda 8, through Kafka |
| [0009](docs/adr/0009-migrating-payment-to-camunda-8.md) | Migrating the payout to Camunda 8, running instances included |

## Tests

```bash
mvn verify
```

Camunda Process Test starts Camunda in a container, Testcontainers PostgreSQL and Kafka (Docker required).

- `claims-service` covers every element and flow of both of its processes: fast track, every decline reason,
  every AI signal path, adjuster approve/decline, denied completions, four-eyes, expert appraisal (delivered,
  late offices replaced, not delivered), the fraud route and both answers; with the engine clock moved forward:
  reminders, abandonment after 30 days, day-21 escalation and the day-30 breach; and the domain events from the
  step to the Kafka topic, checked against the [event contract](docs/events.md).
- `fraud-service`: scoring, automatic clearing and investigation, duplicate requests, an answer that arrives
  before the claim waits, and the Kafka listener end to end.
- `payment-service` (Camunda 7, camunda-bpm-assert, job executor driven by the tests): straight-through payout,
  missing and invalid IBANs, approval and refusal, the 48-hour reminder, a rejected transfer with compensation
  and the ledger it leaves; a `ClaimSettled` delivered twice starts one payout; `PaymentCompleted` reaches
  `payments.events`. `claims-service` covers its side: a payment outcome delivered twice closes the claim once.
- `payment-service-c8`: the same cases on the migrated model, every element and flow covered; a payout placed
  where a migrated one waits continues without a second approval; an instance with `legacyId` waits for the
  migrator; a retried job books and transfers once, also when the worker crashed after the bank call; the Kafka
  contract unchanged.
- `cockpit` (`npm test`): the replay's state at any moment, double payouts from the ledger and the bank, the
  evidence of the injected faults.

Coverage reports: `claims-service/target/coverage-report/`, `fraud-service/target/coverage-report/`, `payment-service-c8/target/coverage-report/`.
