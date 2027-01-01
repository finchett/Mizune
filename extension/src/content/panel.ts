// The app's study panel (PlayerScreen.kt's StudyPanel), a card down the right of the window (or of
// the site's player, where that's a box in its page) beside the site's video: the way back and the track menu along the top, the line big enough to read and
// tap, the dictionary for the word picked in it (each line comes with one picked already), and the
// line buttons and the stop at a line's end at the bottom. Its left edge drags to make it wider.
import { tr } from '../language';
import { paintWords } from './vocabulary';
import { Entry } from '../shared';
import { addHints, cap, ICONS, LineStop, STOP_HINTS } from './controls';
import { LookupMessages, renderLookup, Shown } from './lookup-view';
import { ease, EASE, MOTION } from './motion';
import { h } from '../dom';
import { origin } from './origin';
import { LayoutSwitch } from './simple-view';
import { Transcript, TranscriptEvents } from './transcript';

export interface PanelEvents extends TranscriptEvents {
  /** A character of the line was clicked. */
  point(index: number): void;
  select(start: number, end: number): void;
  /** The line is held, to peek at its translation, or let go. */
  hold(on: boolean): void;
  previousLine(): void;
  replayLine(): void;
  nextLine(): void;
  toggleStop(): void;
  add(entry: Entry): void;
  remove(entry: Entry): void;
  /** Simple lookup's switch: to the full lookup, or back. */
  toggleSimple(): void;
  /** Its edge was dragged and let go: how much of the window it takes now. */
  resized(fraction: number): void;
}

export interface PanelLine {
  /** The line's text, or null before the first. */
  text: string | null;
  /** What to say in its place: no subtitles yet, say. */
  status: string | null;
  /** Playing now, rather than the last one, which shows fainter. */
  active: boolean;
  highlight: [number, number] | null;
  peeking: boolean;
  /** The line in the peek language, or what to say while peeking without one. */
  translation: string | null;
  noTranslation: string;
  /** The app's subtitle size, which the line shrinks from to fit. */
  size: number;
}

export const DEFAULT_FRACTION = 0.36;
/** [n] to a hundredth of a pixel, so what's set stays the same while nothing's moved. */
const px = (n: number) => Math.round(n * 100) / 100;
/**
 * The app's cards (DesktopTheme.kt's Corners, off a Mac's window): the video and the panel each
 * stand this far in from the window's edge and from each other, with rounded corners.
 */
export const CARD_GAP = 6;
export const CARD_RADIUS = 12;
/** Between simple lookup and the full one: how long the lookup takes to grow out of the card, or back in. */
const GROW_MS = 420;
/** Of growing out of the card, the part over which its frame covers the card, and the lookup's yet to fade in. */
const GROW_COVERED = 0.2;
const MIN_FRACTION = 0.2;
const MAX_FRACTION = 0.6;
/** As Compose's long press. */
const HOLD_MS = 500;

const MESSAGES: LookupMessages = {
  noDictionaries: 'No dictionaries yet. Import a Yomitan dictionary in Mizune, under Settings › Dictionaries.',
  noLocalDictionaries: 'No dictionaries yet. Add one in the extension’s options.',
  nothingFound: 'Nothing to look up here. Click or drag across a word to try another spot.',
};

export const clampFraction = (f: number) => Math.min(MAX_FRACTION, Math.max(MIN_FRACTION, Number.isFinite(f) ? f : DEFAULT_FRACTION));

export class Panel {
  readonly element = h('div', 'panel');
  private grip = h('div', 'grip');
  private offset = h('span', 'offset');
  /** Simple lookup's transcript, and the full lookup, which grows out of its card. */
  readonly transcript: Transcript;
  private body = h('div', 'body');
  private full = h('div', 'full');
  private fullIn = h('div', 'full-in');
  private layoutSwitch: LayoutSwitch;
  private current = h('div', 'current');
  private stack = h('div', 'lines');
  private ja = h('div', 'ja');
  private en = h('div', 'en');
  private status = h('div', 'status');
  private dict = h('div', 'dict');
  private previous = h('button', 'icon');
  private replay = h('button', 'icon');
  private next = h('button', 'icon');
  private stop = h('button', 'icon stop');
  private hint = h('div', 'hint');
  private fraction = DEFAULT_FRACTION;
  private chars: HTMLElement[] = [];
  private text: string | null = null;
  private fitted = '';
  private anchor = -1;
  private dragged = false;
  private holding = false;
  private holdTimer = 0;

