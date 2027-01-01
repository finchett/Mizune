// Simple lookup's word as the app's (SimpleLookup.kt's SimpleEntry): its reading with its marks at
// the row's end, the word, the meaning its line uses, and Save word. Also Save word's round
// version for the full lookup's entries, the marks' icons, and the switch's picture, a card between
// lines growing into the full entry.
import { tr } from '../language';
import { Entry, LookupResult, MarkKind, Plain } from '../shared';
import { frequencyIcon, starPath } from '../word-colours';
import { colour, frequencyBand, host } from './vocabulary';
import { glossaryText } from './glossary';
import { capLabel } from './keys';
import { ease, EASE } from './motion';
import { h } from '../dom';

/** How long Save word takes to become Saved, and back. */
const SAVE_MS = 420;
/** How long the pointer rests on a mark before its hint shows, and how long things take to fade. */
const MARK_HINT_DELAY_MS = 120;
const MARK_FADE_MS = 120;

/** Only JMnedict's generated name categories are interface copy. Preserve the actual gloss. */
export function displayMeaning({ reading, meaning }: Plain): string {
  if (reading == null) return meaning;
  const [label] = meaning.split(': ', 1);
  return label.split(' or ').map((part, index) => {
    const text = tr(part.charAt(0).toUpperCase() + part.slice(1));
    return index ? text.charAt(0).toLowerCase() + text.slice(1) : text;
  }).join(tr(' or ')) + meaning.slice(label.length);
}

/** The word [result]'s simple lookup shows, and its entry; an app too old to say gets the first entry's first meaning. */
export function plainOf(result: LookupResult): { plain: Plain; entry: Entry } | null {
  if (result.plain === null) return null;
  if (result.plain) {
    const entry = result.entries[result.plain.entry];
    return entry ? { plain: result.plain, entry } : null;
  }
  const entry = result.entries[0];
  if (!entry) return null;
  const first = entry.definitions.find((d) => !d.definitionTags.split(' ').includes('forms'));
  const meaning = first ? glossaryText(first.glossary).split('\n').map((l) => l.replace(/^\d+\.\s*/, '').trim()).filter(Boolean).slice(0, 3).join(', ') : '';
  return { plain: { entry: 0, meaning, inContext: false, marks: [] }, entry };
}

export interface SaveWordState {
  added: boolean;
  enabled: boolean;
  /** The key that saves it, as the keys are written ("A"); none to leave the key out. */
  key?: string | null;
  add(): void;
  remove(): void;
}

/**
 * Save word's motion, frame by frame: [saved] from 0 to 1 as the word goes into Anki and back,
 * and the little lift it gives once it's in.
 */
class SavedMotion {
  saved: number;
  lift = 1;
  private from = 0;
  private to = 0;
  private start = 0;
  private liftStart = -Infinity;
  private frame = 0;

  constructor(added: boolean, private draw: () => void) {
    this.saved = this.to = added ? 1 : 0;
  }

  set(added: boolean) {
    const to = added ? 1 : 0;
    if (to === this.to) return;
    this.from = this.saved;
    this.to = to;
    this.start = performance.now();
    this.liftStart = added ? this.start + (SAVE_MS * 2) / 3 : -Infinity;
    if (!this.frame) this.frame = requestAnimationFrame(this.step);
  }

  private step = (now: number) => {
    const t = Math.min(1, (now - this.start) / SAVE_MS);
    this.saved = this.from + (this.to - this.from) * ease(t);
    // up to 1.02 over 120, back over 200
    const since = now - this.liftStart;
    this.lift = since < 0 ? 1 : since < 120 ? 1 + 0.02 * ease(since / 120) : since < 320 ? 1.02 - 0.02 * ease((since - 120) / 200) : 1;
    this.draw();
    this.frame = t < 1 || (since >= 0 && since < 320) ? requestAnimationFrame(this.step) : 0;
  };
}

