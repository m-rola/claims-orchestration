# Architecture

Two applications on one Camunda 8 cluster, talking through Kafka and Camunda messages — never through each
other's database or variables.

```mermaid
flowchart TB
    client([Policyholder / broker])
    office([Appraisal office])
    staff([Adjusters, team lead,<br/>fraud investigator])

    subgraph cs [claims-service · Spring Boot 4]
        api[REST API<br/>FNOL, documents, appraisal]
        workers[Job workers<br/>policy, AI review, settlement,<br/>listeners, publish-event]
        outbox[(outbox_event<br/>PostgreSQL)]
        relay[Outbox relay]
    end

    subgraph cam [Camunda 8.10 · Zeebe, Operate, Tasklist]
        ch[[claim-handling]]
        ea[[expert-appraisal]]
        fc[[fraud-check]]
    end

    subgraph fs [fraud-service · Spring Boot 4]
        listener[Kafka listener]
        fworkers[Job workers<br/>report result, investigator]
    end

    kafka[(Kafka<br/>claims.events)]
    ai[(Vision model<br/>or replay)]

    client -->|report claim, send documents| api
    office -->|appraisal report| api
    staff -->|Tasklist| cam
    api -->|create instance,<br/>correlate messages| ch
    api -->|correlate report| ea
    ch -->|call activity| ea
    ch <-->|jobs| workers
    ea <-->|jobs| workers
    workers -->|AI review| ai
    workers --> outbox --> relay --> kafka
    kafka -->|FraudCheckRequested| listener
    listener -->|start message,<br/>id = event id| fc
    fc <-->|jobs| fworkers
    fworkers -->|message fraud-check-completed<br/>key = claim number, TTL| ch
```

## Processes

**`claim-handling`** — the claim, from report to payout or refusal. Deployed by `claims-service`.

![claim-handling](images/claim-handling.svg)

**`expert-appraisal`** — called from the claim above 30,000 PLN; explicit input and output
([ADR 0006](adr/0006-expert-appraisal-as-called-process.md)).

![expert-appraisal](images/expert-appraisal.svg)

**`fraud-check`** — deployed and served by `fraud-service`, started from Kafka
([ADR 0007](adr/0007-fraud-check-through-kafka-and-messages.md)).

![fraud-check](images/fraud-check.svg)

## How the parts talk

| From | To | How | Why this way |
|---|---|---|---|
| REST client | claim | create instance; business id = claim number | Operate search by claim number |
| REST client | waiting claim / appraisal | **synchronous correlation** | caller gets `409` if nothing waits |
| claim | appraisal | **call activity**, variables mapped explicitly | part of the claim, own lifecycle (ADR 0006) |
| claim | everyone | **domain events**: execution listeners → outbox → Kafka | reliable, ordered per claim (ADR 0005, [events](events.md)) |
| Kafka | fraud check | listener publishes the **start message**, id = event id | at-least-once Kafka, no duplicate checks |
| fraud check | claim | **published message** with TTL | the answer may come before the claim waits (ADR 0007) |
| engine | people | **Tasklist** forms; task listeners enforce rules | four-eyes and "assign first" cannot be bypassed (ADR 0003) |

## Time

The statutory 30 days run in the claim, whatever it waits for — an adjuster, documents, an appraisal or the
fraud check: escalation on day 21, breach recorded on day 30, every task due on the deadline day
([ADR 0004](adr/0004-statutory-deadline-and-terminate-end-events.md)). Deciding the claim (terminate end
events) ends everything still running for it.

## Rendering the diagrams

`docs/images/*.svg` are rendered from the BPMN files with [bpmn-js](https://github.com/bpmn-io/bpmn-js) — the same
renderer as Camunda Modeler and Operate. Re-render after changing a model.
