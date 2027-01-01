// Simple lookup's study panel (SimpleLookup.kt's Transcript): a running transcript around a card
// that stays where it is, holding the line playing, its translation while peeking, and its word's
// entry. The lines flow through it, the ones before above it, faded, the ones to come below, each
// slipping under the card's bottom edge as it comes and out of its top as it goes, while only the
// card's content changes. A click on another line plays from it, with the word clicked on looked
// up; words in the card are looked up there. The wheel scrolls the lines and the card together, to
// read back or ahead; near the card, or when a line is clicked, they glide back.
import { localise, tr } from '../language';
import { paintWords } from './vocabulary';
import { Entry, LookupResult } from '../shared';
import { h } from '../dom';
import { ease, EASE } from './motion';
import { plainOf, SaveButtons, SaveWord, SaveWordState, simpleWords } from './simple-view';

export interface TranscriptEvents {
  /** A character of the card's line was clicked. */
  cardPoint(line: number, index: number): void;
  cardSelect(line: number, start: number, end: number): void;
  /** The card's line is held, to peek at its translation, or let go. */
  hold(on: boolean): void;
  /** Another line was clicked: plays from it, with the word at [index] looked up, if one was clicked. */
  play(line: number, index: number | null): void;
  /** The word under the pointer in a passing line. */
  wordAt(line: number, index: number): Promise<[number, number] | null>;
}

/** A line's word, as the card shows it. */
export interface CardLookup {
  start: number;
  length: number;
  result: LookupResult | 'noDictionaries' | 'noLocalDictionaries';
  /** Looked up by a click, rather than picked for the line: one with nothing found says so. */
  open: boolean;
}

export interface TranscriptState {
  lines: string[] | null;
  status: string | null;
  /** The line playing, or the last one. */
  wanted: number;
  /** Playing now, rather than the last one, which shows fainter. */
  active: boolean;
  peeking: boolean;
  translation(line: number): string | null;
  noTranslation: string;
  /** The app's subtitle size. */
  size: number;
  /** Line [line]'s word, once it's been looked up. */
  lookup(line: number): CardLookup | null;
  /** Save word for [entry], with cards on. */
  save(entry: Entry): SaveWordState | null;
}

/** How long the lines take to flow on a line, and the card's content to change. */
export const FLOW_MS = 460;
const FADE_MS = 260;
/** The longest the card waits for a line's entry before taking the line without it. */
const READY_WAIT_MS = 300;
/** Further than this, as after a seek, the lines are simply there rather than flowing. */
const FAR_LINES = 6;
/** How many lines are laid out either side of the card's: enough to fill a tall panel. */
const LINES_BEFORE = 14;
const LINES_AFTER = 24;
/** No line is shorter, for working out how many more a scroll brings into view. */
const SHORTEST_LINE = 20;
/** Scrolled to within this of the card, after the view's been still this long, it's caught. */
const CATCH_WITHIN = 120;
const CATCH_AFTER_MS = 250;
/** The card's way in from the panel's sides, round it, and the gap between it and the lines. */
const CARD_SIDE = 12;
const GAP = 6;
const MARGIN = 16;
const CARD_PADDING = 14;
/** The card's line, against the subtitle size; a passing line. */
const CARD_LINE_SIZE = 0.75;
const LINE_SIZE = 0.6;
/** The card's padding and divider and a word's entry: with its line, the card's least height. */
const CARD_ENTRY_HEIGHT = 154 + 57;
/** As Compose's long press. */
const HOLD_MS = 500;

/** One part moving from [from] to [to] over [ms], eased. */
class Tween {
  value: number;
  private from: number;
  private to: number;
  private start = 0;
  private ms = 0;

  constructor(value: number) {
    this.value = this.from = this.to = value;
  }

  go(to: number, ms: number, now = performance.now()) {
    this.from = this.value;
    this.to = to;
    this.start = now;
    this.ms = ms;
  }

  snap(to: number) {
    this.value = this.from = this.to = to;
    this.ms = 0;
  }

  get target() {
    return this.to;
  }

