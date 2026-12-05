# 0004 — Statutory deadline as event subprocesses, outcomes as terminate end events

Status: accepted · 2026-12-05

## Context

Art. 817 of the Polish civil code: the insurer pays within 30 days of the notification. The deadline runs
for the whole claim, whatever the claim is doing at the moment — waiting for an adjuster, for documents or
for a second adjuster. A timer on one task would miss the others.

## Decision

- `set-deadline` (FEEL script task) computes `statutoryDeadline` once, as a **date** (`2027-01-04`): the
  deadline is a calendar day, and a date reads well in forms. Every user task is due at 23:59:59 of that day,
  Warsaw time (`date and time(date(statutoryDeadline), time("23:59:59@Europe/Warsaw"))`).
- Two **non-interrupting event subprocesses** started by timers on the process instance:
  - P21D → *Review overdue claim* for `team-leads` — the adjuster keeps working meanwhile;
  - P30D → `record-deadline-breach` sets `statutoryDeadlineMissed = true` (reporting, later an event).
- The missing-documents wait has a non-interrupting R3/P7D reminder and an interrupting P30D timer that
  closes the claim as abandoned.
- The outcome end events (settled, declined, rejected, abandoned) are **terminate end events**: when the
  claim is decided, an open escalation task or a pending reminder ends with it.

## Consequences

- One place for the deadline; tests move the engine clock (`CamundaProcessTestContext.increaseTime`) to
  day 7, 21 and 30 instead of waiting.
- Without terminate end events the instance would stay active while the escalation task is open, even
  after the claim was paid.
- A FEEL `string(now() + duration("P30D"))` gives `2027-01-04T20:25:32.705@GMT` — a zone id, not an
  offset — which is not a valid due date. Hence the date plus an explicit time and zone.
- The 30 days run from the start of the process (the notification). Suspending the deadline while
  waiting for documents (art. 817 § 2) is not modelled.
