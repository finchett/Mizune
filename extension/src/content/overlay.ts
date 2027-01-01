// What Mizune draws over the site's video: the line, the lookup above it, a notice, and a
// prompt. It lives in a shadow root, so the site's styles can't reach it, and sits in the
// full-screen element when there is one, so it stays in view.
import { localise, tr } from '../language';
import { paintWords } from './vocabulary';
import { origin, placeInPage, placingInPage } from './origin';
import { Colors, Entry } from '../shared';
import { CONTROL_STYLES } from './controls';
import { EPISODE_STYLES } from './episodes';
import { renderLookup, Shown } from './lookup-view';
import { MOTION } from './motion';
import { LayoutSwitch, plainOf, SaveButtons, SaveWord, SaveWordState, simpleWords, SIMPLE_STYLES } from './simple-view';
import { TRANSCRIPT_STYLES } from './transcript';
import { Making, MakingCard, MAKING_STYLES } from './making';
import { MENU_STYLES } from './menu';
import { PANEL_STYLES } from './panel';
import { STYLES } from './styles';
import { TUTORIAL_STYLES } from './tutorial';
import { h } from '../dom';
import { luminance } from '../themes';

/** How long the overlay takes to fade out of a card's take (styles.ts .root), and a little more. */
const CAPTURE_FADE = 280;
/** The page's class (and its style's id) while the pointer's put away for a picture of the tab. */
const NO_POINTER = 'mizune-no-pointer';

export interface OverlayEvents {
  /** A character of the line was clicked. */
  point(index: number): void;
  /** The pointer's on a character of the line; -1 once it's on none of them. */
  hover(index: number): void;
  select(start: number, end: number): void;
  /** The pointer left both the line and the lookup. */
  leave(): void;
  add(entry: Entry): void;
  remove(entry: Entry): void;
  file(file: File): void;
  /** Simple lookup's switch: to the full lookup, or back. */
  toggleSimple(): void;
}

/** With simple lookup on: Save word for an entry, with cards on. */
export interface SimpleLookup {
  save(entry: Entry): SaveWordState | null;
}

/** Over the video, between simple lookup's entry and the full lookup's: the box's change of size. */
const POPUP_SWITCH_MS = 300;

export interface PromptButton {
  label: string;
  main?: boolean;
  href?: string;
  run?: () => void;
}

/** A dialog about a card: what's wrong, how to put it right, and what it's waiting for meanwhile. */
export interface DialogSpec {
  title: string;
  body: string;
  /** A line with a spinner under the body: what it's waiting for. */
  waiting?: string;
  /** Something to copy, such as an add-on's code. */
  code?: { label: string; value: string };
  /** The steps "Show me how" opens to, each words or words and a picture. */
  steps?: (string | Node | (string | Node)[])[];
  /** "Don't show this again", which calls this as it's ticked or unticked. */
  quiet?: (quiet: boolean) => void;
  buttons: PromptButton[];
}

export const POPUP_MESSAGES = {
  noDictionaries: 'No dictionaries yet. Import a Yomitan dictionary in Mizune, under Settings › Dictionaries.',
  noLocalDictionaries: 'No dictionaries yet. Add one in the extension’s options.',
  nothingFound: 'Nothing to look up here. Point at another word to try another spot.',
};

export class Overlay {
  private host = document.createElement('mizune-overlay');
  private shadow = this.host.attachShadow({ mode: 'open' });
  /** The app's gutter around the video's card, on a site whose player Mizune makes one of. */
  private frame = h('div', 'frame');
  private root = h('div', 'root');
  private stack = h('div', 'stack');
  private lookupBox = h('div', 'lookup-box');
  private lookupCard = h('div', 'lookup-card');
  private lookup = h('div', 'lookup');
  private layoutSwitch: LayoutSwitch;
  private saveWords = new SaveButtons((state) => new SaveWord(state));
  /** Which the popup has up: simple lookup's entry or the full lookup; null while it's closed. */
  private popupSimple: boolean | null = null;
  private switchTimer = 0;
  private line = h('div', 'line');
  private noticeEl = h('div', 'notice');
  private promptEl = h('div', 'prompt');
  private drop = h('div', 'drop');
  private noticeTimer = 0;
  private lineText = '';
  private chars: HTMLElement[] = [];
  private anchor = -1;
  private dragged = false;
  private lastPointed = -1;
  private overStack = false;