  /** Moves on to [now]; whether it's still moving. */
  step(now: number): boolean {
    if (this.ms <= 0) {
      this.value = this.to;
      return false;
    }
    const t = Math.min(1, (now - this.start) / this.ms);
    this.value = this.from + (this.to - this.from) * ease(t);
    if (t >= 1) this.ms = 0;
    return t < 1;
  }
}

/** A line's text as characters, each its own span for finding which was clicked. */
function chars(text: string, into: HTMLElement): HTMLElement[] {
  const spans = [...text].map((ch, i) => {
    if (ch === '\n') return h('br') as unknown as HTMLElement;
    const span = h('span', 'c', ch);
    span.dataset.i = String(i);
    return span;
  });
  into.replaceChildren(...spans);
  return spans;
}

/** Lights [range] of [spans] as a pill, with rounded ends that reach past it. */
function light(spans: HTMLElement[], range: [number, number] | null, name: string) {
  spans.forEach((c, i) => {
    const lit = !!range && i >= range[0] && i < range[1];
    c.classList.toggle(name, lit);
    c.classList.toggle(`${name}-first`, lit && i === range![0]);
    c.classList.toggle(`${name}-last`, lit && i === range![1] - 1);
  });
}

/** The card's content for one line: the line, and its word's entry. */
class CardContent {
  readonly element = h('div', 't-content');
  private stack = h('div', 't-line');
  private ja = h('div', 'ja');
  private en = h('div', 'en');
  private entryBox = h('div', 't-entry');
  private spans: HTMLElement[] = [];
  private text = '';
  private shown: CardLookup | null | undefined;
  /** The entry shown, for Save word. */
  entry: Entry | null = null;

  constructor(readonly line: number) {
    this.ja.lang = 'ja';
    this.stack.append(this.ja, this.en);
    this.element.append(this.stack, this.entryBox);
  }

  update(state: TranscriptState, current: boolean) {
    const text = state.lines?.[this.line] ?? '';
    if (text !== this.text || !this.spans.length) {
      this.text = text;
      if (text) this.spans = chars(text, this.ja);
      else {
        this.ja.textContent = '…';
        this.spans = [];
      }
    }
    paintWords(text, this.spans);
    this.ja.classList.toggle('faint', current && !state.active);
    // both are laid out all the time, one over the other, so the card never changes size for it
    const translation = state.translation(this.line);
    const english = translation ?? (state.peeking ? state.noTranslation : '');
    if (this.en.textContent !== english) this.en.textContent = english;
    this.en.dir = 'auto';
    this.en.classList.toggle('none', translation == null);
    this.stack.classList.toggle('peeking', state.peeking);
    const lookup = state.lookup(this.line);
    const result = lookup?.result;
    light(this.spans, lookup && typeof result === 'object' && result.matchLength > 0
      ? [lookup.start, lookup.start + (lookup.length || result.matchLength)] : null, 'hl');
    if (lookup === this.shown) return;
    // a word's entry stays while the next in the line is looked up; nothing found stays quiet,
    // unless it was clicked
    this.shown = lookup;
    if (!lookup) return;
    if (result === 'noDictionaries' || result === 'noLocalDictionaries') {
      this.entry = null;
      this.entryBox.replaceChildren(h('div', 't-divider'), h('div', 't-note', result === 'noLocalDictionaries'
        ? tr('No dictionaries yet. Add one in the extension’s options.')
        : tr('No dictionaries yet. Import a Yomitan dictionary in Mizune, under Settings › Dictionaries.')));
      return;
    }
    const found = result && plainOf(result);
    if (!found) {
      if (!lookup.open) return;
      this.entry = null;
      this.entryBox.replaceChildren(h('div', 't-divider'), h('div', 't-note', tr('Nothing to look up here.')));
      return;
    }
    this.entry = found.entry;
    this.entryBox.replaceChildren(h('div', 't-divider'), simpleWords(found, true));
  }

  /** The character under the pointer, -1 for none. */
  charAt(e: PointerEvent): number {
    const root = this.element.getRootNode() as ShadowRoot | Document;
    const target = (root.elementFromPoint?.(e.clientX, e.clientY) ?? e.target) as HTMLElement | null;
    if (!target || !this.ja.contains(target)) return -1;
    const i = target.dataset?.i;
    return i == null ? -1 : Number(i);
  }

