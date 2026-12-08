import '@fontsource/ibm-plex-sans/latin-400.css';
import '@fontsource/ibm-plex-sans/latin-500.css';
import '@fontsource/ibm-plex-sans/latin-600.css';
import '@fontsource/ibm-plex-sans/latin-700.css';
import '@fontsource/ibm-plex-mono/latin-400.css';
import '@fontsource/ibm-plex-mono/latin-500.css';
import 'bpmn-js/dist/assets/diagram-js.css';
import 'bpmn-js/dist/assets/bpmn-js.css';
import './style.css';
import { Diagram } from './diagram';
import {
  type Clock, type Recording, countersAt, faultsAt, formatPln, makeClock, migrations, moments, payoutHistory, phaseAt, tokensAt,
} from './model';
import { CAPTIONS, PHASE_TITLES } from './story';

const $ = <T extends HTMLElement = HTMLElement>(id: string) => document.getElementById(id) as T;
const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

async function start(): Promise<void> {
  const rec: Recording = await (await fetch(`${import.meta.env.BASE_URL}recording.json`)).json();
  const clock = makeClock(moments(rec), 900, 200);
  const c7 = new Diagram($('c7'));
  const c8 = new Diagram($('c8'));
  await Promise.all([c7.load(rec.models.c7Payment), c8.load(rec.models.c8Payment)]);
  const names = new Map([...c7.names, ...c8.names]);
  new Player(rec, clock, c7, c8, names).init();
  $('player').setAttribute('aria-busy', 'false');
}

class Player {
  private story = 0;           // position in story time (ms)
  private playing = false;
  private speed = 1;
  private last = 0;
  private selected: string | null = null;
  private flown = new Set<string>();
  private readonly flights;
  private readonly cutover;

  constructor(private rec: Recording, private clock: Clock, private c7: Diagram, private c8: Diagram,
              private names: Map<string, string>) {
    this.flights = migrations(rec);
    this.cutover = rec.phases.find((p) => p.id === 'cutover');
  }

  init(): void {
    this.renderPhases();
    this.renderPayoutButtons();
    $('recorded').textContent = new Date(this.rec.meta.recordedAt).toLocaleDateString('en-GB', { day: 'numeric', month: 'long', year: 'numeric' });
    $('v7').textContent = this.rec.meta.camunda7;
    $('v8').textContent = this.rec.meta.camunda8;
    $('vm').textContent = this.rec.meta.dataMigrator;
    $('play').addEventListener('click', () => this.toggle());
    $('next').addEventListener('click', () => this.nextPhase());
    $<HTMLSelectElement>('speed').addEventListener('change', (e) => { this.speed = Number((e.target as HTMLSelectElement).value); });
    const scrub = $<HTMLInputElement>('scrub');
    scrub.addEventListener('input', () => { this.seek((Number(scrub.value) / 1000) * this.clock.duration, true); });
    document.addEventListener('keydown', (e) => {
      if ((e.target as HTMLElement).closest('input, select, textarea')) return;
      if (e.key === ' ') { e.preventDefault(); this.toggle(); }
      if (e.key === 'ArrowRight') this.nextPhase();
    });
    window.addEventListener('resize', () => { this.c7.fit(); this.c8.fit(); });
    this.seek(0, true);
    // on a phone the diagrams are below the fold: wait for the play button instead of running out of sight
    if (!reducedMotion && !window.matchMedia('(max-width: 720px)').matches) this.toggle();
  }

  private toggle(): void {
    if (!this.playing && this.story >= this.clock.duration) this.seek(0, true);
    this.playing = !this.playing;
    $('play').textContent = this.playing ? '❚❚' : '▶';
    $('play').setAttribute('aria-label', this.playing ? 'Pause' : 'Play');
    if (this.playing) { this.last = performance.now(); requestAnimationFrame((t) => this.frame(t)); }
  }

