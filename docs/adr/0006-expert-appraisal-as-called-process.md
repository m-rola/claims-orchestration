# 0006 — Expert appraisal as a separate, called process with an explicit contract

Status: accepted · 2026-12-05

## Context

Above 30,000 PLN an independent appraiser inspects the vehicle before the adjuster decides. The appraisal has
its own life — choosing an office, waiting for its report, replacing an office that is late — and its own
owner in an insurer (the appraisal desk, not claims handling). It is also reused: in stage 3 the payment
process and in practice subrogation need the same appraisal.

## Decision

- `expert-appraisal` is its **own BPMN process**, started from `claim-handling` by a **call activity**.
  Operate shows it as a separate instance linked to the claim.
- The interface is **explicit**: `propagateAllParentVariables="false"`, `propagateAllChildVariables="false"`.
  In: claim number, policy, damage type, description, declared cost, estimate document. Out: one variable,
  `appraisal` — `{status: DELIVERED, appraiser, assessedCostMinor, totalLoss, deviationPercent, report, …}` or
  `{status: NOT_DELIVERED, appraisersTried}`. Nothing else leaks either way (the raw report message, the
  office's internals).
- The report comes in through the API (`POST /api/claims/{n}/appraisal`, PDF + result) and is correlated by
  claim number to the waiting receive task; `409` when nothing waits.
- **Deadline for the office: 7 days**, interrupting timer. A late office is replaced (deterministic choice from
  the panel, skipping offices tried); after two the claim goes back **without** an appraisal and the adjuster
  decides — the claim never waits for an appraisal forever, and the statutory 30 days keep running
  in the parent (ADR 0004).
- The evaluation is a **FEEL script task**, no worker: deviation from the declared cost is arithmetic on
  variables.
- The appraisal never decides. The adjuster sees it in the form; four-eyes still applies above 10,000 PLN.

## Consequences

- The appraisal process can be versioned and deployed independently; running claims keep calling
  `latest` unless pinned (`bindingType`), which is the next thing to decide when it gets its own team.
- A terminate end event in the claim (ADR 0004) ends a running appraisal with it.
- The correlation key is the claim number in both processes (documents and appraisal reports use different
  message names), so one claim can wait for both without ambiguity.