  get lineBox() {
    return this.stack;
  }

  get lineSpans() {
    return this.spans;
  }
}

/** A line passing the card. */
interface LineView {
  element: HTMLElement;
  spans: HTMLElement[];
  text: string;
  height: number;
}

export class Transcript {
  readonly element = h('div', 'transcript');
  private linesBox = h('div', 't-lines');
  private card = h('div', 't-card');
  private frame = h('div', 't-frame');
  private layers = h('div', 't-layers');
  private buttons = h('div', 's-buttons t-buttons');
  private status = h('div', 't-status');
  private back = h('button', 't-back');
  private state: TranscriptState | null = null;
  private views = new Map<number, LineView>();
  private held = -1;
  private holdFor: number | null = null;
  private holdTimer = 0;
  private content: CardContent | null = null;
  private leaving: CardContent[] = [];
  private at = new Tween(0);
  private scroll = new Tween(0);
  /** How far the wheel's moved everything: down to read back, up to read ahead. */
  private scrolled = 0;
  private gliding = false;
  private catchTimer = 0;
  /** Scrolled, as the video rolls on: the line that stays where it is, and where. */
  private anchor: { index: number; top: number } | null = null;
  /** The line last clicked: its playing brings the view back to the card. */
  private clicked: number | null = null;
  private frameHeight = new Tween(0);
  private placedHeight = false;
  private ends = { least: -Infinity, most: Infinity, cardTop: 0, cardHeight: 0, panel: 0 };
  private cardSide = 0;
  private parting = 0;
  private frameId = 0;
  private width = 0;
  private size = 0;
  private saves = new SaveButtons((state) => new SaveWord(state));
  private saveShown: SaveWord | null = null;
  /** Where the card is, for the full lookup to grow out of. */
  readonly spot = { top: NaN, height: 0 };
  private anchorChar = -1;
  private dragged = false;
  private holding = false;
  private pressTimer = 0;
  private hoverSerial = 0;

  localise() {
    // Repaint the held card and save button even when the video is paused.
    this.seen = [];
    localise(this.status);
    localise(this.back);
    this.back.replaceChildren(h('span', 't-arrow'), tr('Current line'));
  }

  constructor(private events: TranscriptEvents) {
    this.frame.append(this.layers, this.buttons);
    this.card.append(this.frame);
    this.localise();
    this.element.append(this.linesBox, this.card, this.status, this.back);
    this.back.hidden = true;
    this.element.addEventListener('wheel', (e) => this.onWheel(e), { passive: false });
    this.back.addEventListener('click', () => this.lockOn());
    // a click anywhere on it, scrolled, brings it back to its place too, as well as whatever it does in it
    this.card.addEventListener('pointerup', () => {
      if (Math.abs(this.scrolled) > 0.5) this.lockOn();
    }, true);
    this.cardEvents();
    new ResizeObserver(() => {
      if (this.element.clientWidth !== this.width) {
        this.width = this.element.clientWidth;
        for (const view of this.views.values()) view.height = -1;
      }
      this.layout(performance.now());
    }).observe(this.element);
  }

  update(state: TranscriptState) {
    this.state = state;
    const lines = state.lines;
    const status = state.status ?? (lines?.length ? null : '…');
    this.status.hidden = status == null;
    this.status.textContent = status ?? '';
    this.card.hidden = this.linesBox.hidden = status != null;
    if (status != null || !lines) return;
    if (state.size !== this.size) {
      this.size = state.size;
      this.element.style.setProperty('--card-size', `${state.size * CARD_LINE_SIZE}px`);
      this.element.style.setProperty('--line-size', `${state.size * LINE_SIZE}px`);
      for (const view of this.views.values()) view.height = -1;
    }
    const wanted = Math.max(0, Math.min(lines.length - 1, state.wanted));
    if (this.held < 0 || this.held >= lines.length) this.take(wanted, true);
    else if (wanted !== this.held) {
      // the line wanted, once its word's entry is in, so the card changes once, to its full size
      if (state.lookup(wanted)) this.take(wanted, false);
      else if (this.holdFor !== wanted) {
        this.holdFor = wanted;
        clearTimeout(this.holdTimer);
        this.holdTimer = window.setTimeout(() => this.state && this.holdFor === wanted && this.take(wanted, false), READY_WAIT_MS);
      }
    }
    // drawn every frame: only what's changed is done again
    const entry = this.content?.entry;
    const save = entry && state.save(entry);
    const seen = [lines, wanted, state.active, state.peeking, state.size, state.lookup(this.held), state.translation(this.held),
      save ? `${save.added}/${save.enabled}/${save.key}` : '', this.held];
    if (seen.length === this.seen.length && seen.every((v, i) => v === this.seen[i])) return;
    this.seen = seen;
    this.content?.update(state, true);
    this.drawButtons();
    this.fitCard();
    this.layout(performance.now());
  }