  private frame(now: number): void {
    if (!this.playing) return;
    const dt = Math.min(now - this.last, 100);
    this.last = now;
    // hold for a moment at the start of each phase, so its caption can be read
    const before = this.story;
    this.seek(Math.min(this.clock.duration, this.story + dt * this.speed), false);
    const crossed = this.rec.phases.find((p) => { const s = this.clock.toStory(p.start); return s > before && s <= this.story; });
    if (crossed && crossed.id !== this.rec.phases[0].id) this.pause(2600 / this.speed);
    if (this.story >= this.clock.duration) { this.toggle(); return; }
    requestAnimationFrame((t) => this.frame(t));
  }

  private pause(ms: number): void {
    this.playing = false;
    setTimeout(() => { if ($('play').textContent === '❚❚') { this.playing = true; this.last = performance.now(); requestAnimationFrame((t) => this.frame(t)); } }, ms);
  }

  private nextPhase(): void {
    const t = this.clock.toReal(this.story);
    const next = this.rec.phases.find((p) => p.start > t + 50);
    this.seek(next ? this.clock.toStory(next.start) + 1 : this.clock.duration, true);
  }

  private seek(story: number, jump: boolean): void {
    this.story = Math.max(0, Math.min(story, this.clock.duration));
    if (jump) this.flown = new Set(this.flights.filter((f) => f.at <= this.clock.toReal(this.story)).map((f) => f.c8));
    this.render(jump);
  }

  // ---- rendering --------------------------------------------------------------------------------------------

  private render(jump: boolean): void {
    const t = this.clock.toReal(this.story);
    const tokens = tokensAt(this.rec, t);
    const afterCutover = this.cutover && t >= this.cutover.start;
    const migrated = this.cutover && t >= this.cutover.end - 1;
    // once the payouts moved, their old Camunda 7 rows are history: show the engine empty and stopped
    this.c7.show(migrated ? undefined : tokens.get('c7:payment'));
    this.c8.show(tokens.get('c8:payment'));
    this.engineState(t, Boolean(afterCutover));
    const c = countersAt(this.rec, t);
    $('double').textContent = String(c.doublePayouts);
    $('guard').classList.toggle('guard--bad', c.doublePayouts > 0);
    this.counters(c);
    this.faults(t);
    this.feed(t);
    this.ledger(t);
    this.caption(t);
    this.payoutStates(t);
    if (this.selected) this.history(this.selected, t);
    if (!jump && !reducedMotion) this.fly(t);
    const scrub = $<HTMLInputElement>('scrub');
    scrub.value = String(Math.round((this.story / (this.clock.duration || 1)) * 1000));
    scrub.setAttribute('aria-valuetext', `${PHASE_TITLES[phaseAt(this.rec, t)?.id ?? 'before'] ?? ''}`);
    $('clock').textContent = fmtTime(this.story);
  }

  private engineState(t: number, afterCutover: boolean): void {
    const c7 = $('c7-state'), c8 = $('c8-state');
    const c8Started = this.rec.instances.some((i) => i.engine === 'c8' && i.process === 'payment' && i.start != null && i.start <= t);
    c7.textContent = afterCutover ? 'stopped' : 'running';
    c7.className = `engine__state${afterCutover ? ' engine__state--off' : ' engine__state--on'}`;
    c8.textContent = c8Started ? 'running' : afterCutover ? 'starting' : 'not deployed';
    c8.className = `engine__state${c8Started ? ' engine__state--on' : ' engine__state--off'}`;
    $('c7').closest('.engine')!.classList.toggle('engine--off', afterCutover);
    $('c8').closest('.engine')!.classList.toggle('engine--off', !c8Started && !afterCutover);
  }

  private counters(c: ReturnType<typeof countersAt>): void {
    const rows: [string, number, string?][] = [
      ['Waiting in Camunda 7', c.waitingC7], ['Waiting in Camunda 8', c.waitingC8],
      ['Moved by the migrator', c.migrated], ['Paid by Camunda 7', c.paidC7], ['Paid by Camunda 8', c.paidC8],
      ['Bookings · reversals', c.bookings, `${c.bookings} · ${c.reversals}`],
    ];
    if (this.rec.bank?.length) rows.push(['Bank requests · transfers (C8)', c.bankRequests, `${c.bankRequests} · ${c.transfers}`]);
    if (this.rec.faults?.length) rows.push(['Duplicate events ignored', c.duplicatesIgnored]);
    $('counters').innerHTML = rows.map(([k, v, text]) => `<div><dt>${k}</dt><dd>${text ?? v}</dd></div>`).join('');
  }