  constructor(private events: OverlayEvents) {
    // The video, timeline and Japanese word hit targets use physical left-to-right geometry.
    this.host.dir = 'ltr';
    this.localise();
    this.line.lang = 'ja';
    const style = document.createElement('style');
    style.textContent = STYLES + CONTROL_STYLES + PANEL_STYLES + TRANSCRIPT_STYLES + SIMPLE_STYLES + MENU_STYLES + TUTORIAL_STYLES + EPISODE_STYLES + MAKING_STYLES;
    // the switch, one for both, pinned to the corner, so it goes with it as the box changes size
    this.layoutSwitch = new LayoutSwitch(() => this.events.toggleSimple());
    this.lookupCard.append(this.lookup, this.layoutSwitch.element);
    this.lookupBox.append(this.lookupCard);
    this.stack.append(this.lookupBox, this.line);
    this.root.append(this.stack, this.noticeEl, this.promptEl, this.drop);
    this.shadow.append(style, this.frame, this.root);
    this.frame.hidden = true;
    this.lookupBox.hidden = true;
    this.line.hidden = true;
    this.noticeEl.hidden = true;
    this.promptEl.hidden = true;
    this.drop.hidden = true;

    // clicks on Mizune's parts stay with Mizune, rather than pausing the site's player
    for (const type of ['pointerdown', 'mousedown', 'mouseup', 'click', 'dblclick', 'wheel', 'contextmenu']) {
      this.root.addEventListener(type, (e) => {
        if ((e.target as HTMLElement) !== this.root) e.stopPropagation();
      });
    }
    // a click leaves no focus on Mizune's buttons, or Space (the site's play and pause) would press one again
    this.root.addEventListener('mousedown', (e) => {
      if ((e.target as HTMLElement).closest?.('button')) e.preventDefault();
    });
    // the prompt's too
    for (const type of ['pointerdown', 'mousedown', 'mouseup', 'click', 'dblclick', 'wheel', 'contextmenu']) {
      this.promptEl.addEventListener(type, (e) => e.stopPropagation());
    }
    this.stack.addEventListener('pointerenter', () => (this.overStack = true));
    this.stack.addEventListener('pointerleave', () => {
      this.overStack = false;
      this.lastPointed = -1;
      this.events.leave();
    });
    this.line.addEventListener('pointermove', (e) => this.onLineMove(e));
    this.line.addEventListener('pointerleave', () => {
      this.lastPointed = -1;
      this.events.hover(-1);
    });
    this.line.addEventListener('pointerdown', (e) => {
      const index = this.charAt(e);
      if (index < 0) return;
      this.anchor = index;
      this.dragged = false;
      this.line.setPointerCapture(e.pointerId);
    });
    this.line.addEventListener('pointerup', (e) => {
      const from = this.anchor;
      this.anchor = -1;
      if (from < 0) return;
      const to = this.charAt(e);
      this.chars.forEach((c) => c.classList.remove('sel'));
      if (this.dragged && to >= 0 && to !== from) this.events.select(Math.min(from, to), Math.max(from, to) + 1);
      else this.events.point(from);
    });
    this.lookup.addEventListener('wheel', (e) => e.stopPropagation(), { passive: true });
  }

  localise() {
    for (const element of [this.noticeEl, this.promptEl, this.lookup, this.drop]) localise(element);
  }

  // ---- placement ----------------------------------------------------------------------------

  attach() {
    const parent = document.fullscreenElement ?? document.documentElement;
    if (this.host.parentNode !== parent) parent.append(this.host);
  }

  /**
   * Where Mizune's player is a box in the site's page (YouTube's player), everything of the
   * overlay's goes from the page's corner, and scrolls with it. Under the site's own bar across the
   * top, which stays over the page as it scrolls, and its menus (YouTube's are over 2020).
   */
  inPage(on: boolean) {
    // (a transform, so what's fixed in the overlay is fixed to it. Not cut at the page's width: a box
    // of no height cut on one side takes no pointer, in Chrome, though it's seen)
    const page = {
      position: 'absolute', left: '0', top: '0', width: '100%', height: '0', 'z-index': '2019', transform: 'translate(0, 0)',
    };
    for (const [prop, value] of Object.entries(page)) {
      if (on) this.host.style.setProperty(prop, value, 'important');
      else this.host.style.removeProperty(prop);
    }
    placeInPage(on ? this.host : null);
  }

  detach() {
    this.host.remove();
  }