  private seen: unknown[] = [];

  /** How far it's given way to the full lookup, 0 to 1: the lines part from the card and fade. */
  setParting(parting: number) {
    this.parting = parting;
    this.layout(performance.now());
  }

  /** The card's line, after a line change: it holds [line] now. */
  private take(line: number, first: boolean) {
    const state = this.state!;
    clearTimeout(this.holdTimer);
    this.holdFor = null;
    const was = this.held;
    this.held = line;
    const now = performance.now();
    // the content fades, the line before out quickly, the line held in after it
    if (this.content) {
      const old = this.content;
      old.element.classList.add('leaving');
      this.leaving.push(old);
      setTimeout(() => {
        old.element.remove();
        this.leaving = this.leaving.filter((c) => c !== old);
      }, FADE_MS);
    }
    const content = new CardContent(line);
    content.update(state, true);
    content.element.classList.add('coming');
    this.layers.prepend(content.element);
    void content.element.offsetHeight;
    content.element.classList.remove('coming');
    this.content = content;
    // the lines
    const far = Math.abs(this.at.value - line) > (Math.abs(this.scrolled) > 1 ? LINES_BEFORE + LINES_AFTER : FAR_LINES);
    const wasClicked = this.clicked === line;
    this.clicked = null;
    if (first || was < 0 || far) {
      this.at.snap(line);
      this.anchor = null;
      this.scrolled = 0;
      this.scroll.snap(0);
      this.gliding = false;
    } else {
      if (Math.abs(this.scrolled) > 1 && !wasClicked && !this.gliding) {
        // scrolled, the video rolling on: the line nearest the middle of the view (not one the card
        // passes) stays where it is, and everything else with it
        const from = Math.min(this.at.value, line), to = Math.max(this.at.value, line);
        let best: { index: number; top: number } | null = null;
        let bestOff = Infinity;
        for (const [index, view] of this.views) {
          if (index >= from && index <= to) continue;
          const top = this.lineTop(index);
          if (top == null) continue;
          const off = Math.abs(top + this.scrolled + view.height / 2 - this.ends.panel / 2);
          if (off < bestOff) {
            bestOff = off;
            best = { index, top: top + this.scrolled };
          }
        }
        this.anchor = best;
      } else if (Math.abs(this.scrolled) > 1) {
        // a line clicked: the view comes back to the card as it flows in
        this.glide(FLOW_MS);
      }
      this.at.go(line, FLOW_MS, now);
    }
    this.drawButtons();
    this.fitCard();
    this.run();
  }

  /** Save word for the line held's entry, at the card's bottom, the same on every line. */
  private drawButtons() {
    const entry = this.content?.entry ?? null;
    const state = entry && this.state?.save(entry);
    const button = entry && state ? this.saves.for(entry, state) : null;
    if (button !== this.saveShown) {
      this.saveShown = button;
      this.buttons.replaceChildren(...(button ? [button.element] : []));
      this.saves.keepOnly(new Set(button ? [button] : []));
    }
    this.buttons.hidden = !button;
  }

