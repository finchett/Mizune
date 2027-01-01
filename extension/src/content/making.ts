// The card being made, over the dimmed video. The video goes into the card's picture first, and the
// card grows out from round it; then the card plays its line, as Anki plays a card's sound: the line
// lights up as it's said, the word catches as it's reached, and the word and its meaning open out
// under it once it's done. It stays till it's closed: to carry on watching (Continue, or the play
// key), or just closed (Esc, a click off it), the video left as it was. Its picture is a hole the video shows through: Netflix's own
// video is moved into it to play the line again (it can't be drawn anywhere else), so what's in the
// hole is what the card's picture is taken from, and nothing of Mizune's is over it. A video that
// can't be moved is drawn into it instead, and the card's picture shown there once it's taken.
import { tr } from '../language';
import { h } from '../dom';
import { EASE } from './motion';
import { origin } from './origin';

export interface MakingCard {
  sentence: string;
  /** Where the word is in the sentence: [start, end). */
  word: [number, number] | null;
  expression: string;
  reading: string;
  definition: string;
  /** The show and the line's time. */
  source: string;
  /** The deck it goes into, where the app says. */
  deck?: string;
  /** The picture's width over its height; 0 for a card without one. */
  aspect: number;
}

export type MakingState = 'making' | 'recording' | 'adding' | 'added';
/** How a card that's in was closed: to carry on watching, or just closed, the video as it was. */
export type Closed = 'continue' | 'close';


/** Space round the card in the box it's in, and inside it. */
const MARGIN = 28;
const PAD = 10;
/** The picture's corners, and the card's round them (equally far in from both edges). */
const INNER_RADIUS = 16;
const OUTER_RADIUS = INNER_RADIUS + PAD;
/** How far inside the picture's place a recording of it keeps, so its rounded corners aren't in it. */
export const PICTURE_INSET = Math.ceil(INNER_RADIUS * (1 - Math.SQRT1_2)) + 1;
/** As wide as the card's picture gets, which is as sharp as it's taken. */
const MAX_PICTURE = 640;
const MIN_WIDTH = 340;
/** How long the video takes to go into the card's picture, the card to grow round it, and to go. */
export const MAKING_IN = 360;
const MAKING_GROW = 380;
/** How long the video takes to go back to where it was. */
export const MAKING_OUT = 340;
/** How long the card takes to fade from round it, as it goes. */
const MAKING_FADE = 180;
/** A beat between the card's having come in and its line's playing. */
const MAKING_BEAT = 100;
/** From its coming to its having come in whole. */
export const MAKING_OPEN = MAKING_IN + MAKING_GROW;

export class Making {
  readonly element = h('div', 'making');
  /** Over the page round the card: the pointer's shown over it, and a click on it closes the card, not the page's. */
  private catcher = h('div', 'making-catch');
  private veil = h('div', 'making-veil');
  private card = h('div', 'making-card');
  private paint = h('div', 'making-paint');
  private slot = h('div', 'making-slot');
  private line = h('div', 'making-line');
  private word: HTMLElement | null = null;
  /** How far through the line the word is said (about: where it is in it). */
  private wordAt = 1;
  private play = h('button', 'making-play');
  /** Plays its line again, from its play button, once it's in. */
  onPlay: (() => void) | null = null;
  private stateText = h('span', 'making-state');
  private icon = h('span', 'making-icon');
  private doneButton = h('button', 'making-done');
  private drawing = 0;
  private sweeping = 0;
  private closed = false;
  /** Called as it goes, whatever way it goes: whether the video's going back from its picture. */
  onClose: (() => boolean) | null = null;
  private goneThen: (() => void)[] = [];
  private gone = false;

  /** Does [then] once it's gone, the video back where it was (straight away if it is). */
  whenGone(then: () => void) {
    if (this.gone) then();
    else this.goneThen.push(then);
  }