  private faults(t: number): void {
    const list = faultsAt(this.rec, t);
    const el = $('faults');
    el.hidden = list.length === 0;
    el.innerHTML = list.map((f) => `<li class="${f.ok ? 'is-ok' : 'is-bad'}"><span>${esc(f.label)}</span>`
      + `<span class="feed__meta">${f.ok ? '✓' : '✗'} ${esc(f.evidence)}</span></li>`).join('');
  }

  private feed(t: number): void {
    const items = this.rec.kafka.filter((k) => k.at <= t).slice(-5).reverse();
    $('feed').innerHTML = items.map((k) => `<li class="${k.topic === 'payments.events' ? 'is-pay' : ''}"><span class="feed__type">${esc(k.type ?? '?')}</span>`
      + `<span class="feed__meta">${esc(k.topic)} · ${esc(k.key)}</span></li>`).join('') || '<li class="muted">nothing yet</li>';
  }

  private ledger(t: number): void {
    const rows = this.rec.ledger.filter((l) => l.at != null && l.at <= t).slice(-5).reverse();
    $('ledger').innerHTML = rows.map((l) => `<li class="${l.kind === 'REVERSAL' ? 'is-rev' : ''}"><span>${esc(l.kind)} ${formatPln(l.amountMinor)}</span>`
      + `<span class="feed__meta">${esc(l.claim)}${l.attempt ? ` · attempt ${l.attempt}` : ''} · ${l.jobKey ? 'Camunda 8' : 'Camunda 7'}</span></li>`).join('') || '<li class="muted">no bookings yet</li>';
  }

  private caption(t: number): void {
    const p = phaseAt(this.rec, t);
    const id = p?.id ?? 'before';
    $('caption-title').textContent = PHASE_TITLES[id] ?? id;
    $('caption-text').textContent = CAPTIONS[id] ?? '';
    for (const li of $('phases').querySelectorAll('li')) li.classList.toggle('is-current', li.dataset.phase === id);
  }

  private renderPhases(): void {
    $('phases').innerHTML = this.rec.phases.map((p, i) => `<li data-phase="${p.id}"><button type="button" data-seek="${p.id}">`
      + `<span class="phases__n">${i + 1}</span>${esc(PHASE_TITLES[p.id] ?? p.id)}</button></li>`).join('');
    $('phases').addEventListener('click', (e) => {
      const id = (e.target as HTMLElement).closest<HTMLElement>('[data-seek]')?.dataset.seek;
      const p = this.rec.phases.find((x) => x.id === id);
      if (p) this.seek(this.clock.toStory(p.start) + 1, true);
    });
    const total = this.clock.duration || 1;
    $('scrub-phases').innerHTML = this.rec.phases.map((p) => {
      const a = this.clock.toStory(p.start) / total * 100, b = this.clock.toStory(p.end) / total * 100;
      return `<span class="seg seg--${p.id}" style="left:${a}%;width:${Math.max(b - a, 0.5)}%"></span>`;
    }).join('');
  }

  // ---- payouts and their history ------------------------------------------------------------------------------

  private payoutClaims(): string[] {
    const claims = new Set(this.rec.instances.filter((i) => i.process === 'payment' && i.claim).map((i) => i.claim!));
    return [...claims].sort((a, b) => this.firstStart(a) - this.firstStart(b));
  }

  private firstStart(claim: string): number {
    return Math.min(...this.rec.instances.filter((i) => i.claim === claim && i.process === 'payment').map((i) => i.start ?? Infinity));
  }

