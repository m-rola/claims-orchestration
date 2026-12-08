import { describe, expect, it } from 'vitest';
import { type Recording, countersAt, doublePayouts, faultsAt, formatPln, makeClock, migrations, payoutHistory, phaseAt, tokensAt } from './model';

function recording(over: Partial<Recording> = {}): Recording {
  return {
    meta: { recordedAt: '2026-12-08T00:00:00Z', start: 0, end: 100, camunda7: '7.24', camunda8: '8.10', dataMigrator: '8.10' },
    phases: [{ id: 'before', start: 0, end: 50 }, { id: 'cutover', start: 50, end: 60 }, { id: 'after', start: 60, end: 100 }],
    claims: {},
    instances: [
      { id: 'c7:a', engine: 'c7', process: 'payment', claim: 'CLM-1', start: 10, end: null },
      { id: 'c8:b', engine: 'c8', process: 'payment', claim: 'CLM-1', start: 55, end: 80, legacyId: 'a' },
      { id: 'c7:p', engine: 'c7', process: 'payment', claim: 'CLM-2', start: 5, end: 20 },
    ],
    steps: [
      { instance: 'c7:a', element: 'collect-bank-details', type: 'userTask', start: 12, end: null },
      { instance: 'c8:b', element: 'collect-bank-details', type: 'USER_TASK', start: 55, end: 70 },
      { instance: 'c8:b', element: 'payout-done', type: 'END_EVENT', start: 80, end: 80 },
      { instance: 'c7:p', element: 'payout-done', type: 'endEvent', start: 20, end: 20 },
    ],
    kafka: [],
    ledger: [
      { claim: 'CLM-2', paymentId: 'P2', attempt: 1, kind: 'BOOKING', amountMinor: 145000, jobKey: null, at: 18 },
      { claim: 'CLM-1', paymentId: 'P1', attempt: 1, kind: 'BOOKING', amountMinor: 50000, jobKey: null, at: 30 },
      { claim: 'CLM-1', paymentId: 'P1', attempt: 1, kind: 'REVERSAL', amountMinor: -50000, jobKey: null, at: 40 },
      { claim: 'CLM-1', paymentId: 'P1', attempt: 2, kind: 'BOOKING', amountMinor: 50000, jobKey: 7, at: 75 },
    ],
    models: { c7Payment: '', c8Payment: '', claim: '' },
    ...over,
  };
}

describe('story clock', () => {
  it('shortens long gaps and keeps short ones', () => {
    const clock = makeClock([0, 100, 10_100, 10_200], 900);
    expect(clock.duration).toBe(100 + 900 + 100);
    expect(clock.toStory(100)).toBe(100);
    expect(clock.toStory(10_200)).toBe(1100);
    expect(clock.toReal(1000)).toBe(10_100);
  });

  it('maps back and forth', () => {
    const clock = makeClock([5, 50, 3000, 3100]);
    for (const real of [5, 20, 50, 2000, 3050]) expect(clock.toReal(clock.toStory(real))).toBeCloseTo(real, 5);
  });

  it('spreads bursts to a minimum gap', () => {
    const clock = makeClock([0, 2, 4, 5000], 900, 200);
    expect(clock.duration).toBe(200 + 200 + 900);
  });

  it('is empty without moments', () => {
    expect(makeClock([]).duration).toBe(0);
  });
});