/** Save word's mark, a + that bends into a ✓ as [saved] goes from 0 to 1, round [c] at [arm]. */
function saveMark(saved: number, c: number, arm: number): string {
  const at = (x: number, y: number, tx: number, ty: number) =>
    `${(c + arm * (x + (tx - x) * saved)).toFixed(2)} ${(c + arm * (y + (ty - y) * saved)).toFixed(2)}`;
  return `M${at(-1, 0, -1, 0.05)}L${at(1, 0, -0.3, 0.7)}M${at(0, -1, 1, -0.6)}L${at(0, 1, -0.3, 0.7)}`;
}

const ink = (saved: number, enabled: boolean) =>
  enabled ? `color-mix(in srgb, var(--primary) ${(saved * 100).toFixed(1)}%, var(--onSurface))` : 'color-mix(in srgb, var(--onSurfaceVariant) 50%, transparent)';

/**
 * Save word: makes an Anki card of the word in its line, with its key beside it; once saved, takes
 * it out again. Saving, the + bends into a ✓, the tint spreads out from it over the pill, Save word
 * rolls up into Saved as the key tucks away, and it gives a little lift; taking it out goes back.
 */
export class SaveWord {
  readonly element = h('button', 'save-word');
  private pill = h('span', 'sw-pill');
  private hover = h('span', 'sw-hover');
  private tint = h('span', 'sw-tint');
  private mark = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  private path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  private words = h('span', 'sw-words');
  private save = h('span', 'sw-save', tr('Save word'));
  private done = h('span', 'sw-done', tr('Saved'));
  private keyBox = h('span', 'sw-key');
  private keyCap = h('span', 'sw-cap');
  private end = h('span', 'sw-end');
  private motion: SavedMotion;
  private widths: [number, number, number] | null = null;
  private state: SaveWordState;

  constructor(state: SaveWordState) {
    this.state = state;
    this.motion = new SavedMotion(state.added, () => this.draw());
    this.mark.setAttribute('viewBox', '0 0 12 12');
    this.mark.setAttribute('class', 'sw-mark');
    this.path.setAttribute('fill', 'none');
    this.path.setAttribute('stroke-width', '1.6');
    this.path.setAttribute('stroke-linecap', 'round');
    this.path.setAttribute('stroke-linejoin', 'round');
    this.mark.append(this.path);
    this.words.append(this.save, this.done);
    this.keyBox.append(this.keyCap);
    this.pill.append(this.hover, this.tint, this.mark, this.words, this.keyBox, this.end);
    this.element.append(this.pill);
    this.element.addEventListener('click', () => (this.state.added ? this.state.remove() : this.state.add()));
    this.update(state);
  }

  update(state: SaveWordState) {
    this.state = state;
    this.element.disabled = !state.enabled;
    this.element.setAttribute('aria-label', state.added ? tr('Saved; take it out of Anki') : tr('Save word'));
    if (this.save.textContent !== tr('Save word') || this.done.textContent !== tr('Saved')) {
      this.save.textContent = tr('Save word');
      this.done.textContent = tr('Saved');
      this.widths = null;
    }
    const key = state.key ? capLabel(state.key) : '';
    if (this.keyCap.textContent !== key) {
      this.keyCap.textContent = key;
      this.widths = null;
    }
    this.keyBox.hidden = !key;
    this.motion.set(state.added);
    this.draw();
  }