  /**
   * Over the part of [video] (its box in the viewport) that's on screen, so a page scrolled
   * part way down the video still shows its line.
   */
  place(video: DOMRect) {
    // in the page, it's over all of the player's box, as that scrolls
    const inPage = placingInPage();
    const top = inPage ? video.top : Math.max(video.top, 0), bottom = inPage ? video.bottom : Math.min(video.bottom, innerHeight);
    const o = origin();
    const rect = { left: video.left - o.x, top: top - o.y, width: video.width, height: Math.max(0, bottom - top) };
    const s = this.root.style;
    s.left = `${px(rect.left)}px`;
    s.top = `${px(rect.top)}px`;
    s.width = `${px(rect.width)}px`;
    s.height = `${px(rect.height)}px`;
    // as the app: clear of the bottom, and the lookup at most half the picture
    this.root.style.setProperty('--rest', `${Math.max(32, rect.height * 0.08)}px`);
    this.root.style.setProperty('--lookup-height', `${Math.min(360, rect.height * 0.5)}px`);
  }

  /**
   * Makes the video a card, as the app's player: the overlay over [card] (the video's box, stood in
   * from its edges), rounded, in the gutter's colour all round. Null: the video as the site has it.
   */
  card(card: DOMRect | null, within: DOMRect | null = null) {
    this.frame.hidden = !card;
    this.root.classList.toggle('in-card', !!card);
    if (!card) return;
    const o = origin();
    const s = this.frame.style;
    s.left = `${px(card.left - o.x)}px`;
    s.top = `${px(card.top - o.y)}px`;
    s.width = `${px(card.width)}px`;
    s.height = `${px(card.height)}px`;
    // the gutter goes as far as [within] (the site's player, in its page), else to the window's edges
    s.clipPath = within
      ? `inset(${px(within.top - card.top)}px ${px(card.right - within.right)}px ${px(card.bottom - within.bottom)}px ${px(within.left - card.left)}px)`
      : '';
  }

  /** Puts [element] (Mizune's controls) over the video, under the notices and prompts. */
  mount(element: HTMLElement) {
    if (element.parentNode !== this.root) this.root.insertBefore(element, this.noticeEl);
  }

  /** Puts [element] (the study panel) beside the video, outside its box. */
  mountBeside(element: HTMLElement) {
    if (element.parentNode !== this.shadow) this.shadow.append(element);
  }

  /**
   * No pointer over the video, Mizune's parts of it or the page's: a recording of the tab has the
   * pointer in it, so it's put away for the moment a card's picture is taken from one.
   */
  hidePointer(hide: boolean) {
    this.root.classList.toggle('no-pointer', hide);
    document.documentElement.classList.toggle(NO_POINTER, hide);
    if (hide && !document.getElementById(NO_POINTER)) {
      const style = document.createElement('style');
      style.id = NO_POINTER;
      style.textContent = `html.${NO_POINTER}, html.${NO_POINTER} * { cursor: none !important; }`;
      (document.head ?? document.documentElement).append(style);
    }
  }

  /** No pointer over Mizune's parts of the video, while the app would hide it. */
  hideCursor(hide: boolean) {
    this.root.classList.toggle('no-cursor', hide);
  }

  /**
   * The line rises above the bar while that's up, as in the app, but never moves out from under
   * the pointer or from under its lookup: there it waits for them to be left.
   */
  raiseLine(up: boolean) {
    if (this.overStack || this.lookupOpen) return;
    this.root.classList.toggle('bar-up', up);
  }

  /** Scrolling areas show a thin scrollbar, as the styles have it under this attribute. */
  scrollbars(on: boolean) {
    this.host.toggleAttribute('data-scrollbars', on);
  }

  /** Whether the theme's surface is light, for what's drawn differently on one. */
  light = false;

  theme(colors: Colors) {
    // on the host, so the panel beside the video has them too
    for (const [name, value] of Object.entries(colors)) this.host.style.setProperty(`--${name}`, value);
    // a menu's card, a shade lighter than the surface: a little on a dark theme, more on a light one (PlayerMenu.kt)
    const dark = luminance(colors.surface) < 0.5;
    this.light = !dark;
    this.host.style.setProperty('--amber', dark ? '#ffca75' : '#875000');
    // what the panel's card sits on: black on a dark theme, as the app's gutter (PlayerScreen.kt)
    this.host.style.setProperty('--gutter', dark ? '#000' : colors.surfaceVariant);
    this.host.style.setProperty('--raised', `color-mix(in srgb, ${colors.surface} ${dark ? 95 : 40}%, #fff)`);
    // simple lookup's card, a step off the panel: the more for a panel at or near black (SimpleLookup.kt's cardShade)
    this.host.style.setProperty('--card-shade', luminance(colors.surface) < 0.01 ? '9%' : '5%');
  }