  constructor(private spec: MakingCard, private box: DOMRect) {
    this.line.lang = 'ja';
    // (inline, so that lit up as far as it's been spoken goes along its first row and on into the next)
    const spoken = h('span', 'making-spoken');
    const [a, b] = spec.word ?? [0, 0];
    if (b > a) {
      this.word = h('b', undefined, spec.sentence.slice(a, b));
      spoken.append(spec.sentence.slice(0, a), this.word, spec.sentence.slice(b));
      this.wordAt = (a + 0.4) / spec.sentence.length;
    } else spoken.textContent = spec.sentence;
    this.line.append(spoken);

    // the word as a dictionary has it: its reading over it, and what it means under
    const word = h('div', 'making-word');
    if (spec.reading && spec.reading !== spec.expression) {
      const reading = h('div', 'making-reading', spec.reading);
      reading.lang = 'ja';
      word.append(reading);
    }
    const target = h('div', 'making-target', spec.expression);
    target.lang = 'ja';
    word.append(target);
    if (spec.definition) word.append(h('div', 'making-definition', spec.definition));

    // (folded away till the line's been played: the card's back, as it were)
    const fold = h('div', 'making-fold');
    fold.append(h('div'));
    fold.firstElementChild!.append(word);

    // its deck, with the play button as Mizune's note type draws it; and what's become of it
    const foot = h('div', 'making-foot');
    // (its deck's name where the app says it; an app from before it did doesn't)
    const deck = h('span', 'making-deck', spec.deck ?? '');
    const state = h('span', 'making-what');
    state.append(this.icon, this.stateText);
    this.doneButton.type = 'button';
    this.doneButton.append(tr('Continue'), h('kbd', undefined, 'Space'));
    this.play.type = 'button';
    this.play.setAttribute('aria-label', tr('Play the line'));
    this.play.addEventListener('click', () => {
      if (this.onPlay && !this.isPlaying) this.onPlay();
    });
    foot.append(this.play, deck, state, this.doneButton);

    this.card.append(this.paint);
    if (spec.aspect > 0) this.card.append(this.slot);
    else this.card.classList.add('no-picture');
    this.card.append(this.line, fold, foot);
    this.element.append(this.catcher, this.veil, this.card);
    this.catcher.addEventListener('pointerdown', (event) => {
      event.preventDefault();
      event.stopPropagation();
      this.finishing?.('close');
    });
    this.setState('making');
  }

  /**
   * Lays the card out in its box (the video's area) once it's on the page, and dims everything but
   * its picture's place; the card itself is only that place till it grows ([grow]).
   */
  open() {
    // (placed as it'll be at its biggest, opened out, which it does downwards into room kept for it)
    this.element.classList.add('measuring', 'turned');
    this.layout();
    this.element.classList.remove('turned');
    this.placeHoles();
    this.element.classList.remove('measuring');
    void this.card.offsetWidth;
    this.element.classList.add('open');
  }

  /** The card, grown out from round its picture (or in, without one); answers once it has. */
  async grow(): Promise<void> {
    if (this.closed) return this.isReady();
    this.element.classList.add('grow');
    await new Promise((r) => setTimeout(r, MAKING_GROW));
    // (unclipped, so its shadow shows)
    if (!this.closed) this.element.classList.add('grown');
    await new Promise((r) => setTimeout(r, MAKING_BEAT));
    this.isReady();
  }

  private isReady!: () => void;
  /** It's come in whole, and a beat's gone by: its line can play. */
  readonly ready = new Promise<void>((done) => (this.isReady = done));