  private renderPayoutButtons(): void {
    $('payouts').innerHTML = this.payoutClaims().map((c) => `<button type="button" class="payout" data-claim="${esc(c)}">`
      + `<span class="payout__claim">${esc(c)}</span><span class="payout__state" data-state></span></button>`).join('');
    $('payouts').addEventListener('click', (e) => {
      const claim = (e.target as HTMLElement).closest<HTMLElement>('[data-claim]')?.dataset.claim;
      if (!claim) return;
      this.selected = this.selected === claim ? null : claim;
      for (const b of $('payouts').querySelectorAll<HTMLElement>('[data-claim]')) b.setAttribute('aria-pressed', String(b.dataset.claim === this.selected));
      $('history').hidden = !this.selected;
      if (this.selected) this.history(this.selected, this.clock.toReal(this.story));
    });
  }

  private payoutStates(t: number): void {
    for (const b of $('payouts').querySelectorAll<HTMLElement>('[data-claim]')) {
      const claim = b.dataset.claim!;
      const insts = this.rec.instances.filter((i) => i.claim === claim && i.process === 'payment' && i.start != null && i.start <= t);
      const c8 = insts.find((i) => i.engine === 'c8');
      const holder = c8 ?? insts.find((i) => i.engine === 'c7');
      let state = 'not yet', cls = '';
      if (holder) {
        const done = this.rec.steps.some((s) => s.instance === holder.id && s.element === 'payout-done' && s.start != null && s.start <= t);
        const waitingAt = this.rec.steps.filter((s) => s.instance === holder.id && s.start != null && s.start <= t && (s.end == null || s.end > t)
          && (s.type ?? '').toLowerCase().includes('task')).map((s) => this.names.get(s.element) ?? s.element)[0];
        const engine = holder.engine === 'c8' ? 'Camunda 8' : 'Camunda 7';
        state = done ? `paid · ${engine}` : waitingAt ? `${waitingAt} · ${engine}` : `running · ${engine}`;
        cls = done ? 'is-paid' : holder.engine;
      }
      const el = b.querySelector<HTMLElement>('[data-state]')!;
      if (el.textContent !== state) el.textContent = state;
      b.className = `payout ${cls}`;
    }
  }

  private history(claim: string, t: number): void {
    const lines = payoutHistory(this.rec, claim, this.names);
    $('history').innerHTML = `<h4>${esc(claim)}</h4><ol>${lines.map((l) => `<li class="h h--${l.engine}${l.at > t ? ' is-future' : ''}">`
      + `<span class="h__who">${WHO[l.engine]}</span><span>${esc(l.text)}</span></li>`).join('')}</ol>`;
  }

  // ---- the migration: each waiting payout flies from its Camunda 7 task to the same task in Camunda 8 ---------

  private fly(t: number): void {
    for (const f of this.flights) {
      if (f.at > t || this.flown.has(f.c8)) continue;
      this.flown.add(f.c8);
      const from = this.c7.centre(f.from), to = this.c8.centre(f.to);
      if (!from || !to) continue;
      const dot = document.createElement('span');
      dot.className = 'flight';
      dot.style.left = `${from.x}px`;
      dot.style.top = `${from.y}px`;
      $('flights').appendChild(dot);
      dot.animate([{ transform: 'translate(-50%, -50%) scale(1)', offset: 0 },
        { transform: `translate(calc(${to.x - from.x}px - 50%), calc(${to.y - from.y - 60}px - 50%)) scale(1.3)`, offset: 0.5 },
        { transform: `translate(calc(${to.x - from.x}px - 50%), calc(${to.y - from.y}px - 50%)) scale(1)`, offset: 1 }],
      { duration: 1100, easing: 'cubic-bezier(.4,0,.2,1)' }).finished.then(() => dot.remove());
    }
  }
}

const WHO: Record<string, string> = { c7: 'Camunda 7', c8: 'Camunda 8', kafka: 'Kafka', ledger: 'Ledger', bank: 'Bank', migrator: 'Migrator' };

function esc(text: string): string {
  return text.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]!));
}

function fmtTime(ms: number): string {
  const s = Math.floor(ms / 1000);
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

start().catch((e) => {
  $('caption-title').textContent = 'The recording could not be loaded';
  $('caption-text').textContent = String(e);
});