  constructor(private events: PanelEvents) {
    this.transcript = new Transcript(events);
    this.layoutSwitch = new LayoutSwitch(() => this.events.toggleSimple());
    this.stack.append(this.ja, this.en);
    this.current.append(this.stack, this.status);
    const footer = h('div', 'footer');
    this.previous.innerHTML = ICONS.lineSkip(false);
    this.replay.innerHTML = ICONS.replay();
    this.next.innerHTML = ICONS.lineSkip(true);
    this.stop.innerHTML = ICONS.lineStop();
    // then the subtitle offset, if it isn't nothing; and at the far end the switch to the full lookup
    const notes = h('div', 'notes');
    notes.append(this.offset);
    footer.append(this.previous, this.replay, this.next, this.stop, notes, this.layoutSwitch.element, this.hint);
    // a card inset from the window's edge, as the app's; the grip is the gap beside it
    const card = h('div', 'sheet');
    this.fullIn.append(this.current, h('div', 'divider'), this.dict);
    this.full.append(this.fullIn);
    this.body.append(this.transcript.element, this.full);
    card.append(this.body, h('div', 'divider'), footer);
    this.element.append(this.grip, card);
    // while a card's being made, the panel stays as it is: nothing in it moves the lines on
    this.stillCover.hidden = true;
    card.append(this.stillCover);
    for (const type of ['pointerdown', 'click', 'dblclick', 'contextmenu']) {
      this.stillCover.addEventListener(type, (e) => {
        e.preventDefault();
        e.stopPropagation();
      });
    }
    this.stillCover.addEventListener('wheel', (e) => {
      e.preventDefault();
      e.stopPropagation();
    }, { passive: false });
    this.element.hidden = true;
    addHints([this.previous, this.replay, this.next, this.stop, this.layoutSwitch.element], this.hint, footer);
    this.drawGrown(1);

    this.previous.addEventListener('click', () => this.events.previousLine());
    this.replay.addEventListener('click', () => this.events.replayLine());
    this.next.addEventListener('click', () => this.events.nextLine());
    this.stop.addEventListener('click', () => this.events.toggleStop());
    // the page's player doesn't hear what happens in here
    for (const type of ['pointerdown', 'mousedown', 'mouseup', 'click', 'dblclick', 'wheel', 'contextmenu']) {
      this.element.addEventListener(type, (e) => e.stopPropagation());
    }
    // nor do its buttons keep the focus, which Space would press again
    this.element.addEventListener('mousedown', (e) => {
      if ((e.target as HTMLElement).closest?.('button')) e.preventDefault();
    });
    this.lineEvents();
    this.gripEvents();
  }

  // ---- placement ----------------------------------------------------------------------------

  private open = false;
  /** How far out it is, 0 to 1, as it slides. */
  private out = 0;
  private slideFrom = 0;
  private slideStart = 0;

  /** Slides it out or away, as the app's (or at once, the first time and when Mizune stops). */
  show(on: boolean, slide = true) {
    if (on === this.open) return;
    this.open = on;
    this.slideFrom = this.out;
    this.slideStart = slide ? performance.now() : -Infinity;
    this.step();
  }

  get shown() {
    return this.open;
  }

  /** Moves it on with the slide; every frame. */
  step() {
    const t = Math.min(1, (performance.now() - this.slideStart) / MOTION.panel);
    const target = this.open ? 1 : 0;
    this.out = this.slideFrom + (target - this.slideFrom) * ease(t);
    this.element.hidden = this.out === 0;
    const away = ((1 - this.out) * 100).toFixed(2);
    this.element.style.transform = this.out === 1 ? '' : `translateX(${away}%)`;
    // in a player's box, what's slid past its edge isn't seen
    this.element.style.clipPath = this.stage && this.out < 1 ? `inset(0 ${away}% 0 0)` : '';
  }

  /**
   * The box it's down the right of: the site's player, where that's in its page (YouTube's), as
   * it is in the window now; null for the window's right.
   */
  private stage: DOMRect | null = null;