  /**
   * Out of the way while the tab is captured for a card's picture: at once for a still, or with
   * [fade] for a line's take, answering once it's faded.
   */
  setCapturing(on: boolean, fade = false): Promise<void> {
    this.root.classList.toggle('instant', !fade);
    this.root.classList.toggle('capturing', on);
    this.promptEl.classList.toggle('out', on);
    // the card being made's corners are round its picture: square for the moment it's taken
    this.makingNow?.element.classList.toggle('capturing', on);
    return fade ? new Promise((resolve) => setTimeout(resolve, CAPTURE_FADE)) : Promise.resolve();
  }

  /** Out of the way while a card's line is played again, but for the notice saying so: answers once faded. */
  taking(on: boolean): Promise<void> {
    this.root.classList.toggle('taking', on);
    this.promptEl.classList.toggle('out', on);
    return new Promise((resolve) => setTimeout(resolve, on ? CAPTURE_FADE : 0));
  }

  // ---- the line -----------------------------------------------------------------------------

  /** [peek] is the translation while peeking, or what to say for want of one. */
  showLine(text: string, size: number, highlight: [number, number] | null, peek: string | { none: string } | undefined) {
    this.line.hidden = false;
    this.line.style.fontSize = `${size}px`;
    if (peek !== undefined) {
      // peeking: the line in the peek language instead
      this.lineText = '';
      this.chars = [];
      const span = typeof peek === 'string' ? h('div', 'peek', peek) : h('div', 'peek none', peek.none);
      if (typeof peek === 'string') span.dir = 'auto';
      else localise(span);
      this.line.removeAttribute('lang');
      this.line.replaceChildren(span);
      return;
    }
    this.line.lang = 'ja';
    if (text !== this.lineText) {
      this.lineText = text;
      this.hovered = null;
      this.chars = [...text].map((ch, i) => {
        if (ch === '\n') return h('br') as unknown as HTMLElement;
        const span = h('span', 'c', ch);
        span.dataset.i = String(i);
        return span;
      });
      this.line.replaceChildren(...this.chars);
    }
    paintWords(text, this.chars, true);
    this.chars.forEach((c, i) => {
      const lit = !!highlight && i >= highlight[0] && i < highlight[1];
      c.classList.toggle('hl', lit);
      c.classList.toggle('first', lit && i === highlight![0]);
      c.classList.toggle('last', lit && i === highlight![1] - 1);
    });
  }

  hideLine() {
    this.line.hidden = true;
  }

  private charAt(e: PointerEvent): number {
    const target = this.shadow.elementFromPoint?.(e.clientX, e.clientY) as HTMLElement | null;
    const el = target?.dataset?.i != null ? target : (e.target as HTMLElement);
    const index = el?.dataset?.i;
    return index == null ? -1 : Number(index);
  }

  private onLineMove(e: PointerEvent) {
    const index = this.charAt(e);
    if (this.anchor >= 0) {
      if (index >= 0 && index !== this.anchor) this.dragged = true;
      const [a, b] = [Math.min(this.anchor, index), Math.max(this.anchor, index)];
      this.chars.forEach((c, i) => c.classList.toggle('sel', this.dragged && index >= 0 && i >= a && i <= b));
      return;
    }
    // the word there lights; a click is what looks it up
    if (index !== this.lastPointed) {
      this.lastPointed = index;
      this.events.hover(index);
    }
  }

  /** The characters of the word under the pointer, lit as one to click; null for none. */
  private hovered: [number, number] | null = null;

  hoverWord(range: [number, number] | null) {
    this.hovered = range;
    this.chars.forEach((c, i) => {
      const lit = !!range && i >= range[0] && i < range[1];
      c.classList.toggle('hv', lit);
      c.classList.toggle('hv-first', lit && i === range![0]);
      c.classList.toggle('hv-last', lit && i === range![1] - 1);
    });
  }

  // ---- the lookup ---------------------------------------------------------------------------

