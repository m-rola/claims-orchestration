// The words of the story: one title and two sentences per phase.

export const PHASE_TITLES: Record<string, string> = {
  before: 'Business as usual',
  cutover: 'The cutover',
  after: 'Camunda 8 pays',
  faults: 'Faults, on purpose',
};

export const CAPTIONS: Record<string, string> = {
  before: 'Claims are handled on Camunda 8, but payouts still run on the legacy Camunda 7 service. '
    + 'Treasury enters missing bank details and approves payouts above 20,000 PLN there — so payouts are waiting in Camunda 7 when the cutover starts.',
  cutover: 'Camunda 7 is stopped and checked: no payout between two steps, no incidents. '
    + 'Camunda\'s Data Migrator recreates every waiting payout in Camunda 8 at the same task, with its variables — watch them move across.',
  after: 'Treasury continues the same tasks in Camunda 8. The rejected transfer is retried with new bank details, the large payout is approved, '
    + 'and a claim reported after the cutover is paid by Camunda 8 directly. The ledger keeps both engines\' entries for one payout.',
  faults: 'Two faults injected on purpose: the same Kafka event delivered twice, and a worker that crashes after the bank accepted the transfer. '
    + 'Camunda 8 delivers jobs at least once — the payout is idempotent by its business identity, so the money leaves once.',
};
