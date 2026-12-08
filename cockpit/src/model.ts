// The recording (cockpit/recorder/record.py) and what the player derives from it: pure functions, no DOM.

export type Engine = 'c7' | 'c8';

export interface Phase { id: string; start: number; end: number }
export interface Instance {
  id: string; engine: Engine; process: string; claim: string | null;
  start: number | null; end: number | null; state?: string; legacyId?: string | null;
}
export interface Step { instance: string; element: string; type?: string; start: number | null; end: number | null }
export interface KafkaRecord { topic: string; at: number; key: string; type: string | null; eventId?: string | null; payload?: Record<string, unknown> }
export interface LedgerRow { claim: string; paymentId: string; attempt: number | null; kind: 'BOOKING' | 'REVERSAL'; amountMinor: number; jobKey: number | null; at: number | null }
export interface BankRequest { at: number; reference: string; account: string; amountMinor: number; outcome: string; transferId?: string | null }

export interface Recording {
  meta: { recordedAt: string; start: number; end: number; camunda7: string; camunda8: string; dataMigrator: string };
  phases: Phase[];
  claims: Record<string, string>;
  instances: Instance[];
  steps: Step[];
  kafka: KafkaRecord[];
  ledger: LedgerRow[];
  bank?: BankRequest[];
  faults?: { id: string; at: number; claim: string; label: string }[];
  models: { c7Payment: string; c8Payment: string; claim: string };
}

// ---- the story clock: real time with long idle gaps shortened -------------------------------------------------

export interface Clock {
  duration: number;
  toStory(real: number): number;
  toReal(story: number): number;
}

/**
 * A recording has long quiet stretches (an image starting, the migrator downloading). The story keeps the order
 * and the short rhythm of what happened, but no gap between two moments lasts longer than `maxGap` ms. Bursts a few
 * milliseconds apart are spread to at least `minGap` ms, so a token can be seen moving from one step to the next.
 */
export function makeClock(moments: number[], maxGap = 900, minGap = 0): Clock {
  const real = [...new Set(moments.filter((m) => Number.isFinite(m)))].sort((a, b) => a - b);
  if (real.length === 0) return { duration: 0, toStory: () => 0, toReal: () => 0 };
  const story = [0];
  for (let i = 1; i < real.length; i++) story.push(story[i - 1] + Math.min(Math.max(real[i] - real[i - 1], minGap), maxGap));
  const find = (xs: number[], x: number) => {
    let lo = 0, hi = xs.length - 1;
    while (lo < hi) { const mid = (lo + hi + 1) >> 1; if (xs[mid] <= x) lo = mid; else hi = mid - 1; }
    return lo;
  };
  const map = (from: number[], to: number[], x: number) => {
    if (x <= from[0]) return to[0];
    if (x >= from[from.length - 1]) return to[to.length - 1];
    const i = find(from, x);
    const span = from[i + 1] - from[i];
    return span === 0 ? to[i] : to[i] + ((x - from[i]) / span) * (to[i + 1] - to[i]);
  };
  return {
    duration: story[story.length - 1],
    toStory: (r) => map(real, story, r),
    toReal: (s) => map(story, real, s),
  };
}

export function moments(rec: Recording): number[] {
  const out: number[] = [];
  for (const p of rec.phases) out.push(p.start, p.end);
  for (const s of rec.steps) { if (s.start) out.push(s.start); if (s.end) out.push(s.end); }
  for (const k of rec.kafka) out.push(k.at);
  for (const l of rec.ledger) if (l.at) out.push(l.at);
  for (const b of rec.bank ?? []) out.push(b.at);
  return out;
}

// ---- state at a moment ---------------------------------------------------------------------------------------

/** Where the tokens are: diagram ("c7:payment", "c8:payment", "c8:claim-handling") → element → count. */
export function tokensAt(rec: Recording, t: number): Map<string, Map<string, number>> {
  const byId = new Map(rec.instances.map((i) => [i.id, i]));
  const out = new Map<string, Map<string, number>>();
  for (const s of rec.steps) {
    if (s.start == null || s.start > t || (s.end != null && s.end <= t)) continue;
    const inst = byId.get(s.instance);
    if (!inst) continue;
    const key = `${inst.engine}:${inst.process}`;
    const counts = out.get(key) ?? new Map<string, number>();
    counts.set(s.element, (counts.get(s.element) ?? 0) + 1);
    out.set(key, counts);
  }
  return out;
}