  /** The card's height, easing to what the line held needs, at least a line's and a word's. */
  private fitCard() {
    if (!this.content || !this.state) return;
    const least = this.size * CARD_LINE_SIZE * 1.4 + CARD_ENTRY_HEIGHT;
    const buttons = this.buttons.hidden ? 0 : this.buttons.offsetHeight;
    const natural = this.content.element.offsetHeight + buttons + 2 * CARD_PADDING;
    const room = Math.max(least, this.element.clientHeight - 2 * MARGIN);
    const goal = Math.round(Math.min(room, Math.max(least, natural)));
    if (goal === Math.round(this.frameHeight.target) && this.placedHeight) return;
    if (!this.placedHeight || !this.element.clientHeight) this.frameHeight.snap(goal);
    else this.frameHeight.go(goal, FLOW_MS);
    this.placedHeight = !!this.element.clientHeight;
    this.run();
  }

  // ---- the wheel ----------------------------------------------------------------------------

  private onWheel(e: WheelEvent) {
    if (!this.state?.lines?.length || this.parting > 0) return;
    e.preventDefault();
    const delta = e.deltaMode === 1 ? e.deltaY * 16 : e.deltaMode === 2 ? e.deltaY * this.element.clientHeight : e.deltaY;
    this.gliding = false;
    this.anchor = null;
    const { least, most } = this.ends;
    // no further than the first line's top or the last line's bottom
    this.scrolled = Math.max(Math.min(least, 0), Math.min(Math.max(most, 0), this.scrolled - delta));
    this.scroll.snap(this.scrolled);
    this.layout(performance.now());
    clearTimeout(this.catchTimer);
    this.catchTimer = window.setTimeout(() => {
      if (Math.abs(this.scrolled) >= 0.5 && Math.abs(this.scrolled) <= CATCH_WITHIN && !this.anchor) this.lockOn();
    }, CATCH_AFTER_MS);
  }

  /** Back to the card, locked on to it again: from far off, first to just outside the view, so it comes in from its edge. */
  private lockOn() {
    if (this.gliding) return;
    const { cardTop, cardHeight, panel } = this.ends;
    if (cardTop + cardHeight + this.scrolled < 0) this.scrolled = -(cardTop + cardHeight);
    else if (cardTop + this.scrolled > panel) this.scrolled = panel - cardTop;
    this.glide(FLOW_MS);
  }

  private glide(ms: number) {
    this.anchor = null;
    this.gliding = true;
    this.scroll.snap(this.scrolled);
    this.scroll.go(0, ms);
    this.run();
  }

  // ---- placing everything -------------------------------------------------------------------

  /** Moves everything on, every frame while something's moving. */
  private run() {
    if (!this.frameId) this.frameId = requestAnimationFrame(this.tick);
  }

  private tick = (now: number) => {
    this.frameId = 0;
    const moving = this.layout(now);
    if (moving) this.run();
  };

  /** Where line [index]'s top is, unscrolled, as last placed. */
  private tops = new Map<number, number>();

  private lineTop(index: number): number | null {
    return this.tops.get(index) ?? null;
  }