  /** Where it is in its motion, as [saved] has it. */
  private draw() {
    const { saved, lift } = this.motion;
    const enabled = this.state.enabled;
    const color = ink(saved, enabled);
    this.element.style.transform = lift === 1 ? '' : `scale(${lift.toFixed(4)})`;
    this.path.setAttribute('d', saveMark(saved, 6, 12 * 0.42));
    this.path.setAttribute('stroke', color);
    this.pill.style.borderColor = `color-mix(in srgb, var(--outline) ${((1 - saved) * 100).toFixed(1)}%, transparent)`;
    this.hover.style.opacity = String(1 - saved);
    // the tint, from the mark out to the pill's far end
    const width = this.pill.offsetWidth, height = this.pill.offsetHeight;
    const reach = Math.hypot(width - 18, height / 2) * saved;
    this.tint.style.width = this.tint.style.height = `${(reach * 2).toFixed(1)}px`;
    this.tint.style.left = `${(18 - reach).toFixed(1)}px`;
    this.tint.style.top = `${(height / 2 - reach).toFixed(1)}px`;
    // Save word, rolling up and away as Saved comes up from under it; as wide as the one more shown
    if (!this.widths && this.element.isConnected) {
      this.words.style.width = '';
      this.keyBox.style.width = '';
      this.widths = [this.save.offsetWidth, this.done.offsetWidth, this.keyCap.offsetWidth];
    }
    if (!this.widths) {
      requestAnimationFrame(() => this.element.isConnected && !this.widths && this.draw());
      return;
    }
    const [saveWidth, doneWidth, keyWidth] = this.widths;
    this.words.style.width = `${(saveWidth + (doneWidth - saveWidth) * saved).toFixed(1)}px`;
    const rise = this.words.offsetHeight * 0.7;
    this.save.style.transform = `translateY(${(-rise * saved).toFixed(2)}px)`;
    this.save.style.opacity = String(Math.min(1, Math.max(0, 1 - saved / 0.6)));
    this.save.style.color = enabled ? 'var(--onSurface)' : color;
    this.done.style.transform = `translateY(${(rise * (1 - saved)).toFixed(2)}px)`;
    this.done.style.opacity = String(Math.min(1, Math.max(0, (saved - 0.4) / 0.6)));
    this.done.style.color = enabled ? 'var(--primary)' : color;
    // the key, tucking away as it's saved; without one, the room it would have left
    const tucked = this.keyBox.hidden ? 0 : 1 - saved;
    this.keyBox.style.width = `${((keyWidth + 8) * tucked).toFixed(1)}px`;
    this.keyBox.style.opacity = String(tucked);
    this.end.style.width = `${(8 * (1 - tucked)).toFixed(1)}px`;
  }
}

/**
 * Save word as the full lookup has it, one to an entry: [SaveWord] without its words, a round + in
 * the same outline, bending into the same ✓ as the same tint fills it once saved.
 */
export class SaveDot {
  readonly element = h('button', 'save-dot');
  private hover = h('span', 'sw-hover');
  private tint = h('span', 'sw-tint');
  private mark = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  private path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
  private motion: SavedMotion;
  private state: SaveWordState;

  constructor(state: SaveWordState) {
    this.state = state;
    this.motion = new SavedMotion(state.added, () => this.draw());
    this.mark.setAttribute('viewBox', '0 0 22 22');
    this.path.setAttribute('fill', 'none');
    this.path.setAttribute('stroke-width', '1.4');
    this.path.setAttribute('stroke-linecap', 'round');
    this.path.setAttribute('stroke-linejoin', 'round');
    this.mark.append(this.path);
    this.element.append(this.hover, this.tint, this.mark);
    this.element.addEventListener('click', () => (this.state.added ? this.state.remove() : this.state.add()));
    this.update(state);
  }

  update(state: SaveWordState) {
    this.state = state;
    this.element.disabled = !state.enabled;
    this.element.title = state.added ? tr('Saved; take it out of Anki') : tr('Save word');
    this.motion.set(state.added);
    this.draw();
  }

  private draw() {
    const { saved, lift } = this.motion;
    this.element.style.transform = lift === 1 ? '' : `scale(${lift.toFixed(4)})`;
    this.element.style.borderColor = `color-mix(in srgb, var(--outline) ${((1 - saved) * 100).toFixed(1)}%, transparent)`;
    this.hover.style.opacity = String(1 - saved);
    this.tint.style.transform = `scale(${saved.toFixed(4)})`;
    this.path.setAttribute('d', saveMark(saved, 11, 22 * 0.2));
    this.path.setAttribute('stroke', ink(saved, this.state.enabled));
  }
}

/**
 * Save buttons kept from one drawing of a lookup to the next, by word, so one going into Anki
 * moves rather than being drawn again as it ends up.
 */
export class SaveButtons<T extends SaveWord | SaveDot> {
  private kept = new Map<string, T>();