  /**
   * As big as the picture can be, up to [MAX_PICTURE] wide, with the whole card in its box: a
   * picture taller than there's room for is narrower, and the card with it, to its narrowest; a
   * picture narrower than that (a phone's, upright) sits in the middle.
   */
  private layout() {
    const { box, spec } = this;
    const o = origin();
    let width = Math.max(MIN_WIDTH, Math.min(MAX_PICTURE + 2 * PAD, box.width - 2 * MARGIN));
    this.card.style.width = `${Math.round(width)}px`;
    if (spec.aspect > 0) {
      for (let tries = 0; tries < 3; tries++) {
        const inner = width - 2 * PAD;
        const shown = this.slot.offsetHeight;
        const rest = this.card.offsetHeight - shown;
        const height = Math.max(120, Math.min(inner / spec.aspect, box.height - 2 * MARGIN - rest));
        const pictureWidth = Math.min(inner, height * spec.aspect);
        this.slot.style.width = `${Math.round(pictureWidth)}px`;
        this.slot.style.height = `${Math.round(pictureWidth / spec.aspect)}px`;
        const next = Math.max(MIN_WIDTH, Math.min(width, pictureWidth + 2 * PAD));
        if (Math.abs(next - width) < 1 && Math.abs(this.slot.offsetHeight - shown) < 1) break;
        width = next;
        this.card.style.width = `${Math.round(width)}px`;
      }
    }
    const w = this.card.offsetWidth, ht = this.card.offsetHeight;
    this.card.style.left = `${Math.round(box.left + (box.width - w) / 2 - o.x)}px`;
    this.card.style.top = `${Math.round(box.top + Math.max(MARGIN, (box.height - ht) / 2) - o.y)}px`;
  }

  /** The dimming over everything but the picture, the card's own colour round it, and the card cut to it till it grows. */
  private placeHoles() {
    const o = origin();
    // (the whole window, from wherever Mizune's overlay is put in the page)
    Object.assign(this.catcher.style, { left: `${-o.x}px`, top: `${-o.y}px`, width: `${innerWidth}px`, height: `${innerHeight}px` });
    const card = this.card.getBoundingClientRect();
    const hole = this.spec.aspect > 0 ? this.slot.getBoundingClientRect() : null;
    this.hole = hole;
    const v = this.veil.style, p = this.paint.style, c = this.card.style;
    if (!hole) {
      // no picture: nothing to see through, so everything's dimmed, under the card too (it's its
      // own colour, over the dimming). (Not measured round the card: it's on its way in, smaller
      // and lower, and opens out after.)
      v.left = `${card.left + card.width / 2 - o.x}px`;
      v.top = `${card.top + card.height / 2 - o.y}px`;
      v.width = v.height = '0px';
      p.inset = '0';
      return;
    }
    v.left = `${hole.left - o.x}px`;
    v.top = `${hole.top - o.y}px`;
    v.width = `${hole.width}px`;
    v.height = `${hole.height}px`;
    const [t, l] = [hole.top - card.top, hole.left - card.left];
    const [r, b] = [card.right - hole.right, card.bottom - hole.bottom];
    p.left = `${l}px`;
    p.top = `${t}px`;
    p.width = `${hole.width}px`;
    p.height = `${hole.height}px`;
    c.setProperty('--hole', `inset(${t}px ${r}px ${b}px ${l}px round ${INNER_RADIUS}px)`);
  }

  private hole: DOMRect | null = null;

  /**
   * The video on its way to the picture's place, or back, at [rect]: the dimming's hole is round
   * it as it goes, so it's never dimmed itself.
   */
  follow(rect: DOMRect) {
    if (!this.hole) return;
    const o = origin(), v = this.veil.style;
    v.left = `${rect.left - o.x}px`;
    v.top = `${rect.top - o.y}px`;
    v.width = `${rect.width}px`;
    v.height = `${rect.height}px`;
  }

  /** Where the card's picture goes, in the window, once the card's come in. */
  get pictureRect(): DOMRect | null {
    return this.hole;
  }

  /** The line's been played in it (for its recording, or just to be heard). */
  played = false;

  setState(state: MakingState) {
    this.element.dataset.state = state;
    if (state === 'recording') this.played = true;
    this.play.classList.toggle('playing', state === 'recording');
    this.stateText.textContent = state === 'added' ? tr("Added to {0}", this.spec.deck || 'Anki') : tr('New card');
  }

  /** How far through the line it's been said, 0 to 1: the line lit up that far, the word caught once it's reached. */
  progress(fraction: number) {
    const f = Math.min(1, Math.max(0, fraction));
    this.line.style.setProperty('--heard', `${Math.round(f * 1000) / 10}%`);
    if (f >= this.wordAt) this.word?.classList.add('hit');
  }