export interface Counters {
  waitingC7: number; waitingC8: number; paidC7: number; paidC8: number; migrated: number;
  bookings: number; reversals: number; doublePayouts: number; transfers: number; bankRequests: number;
  duplicatesIgnored: number;
}

const running = (i: Instance, t: number) => i.start != null && i.start <= t && (i.end == null || i.end > t);

/** A payout finished by an engine: its instance reached "Payout done" there. */
function paidBy(rec: Recording, engine: Engine, t: number): number {
  const ids = new Set(rec.instances.filter((i) => i.engine === engine && i.process === 'payment').map((i) => i.id));
  return rec.steps.filter((s) => ids.has(s.instance) && s.element === 'payout-done' && s.start != null && s.start <= t).length;
}

/**
 * Double payouts: money that left more than once for one claim. From the ledger (net bookings per claim above
 * one payout) and from the bank (more than one transfer for one claim).
 */
export function doublePayouts(rec: Recording, t: number): number {
  const net = new Map<string, number>();
  const largest = new Map<string, number>();
  for (const l of rec.ledger) {
    if (l.at == null || l.at > t) continue;
    net.set(l.claim, (net.get(l.claim) ?? 0) + l.amountMinor);
    if (l.kind === 'BOOKING') largest.set(l.claim, Math.max(largest.get(l.claim) ?? 0, l.amountMinor));
  }
  const ledgerDoubles = [...net].filter(([claim, sum]) => sum > (largest.get(claim) ?? 0)).map(([claim]) => claim);
  const transfersPerClaim = new Map<string, Set<string>>();
  for (const b of rec.bank ?? []) {
    if (b.at > t || b.outcome !== 'TRANSFERRED' || !b.transferId) continue;
    const claim = claimOfReference(rec, b.reference);
    const set = transfersPerClaim.get(claim) ?? new Set<string>();
    set.add(b.transferId);
    transfersPerClaim.set(claim, set);
  }
  const bankDoubles = [...transfersPerClaim].filter(([, ids]) => ids.size > 1).map(([claim]) => claim);
  return new Set([...ledgerDoubles, ...bankDoubles]).size;
}

function claimOfReference(rec: Recording, reference: string): string {
  const paymentId = reference.replace(/-\d+$/, '');
  return rec.ledger.find((l) => l.paymentId === paymentId)?.claim ?? paymentId;
}

export function countersAt(rec: Recording, t: number): Counters {
  const payments = rec.instances.filter((i) => i.process === 'payment');
  const migratedIds = new Set(payments.filter((i) => i.engine === 'c8' && i.legacyId).map((i) => i.id));
  // a migrated Camunda 7 instance stays "active" in its old tables forever: count it as waiting only until its copy exists
  const migratedLegacy = new Map(payments.filter((i) => i.engine === 'c8' && i.legacyId).map((i) => [`c7:${i.legacyId}`, i]));
  const waitingC7 = payments.filter((i) => i.engine === 'c7' && running(i, t) && !(migratedLegacy.get(i.id)?.start != null && migratedLegacy.get(i.id)!.start! <= t)).length;
  const bank = (rec.bank ?? []).filter((b) => b.at <= t);
  return {
    waitingC7,
    waitingC8: payments.filter((i) => i.engine === 'c8' && running(i, t)).length,
    paidC7: paidBy(rec, 'c7', t),
    paidC8: paidBy(rec, 'c8', t),
    migrated: payments.filter((i) => migratedIds.has(i.id) && i.start != null && i.start <= t).length,
    bookings: rec.ledger.filter((l) => l.kind === 'BOOKING' && l.at != null && l.at <= t).length,
    reversals: rec.ledger.filter((l) => l.kind === 'REVERSAL' && l.at != null && l.at <= t).length,
    doublePayouts: doublePayouts(rec, t),
    transfers: new Set(bank.filter((b) => b.outcome === 'TRANSFERRED' && b.transferId).map((b) => b.transferId)).size,
    bankRequests: bank.length,
    duplicatesIgnored: (rec.faults ?? []).filter((f) => f.id === 'duplicate-event' && f.at <= t).length,
  };
}

/** The Camunda 7 element a migrated payout was waiting at, and the Camunda 8 one it continued at. */
export interface Migration { claim: string; from: string; to: string; at: number; c7: string; c8: string }