  setStage(stage: DOMRect | null) {
    const was = this.stage;
    if (!stage && !was) return;
    this.stage = stage;
    const s = this.element.style;
    if (!stage) {
      for (const prop of ['left', 'top', 'right', 'bottom', 'height']) s.removeProperty(prop);
      this.setFraction(this.fraction);
      return;
    }
    const o = origin();
    const width = Math.round(stage.width * this.fraction);
    s.left = `${px(stage.right - width - o.x)}px`;
    s.top = `${px(stage.top - o.y)}px`;
    s.height = `${px(stage.height)}px`;
    s.right = s.bottom = 'auto';
    s.width = `${width}px`;
  }

  /** How much of the window's width (or its box's) it takes, in pixels, as it slides; 0 while it's put away. */
  get width() {
    return Math.round(Math.round((this.stage?.width ?? innerWidth) * this.fraction) * this.out);
  }

  /** As the app's Rounded corners: a card on the gutter, or flat against the video with a hairline between. */
  setRounded(on: boolean) {
    this.element.classList.toggle('flat', !on);
  }

  setFraction(fraction: number) {
    this.fraction = clampFraction(fraction);
    if (this.stage) this.setStage(this.stage);
    else this.element.style.width = `${this.fraction * 100}vw`;
  }

  private gripEvents() {
    let dragging = false;
    this.grip.addEventListener('pointerdown', (e) => {
      dragging = true;
      this.grip.setPointerCapture(e.pointerId);
      this.element.classList.add('resizing');
    });
    this.grip.addEventListener('pointermove', (e) => {
      if (!dragging) return;
      const right = this.stage?.right ?? innerWidth, width = this.stage?.width ?? innerWidth;
      this.setFraction((right - e.clientX) / width);
    });
    const end = () => {
      if (!dragging) return;
      dragging = false;
      this.element.classList.remove('resizing');
      this.events.resized(this.fraction);
    };
    this.grip.addEventListener('pointerup', end);
    this.grip.addEventListener('pointercancel', end);
  }

  // ---- the footer ---------------------------------------------------------------------------

  setOffset(offset: number) {
    this.offset.textContent = offset ? `${offset > 0 ? '+' : '-'}${Math.abs(offset).toFixed(1)} s` : '';
  }

  setFooter(stop: LineStop, keys: Record<string, string[]>) {
    const lineKeys = (move: string, stopKey: string) => {
      const k = cap(keys[move]?.[0]), s = cap(keys[stopKey]?.[0]);
      const stopping = s ? tr("{0} to stop at its end", s) : undefined;
      return k && stopping ? tr("{0}, or {1}", k, stopping) : k ?? stopping ?? '';
    };
    this.previous.dataset.hint = tr('Previous line');
    this.previous.dataset.key = lineKeys('PreviousLineAsSet', 'PreviousLineStop');
    this.replay.dataset.hint = tr('Replay this line');
    this.replay.dataset.key = cap(keys.ReplayLine?.[0]) ?? '';
    this.next.dataset.hint = tr('Next line');
    this.next.dataset.key = lineKeys('NextLineAsSet', 'NextLineStop');
    const className = `icon stop ${stop}`;
    if (this.stop.className !== className) this.stop.className = className;
    this.stop.dataset.hint = tr(STOP_HINTS[stop]);
    this.stop.dataset.key = cap(keys.StopEveryLine?.[0]) ?? '';
  }

  // ---- the line -----------------------------------------------------------------------------

  setLine(line: PanelLine) {
    this.status.hidden = line.status == null && line.text != null;
    this.stack.hidden = !this.status.hidden;
    if (!this.status.hidden) {
      this.status.textContent = line.status ?? '…';
      this.text = null;
      return;
    }
    if (line.text !== this.text) {
      this.text = line.text;
      this.chars = [...line.text!].map((ch, i) => {
        if (ch === '\n') return h('br') as unknown as HTMLElement;
        const span = h('span', 'c', ch);
        span.dataset.i = String(i);
        return span;
      });
      this.ja.replaceChildren(...this.chars);
    }
    paintWords(line.text!, this.chars);
    const highlight = line.highlight;
    this.chars.forEach((c, i) => {
      const lit = !!highlight && i >= highlight[0] && i < highlight[1];
      c.classList.toggle('hl', lit);
      c.classList.toggle('first', lit && i === highlight![0]);
      c.classList.toggle('last', lit && i === highlight![1] - 1);
    });
    this.ja.classList.toggle('faint', !line.active);
    // both are laid out all the time, so the box fits the bigger and peeking only fades between them
    const english = line.translation ?? (line.peeking ? line.noTranslation : '');
    if (this.en.textContent !== english) this.en.textContent = english;
    this.en.dir = 'auto';
    this.en.classList.toggle('none', line.translation == null);
    this.stack.classList.toggle('peeking', line.peeking);
    this.fit(line.size);
  }

