# Migration Cockpit

The Camunda 7 → 8 cutover of this repository, **replayed from a real run**: payouts waiting in Camunda 7 move to
the same task in Camunda 8, treasury carries on there, two faults are injected on purpose, and the counter of
double payouts stays at zero.

Nothing runs when the page is viewed. A recorder drives the real system once (Camunda 7.24, Camunda 8.10, the Data
Migrator, Kafka, PostgreSQL) and writes what happened, with timestamps, to `public/recording.json`. The page is a
static player for that file.

## What it shows

| Phase | What happens | Where the evidence comes from |
|---|---|---|
| 1 Business as usual | Claims on Camunda 8, payouts on Camunda 7. Treasury enters bank details and approves a payout above 20,000 PLN; a transfer to a closed account is rejected and its booking reversed. Payouts are left waiting at two different tasks. | Camunda 7 history tables, Camunda 8 REST API v2 |
| 2 The cutover | `scripts/migrate-payments.sh`: Camunda 7 stopped and checked, `payment-service-c8` started, the Data Migrator recreates every waiting payout at the same task in Camunda 8. | `legacyId` of each migrated instance |
| 3 Camunda 8 pays | Treasury completes the same tasks in Camunda 8; a claim reported after the cutover is paid by Camunda 8 directly. One payout's ledger holds rows of both engines. | `ledger_entry` (Camunda 8 rows carry the job key) |
| 4 Faults, on purpose | The same `ClaimSettled` delivered again (same event id), and a transfer worker that crashes after the bank accepted the transfer. | Kafka, the inbox, the fake bank's request log: 2 requests, 1 transfer |

Click any payout for its whole history across both engines: Camunda 7 steps, the migration, Camunda 8 steps,
ledger rows, Kafka events.

## Run the player

Requirements: Node.js 22+.

```bash
cd cockpit
npm install
npm run dev        # http://localhost:5173
npm test           # the timeline state: what is where at a moment, double payouts, faults
npm run build      # static site in dist/, relative paths: works from any folder
```

## Record a new run

Requirements: Docker with Compose, Python 3.11+. About 5 minutes, most of it image builds.

```bash
cockpit/recorder/record.sh          # --keep leaves the stack running afterwards
```

It runs in its own Compose project, `claims-cockpit`, so the volumes of `scripts/demo.sh` are not touched, and it
uses the public APIs only: the claims REST API, the Camunda 8 REST API v2, the Camunda 7 REST API and
`scripts/migrate-payments.sh`. The faults need `payment-service-c8` started with `DEMO_FAULTS_ENABLED=true`
(the recorder sets it): that adds `/demo/faults/crash-after-transfer`, which arms one crash, and
`/demo/bank/requests`. Without it, neither exists and the switch cannot be armed.

All data is fictional: sample policies, sample claims, IBANs that pass the checksum but belong to no one.

## Files

| | |
|---|---|
| `recorder/record.py` | the scenario and the collection |
| `src/model.ts` | pure functions over the recording: the story clock (long idle gaps shortened), tokens, counters, double payouts, migrations, a payout's history, fault evidence |
| `src/diagram.ts` | a bpmn-js viewer with token counts on elements |
| `src/main.ts`, `src/story.ts` | the player and its captions |