  /**
   * The lookup over the video: with [simple], simple lookup's entry, else the full lookup.
   * Switching between them, the box keeps its width and goes to the other's height, from the
   * bottom, its line, up, as one fades into the other; so the switch, in its corner, stays put.
   */
  showLookup(result: Shown, isAdded: (entry: Entry) => boolean, cardsOn: boolean, busy: boolean, simple: SimpleLookup | null = null) {
    // simple lookup's only once there's something to show: a question mark or a name has no entry,
    // and a box over the video saying so is just in the way
    const found = simple && typeof result === 'object' ? plainOf(result) : null;
    if (simple && typeof result === 'object' && !found) {
      if (this.popupSimple !== null) this.closeLookup();
      return;
    }
    const switching = this.popupSimple !== null && this.popupSimple !== !!simple;
    const before = switching ? this.lookup.offsetHeight : 0;
    if (switching) {
      // the one going, fading out over the one coming, which fades in after it
      const leaving = h('div', 'lookup-leaving');
      leaving.append(...this.lookup.childNodes);
      this.lookupCard.prepend(leaving);
      void leaving.offsetHeight;
      leaving.classList.add('gone');
      setTimeout(() => leaving.remove(), POPUP_SWITCH_MS / 2);
    }
    this.lookupBox.hidden = false;
    this.popupSimple = !!simple;
    this.layoutSwitch.draw(simple ? 0 : 1);
    this.lookup.classList.toggle('simple-pop', !!simple);
    if (simple && found) {
      const box = h('div', 'pop-entry');
      const state = simple.save(found.entry);
      const button = state ? this.saveWords.for(found.entry, state) : null;
      this.saveWords.keepOnly(new Set(button ? [button] : []));
      const buttons = h('div', 's-buttons');
      if (button) buttons.append(button.element);
      box.append(simpleWords(found, false), buttons);
      this.lookup.replaceChildren(box);
    } else {
      renderLookup(this.lookup, result, POPUP_MESSAGES, isAdded, cardsOn, busy, this.events);
    }
    if (switching) this.switchSize(before);
  }

  /** The box from [before]'s height to its own, as the entry coming fades in. */
  private switchSize(before: number) {
    clearTimeout(this.switchTimer);
    const s = this.lookup.style;
    s.height = '';
    s.transition = 'none';
    const after = this.lookup.offsetHeight;
    s.height = `${before}px`;
    this.lookup.classList.add('coming');
    void this.lookup.offsetHeight;
    s.transition = '';
    s.height = `${after}px`;
    this.lookup.classList.remove('coming');
    this.switchTimer = window.setTimeout(() => (s.height = ''), POPUP_SWITCH_MS);
  }

  closeLookup() {
    this.lookupBox.hidden = true;
    this.popupSimple = null;
    this.lookup.replaceChildren();
    this.lookup.scrollTop = 0;
  }

  get lookupOpen() {
    return !this.lookupBox.hidden;
  }

  // ---- notices and prompts ------------------------------------------------------------------

  /**
   * Says what a key or a card just did, as the app's notice: it fades in, stays a moment and fades
   * away. An error stays to be read, and one with a button for long enough to press it. With
   * [spinner], it's something still going on.
   */
  notice(text: string, options: { error?: boolean; action?: PromptButton; stay?: boolean; spinner?: boolean; recording?: boolean; long?: boolean } = {}) {
    clearTimeout(this.noticeTimer);
    if (this.noticeEl.hidden) {
      // from nothing, so it has something to fade in from
      this.noticeEl.classList.add('fading');
      this.noticeEl.hidden = false;
      void this.noticeEl.offsetWidth;
    }
    this.noticeEl.classList.remove('fading');
    this.noticeEl.classList.toggle('error', !!options.error);
    this.noticeEl.replaceChildren(h('span', undefined, text));
    if (options.spinner) this.noticeEl.prepend(h('span', 'spin'));
    if (options.recording) this.noticeEl.prepend(h('span', 'rec'));
    if (options.action) {
      const button = h('button', options.action.main === false ? 'plain' : undefined, options.action.label);
      button.addEventListener('click', () => {
        this.noticeEl.hidden = true;
        options.action!.run?.();
      });
      this.noticeEl.append(button);
    }
    if (options.stay) return;
    this.noticeTimer = window.setTimeout(() => {
      this.noticeEl.classList.add('fading');
      this.noticeTimer = window.setTimeout(() => (this.noticeEl.hidden = true), MOTION.noticeOut);
    }, options.action || options.long ? 7000 : options.error ? 4000 : MOTION.noticeStays);
  }