  /** The app's size, smaller until it fits in its share of the panel (as TextAutoSize). */
  private fit(size: number) {
    const key = `${this.text}|${this.en.textContent}|${size}|${this.element.clientWidth}|${this.element.clientHeight}`;
    if (key === this.fitted) return;
    this.fitted = key;
    const room = this.element.clientHeight * 0.4 - 24;
    for (let px = size; px >= 14; px--) {
      this.ja.style.fontSize = `${px}px`;
      if (this.stack.scrollHeight <= room) break;
    }
  }

  private charAt(e: PointerEvent): number {
    const root = this.element.getRootNode() as ShadowRoot;
    const target = root.elementFromPoint?.(e.clientX, e.clientY) as HTMLElement | null;
    const index = target?.dataset?.i ?? (e.target as HTMLElement)?.dataset?.i;
    return index == null ? -1 : Number(index);
  }

  /** As the app's TappableText: a click looks up, a drag picks a span, a hold peeks. */
  private lineEvents() {
    const box = this.current;
    box.addEventListener('pointerdown', (e) => {
      if (this.stack.hidden || e.button !== 0) return;
      this.anchor = this.charAt(e);
      this.dragged = false;
      box.setPointerCapture(e.pointerId);
      clearTimeout(this.holdTimer);
      this.holdTimer = window.setTimeout(() => {
        this.holding = true;
        this.events.hold(true);
      }, HOLD_MS);
    });
    box.addEventListener('pointermove', (e) => {
      if (this.anchor < 0 || this.holding) return;
      const index = this.charAt(e);
      if (index >= 0 && index !== this.anchor) {
        this.dragged = true;
        clearTimeout(this.holdTimer);
      }
      const [a, b] = [Math.min(this.anchor, index), Math.max(this.anchor, index)];
      this.chars.forEach((c, i) => c.classList.toggle('sel', this.dragged && index >= 0 && i >= a && i <= b));
    });
    const end = (e: PointerEvent, cancelled: boolean) => {
      clearTimeout(this.holdTimer);
      const from = this.anchor;
      this.anchor = -1;
      this.chars.forEach((c) => c.classList.remove('sel'));
      if (this.holding) {
        this.holding = false;
        this.events.hold(false);
        return;
      }
      if (cancelled || from < 0) return;
      const to = this.charAt(e);
      if (this.dragged && to >= 0 && to !== from) this.events.select(Math.min(from, to), Math.max(from, to) + 1);
      else this.events.point(from);
    };
    box.addEventListener('pointerup', (e) => end(e, false));
    box.addEventListener('pointercancel', (e) => end(e, true));
  }

  // ---- the dictionary -----------------------------------------------------------------------

  showLookup(result: Shown, isAdded: (entry: Entry) => boolean, cardsOn: boolean, busy: boolean) {
    renderLookup(this.dict, result, MESSAGES, isAdded, cardsOn, busy, this.events);
  }

  clearLookup() {
    this.dict.replaceChildren();
    this.dict.scrollTop = 0;
  }

  // ---- simple lookup, and the full one grown out of its card ----------------------------------

  /** How far the full lookup's grown out of the card, 0 (simple lookup) to 1. */
  private grown = 1;
  private growFrom = 1;
  private growTo = 1;
  private growStart = 0;
  private growFrame = 0;

  /** Over the panel while a card's being made, so the lines stay where they are under it. */
  private stillCover = h('div', 'still-cover');

  /** Whether a card's being made: the panel's lines and buttons are let alone meanwhile. */
  setStill(still: boolean) {
    this.stillCover.hidden = !still;
  }

  /** Simple lookup's transcript, or the full lookup: grown out of its card, or at once. */
  setSimple(simple: boolean, animate: boolean) {
    const to = simple ? 0 : 1;
    if (to === this.growTo) return;
    this.growFrom = this.grown;
    this.growTo = to;
    this.growStart = animate && this.open ? performance.now() : -Infinity;
    if (!this.growFrame) this.growFrame = requestAnimationFrame(this.growStep);
  }