  /** Places the lines and the card; whether anything's still moving. */
  private layout(now: number): boolean {
    const state = this.state;
    const lines = state?.lines;
    if (!state || !lines?.length || this.held < 0) return false;
    let moving = this.at.step(now);
    moving = this.frameHeight.step(now) || moving;
    if (this.gliding) {
      const still = this.scroll.step(now);
      this.scrolled = this.scroll.value;
      if (!still) this.gliding = false;
      moving = still || moving;
    }
    const panel = this.element.clientHeight;
    if (!panel) return moving;
    // the card at its least height in the middle, the lines balanced above and below it; its top
    // stays there, unless what it holds is too tall for the room below: then up as far as it needs
    const cardHeight = Math.min(this.frameHeight.value, panel - 2 * MARGIN);
    this.frame.style.height = `${cardHeight.toFixed(1)}px`;
    const least = this.size * CARD_LINE_SIZE * 1.4 + CARD_ENTRY_HEIGHT;
    const top = Math.max(MARGIN, (panel - least) / 2);
    const cardTop = Math.max(MARGIN, Math.min(top, panel - MARGIN - cardHeight));
    const cardBottom = cardTop + cardHeight;

    // the lines laid out: a window round where they are, and, scrolled, as many more as might be in view
    const near = Math.floor(this.at.value);
    const back = Math.floor(Math.max(0, this.scrolled) / SHORTEST_LINE);
    const onward = Math.floor(-Math.min(0, this.scrolled) / SHORTEST_LINE);
    const steering = this.anchor?.index ?? near;
    const first = Math.max(0, Math.min(near, steering) - LINES_BEFORE - back);
    const last = Math.min(lines.length - 1, Math.max(near, steering) + LINES_AFTER + onward);
    for (const [index, view] of this.views) {
      if (index < first || index > last || view.text !== lines[index]) {
        view.element.remove();
        this.views.delete(index);
      }
    }
    const heights: number[] = [];
    for (let index = first; index <= last; index++) {
      let view = this.views.get(index);
      if (!view) {
        view = this.lineView(index, lines[index]);
        this.views.set(index, view);
        this.linesBox.append(view.element);
      }
      paintWords(view.text, view.spans);
      view.element.classList.toggle('before', index < this.held);
      if (view.height < 0) view.height = view.element.offsetHeight;
      heights.push(view.height);
    }
    // each line's top, as if stacked with nothing between, from the first laid out
    const stack = [0];
    heights.forEach((height, k) => stack.push(stack[k] + height));
    const height = (k: number) => heights[k] ?? 0;
    const now0 = Math.min(Math.max(0, this.at.value - first), Math.max(0, heights.length - 1));
    const whole = Math.floor(now0);
    const part = now0 - whole;
    const stackAt = stack[whole] + part * height(whole);
    const tall = height(whole) + part * (height(whole + 1) - height(whole));
    const unscrolledTop = (k: number) => first + k <= this.at.value
      // above: bottom edge up from the card's top, the one leaving it coming out from under
      ? cardTop - GAP + (stack[k] + height(k) - stackAt) - height(k)
      // below: top edge down from the card's bottom, the one coming in slipping under it
      : cardBottom + GAP + (stack[k] - stackAt - tall);
    // scrolled as the video rolls on: the anchor line stays where it was, everything else with it
    if (this.anchor) {
      const k = this.anchor.index - first;
      if (k >= 0 && k < heights.length) this.scrolled = this.anchor.top - unscrolledTop(k);
      if (!moving) this.anchor = null;
    }
    const by = this.scrolled;
    this.ends = { least: -Infinity, most: Infinity, cardTop, cardHeight, panel };
    this.tops.clear();
    const parted = this.parting;
    for (let k = 0; k < heights.length; k++) {
      const index = first + k;
      const view = this.views.get(index)!;
      const unscrolled = unscrolledTop(k);
      this.tops.set(index, unscrolled);
      if (index === 0) this.ends.most = MARGIN - unscrolled;
      if (index === lines.length - 1) this.ends.least = panel - MARGIN - (unscrolled + height(k));
      // parting for the full lookup: those above up by as far as the card is from the top, those below
      // down by as far as it is from the bottom; the card's own, under it, stays
      const away = parted === 0 || index === Math.round(this.at.value) ? 0
        : index < this.at.value ? -(cardTop + by) : panel - (cardBottom + by);
      view.element.style.transform = `translateY(${(unscrolled + by + away * parted).toFixed(2)}px)`;
      view.element.style.opacity = parted ? String(1 - parted) : '';
    }
    this.card.style.transform = `translateY(${(cardTop - GAP + by).toFixed(2)}px)`;
    this.spot.top = cardTop + by;
    this.spot.height = cardHeight;
    // a shade lighter under the pointer while scrolled away, when a click on it brings it back
    this.card.classList.toggle('off-center', Math.abs(by) > 0.5);
    const side = cardBottom + by <= 0 ? -1 : cardTop + by >= panel ? 1 : 0;
    if (side !== this.cardSide) {
      this.cardSide = side;
      if (side) this.back.classList.toggle('below', side > 0);
    }
    this.back.hidden = false;
    this.back.classList.toggle('shown', side !== 0 && !this.gliding);
    return moving;
  }

