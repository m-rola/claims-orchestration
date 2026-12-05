# 0003 — Four-eyes enforced by task listeners, not by the UI

Status: accepted · 2026-12-05

## Context

Approvals above 10,000 PLN need a second adjuster. A rule enforced only in a user interface can be
bypassed through the API; Camunda 8 Tasklist has no built-in "different user" constraint.

## Decision

User task listeners on the `completing` event:

- `assess-claim` → `record-assessor`: denies completion without an assignee; records the assignee as
  `assessedBy` on the process instance.
- `confirm-assessment` → `four-eyes-check`: denies completion without an assignee or by `assessedBy`.

A denial rejects the completion command (`409 INVALID_STATE`) with the listener's reason, and the task
stays open. Task listener jobs cannot return variables, so `assessedBy` is set with a separate
set-variables command before the listener job completes.

## Consequences

- The rule holds for Tasklist, the REST API and any future UI alike.
- The identity check is only as strong as the assignee: in production, assignment must come from the
  authenticated user (Camunda authorizations), which the local demo leaves disabled.
- In Camunda 7 the same rule is usually a `complete` `TaskListener` that throws an exception and rolls back
  the shared transaction. Camunda 8 has no transaction shared with your code, so the veto becomes an
  explicit deny from a listener job. This difference goes into the migration article.