  constructor(private make: (state: SaveWordState) => T) {}

  for(entry: Entry, state: SaveWordState): T {
    const key = `${entry.expression}|${entry.reading}`;
    let button = this.kept.get(key);
    if (button) button.update(state);
    else this.kept.set(key, (button = this.make(state)));
    return button;
  }

  /** Lets go of the ones not drawn since [keep]. */
  keepOnly(keep: Set<T>) {
    for (const [key, button] of this.kept) if (!keep.has(button)) this.kept.delete(key);
  }
}

// ---- the marks ----------------------------------------------------------------------------------

const MARK_SVG = (inner: string) => `<svg viewBox="0 0 16 16" width="16" height="16" aria-hidden="true">${inner}</svg>`;

const LINE = 'fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"';

/** Each mark's picture (WordMarks.kt's MarkIcon), in a 16 box, in currentColor. */
const MARK_ICONS: Record<MarkKind, string> = {
  common: MARK_SVG(`<path d="${starPath()}" fill="currentColor"/>`),
  kana: '',
  polite: MARK_SVG(`<path d="M0.64 3.52L8 8L0.64 12.48ZM15.36 3.52L8 8L15.36 12.48Z" fill="currentColor"/><rect x="6.08" y="5.76" width="3.84" height="4.48" rx="0.96" fill="currentColor"/>`),
  casual: MARK_SVG(`<path d="M4.48 1.92H11.52A3.2 3.2 0 0 1 14.72 5.12V8A3.2 3.2 0 0 1 11.52 11.2H4.48A3.2 3.2 0 0 1 1.28 8V5.12A3.2 3.2 0 0 1 4.48 1.92ZM4.48 11.2L3.52 14.4L7.36 11.2" ${LINE}/>`),
  rude: MARK_SVG(`<path d="M8 1.6L15.04 14.08H0.96Z" ${LINE}/><path d="M8 6.4V9.6" ${LINE}/><circle cx="8" cy="11.84" r="0.9" fill="currentColor"/>`),
  old: MARK_SVG(`<path d="M3.52 1.28H12.48C12.48 5.44 8.96 6.72 8.96 8C8.96 9.28 12.48 10.56 12.48 14.72H3.52C3.52 10.56 7.04 9.28 7.04 8C7.04 6.72 3.52 5.44 3.52 1.28Z" ${LINE}/><path d="M8 10.56L11.52 14.4H4.48Z" fill="currentColor"/>`),
  dialect: MARK_SVG(`<path d="M8 14.72L3.84 8.48A4.8 4.8 0 1 1 12.16 8.48Z" ${LINE}/><circle cx="8" cy="6.08" r="1.44" fill="currentColor"/>`),
};

function markIcon(kind: MarkKind): HTMLElement {
  const icon = h('span', `mark ${kind}`);
  if (kind === 'kana') icon.append(h('span', 'kana-box', 'あ'));
  else icon.innerHTML = MARK_ICONS[kind];
  return icon;
}

/**
 * The marks in a row, each with a faint rounded shade behind it under the pointer. Shortly after,
 * what the one under the pointer means shows in a hint just to the row's left, in the room the
 * reading leaves; going from one mark to the next, only its words change.
 */