  /** A line passing the card: a click plays from it, the word under the pointer behind a faint pill. */
  private lineView(index: number, text: string): LineView {
    const element = h('div', 't-l');
    const words = h('div', 't-words');
    words.lang = 'ja';
    element.append(words);
    const spans = text ? chars(text, words) : [];
    if (!text) words.textContent = '…';
    const view: LineView = { element, spans, text, height: -1 };
    let lit: [number, number] | null = null;
    element.addEventListener('pointermove', async (e) => {
      const i = Number((e.target as HTMLElement).dataset?.i ?? -1);
      if (i < 0) {
        this.hoverSerial++;
        lit = null;
        return light(spans, null, 'hv');
      }
      if (lit && i >= lit[0] && i < lit[1]) return;
      const serial = ++this.hoverSerial;
      const word = await this.events.wordAt(index, i);
      if (serial !== this.hoverSerial) return;
      lit = word;
      light(spans, lit, 'hv');
    });
    element.addEventListener('pointerleave', () => {
      this.hoverSerial++;
      lit = null;
      light(spans, null, 'hv');
    });
    element.addEventListener('click', (e) => {
      const i = (e.target as HTMLElement).dataset?.i;
      this.clicked = index;
      this.events.play(index, i == null ? null : Number(i));
    });
    return view;
  }

  /** As the app's TappableText, for the card's line: a click looks up, a drag picks a span, a hold peeks. */
  private cardEvents() {
    const box = this.layers;
    box.addEventListener('pointerdown', (e) => {
      const content = this.content;
      if (!content || e.button !== 0 || !content.lineBox.contains(e.target as Node)) return;
      this.anchorChar = content.charAt(e);
      this.dragged = false;
      box.setPointerCapture(e.pointerId);
      clearTimeout(this.pressTimer);
      this.pressTimer = window.setTimeout(() => {
        this.holding = true;
        this.events.hold(true);
      }, HOLD_MS);
    });
    box.addEventListener('pointermove', (e) => {
      const content = this.content;
      if (!content || this.anchorChar < 0 || this.holding) return;
      const index = content.charAt(e);
      if (index >= 0 && index !== this.anchorChar) {
        this.dragged = true;
        clearTimeout(this.pressTimer);
      }
      const [a, b] = [Math.min(this.anchorChar, index), Math.max(this.anchorChar, index)];
      content.lineSpans.forEach((c, i) => c.classList.toggle('sel', this.dragged && index >= 0 && i >= a && i <= b));
    });
    const end = (e: PointerEvent, cancelled: boolean) => {
      clearTimeout(this.pressTimer);
      const from = this.anchorChar;
      this.anchorChar = -1;
      const content = this.content;
      content?.lineSpans.forEach((c) => c.classList.remove('sel'));
      if (this.holding) {
        this.holding = false;
        this.events.hold(false);
        return;
      }
      if (cancelled || from < 0 || !content) return;
      const to = content.charAt(e);
      if (this.dragged && to >= 0 && to !== from) this.events.cardSelect(content.line, Math.min(from, to), Math.max(from, to) + 1);
      else this.events.cardPoint(content.line, from);
    };
    box.addEventListener('pointerup', (e) => end(e, false));
    box.addEventListener('pointercancel', (e) => end(e, true));
  }
}

