// One BPMN diagram (bpmn-js viewer) with a live token count on every element that holds a token.
import NavigatedViewer from 'bpmn-js/lib/NavigatedViewer';

interface Overlays { add(id: string, o: { position: Record<string, number>; html: HTMLElement }): string; remove(id: string): void }
interface Canvas { zoom(v: string | number, c?: unknown): number; addMarker(id: string, m: string): void; removeMarker(id: string, m: string): void; getGraphics(id: string): SVGElement | undefined; resized(): void }
interface Registry { getAll(): { id: string; type: string; businessObject: { name?: string } }[] }

export class Diagram {
  private viewer: NavigatedViewer;
  private badges = new Map<string, HTMLElement>();
  private active = new Set<string>();
  readonly names = new Map<string, string>();

  constructor(private host: HTMLElement) {
    this.viewer = new NavigatedViewer({ container: host });
  }

  async load(xml: string): Promise<void> {
    await this.viewer.importXML(xml);
    for (const el of this.registry().getAll()) {
      if (el.businessObject?.name && !el.type.endsWith('Flow') && el.type !== 'label') this.names.set(el.id, el.businessObject.name);
    }
    this.fit();
  }

  fit(): void {
    this.canvas().resized();
    this.canvas().zoom('fit-viewport', 'auto');
  }

  /** counts: element id → tokens there now */
  show(counts: Map<string, number> | undefined): void {
    const now = counts ?? new Map<string, number>();
    for (const [id, n] of now) {
      if (!this.names.has(id) && !this.registry().getAll().some((e) => e.id === id)) continue;
      let badge = this.badges.get(id);
      if (!badge) {
        badge = document.createElement('span');
        badge.className = 'token';
        this.overlays().add(id, { position: { top: -12, right: 12 }, html: badge });
        this.badges.set(id, badge);
      }
      if (badge.textContent !== String(n)) {
        badge.textContent = String(n);
        badge.classList.remove('token--pulse');
        void badge.offsetWidth;
        badge.classList.add('token--pulse');
      }
      badge.hidden = false;
      if (!this.active.has(id)) { this.canvas().addMarker(id, 'is-active'); this.active.add(id); }
    }
    for (const [id, badge] of this.badges) {
      if (!now.has(id)) badge.hidden = true;
    }
    for (const id of [...this.active]) {
      if (!now.has(id)) { this.canvas().removeMarker(id, 'is-active'); this.active.delete(id); }
    }
  }

  /** Screen position of an element's centre, for the migration flight between two diagrams. */
  centre(id: string): { x: number; y: number } | null {
    const gfx = this.canvas().getGraphics(id);
    if (!gfx) return null;
    const r = gfx.getBoundingClientRect();
    return { x: r.left + r.width / 2, y: r.top + r.height / 2 };
  }

  get element(): HTMLElement { return this.host; }

  private canvas(): Canvas { return this.viewer.get('canvas') as Canvas; }
  private overlays(): Overlays { return this.viewer.get('overlays') as Overlays; }
  private registry(): Registry { return this.viewer.get('elementRegistry') as Registry; }
}
