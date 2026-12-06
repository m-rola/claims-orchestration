# Claims Orchestration — specification

Status: **stages 1–3 done** — M1–M11 (payout on Camunda 7.24, migrated to Camunda 8 with its running instances; [article](article/camunda-7-to-8-in-practice.md)) · spec 2026-12-05, updated 2026-12-06

## 1. Goal

A runnable reference application showing how a **multi-process insurance claims system** runs on
**Camunda 8**, and how an organisation gets there **from Camunda 7 without stopping running processes**.

Camunda 7 Community Edition received its last release (7.24) in October 2025; Enterprise support ends in
April 2030. Many companies now have to decide: migrate to Camunda 8, move to a Camunda 7 fork
(CIB seven, Operaton), or stay. This project is the worked example behind that decision.

Audience: engineering leads and architects at insurers, banks and Camunda partners evaluating the author
for contract work on Camunda 7 → 8 migrations, and recruiters' technical reviewers.
Everything must run locally with one command, with fictional data only.

## 2. Scenario: motor own-damage claim (fictional insurer)

A policyholder reports damage to their car and uploads a repair estimate and photos.

### Process 1 — `claim-handling` (main, Camunda 8) · stage 1

1. **First notice of loss (FNOL)** — REST call with policy number, date and description of the incident,
   repair estimate (PDF/image) and photos. Starts the process; the claim gets a number.
2. **Coverage check (DMN)** — policy active on the incident date, damage type covered, deductible.
   Not covered → claim declined with reason.
3. **Document review (AI)** — an AI step reads the repair estimate: parts, labour, total, workshop.
   Output is a typed `EstimateAssessment` (extracted fields, inconsistencies with the description,
   signals, model + prompt version). **AI recommends, it never decides**; a failed or malformed result
   routes to the adjuster.
4. **Routing (DMN)** — on coverage, amount and AI signals:
   - small amount, no signals → `FAST_TRACK` (automatic settlement offer),
   - otherwise → `ADJUSTER`,
   - (stage 2) high amount or total loss → `EXPERT_APPRAISAL`, fraud signals → `FRAUD_CHECK`.
5. **Missing documents** (loop) — the adjuster requests documents; the process waits for a message
   correlated by claim number; a reminder every 7 days (at most 3), claim closed as abandoned after 30.
6. **Adjuster decision (user task)** — approve amount / decline. Above a threshold a second adjuster
   confirms (four-eyes).
7. **Statutory deadline** — Polish civil code (art. 817 KC): payment within 30 days of notification.
   A non-interrupting timer escalates to the team lead on day 21 and records a breach on day 30; the
   deadline is the due date of every task ([ADR 0004](adr/0004-statutory-deadline-and-terminate-end-events.md)).
8. **Settlement** — stage 1: emits `ClaimSettled`; stage 3: handed over to the payment process.

Every business step publishes a **domain event to Kafka** (`claims.events`).

### Process 2 — `expert-appraisal` (call activity, Camunda 8) · stage 2

Appointment with an independent appraiser, appraisal report upload, deadline for the appraiser,
result returned to the main process. Done in M6: claims above 30,000 PLN; 7-day deadline per office, one
replacement, then back to the adjuster without an appraisal
([ADR 0006](adr/0006-expert-appraisal-as-called-process.md)).

### Process 3 — `fraud-check` (separate process, Camunda 8) · stage 2

Started by a Kafka event, not by a call activity: rule-based and AI signals, investigator task,
result **correlated back** to the claim as a message. Shows process-to-process communication that
survives either side being redeployed. Done in M7 as the separate `fraud-service` application
([ADR 0007](adr/0007-fraud-check-through-kafka-and-messages.md)).

### Process 4 — `payment` (Camunda 7 → Camunda 8) · stage 3

Payout, with **compensation** when the payout fails. Starts life on **Camunda 7.24**, talking to Camunda 8
only through Kafka — the state most companies are in during migration. Then migrated to Camunda 8, with
running instances handled explicitly. Done in M9 as `payment-service`: bank account check (IBAN), treasury
approval above 20,000 PLN with reminders, booking, transfer, and on a rejected transfer the booking reversed by
compensation ([ADR 0008](adr/0008-payment-on-camunda-7-alongside-camunda-8.md)). Recovery from the at-fault
party's insurer was dropped: it adds no migration topic the payout does not already show.

## 3. Architecture (target after stage 3; current state: [architecture.md](architecture.md))

