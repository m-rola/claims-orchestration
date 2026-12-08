# Migration Cockpit — plan

A page anyone can click: the Camunda 7 → 8 cutover of this repository, replayed from a real run. Two payout
diagrams side by side, payouts moving from Camunda 7 to Camunda 8 while they wait, the ledger and the Kafka
events beside them, and two faults injected on purpose with the counter that matters: **double payouts: 0**.

Static site: a recording of a real local run (JSON) + a player in the browser. No server, no Camunda, no Kafka
at view time.

Branch `feature/migration-cockpit`. Status of each milestone is ticked here as it is done.

## M1 — Recorder

`cockpit/recorder/record.sh` runs the real system in its own Compose project (`claims-cockpit`, so the
usual demo volumes are untouched) and drives a scenario through the public APIs only:

1. **Business as usual (Camunda 7 pays).** The sample claims of `scripts/demo.sh`; adjusters settle the ones
   without a bank account, so several payouts wait in Camunda 7 at *Collect bank details*, one above 20,000 PLN
   at *Approve payout*, one after a rejected transfer (booking reversed).
2. **Cutover.** `scripts/migrate-payments.sh`: Camunda 7 stopped, preconditions checked, `payment-service-c8`
   started, the Data Migrator moves every waiting payout.
3. **After (Camunda 8 pays).** Treasury completes the migrated tasks in Camunda 8; a claim reported after the
   cutover is paid by Camunda 8 directly.
4. **Faults (M3).**

Then it collects, with timestamps: element history of every instance (Camunda 7 history tables, Camunda 8 REST
API v2), Kafka records of `claims.events` and `payments.events`, the ledger, the migration mapping, the BPMN
models. Output: `cockpit/public/recording.json` (fictional data only).

Done when: one command produces the recording; the recording holds all of the above; the run is described in
`cockpit/README.md`.

## M2 — Player

`cockpit/` — Vite + TypeScript + bpmn-js (viewer only), no framework.

- Camunda 7 and Camunda 8 payout diagrams side by side, live token counts on each element; the claim process
  above them, smaller.
- Timeline with phases (business as usual · cutover · after · faults), play / pause / speed, scrubbing.
- Side panel: counters (waiting in C7, waiting in C8, paid, bookings, **double payouts**), Kafka feed, ledger.
- Click a payout: its whole history across both engines (C7 steps, migration, C8 steps, ledger rows).
- A caption per phase that tells the story in two sentences.

Done when: `npm run build` gives a static site; unit tests of the timeline state (what is where at time t);
Playwright smoke + screenshots at desktop and phone width; no console errors.

## M3 — Faults

Recorded, not simulated in the browser:

- **Duplicate event:** the same `ClaimSettled` (same event id) published again to Kafka → the inbox ignores it,
  no second payout.
- **Worker crash after the bank call:** a fault switch in `payment-service-c8` (off by default, demo profile
  only) makes the transfer worker fail once after the bank accepted the transfer, before completing the job.
  Zeebe delivers the job again; the bank gets the same reference → one transfer. The fake bank keeps a log of
  requests to show it: 2 requests, 1 transfer.

Done when: both are in the recording and the player shows them as their own phase with the evidence.

## M4 — Finish

Guided mode (Next → step by step), keyboard and screen-reader access, phone layout, `docs/cockpit.md`, a
section in both READMEs, a link from the article's repository README. Build ready to host under any path.

## M5 — Pull request

Push the branch, open the PR. Merging and hosting (e.g. `migration.michalrola.com`) are Michał's decisions.

## Status

- [x] M1 Recorder
- [x] M2 Player
- [x] M3 Faults
- [x] M4 Finish (README EN+PL, cockpit/README.md; guided mode = autoplay with a pause per phase)
- [x] M5 Pull request — #4 (czeka na merge)