function marksRow({ marks, rank, deckWord }: Plain): HTMLElement {
  const row = h('span', 'marks');
  const hint = h('span', 'mark-hint');
  let timer = 0;
  let shown = false;
  let hover = 0;
  const show = (says: string | null, deck?: string) => {
    const request = ++hover;
    clearTimeout(timer);
    if (says) {
      timer = window.setTimeout(async () => {
        if (deck) {
          const answer = await host({ type: 'deckNames', word: deck }).catch(() => null);
          if (request !== hover) return;
          hint.textContent = answer?.decks?.length ? tr("{0} is in {1}", deck, answer.decks.join(', ')) : tr("{0} · Deck unavailable", deck);
        } else hint.textContent = says;
        hint.classList.add('shown');
        shown = true;
      }, shown ? 0 : MARK_HINT_DELAY_MS);
    } else {
      // the pointer may only be on its way to the next mark
      timer = window.setTimeout(() => {
        hint.classList.remove('shown');
        shown = false;
      }, MARK_HINT_DELAY_MS / 2);
    }
  };
  const add = (icon: HTMLElement, label: string, deck?: string) => {
    icon.setAttribute('aria-label', label);
    icon.addEventListener('pointerenter', () => show(label, deck));
    icon.addEventListener('pointerleave', () => show(null));
    row.append(icon);
  };
  for (const mark of marks) {
    if (mark.kind === 'common') continue;
    const labels = mark.says.split(', ').map((label, index) => {
      if (!index) return tr(label);
      return tr(label[0].toUpperCase() + label.slice(1)).toLowerCase();
    });
    add(markIcon(mark.kind), labels.join(', '));
  }
  if (deckWord) {
    const icon = h('span', 'mark');
    icon.innerHTML = MARK_SVG(`<g fill="none" stroke="currentColor" stroke-width="1.35" stroke-linecap="round"><rect x="1" y="5" width="11" height="8" rx="1.5"/><path d="M4 2H13.5Q15 2 15 3.5V10"/></g>`);
    add(icon, tr("{0} is already in Anki", deckWord), deckWord);
  }
  const band = frequencyBand(rank);
  const common = marks.find((mark) => mark.kind === 'common');
  if (band != null) add(frequencyIcon(band, colour(band)), tr("Frequency rank {0}", rank));
  else if (common) add(markIcon('common'), tr(common.says));
  row.append(hint);
  return row;
}

// ---- the entry ----------------------------------------------------------------------------------

export interface SimpleParts {
  /** The word, its reading, and its meaning: what changes from line to line. */
  words: HTMLElement;
  /** The entry it shows. */
  entry: Entry;
}

/** The reading, with the marks at the row's end, the word, and its meaning. */
export function simpleWords(found: { plain: Plain; entry: Entry }, short: boolean): HTMLElement {
  const { plain, entry } = found;
  const box = h('div', 'simple');
  const top = h('div', 's-top');
  // the row's there for a word without a reading too, as カメラ, so every word's entry is the same height
  top.append(h('span', 's-reading', plain.reading ?? (entry.reading !== entry.expression ? entry.reading : '')));
  if (plain.marks.length || plain.deckWord || frequencyBand(plain.rank) != null) top.append(marksRow(plain));
  const word = h('div', 's-word', entry.expression);
  word.lang = 'ja';
  const meaning = h('div', short ? 's-meaning short' : 's-meaning', displayMeaning(plain));
  box.append(top, word, meaning);
  box.lang = 'ja';
  // A dictionary can provide meanings in any language, independent of the interface.
  meaning.lang = '';
  meaning.dir = 'auto';
  return box;
}

// ---- the switch's picture -----------------------------------------------------------------------

/**
 * The lookup's layout (LineIcons.kt's LookupLayoutIcon): at [full] 0, a card with a headword and a
 * meaning between the transcript's lines; at 1, the card grown to fill it, the lines gone, and the
 * meanings filled in.
 */