describe('state at a moment', () => {
  it('puts tokens where steps are open', () => {
    const rec = recording();
    expect(tokensAt(rec, 13).get('c7:payment')?.get('collect-bank-details')).toBe(1);
    expect(tokensAt(rec, 60).get('c8:payment')?.get('collect-bank-details')).toBe(1);
    expect(tokensAt(rec, 71).get('c8:payment')).toBeUndefined();
  });

  it('counts a migrated payout as waiting in Camunda 7 only until its copy exists', () => {
    const rec = recording();
    expect(countersAt(rec, 30)).toMatchObject({ waitingC7: 1, waitingC8: 0, migrated: 0, paidC7: 1 });
    expect(countersAt(rec, 56)).toMatchObject({ waitingC7: 0, waitingC8: 1, migrated: 1 });
    expect(countersAt(rec, 90)).toMatchObject({ waitingC8: 0, paidC8: 1, bookings: 3, reversals: 1 });
  });

  it('finds no double payout when a rejected transfer was reversed and retried', () => {
    expect(doublePayouts(recording(), 100)).toBe(0);
  });

  it('finds a double payout in the ledger', () => {
    const rec = recording();
    rec.ledger.push({ claim: 'CLM-2', paymentId: 'P2', attempt: 2, kind: 'BOOKING', amountMinor: 145000, jobKey: 9, at: 90 });
    expect(doublePayouts(rec, 89)).toBe(0);
    expect(doublePayouts(rec, 90)).toBe(1);
  });

  it('finds a double payout at the bank: two transfers for one claim', () => {
    const rec = recording({
      bank: [
        { at: 70, reference: 'P1-2', account: 'x', amountMinor: 50000, outcome: 'TRANSFERRED', transferId: 'T1' },
        { at: 71, reference: 'P1-2', account: 'x', amountMinor: 50000, outcome: 'TRANSFERRED', transferId: 'T1' },
      ],
    });
    expect(doublePayouts(rec, 100)).toBe(0); // the same transfer answered twice: idempotent
    rec.bank!.push({ at: 72, reference: 'P1-3', account: 'x', amountMinor: 50000, outcome: 'TRANSFERRED', transferId: 'T2' });
    expect(doublePayouts(rec, 100)).toBe(1);
  });

  it('knows the phase', () => {
    expect(phaseAt(recording(), 55)?.id).toBe('cutover');
    expect(phaseAt(recording(), -1)).toBeUndefined();
  });
});

describe('migration', () => {
  it('flies from the Camunda 7 task to the same Camunda 8 task', () => {
    expect(migrations(recording())).toEqual([{ claim: 'CLM-1', from: 'collect-bank-details', to: 'collect-bank-details', at: 55, c7: 'c7:a', c8: 'c8:b' }]);
  });

  it('tells one payout\'s history across both engines', () => {
    const names = new Map([['collect-bank-details', 'Collect bank details'], ['payout-done', 'Payout done']]);
    const lines = payoutHistory(recording(), 'CLM-1', names);
    expect(lines.map((l) => l.engine)).toEqual(['c7', 'ledger', 'ledger', 'c8', 'migrator', 'ledger', 'c8']);
    expect(lines.at(-1)?.text).toBe('Payout done');
  });
});

it('formats money', () => {
  expect(formatPln(145000)).toBe('1,450 PLN');
  expect(formatPln(-5050)).toBe('−50.5 PLN');
});

describe('faults', () => {
  it('shows a worker crash as two bank requests and one transfer', () => {
    const rec = recording({
      bank: [
        { at: 70, reference: 'P1-2', account: 'x', amountMinor: 50000, outcome: 'TRANSFERRED', transferId: 'TRF-P1-2' },
        { at: 80, reference: 'P1-2', account: 'x', amountMinor: 50000, outcome: 'ALREADY_TRANSFERRED', transferId: 'TRF-P1-2' },
      ],
      faults: [{ id: 'worker-crash', at: 70, claim: 'CLM-1', label: 'crash' }],
    });
    expect(faultsAt(rec, 69)).toEqual([]);
    expect(faultsAt(rec, 75)[0]).toMatchObject({ ok: true, evidence: 'bank: 1 request, 1 transfer' });
    expect(faultsAt(rec, 90)[0]).toMatchObject({ ok: true, evidence: 'bank: 2 requests, 1 transfer' });
  });

  it('shows a duplicate event as one payout', () => {
    const rec = recording({ faults: [{ id: 'duplicate-event', at: 90, claim: 'CLM-1', label: 'dup' }] });
    expect(faultsAt(rec, 95)[0]).toMatchObject({ ok: true, evidence: 'inbox ignored it: 1 payout for the claim' });
  });
});