export function migrations(rec: Recording): Migration[] {
  const out: Migration[] = [];
  for (const c8 of rec.instances) {
    if (c8.engine !== 'c8' || c8.process !== 'payment' || !c8.legacyId || c8.start == null) continue;
    const c7id = `c7:${c8.legacyId}`;
    const waiting = rec.steps.filter((s) => s.instance === c7id && s.end == null && s.type?.toLowerCase().includes('task'));
    const firstC8 = rec.steps.filter((s) => s.instance === c8.id && s.type?.toLowerCase().includes('task'))
      .sort((a, b) => (a.start ?? 0) - (b.start ?? 0))[0];
    out.push({ claim: c8.claim ?? '', from: waiting[0]?.element ?? firstC8?.element ?? '', to: firstC8?.element ?? '',
      at: c8.start, c7: c7id, c8: c8.id });
  }
  return out.sort((a, b) => a.at - b.at);
}

export function phaseAt(rec: Recording, t: number): Phase | undefined {
  let current: Phase | undefined;
  for (const p of rec.phases) if (p.start <= t) current = p;
  return current;
}

/** Everything that happened to one claim's payout, in order, across both engines. */
export interface HistoryLine { at: number; engine: Engine | 'kafka' | 'ledger' | 'bank' | 'migrator'; text: string }

export function payoutHistory(rec: Recording, claim: string, names: Map<string, string>): HistoryLine[] {
  const lines: HistoryLine[] = [];
  const instances = rec.instances.filter((i) => i.claim === claim && i.process === 'payment');
  for (const inst of instances) {
    for (const s of rec.steps.filter((x) => x.instance === inst.id && x.start != null)) {
      const name = names.get(s.element);
      if (!name) continue;
      lines.push({ at: s.start!, engine: inst.engine, text: name });
    }
    if (inst.engine === 'c8' && inst.legacyId && inst.start) lines.push({ at: inst.start, engine: 'migrator', text: `moved from Camunda 7 (instance ${inst.legacyId.slice(0, 8)}…)` });
  }
  for (const l of rec.ledger.filter((x) => x.claim === claim && x.at != null)) {
    lines.push({ at: l.at!, engine: 'ledger', text: `${l.kind} ${formatPln(l.amountMinor)}${l.attempt ? ` · attempt ${l.attempt}` : ''}${l.jobKey ? ' · Camunda 8 job' : ' · Camunda 7'}` });
  }
  for (const k of rec.kafka.filter((x) => x.key === claim && x.topic === 'payments.events')) {
    lines.push({ at: k.at, engine: 'kafka', text: `${k.type} on payments.events` });
  }
  return lines.sort((a, b) => a.at - b.at);
}

export function formatPln(minor: number): string {
  const sign = minor < 0 ? '−' : '';
  return `${sign}${(Math.abs(minor) / 100).toLocaleString('en-GB', { minimumFractionDigits: 0, maximumFractionDigits: 2 })} PLN`;
}

/** A fault injected on purpose, and what shows it did no harm. */
export interface FaultEvidence { id: string; label: string; evidence: string; ok: boolean }

export function faultsAt(rec: Recording, t: number): FaultEvidence[] {
  return (rec.faults ?? []).filter((f) => f.at <= t).map((f) => {
    if (f.id === 'worker-crash') {
      const payment = rec.ledger.find((l) => l.claim === f.claim)?.paymentId ?? f.claim.replace(/^CLM-/, 'PAY-');
      const requests = (rec.bank ?? []).filter((b) => b.at <= t && b.reference.startsWith(`${payment}-`));
      const transfers = new Set(requests.filter((b) => b.transferId && b.outcome !== 'REJECTED').map((b) => b.transferId)).size;
      return { id: f.id, label: f.label, ok: transfers <= 1,
        evidence: `bank: ${requests.length} request${requests.length === 1 ? '' : 's'}, ${transfers} transfer${transfers === 1 ? '' : 's'}` };
    }
    const payouts = rec.instances.filter((i) => i.claim === f.claim && i.process === 'payment' && i.engine === 'c8' && i.start != null && i.start <= t).length;
    return { id: f.id, label: f.label, ok: payouts <= 1, evidence: `inbox ignored it: ${payouts} payout${payouts === 1 ? '' : 's'} for the claim` };
  });
}