```
                ┌──────────── claims-service (Spring Boot 4, Camunda 8 job workers) ────────────┐
 REST (FNOL) ──►│ FNOL API ─► Zeebe: claim-handling ─► workers: coverage, AI review, settlement   │
                │                   │   ├─ call activity: expert-appraisal                         │
                │                   │   └─ DMN: coverage, routing                                  │
                │ outbox ─► Kafka claims.events ◄─ message correlation (documents, fraud result)  │
                └────────────────────────────────────────────────────────────────────────────────┘
                         │                                   ▲
              ┌──────────┴───────────┐            ┌──────────┴───────────────────────────┐
              ▼                      │            │ fraud-service: Zeebe fraud-check     │
   payment-service                   │            └──────────────────────────────────────┘
   stage 3a: Camunda 7.24 (embedded) │
   stage 3b: Camunda 8               │
                                     ▼
                Camunda 8 web apps: Operate (process monitoring), Tasklist (adjuster tasks)
```

Key design decisions (each gets a short ADR in `docs/adr/`):

- **Camunda 8 Tasklist and Operate instead of a custom UI** in stages 1–2. The point is the process,
  not a frontend; a custom UI is optional later.
- **Workers are idempotent**; Zeebe delivers at-least-once.
- **AI behind an interface with a deterministic replay implementation** (recorded responses), so the demo
  and CI run without an API key. Real provider: Spring AI (Azure OpenAI or OpenAI), switched by config.
- **Processes talk through messages and Kafka, not shared database tables** — which is also what makes
  the Camunda 7 / Camunda 8 coexistence in stage 3 possible.
- **Outbox for domain events**: execution listeners write each step's event to an outbox table, a relay
  publishes it to Kafka ([ADR 0005](adr/0005-domain-events-execution-listeners-and-outbox.md)).

## 4. Stack

| Area | Choice |
|---|---|
| Language, framework | Java 25, Spring Boot 4.1 |
| Process engine | Camunda 8.10 (`camunda-spring-boot-starter` 8.10.x); Camunda 7.24 in stage 3a |
| Decisions | DMN (coverage, routing) |
| Messaging | Kafka |
| Database | PostgreSQL (claims, outbox) |
| AI | Spring AI, replay implementation by default |
| Tests | Camunda Process Test (`camunda-process-test-spring`), Testcontainers |
| Local runtime | Docker Compose: Camunda 8 (Zeebe, Operate, Tasklist), Kafka, PostgreSQL |

Note: Camunda 7.24 supports Spring Boot 3.x, not 4 — the stage 3a payment service is a separate
Spring Boot 3 application. That mismatch is itself a realistic migration detail and goes into the article.

## 5. Stages and milestones

Each stage ends with something that runs and can be shown.

### Stage 1 — main process on Camunda 8

| # | Milestone | Done when |
|---|---|---|
| M1 | Skeleton: Maven project, Docker Compose (Camunda 8, Kafka, Postgres), process deploys | `docker compose up` + app start → process visible in Operate |
| M2 | FNOL API, coverage DMN, routing DMN, fast-track path | Process test: covered small claim settles automatically; uncovered is declined |
| M3 | AI document review (replay + real provider), adjuster task, four-eyes | Process test for each route; adjuster completes task in Tasklist |
| M4 | Missing-documents loop (message + reminders), 30-day deadline with day-21 escalation | Process tests with time travel |
| M5 | Outbox → Kafka events, README, demo guide, ADRs, CI | One-command demo; CI green |

### Stage 2 — more processes

M6 `expert-appraisal` call activity · M7 `fraud-check` via Kafka + message correlation back · M8 docs
([architecture](architecture.md), [event contract](events.md), rendered process diagrams).

### Stage 3 — migration

M9 `payment` on Camunda 7.24, coexistence with Camunda 8 via Kafka · M10 migrate `payment` to Camunda 8
(Migration Analyzer, model and worker changes, running instances) · M11 article
“Camunda 7 → 8 in practice” incl. Camunda 8 vs. CIB seven / Operaton.

## 6. Out of scope

Real policy administration, real payments, authentication beyond what Camunda's web apps provide in
stages 1–2, production deployment (demo on request only — the current VPS has 2 GB RAM).

## 7. Open questions

1. Camunda 8 licensing for a public demo: self-managed Camunda 8 is free for development and
   non-production use; a demo-on-request counts as non-production — confirm against current terms before
   publishing.
2. Repository name and public visibility (default: `m-rola/claims-orchestration`, public after stage 1).
3. English-only or EN + PL README.