  /** Nothing to play the line with: it lights up by itself, quickly. */
  heard(): Promise<void> {
    const start = performance.now();
    cancelAnimationFrame(this.sweeping);
    return new Promise((done) => {
      const step = () => {
        const f = Math.min(1, (performance.now() - start) / 600);
        this.progress(f);
        if (f < 1 && !this.closed) this.sweeping = requestAnimationFrame(step);
        else done();
      };
      step();
    });
  }

  /** Its line playing again, from its play button: lit up from the start as it's said, or done. */
  again(on: boolean) {
    this.play.classList.toggle('playing', on);
    if (!on) return this.turn();
    this.line.classList.remove('heard');
    this.word?.classList.remove('hit');
    this.progress(0);
  }

  /** Its line's playing. */
  get isPlaying(): boolean {
    return this.play.classList.contains('playing');
  }

  /** The line's been played: lit whole, and the word and its meaning opened out under it. */
  turn() {
    this.progress(1);
    // (and it can be played again)
    this.play.classList.toggle('again', !!this.onPlay);
    this.line.classList.add('heard');
    this.element.classList.add('turned');
  }

  /**
   * Till it's closed, once it's in: to carry on watching ("continue", by its button), or just
   * closed (a click off it, on [catcher]). Keys come to the page first, which gives them to [finish].
   */
  untilDone(): Promise<Closed> {
    if (this.closed) return Promise.resolve('close');
    this.doneButton.classList.remove('gone');
    this.doneButton.classList.add('on');
    return new Promise((done) => {
      const finish = (how: Closed) => {
        // (gone from sight but still in its place, or what's beside it would slide over as the card leaves)
        this.doneButton.classList.replace('on', 'gone');
        this.finishing = null;
        done(how);
      };
      this.doneButton.onclick = () => finish('continue');
      this.finishing = finish;
    });
  }

  private finishing: ((how: Closed) => void) | null = null;

  /** Closed, while it waits to be, [how] it's asked. */
  finish(how: Closed) {
    this.finishing?.(how);
  }

  /** No pointer over it, while its picture's taken from a recording of the tab, which would have it in. */
  hidePointer(hide: boolean) {
    this.element.classList.toggle('no-pointer', hide);
  }

  /** It's going, or gone. */
  get isClosed(): boolean {
    return this.closed;
  }

  /** Whether it's waiting to be closed. */
  get waiting(): boolean {
    return !!this.finishing;
  }

  /** The card's picture is in its place. */
  shown = false;

  /** The card's picture in its place, which the video was in (or never needed to be). */
  picture(src: string) {
    this.shown = true;
    this.slot.classList.remove('hole');
    const img = h('img');
    img.src = src;
    img.alt = '';
    this.slot.replaceChildren(img);
    this.stopDrawing();
  }

  /** The picture's place opens onto what's under it: the video, moved there. */
  openHole() {
    this.slot.replaceChildren();
    this.slot.classList.add('hole');
  }

  /** No picture came: its place is the card's, rather than a hole onto whatever's under it. */
  empty() {
    if (this.shown) return;
    this.stopDrawing();
    this.slot.replaceChildren();
    this.slot.classList.remove('hole');
    this.slot.classList.add('empty');
  }

  /** A video that can be read, drawn into the picture's place as it plays. */
  drawFrom(video: HTMLVideoElement) {
    const canvas = h('canvas');
    this.slot.classList.remove('hole');
    this.slot.replaceChildren(canvas);
    const draw = () => {
      if (this.closed) return;
      const r = this.slot.getBoundingClientRect();
      const ratio = devicePixelRatio || 1;
      const w = Math.round(r.width * ratio), ht = Math.round(r.height * ratio);
      if (canvas.width !== w || canvas.height !== ht) [canvas.width, canvas.height] = [w, ht];
      try {
        if (video.readyState >= 2) canvas.getContext('2d')!.drawImage(video, 0, 0, w, ht);
      } catch {
        return;
      }
      this.drawing = requestAnimationFrame(draw);
    };
    this.stopDrawing();
    draw();
  }