export const TRANSCRIPT_STYLES = `
.transcript { position: relative; overflow: hidden; height: 100%; user-select: none; cursor: default; isolation: isolate; }
.t-lines { position: absolute; inset: 0; }
.t-l {
  position: absolute; top: 0; left: ${CARD_SIDE}px; right: ${CARD_SIDE}px; padding: 9px 14px; border-radius: 10px;
  text-align: center; font-size: var(--line-size, 18px); line-height: 1.4; white-space: pre-wrap; overflow-wrap: anywhere;
  color: color-mix(in srgb, var(--onSurface) 78%, transparent); cursor: pointer; will-change: transform;
}
.t-l.before { color: color-mix(in srgb, var(--onSurface) 50%, transparent); }
.t-l:hover { color: var(--onSurface); }
.t-l .c.hv { --lit: color-mix(in srgb, var(--onSurface) 5%, transparent); background: var(--lit); }
.t-l .c.hv-first { border-top-left-radius: 8px; border-bottom-left-radius: 8px; box-shadow: -5px 0 0 var(--lit); }
.t-l .c.hv-last { border-top-right-radius: 8px; border-bottom-right-radius: 8px; box-shadow: 5px 0 0 var(--lit); }
.t-l .c.hv-first.hv-last { box-shadow: -5px 0 0 var(--lit), 5px 0 0 var(--lit); }
/* the card, over the lines; the gaps either side are the panel's colour, so a line goes under it there too */
.t-card { position: absolute; top: 0; left: 0; right: 0; padding: ${GAP}px ${CARD_SIDE}px; background: var(--surface); z-index: 1; will-change: transform; }
.t-card[hidden], .t-lines[hidden], .t-status[hidden] { display: none; }
.t-frame {
  --card: color-mix(in srgb, var(--onSurface) var(--card-shade, 5%), var(--surface));
  position: relative; display: flex; flex-direction: column; border-radius: 12px; background: var(--card);
  padding: ${CARD_PADDING}px; overflow-y: auto; overflow-x: hidden; scrollbar-width: none; transition: background-color ${FADE_MS}ms ${EASE};
}
.t-frame::-webkit-scrollbar { display: none; }
.t-card.off-center:hover .t-frame { --card: color-mix(in srgb, var(--onSurface) calc(var(--card-shade, 5%) + 2.5%), var(--surface)); }
.t-layers { position: relative; flex: 1 0 auto; }
.t-content { transition: opacity ${FADE_MS}ms ${EASE} ${FADE_MS / 4}ms; }
.t-content.coming { opacity: 0; transition: none; }
.t-content.leaving { position: absolute; top: 0; left: 0; right: 0; opacity: 0; transition: opacity ${FADE_MS / 2}ms ${EASE}; pointer-events: none; }
.t-line { display: grid; }
.t-line > * { grid-area: 1 / 1; align-self: center; text-align: center; transition: opacity 0.2s ${EASE}; }
.t-line .ja { font-size: var(--card-size, 22px); line-height: 1.4; font-weight: 500; white-space: pre-wrap; overflow-wrap: anywhere; cursor: pointer; }
.t-line .ja.faint { color: color-mix(in srgb, var(--onSurface) 80%, transparent); }
.t-line .en { font: 400 16px/24px var(--ui-font); opacity: 0; pointer-events: none; white-space: pre-wrap; }
.t-line .en.none { color: var(--onSurfaceVariant); }
.t-line.peeking .ja { opacity: 0; }
.t-line.peeking .en { opacity: 1; }
.t-line .c.hl { --lit: color-mix(in srgb, var(--onSurface) 10%, transparent); background: var(--lit); }
.t-line .c.sel { --lit: color-mix(in srgb, var(--tertiary) 34%, transparent); background: var(--lit); }
.t-line .c.hl-first { border-top-left-radius: 8px; border-bottom-left-radius: 8px; box-shadow: -5px 0 0 var(--lit); }
.t-line .c.hl-last { border-top-right-radius: 8px; border-bottom-right-radius: 8px; box-shadow: 5px 0 0 var(--lit); }
.t-line .c.hl-first.hl-last { box-shadow: -5px 0 0 var(--lit), 5px 0 0 var(--lit); }
.t-divider { height: 1px; margin: 14px 0; background: var(--outline); }
.t-note { font: 400 14px/20px var(--ui-font); color: var(--onSurfaceVariant); }
/* Save word, the same on every line, riding the card's bottom edge; the card's colour behind it */
.t-buttons { position: sticky; bottom: 0; background: var(--card); z-index: 1; }
.t-buttons[hidden] { display: none; }
.t-status { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; padding: 20px; text-align: center; color: var(--onSurfaceVariant); font-size: 14px; line-height: 1.5; }
button.t-back, button.t-back:hover {
  position: absolute; left: 50%; top: 12px; transform: translateX(-50%); z-index: 2; border: none; cursor: pointer;
  display: flex; align-items: center; gap: 8px; padding: 7px 14px; border-radius: 999px;
  background: color-mix(in srgb, var(--onSurface) 12%, var(--surface)); color: var(--onSurface);
  font: 500 12px/16px var(--ui-font); letter-spacing: 0.5px; opacity: 0; pointer-events: none; transition: opacity ${FADE_MS}ms ${EASE};
}
button.t-back.below { top: auto; bottom: 12px; }
button.t-back.shown { opacity: 1; pointer-events: auto; }
.t-back .t-arrow::before { content: '↑'; }
.t-back.below .t-arrow::before { content: '↓'; }
`;
