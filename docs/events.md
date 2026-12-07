# Domain events — the contract

Topic **`claims.events`**, key = **claim number** (one claim's events are in order on one partition), value = JSON,
headers `eventType` and `eventId`. Published by `claims-service` through an outbox, **at least once**: deduplicate on
`eventId` ([ADR 0005](adr/0005-domain-events-execution-listeners-and-outbox.md)). Money in **grosze**
([ADR 0001](adr/0001-money-in-minor-units.md)). Dates ISO 8601.

```json
{
  "eventId": "d96b87a3-f169-3e6b-bc7d-7604d1952991",
  "eventType": "ClaimSettled",
  "claimNumber": "CLM-2026-95796119",
  "occurredAt": "2026-12-05T20:53:10.980537823Z",
  "processInstanceKey": 2251799813685891,
  "data": { "route": "FAST_TRACK", "amountMinor": 95000, "costMinor": 145000, "deductibleMinor": 50000, "currency": "PLN" }
}
```

`processInstanceKey` is the Camunda instance that published the event — for appraisal events the
`expert-appraisal` instance, not the claim. Fields of `data` may be `null`. New fields can be added; consumers
ignore what they do not know. The step that publishes each event is the BPMN element in brackets.

**Consumers today:** `fraud-service` (`FraudCheckRequested`), `payment-service` on Camunda 7 (`ClaimSettled`).
Planned: notifications to the policyholder, reporting.

## Claim

### `ClaimReported`
The claim is registered and its statutory deadline set (`set-deadline`).
`policyNumber`, `incidentDate`, `damageType`, `estimatedAmountMinor`, `estimateAttached` (boolean),
`statutoryDeadline` (date: 30 days from the report, art. 817 KC).

### `ClaimDeclined`
Not covered by the policy (`claim-declined`). `reason`: `POLICY_NOT_FOUND`, `POLICY_NOT_ACTIVE`,
`DAMAGE_NOT_COVERED`, `BELOW_DEDUCTIBLE`.

### `ClaimRouted`
Who handles the claim (`determine-route`). `route`: `FAST_TRACK`, `ADJUSTER`, `EXPERT_APPRAISAL`, `FRAUD_CHECK`;
`signals`: what the AI review of the estimate raised (`MISSING_ESTIMATE`, `TOTAL_MISMATCH`, …).

### `ClaimRejected`
The adjuster declined the claim (`claim-rejected`). `assessedBy`, `comment`.

### `ClaimSettled`
Payout decided; the claim now waits for the payment process (`request-payment`). Consumed by
`payment-service` (Camunda 7). `policyNumber`, `bankAccount` (IBAN as typed by the policyholder, may be `null`),
`route`, `amountMinor` (to pay), `costMinor` (approved repair cost), `deductibleMinor`, `currency`.

### `ClaimPaid`
The payment process reported the transfer done; the claim is closed (`claim-paid`). `paymentId`, `amountMinor`,
`paidAt`.

### `ClaimPaymentCancelled`
The payment process cancelled the payout (treasury refused it); the claim is closed (`claim-payment-cancelled`).
`reason`.

### `ClaimAbandoned`
Closed after 30 days without the requested documents (`claim-abandoned`). `remindersSent`.

## Documents

### `DocumentsRequested`
The adjuster asked the policyholder for documents (`request-documents`). `requestedDocuments` (text),
`statutoryDeadline`.

### `DocumentsReminderSent`
Reminder about missing documents, every 7 days, at most 3 (`send-reminder`). `reminderNumber`,
`requestedDocuments`.

### `DocumentsReceived`
A document arrived for the waiting claim (`wait-for-documents`). `document`: `id`, `filename`, `contentType`,
`size`, `sha256`.

## Statutory deadline

### `ClaimEscalated`
Day 21 and the claim is still open: a team lead reviews it (`review-overdue-claim`). `statutoryDeadline`.

### `StatutoryDeadlineMissed`
Day 30 and the claim is still open (`record-deadline-breach`). `statutoryDeadline`.

## Expert appraisal

### `AppraisalOrdered`
An appraisal office was ordered to inspect the vehicle (`assign-appraiser`); `attempt` 2 when the first office
missed its 7-day deadline. `appraiserId`, `appraiserName`, `attempt`, `damageType`, `estimatedAmountMinor`.

### `AppraisalReportReceived`
The office's report arrived (`wait-for-report`). `appraiserId`, `assessedCostMinor`, `totalLoss`.

### `AppraisalNotDelivered`
Two offices missed their deadline; the claim goes on without an appraisal (`record-no-appraisal`).
`appraisersTried`.

## Fraud

### `FraudCheckRequested`
The claim has fraud red flags and waits for the fraud check (`request-fraud-check`). Consumed by
`fraud-service`. `policyNumber`, `policyValidFrom`, `incidentDate`, `damageType`, `description`,
`estimatedAmountMinor`, `estimateAttached`, `signals`.

The answer does **not** come back as an event: `fraud-service` publishes the Camunda message
`fraud-check-completed` (correlation key = claim number) with
`fraudCheck: {result: CLEARED | CONFIRMED, score, reasons, notes, investigatedBy}`
([ADR 0007](adr/0007-fraud-check-through-kafka-and-messages.md)).

### `FraudCheckCompleted`
The answer reached the claim (`wait-for-fraud-result`). `result`, `score`, `reasons`.

### `ClaimRefusedForFraud`
Fraud confirmed by an investigator; the claim is refused (`claim-refused-fraud`). `reasons`, `investigatedBy`.

## Payments — topic `payments.events`

Published by `payment-service` (Camunda 7) through its outbox, in the transaction of the step
([ADR 0008](adr/0008-payment-on-camunda-7-alongside-camunda-8.md)), and after the migration by
`payment-service-c8` through the same outbox, idempotent by payment id and event type (one event of each type
per payout, whichever job writes it)
([ADR 0009](adr/0009-migrating-payment-to-camunda-8.md)). Same envelope, key and headers as `claims.events`;
the instance is `processInstanceId` (Camunda 7) or `processInstanceKey` (Camunda 8). Consumed by
`claims-service`, which correlates them to the waiting claim as Camunda 8 messages (message id = `eventId`).

### `PaymentCompleted`
The transfer was executed (`publish-payment-completed`). `paymentId`, `amountMinor`, `transferId`,
`bankAccount` (masked: last four digits), `paidAt`. In the claim: message `payment-completed` → `ClaimPaid`.

### `PaymentCancelled`
Treasury did not approve the payout (`publish-payment-cancelled`). `paymentId`, `amountMinor`, `reason`.
In the claim: message `payment-cancelled` → `ClaimPaymentCancelled`.