  prompt(title: string, body: string, buttons: PromptButton[], chooseFile = false) {
    const heading = h('h2', undefined, title);
    const text = h('p', undefined, body);
    const row = h('div', 'buttons');
    if (chooseFile) {
      const input = h('input');
      input.type = 'file';
      input.accept = '.srt,.ass,.ssa,.vtt,.ttml,.dfxp,.xml';
      input.hidden = true;
      input.addEventListener('change', () => {
        const file = input.files?.[0];
        if (file) this.events.file(file);
      });
      const choose = h('button', 'main', tr('Choose a file…'));
      choose.addEventListener('click', () => input.click());
      row.append(input, choose);
    }
    for (const b of buttons) {
      if (b.href) {
        const a = h('a', b.main ? 'button main' : 'button', b.label);
        a.href = b.href;
        a.target = '_blank';
        a.rel = 'noopener';
        row.append(a);
      } else {
        const button = h('button', b.main ? 'main' : undefined, b.label);
        button.addEventListener('click', () => b.run?.());
        row.append(button);
      }
    }
    this.promptEl.replaceChildren(heading, text, row);
    this.promptEl.hidden = false;
    this.asking = chooseFile ? 'file' : 'prompt';
  }

  /** What's in the prompt's place: a question (for a subtitle file, say), or a card's dialog. */
  private asking: 'prompt' | 'file' | 'dialog' = 'prompt';

  /** A new subtitle track answers only the question about choosing a file. */
  closeFileQuestion() {
    if (this.asking === 'file') this.closePrompt();
  }

  /** Puts the notice away now, if it's the one saying [text] (or any, without [text]). */
  closeNotice(text?: string) {
    if (text != null && this.noticeEl.textContent !== text && !this.noticeEl.textContent?.startsWith(text)) return;
    clearTimeout(this.noticeTimer);
    this.noticeEl.hidden = true;
  }

  closePrompt() {
    this.promptEl.hidden = true;
  }

  get promptOpen() {
    return !this.promptEl.hidden;
  }

  /** A card's dialog ([DialogSpec]), in the prompt's place; it grows to fit, and never scrolls. */
  dialog(spec: DialogSpec) {
    const parts: Node[] = [h('h2', undefined, spec.title), h('p', undefined, spec.body)];
    if (spec.code) {
      const code = h('div', 'code');
      const copy = h('button', undefined, tr('Copy'));
      copy.addEventListener('click', () => {
        navigator.clipboard.writeText(spec.code!.value).then(() => (copy.textContent = tr('Copied')), () => {});
      });
      code.append(h('span', 'label', spec.code.label), h('span', 'value', spec.code.value), copy);
      parts.push(code);
    }
    if (spec.waiting) {
      const waiting = h('div', 'waiting');
      waiting.append(h('span', 'spin'), h('span', undefined, spec.waiting));
      parts.push(waiting);
    }
    if (spec.steps?.length) {
      const how = h('details', 'how');
      const list = h('ol');
      for (const step of spec.steps) {
        const item = h('li');
        const words = h('div');
        words.append(...(Array.isArray(step) ? step : [step]));
        item.append(words);
        list.append(item);
      }
      how.append(h('summary', undefined, tr('Show me how')), list);
      parts.push(how);
    }
    const row = h('div', 'buttons');
    if (spec.quiet) {
      const label = h('label', 'tick');
      const box = h('input');
      box.type = 'checkbox';
      box.addEventListener('change', () => spec.quiet!(box.checked));
      label.append(box, tr('Don’t show this again'));
      row.append(label);
    }
    for (const b of spec.buttons) {
      if (b.href) {
        const a = h('a', b.main ? 'button main' : 'button', b.label);
        a.href = b.href;
        a.target = '_blank';
        a.rel = 'noopener';
        if (b.run) a.addEventListener('click', () => b.run!());
        row.append(a);
      } else {
        const button = h('button', b.main ? 'main' : undefined, b.label);
        button.addEventListener('click', () => b.run?.());
        row.append(button);
      }
    }
    parts.push(row);
    this.asking = 'dialog';
    this.promptEl.replaceChildren(...parts);
    this.promptEl.hidden = false;
  }

  /**
   * The card being made, over [box] (the video's area), above everything else of Mizune's: the
   * panel beside the video too, which it dims with the rest.
   */
  making(spec: MakingCard, box: DOMRect): Making {
    const making = new Making(spec, box);
    this.makingNow = making;
    this.shadow.append(making.element);
    making.open();
    return making;
  }

  /** The card being made, if one is. */
  private makingNow: Making | null = null;

  showDrop(on: boolean) {
    this.drop.hidden = !on;
  }
}

/** [n] to a hundredth of a pixel, so what's set stays the same while nothing's moved. */
const px = (n: number) => Math.round(n * 100) / 100;