export function layoutIcon(full: number): string {
  const w = 16, ht = 16;
  const p = Math.min(1, Math.max(0, full));
  const mix = (a: number, b: number) => a + (b - a) * p;
  const f = (n: number) => n.toFixed(2);
  const bar = w * 0.05;
  const rect = (x: number, y: number, width: number, height: number, r: number, extra = '') =>
    `<rect x="${f(x)}" y="${f(y)}" width="${f(Math.max(0, width))}" height="${f(Math.max(0, height))}" rx="${f(r)}" ${extra}/>`;
  let out = '';
  if (p < 1) {
    const faded = `fill="currentColor" opacity="${f(1 - p)}"`;
    out += rect(w * 0.2, mix(ht * 0.02, -ht * 0.2), w * 0.6, ht * 0.1, bar, faded);
    out += rect(w * 0.2, mix(ht * 0.88, ht * 1.1), w * 0.6, ht * 0.1, bar, faded);
  }
  const left = mix(w * 0.04, 0), top = mix(ht * 0.2, 0), right = mix(w * 0.96, w), bottom = mix(ht * 0.8, ht);
  if (p < 1) {
    const stroke = w * 0.07;
    out += rect(left + stroke / 2, top + stroke / 2, right - left - stroke, bottom - top - stroke, w * 0.14,
      `fill="none" stroke="currentColor" stroke-width="${f(stroke)}" opacity="${f(1 - p)}"`);
  }
  const inset = mix(w * 0.18, w * 0.06);
  out += rect(left + inset, mix(top + ht * 0.14, ht * 0.1), mix(w * 0.3, w * 0.46), mix(ht * 0.1, ht * 0.17), bar, 'fill="currentColor"');
  const lineHeight = mix(ht * 0.07, ht * 0.1);
  const firstLine = mix(top + ht * 0.37, ht * 0.43);
  const gap = ht * 0.21;
  [0.88, 0.76, 0.58].forEach((long, k) => {
    const shown = k === 0 ? 1 : Math.min(1, Math.max(0, (p - 0.25 - 0.2 * k) / 0.35));
    if (shown <= 0) return;
    const length = k === 0 ? mix(w * 0.5, w * long) : w * long;
    out += rect(left + inset, firstLine + gap * k * mix(0.6, 1), length, lineHeight, bar, `fill="currentColor" opacity="${f(shown)}"`);
  });
  return `<svg viewBox="0 0 16 16" width="16" height="16" aria-hidden="true" style="overflow:hidden">${out}</svg>`;
}

/**
 * The switch between simple lookup and the full one, its picture the layout in view, growing from
 * one to the other as the switch is made; on, in the theme's colour, while the full lookup is up.
 */
export class LayoutSwitch {
  readonly element = h('button', 'icon layout-switch');
  private full = 0;

  constructor(onClick: () => void) {
    this.element.addEventListener('click', onClick);
    this.draw(0);
  }

  /** How far it is to the full lookup, 0 to 1. */
  draw(full: number) {
    this.full = full;
    this.element.innerHTML = layoutIcon(full);
    this.element.style.setProperty('--full', `${(full * 100).toFixed(1)}%`);
    const hint = full > 0.5 ? tr('Back to simple lookup') : tr('Full lookup');
    this.element.dataset.hint = hint;
    this.element.setAttribute('aria-label', hint);
  }

  get at() {
    return this.full;
  }
}