  private stopDrawing() {
    cancelAnimationFrame(this.drawing);
    this.drawing = 0;
  }

  /**
   * Away, after a moment to see it's in if it is: the card fades from round its picture, then the
   * video comes out of it, back to where it was (the reverse of its coming). Answers once it's gone.
   */
  async close(after = 0): Promise<void> {
    if (this.closed) return;
    if (after) await new Promise((r) => setTimeout(r, after));
    if (this.closed) return;
    // (no longer waiting to be closed, if it was)
    this.finishing?.('close');
    this.closed = true;
    cancelAnimationFrame(this.sweeping);
    this.stopDrawing();
    // (gone from round the video before it moves, or its grey would come over it on its way)
    if (this.spec.aspect > 0) {
      this.element.classList.add('leaving');
      await new Promise((r) => setTimeout(r, MAKING_FADE));
    }
    // the video, in its picture, out of it and back (where it wasn't, the picture just fades with the card)
    if (this.onClose?.() && this.spec.aspect > 0 && this.element.classList.contains('grow')) this.openHole();
    this.element.classList.remove('open');
    await new Promise((r) => setTimeout(r, MAKING_OUT));
    this.element.remove();
    this.gone = true;
    for (const then of this.goneThen.splice(0)) then();
  }
}

export const MAKING_STYLES = `
/* (no box of its own: a fixed one of no size, Chrome draws nothing of what's in it on no layer of its own) */
.making {
  display: contents; pointer-events: none;
  font-family: "Hiragino Sans", "Hiragino Kaku Gothic ProN", "Noto Sans JP", "Yu Gothic UI", Meiryo, system-ui, sans-serif; -webkit-font-smoothing: antialiased;
}
/* round the card: the pointer always shown (the site hides it when it's still), and a click there the card's */
.making-catch { position: fixed; z-index: 2147483645; pointer-events: auto; cursor: default; }
.making:not(.open) .making-catch { pointer-events: none; }
/* no pointer over the card while its picture's taken from the tab, which would have it in it */
.making.no-pointer .making-card, .making.no-pointer .making-card * { cursor: none !important; }
/* the dimming: a hole the size of the picture, and everything round it dark */
.making-veil {
  position: fixed; z-index: 2147483646; pointer-events: none; border-radius: ${INNER_RADIUS}px;
  /* (its colour fades, not the whole of it: faded as a layer, Chrome draws one this big as nothing) */
  box-shadow: 0 0 0 100vmax rgba(0, 0, 0, 0); transition: box-shadow ${MAKING_IN}ms ease;
}
.making.open .making-veil { box-shadow: 0 0 0 100vmax rgba(0, 0, 0, 0.66); }
.making:not(.open) .making-veil { transition-duration: ${MAKING_OUT}ms; }
/* the card: only its picture's place at first, the video going into it; then grown out from round it */
.making-card {
  position: fixed; z-index: 2147483646; overflow: hidden; border-radius: ${OUTER_RADIUS}px; padding: ${PAD}px;
  font-family: "Hiragino Sans", "Hiragino Kaku Gothic ProN", "Noto Sans JP", "Yu Gothic UI", Meiryo, system-ui, sans-serif; -webkit-font-smoothing: antialiased;
  color: var(--onSurface); pointer-events: auto; cursor: default;
  clip-path: var(--hole); transition: clip-path ${MAKING_GROW}ms cubic-bezier(0.3, 0.8, 0.25, 1);
}
.making:not(.open) .making-card { visibility: hidden; }
.making.measuring .making-card { visibility: hidden; transition: none; }
.making.grow .making-card { clip-path: inset(0 round ${OUTER_RADIUS}px); }
.making.grown .making-card { clip-path: none; box-shadow: 0 18px 60px rgba(0, 0, 0, 0.5); }
/* without a picture, it just comes in, in its own colour: there's no hole for the paint to be round */
.making-card.no-picture { background: var(--surface); }
.making-card.no-picture { clip-path: none; opacity: 0; transform: translateY(14px) scale(0.97); transition: opacity 0.32s ease, transform 0.32s cubic-bezier(0.2, 0.9, 0.3, 1.1); }
.making.grow .making-card.no-picture { opacity: 1; transform: none; }
.making.grow:not(.open) .making-card { visibility: visible; }
/* going: faded from round its picture, which the video's already coming out of */
.making.leaving .making-card, .making:not(.open) .making-card { opacity: 0; transition: opacity ${MAKING_FADE}ms ${EASE}; }
/* the card's colour, everywhere in it but the picture */
.making-paint {
  position: absolute; border-radius: ${INNER_RADIUS}px;
  box-shadow: 0 0 0 2000px var(--surface);
}
/* square for the moment the picture's taken from the tab, so its corners aren't the card's */
.making.capturing .making-veil, .making.capturing .making-paint { border-radius: 0; transition: none; }
.making-slot, .making-line, .making-fold, .making-foot { position: relative; }
.making-card.no-picture .making-word { margin-top: 0; }
.making-slot { margin: 0 auto; border-radius: ${INNER_RADIUS}px; overflow: hidden; background: color-mix(in srgb, var(--onSurface) 7%, var(--surface)); }
.making-slot.hole { background: none; }
.making-slot > img, .making-slot > canvas { display: block; width: 100%; height: 100%; object-fit: cover; animation: mz-fade 0.2s ease both; }
@keyframes mz-fade { from { opacity: 0; } }
/* the line, lit up as far as it's been spoken */
.making-line {
  --heard: 0%;
  font-family: "Hiragino Mincho ProN", "Yu Mincho", YuMincho, "Noto Serif CJK JP", "Noto Serif JP", serif;
  font-size: 24px; line-height: 1.6; text-align: center; padding: 14px 10px 6px;
}
.making-spoken {
  background: linear-gradient(90deg, var(--onSurface) var(--heard), color-mix(in srgb, var(--onSurface) 38%, transparent) var(--heard));
  -webkit-background-clip: text; background-clip: text; color: transparent; -webkit-box-decoration-break: slice; box-decoration-break: slice;
}
.making-line b { display: inline-block; font-weight: 600; -webkit-text-fill-color: color-mix(in srgb, var(--primary) 45%, transparent); transition: -webkit-text-fill-color 0.15s; }
.making-line b.hit, .making-line.heard b { -webkit-text-fill-color: var(--primary); }
.making-line b.hit { animation: mz-hit 0.5s cubic-bezier(0.2, 0.9, 0.3, 1.4); }
@keyframes mz-hit { 40% { transform: translateY(-2px) scale(1.05); text-shadow: 0 0 6px color-mix(in srgb, var(--primary) 30%, transparent); } }
.making-line.heard .making-spoken { background: none; color: var(--onSurface); transition: color 0.2s; }
.making-card.no-picture .making-line { padding-top: 8px; }
/* the word and its meaning, folded away till the line's been played */
.making-fold { display: grid; grid-template-rows: 0fr; transition: grid-template-rows 0.32s ${EASE}; }
.making-fold > div { overflow: hidden; }
.making.turned .making-fold { grid-template-rows: 1fr; }
.making.turned .making-word { opacity: 1; transform: none; }
.making-word {
  opacity: 0; transform: translateY(-6px); transition: opacity 0.24s ease 0.06s, transform 0.28s ${EASE} 0.06s;
  margin: 2px 4px 10px; padding: 10px 14px 11px; border-radius: ${OUTER_RADIUS - PAD - 4}px; text-align: left;
  background: color-mix(in srgb, var(--onSurface) 6%, var(--surface));
}
.making-reading { font-size: 12px; color: var(--onSurfaceVariant); }
.making-target { font-family: "Hiragino Mincho ProN", "Yu Mincho", YuMincho, "Noto Serif CJK JP", serif; font-size: 25px; line-height: 1.25; }
.making-definition {
  margin-top: 5px; font-size: 13.5px; line-height: 1.45; color: color-mix(in srgb, var(--onSurface) 85%, transparent);
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
/* its deck, and what's become of it */
.making-foot {
  display: flex; align-items: center; gap: 8px; margin: 0 4px; padding: 8px 2px 0; min-height: 42px;
  border-top: 1px solid color-mix(in srgb, var(--onSurface) 9%, transparent);
  font-size: 12.5px; color: var(--onSurfaceVariant);
}
.making-deck { min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.making-what { margin-left: auto; flex: none; display: flex; align-items: center; gap: 7px; }
.making[data-state="added"] .making-what { color: var(--primary); font-weight: 600; }
.making-icon { display: none; width: 14px; height: 14px; flex: none; position: relative; }
.making[data-state="added"] .making-icon { display: block; border-radius: 50%; background: var(--primary); animation: mz-pop 0.32s cubic-bezier(0.2, 0.9, 0.3, 1.3); }
.making[data-state="added"] .making-icon::before {
  content: ''; position: absolute; left: 4.6px; top: 2.4px; width: 3.4px; height: 6.6px;
  border: solid var(--onPrimary); border-width: 0 1.8px 1.8px 0; transform: rotate(45deg);
}
.making-done {
  display: none; flex: none; font-family: inherit; font-size: 12.5px; font-weight: 600; color: var(--primary); cursor: pointer;
  background: color-mix(in srgb, var(--primary) 13%, transparent); border: 0; border-radius: 99px; padding: 6px 12px;
}
.making-done:hover { background: color-mix(in srgb, var(--primary) 22%, transparent); }
.making-done.on { display: block; animation: mz-pop 0.3s cubic-bezier(0.2, 0.9, 0.3, 1.3); }
.making-done.gone { display: block; visibility: hidden; }
.making-done kbd { font-family: inherit; font-size: 11px; font-weight: 400; opacity: 0.7; margin-left: 5px; }
/* the play button, as Mizune's note type draws it: bars while the line plays */
.making-play {
  flex: none; width: 28px; height: 28px; padding: 0; border: 0; border-radius: 50%; display: grid; place-items: center; font: inherit; cursor: default;
  color: var(--primary); background: color-mix(in srgb, var(--primary) 16%, transparent); transition: background-color 0.2s, color 0.2s;
}
.making-play.again:not(.playing) { cursor: pointer; }
.making-play.again:not(.playing):hover { background: color-mix(in srgb, var(--primary) 26%, transparent); }
/* a solid triangle; bars while it plays */
.making-play::before {
  content: ''; width: 11px; height: 11px; margin-left: 2px; background-color: currentColor;
  clip-path: polygon(0% 0%, 100% 50%, 100% 50%, 0% 100%); transition: clip-path 0.25s, margin 0.25s;
}
.making-play.playing { color: var(--onPrimary); background: var(--primary); }
.making-play.playing::before {
  margin-left: 0; clip-path: polygon(0 0, 100% 0, 100% 100%, 0 100%); background-color: transparent;
  background-image: linear-gradient(currentColor, currentColor), linear-gradient(currentColor, currentColor), linear-gradient(currentColor, currentColor);
  background-repeat: no-repeat; background-position: 0% 50%, 50% 50%, 100% 50%; background-size: 22% 55%, 22% 100%, 22% 70%;
  animation: mz-bars 0.9s ease-in-out 0.2s infinite;
}
@keyframes mz-bars { 25% { background-size: 22% 100%, 22% 45%, 22% 85%; } 50% { background-size: 22% 35%, 22% 80%, 22% 40%; } 75% { background-size: 22% 80%, 22% 60%, 22% 100%; } }
@keyframes mz-pop { from { transform: scale(0.4); } }
/* the rest of the card rises in, after its picture's place has grown into it */
.making-line, .making-foot { opacity: 0; transform: translateY(-10px); transition: opacity 0.3s ease, transform 0.4s cubic-bezier(0.2, 0.9, 0.3, 1.1); }
.making.grow .making-line, .making.grow .making-foot { opacity: 1; transform: none; }
.making.grow .making-line { transition-delay: 0.1s; }
.making.grow .making-foot { transition-delay: 0.16s; }
@media (prefers-reduced-motion: reduce) {
  .making *, .making *::before { animation: none !important; transition: none !important; }
}
`;