  private growStep = (now: number) => {
    const t = Math.min(1, (now - this.growStart) / GROW_MS);
    this.drawGrown(this.growFrom + (this.growTo - this.growFrom) * ease(t));
    this.growFrame = t < 1 ? requestAnimationFrame(this.growStep) : 0;
  };

  /**
   * The full lookup [g] of the way out of the card: the card's frame widening to the panel's edges
   * and squaring its corners, its shade going to the panel's, with the lookup, its line at the
   * frame's top where the card's line was, fading in over the card's. The lines part for it.
   */
  private drawGrown(g: number) {
    this.grown = g;
    this.layoutSwitch.draw(g);
    this.transcript.setParting(g);
    this.transcript.element.style.visibility = g >= 1 ? 'hidden' : '';
    this.full.hidden = g <= 0;
    const s = this.full.style, inner = this.fullIn.style;
    const spot = this.transcript.spot;
    if (g >= 1 || g <= 0 || Number.isNaN(spot.top)) {
      s.clipPath = s.background = inner.opacity = inner.transform = '';
      return;
    }
    const width = this.body.clientWidth, height = this.body.clientHeight;
    const mix = (a: number, b: number) => a + (b - a) * g;
    const top = mix(spot.top, 0), bottom = mix(spot.top + spot.height, height);
    const side = mix(12, 0);
    s.clipPath = `inset(${top.toFixed(1)}px ${side.toFixed(1)}px ${(height - bottom).toFixed(1)}px ${side.toFixed(1)}px round ${(12 * (1 - g)).toFixed(1)}px)`;
    // opaque quickly, over the card, which it then is
    const covered = Math.min(1, g / GROW_COVERED);
    s.background = `color-mix(in srgb, color-mix(in srgb, var(--surface) ${(g * 100).toFixed(1)}%, var(--card-color)) ${(covered * 100).toFixed(1)}%, transparent)`;
    inner.opacity = String(Math.min(1, Math.max(0, (g - GROW_COVERED) / (1 - 2 * GROW_COVERED))));
    inner.transform = `translateY(${top.toFixed(1)}px)`;
  }
}