/** Simple lookup's parts, wherever they're drawn: the panel's card, the popup and the preview. */
export const SIMPLE_STYLES = `
.simple { display: flex; flex-direction: column; color: var(--onSurface); }
.simple .s-top { position: relative; display: flex; align-items: center; height: 20px; }
.simple .s-reading {
  flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  font: 500 14px/20px var(--ui-font); letter-spacing: 0.1px; color: var(--onSurfaceVariant);
}
.simple .s-word { font-size: 28px; line-height: 36px; }
.simple .s-meaning { margin-top: 8px; font: 400 16px/24px var(--ui-font); letter-spacing: 0.3px; overflow-wrap: anywhere; }
.simple .s-meaning.short { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.s-buttons { display: flex; align-items: center; gap: 14px; padding-top: 14px; }

/* the marks: a faint shade under the pointer, past each one's edges, and what it means to their left */
.marks { position: relative; display: flex; gap: 8px; margin-left: 12px; flex: none; }
.marks .mark { position: relative; width: 16px; height: 16px; display: flex; color: var(--onSurfaceVariant); }
.marks .mark.common { color: var(--primary); }
.marks .mark.rude { color: var(--error); }
.marks .mark::before {
  content: ''; position: absolute; inset: -4px; border-radius: 6px; background: var(--onSurface);
  opacity: 0; transition: opacity ${MARK_FADE_MS}ms ${EASE};
}
.marks .mark:hover::before { opacity: 0.1; }
.marks .mark svg { position: relative; }
.marks .kana-box {
  position: relative; width: 16px; height: 16px; box-sizing: border-box; border: 1.5px solid currentColor; border-radius: 4px;
  display: flex; align-items: center; justify-content: center; font: 600 10px/10px var(--ui-font);
}
.mark-hint {
  max-width: min(260px, 45vw); overflow-wrap: anywhere;
  position: absolute; right: calc(100% + 10px); top: 50%; transform: translate(12%, -50%); white-space: normal; width: max-content; pointer-events: none;
  padding: 5px 8px; border-radius: 6px; background: var(--onSurface); color: var(--surface); box-shadow: 0 2px 8px rgba(0, 0, 0, 0.3);
  font: 500 12px/16px var(--ui-font); letter-spacing: 0.5px; opacity: 0; z-index: 2;
  transition: opacity ${MARK_FADE_MS}ms ${EASE}, transform ${MARK_FADE_MS}ms ${EASE};
}
.mark-hint.shown { opacity: 1; transform: translate(0, -50%); }

/* Save word: a pill with a + that bends into a ✓, its words rolling, its key tucking away */
button.save-word, button.save-word:hover {
  border: none; background: none; padding: 0; margin: 0; display: block; color: inherit; cursor: pointer; flex: none; border-radius: 999px;
  font: 500 14px/20px var(--ui-font); letter-spacing: 0.1px; transition: scale 0.12s ${EASE};
}
button.save-word:active:not(:disabled) { scale: 0.96; }
button.save-word:disabled { cursor: default; }
.sw-pill {
  position: relative; display: flex; align-items: stretch; overflow: hidden; border-radius: 999px; border: 1px solid transparent;
  padding: 6px 6px 6px 12px;
}
.sw-hover, .sw-tint { position: absolute; pointer-events: none; }
.sw-hover { inset: 0; }
.save-word:hover:not(:disabled) .sw-hover, .save-dot:hover:not(:disabled) .sw-hover { background: color-mix(in srgb, var(--onSurface) 6%, transparent); }
.sw-tint { border-radius: 50%; background: color-mix(in srgb, var(--primary) 14%, transparent); }
.sw-mark { position: relative; width: 12px; height: 12px; align-self: center; flex: none; margin-right: 8px; }
.sw-words { position: relative; display: grid; overflow: visible; clip-path: inset(0 -100%); white-space: nowrap; }
.sw-words > span { grid-area: 1 / 1; }
.sw-key { position: relative; display: flex; justify-content: flex-end; overflow: hidden; flex: none; }
.sw-key[hidden] { display: none; }
.sw-cap {
  min-width: 20px; box-sizing: border-box; height: 20px; padding: 0 6px; border-radius: 999px; flex: none;
  display: flex; align-items: center; justify-content: center;
  background: color-mix(in srgb, var(--onSurface) 7%, transparent); color: var(--onSurfaceVariant); font: 500 11px/16px var(--ui-font);
}
.sw-end { flex: none; }
button.save-dot, button.save-dot:hover {
  position: relative; display: block; width: 22px; height: 22px; flex: none; padding: 0; margin: 0; border-radius: 50%; overflow: hidden;
  border: 1px solid transparent; box-sizing: border-box; background: none; cursor: pointer; transition: scale 0.12s ${EASE};
}
button.save-dot:active:not(:disabled) { scale: 0.92; }
button.save-dot:disabled { cursor: default; }
.save-dot .sw-tint { inset: 0; }
.save-dot svg { position: absolute; inset: -1px; width: 22px; height: 22px; }

/* the switch: in the theme's colour as the full lookup comes up */
button.layout-switch {
  color: color-mix(in srgb, var(--primary) var(--full, 0%), var(--onSurfaceVariant));
  background: color-mix(in srgb, var(--primary) calc(var(--full, 0%) * 0.16), transparent);
}
button.layout-switch:hover {
  color: color-mix(in srgb, var(--primary) var(--full, 0%), var(--onSurface));
  background: color-mix(in srgb, var(--primary) calc(var(--full, 0%) * 0.16), color-mix(in srgb, var(--onSurface) 8%, transparent));
}
`;
