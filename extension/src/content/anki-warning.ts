import { tr } from '../language';
import { host } from './vocabulary';
import type { MenuItem } from './menu';

/** Only the native host can tell when the local Anki process is absent. */
export class AnkiWarning {
  private timer = 0;
  private generation = 0;
  private state = 'ready';
  private opening = false;
  private failed = false;
  private first = true;

  constructor(private changed: () => void, private recovered: () => void, private missingDeck?: () => void) {}

  start() {
    this.stop();
    window.addEventListener('focus', this.focus);
    window.addEventListener('blur', this.pause);
    document.addEventListener('visibilitychange', this.visibility);
    void this.check();
  }

  stop() {
    this.generation++;
    this.pause();
    window.removeEventListener('focus', this.focus);
    window.removeEventListener('blur', this.pause);
    document.removeEventListener('visibilitychange', this.visibility);
    this.state = 'ready';
    this.first = true;
    this.failed = this.opening = false;
    this.changed();
  }

  private pause = () => clearTimeout(this.timer);
  private focus = () => void this.check();
  private visibility = () => document.hidden ? this.pause() : this.focus();

  private async check() {
    this.pause();
    if (this.opening) return;
    const mine = ++this.generation;
    const reply = await host({ type: 'ankiStatus' }).catch(() => null);
    if (mine !== this.generation) return;
    const state = reply?.disabled ? 'ready' : reply?.state ?? 'unreachable';
    const recovered = state === 'ready' && this.state !== state;
    const first = this.first;
    this.first = false;
    if (first || state !== this.state) {
      this.state = state;
      this.failed = false;
      this.changed();
    }
    if (recovered) this.recovered();
    else if (!first && state === 'ready' && reply?.needsDeck) this.missingDeck?.();
    if (!document.hidden && document.hasFocus()) {
      this.timer = window.setTimeout(this.focus, state === 'ready' ? 30000 : 5000);
    }
  }

  private async open() {
    if (this.opening) return;
    this.pause();
    const mine = ++this.generation;
    this.opening = true;
    this.changed();
    const reply = await host({ type: 'openAnki' }).catch(() => null);
    if (reply?.state === 'opening') await new Promise((resolve) => setTimeout(resolve, 1500));
    if (mine !== this.generation) return;
    this.failed = !reply || reply.state === 'notFound';
    this.opening = false;
    this.changed();
    void this.check();
  }

  get checking() { return this.first; }

  get items(): Extract<MenuItem, { kind: 'warning' }>[] {
    if (this.state === 'ready') return [];
    const closed = this.state === 'closed';
    return [{
      kind: 'warning',
      title: closed ? tr("Anki isn't running") : tr("AnkiConnect isn't responding"),
      action: !closed ? tr('Retry') : this.opening ? tr('Opening…') : this.failed ? tr('Try again') : tr('Open Anki'),
      run: () => closed ? this.open() : this.check(),
    }];
  }
}