export const PANEL_STYLES = `
.panel {
  position: fixed; top: 0; right: 0; bottom: 0; width: 36vw; z-index: 2147483646;
  /* the gap on its left is the video card's, which stands in from its own edge */
  display: flex; padding: ${CARD_GAP}px ${CARD_GAP}px ${CARD_GAP}px 0; background: var(--gutter); color: var(--onSurface);
  font-family: "Hiragino Sans", "Hiragino Kaku Gothic ProN", "Noto Sans JP", "Yu Gothic UI", Meiryo, system-ui, sans-serif;
  -webkit-font-smoothing: antialiased;
}
/* the app's card beside the video's (PlayerScreen.kt): the theme's surface, rounded, on the gutter */
.panel > .sheet { position: relative; flex: 1; min-width: 0; display: flex; flex-direction: column; border-radius: ${CARD_RADIUS}px; overflow: hidden; background: var(--surface); }
/* without rounded corners, as the app's: against the video, a hairline between */
.panel.flat { padding: 0; background: var(--surface); box-shadow: inset 1px 0 0 color-mix(in srgb, var(--onSurface) 14%, transparent); }
.panel.flat > .sheet { border-radius: 0; background: transparent; }
.panel[hidden] { display: none; }
.panel.resizing, .panel.resizing * { cursor: ew-resize !important; user-select: none; }
.panel .grip { position: absolute; left: -3px; top: 0; bottom: 0; width: 12px; cursor: ew-resize; z-index: 1; }
.panel .divider { height: 1px; flex: none; background: color-mix(in srgb, var(--onSurface) 14%, transparent); }
.panel button {
  border: none; background: transparent; color: var(--onSurfaceVariant); cursor: pointer; border-radius: 6px;
  font: inherit; display: flex; align-items: center; justify-content: center; flex: none; padding: 5px;
}
.panel button:hover { color: var(--onSurface); background: color-mix(in srgb, var(--onSurface) 8%, transparent); }

/* simple lookup's transcript, and the full lookup over it, grown out of its card */
/* (its layers kept to itself, so the footer's hints, rising over it, stay on top) */
.panel .body { position: relative; flex: 1; min-height: 0; overflow: hidden; isolation: isolate;
  --card-color: color-mix(in srgb, var(--onSurface) var(--card-shade, 5%), var(--surface)); }
.panel .full { position: absolute; inset: 0; background: var(--surface); z-index: 1; }
.panel .full[hidden] { display: none; }
.panel .still-cover { position: absolute; inset: 0; z-index: 3; cursor: default; }
.panel .still-cover[hidden] { display: none; }
.panel .full-in { position: absolute; inset: 0; display: flex; flex-direction: column; }
.panel.flat .full { background: var(--surface); }

/* the line, big; the one before the next shows fainter */
.panel .current {
  flex: none; min-height: 120px; max-height: 40%; overflow: hidden; padding: 12px 16px;
  display: flex; align-items: center; justify-content: center; user-select: none; cursor: default;
}
.panel .lines { display: grid; width: 100%; }
.panel .lines[hidden], .panel .status[hidden] { display: none; }
.panel .lines > * { grid-area: 1 / 1; align-self: center; text-align: center; transition: opacity 0.2s ${EASE}; }
.panel .ja { line-height: 1.35; white-space: pre-wrap; overflow-wrap: anywhere; }
.panel .ja.faint { color: color-mix(in srgb, var(--onSurface) 75%, transparent); }
.panel .en { font-size: 17px; line-height: 1.3; opacity: 0; pointer-events: none; white-space: pre-wrap; }
.panel .en.none { color: var(--onSurfaceVariant); font-size: 15px; }
.panel .lines.peeking .ja { opacity: 0; }
.panel .lines.peeking .en { opacity: 1; }
.panel .status { color: var(--onSurfaceVariant); text-align: center; font-size: 14px; line-height: 1.5; padding: 8px; }
.panel .c { border-radius: 0; padding: 1px 0; }
.panel .c.hl { --lit: color-mix(in srgb, var(--primary) 30%, transparent); background: var(--lit); }
.panel .c.sel { --lit: color-mix(in srgb, var(--tertiary) 34%, transparent); background: var(--lit); }
/* the word's rounded ends reach past it as shadows, which take no room: as padding (and a margin
   to make up for it) they can push a word onto the next row as it lights */
.panel .c.first { border-top-left-radius: 8px; border-bottom-left-radius: 8px; box-shadow: -5px 0 0 var(--lit); }
.panel .c.last { border-top-right-radius: 8px; border-bottom-right-radius: 8px; box-shadow: 5px 0 0 var(--lit); }
.panel .c.first.last { box-shadow: -5px 0 0 var(--lit), 5px 0 0 var(--lit); }

/* the dictionary, as the popup's */
.panel .dict {
  flex: 1; min-height: 0; overflow-y: auto; overscroll-behavior: contain; scrollbar-width: none;
}
.panel .dict::-webkit-scrollbar { display: none; }

/* the line buttons, and the stop at a line's end */
.panel .footer { position: relative; flex: none; display: flex; align-items: center; padding: 6px 8px; }
.panel .footer .notes {
  flex: 0 1 auto; min-width: 0; margin-left: auto; display: flex; align-items: center; gap: 8px; padding: 0 8px;
  font: 500 12px/1.2 system-ui, -apple-system, "Segoe UI", sans-serif;
}
.panel .footer .offset { flex: none; color: var(--tertiary); }

.panel button.stop.every { color: var(--primary); background: color-mix(in srgb, var(--primary) 16%, transparent); }
.panel button.stop.this { color: var(--primary); }
.panel button.stop.held { color: color-mix(in srgb, var(--primary) 50%, transparent); }
.panel button.stop.every:hover, .panel button.stop.this:hover, .panel button.stop.held:hover { color: var(--primary); }
.panel .hint {
  position: absolute; bottom: calc(100% + 2px); padding: 5px 8px; border-radius: 6px; white-space: nowrap; pointer-events: none;
  background: var(--onSurface); color: var(--surface); box-shadow: 0 4px 12px rgba(0, 0, 0, 0.35);
  font: 500 12px/1 system-ui, -apple-system, "Segoe UI", sans-serif;
}
.panel .hint[hidden] { display: none; }
.panel .hint .key { opacity: 0.65; white-space: pre; }
`;
