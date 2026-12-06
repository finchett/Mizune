// What the toolbar button's click has to say, where it would seem to have done nothing: a line in
// the corner of the page, under the button, gone again in a moment. It's in the page, as the
// button has nothing of its own to say it with.
import { h } from '../dom';

const STYLE = `
:host { all: initial; position: fixed; top: 10px; right: 10px; z-index: 2147483647; pointer-events: none; }
.note {
  max-width: calc(100vw - 20px); box-sizing: border-box; padding: 5px 10px; border-radius: 7px;
  background: rgba(22, 21, 19, 0.92); color: #E6E2DA;
  font: 12px/17px system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
  opacity: 0; transition: opacity 180ms ease;
}
.note.in { opacity: 1; }
`;

// the line that's up, kept where each of Mizune's scripts in the page finds it
const page = globalThis as { __mizuneNoteShown?: { host: HTMLElement; timer: number } | null };

/** [text] in the corner of the page for [ms], then gone; the one before it goes at once. */
export function startNote(text: string, ms = 2600) {
  const shown = page.__mizuneNoteShown;
  if (shown) {
    clearTimeout(shown.timer);
    shown.host.remove();
  }
  const host = h('div');
  const root = host.attachShadow({ mode: 'closed' });
  const style = h('style');
  style.textContent = STYLE;
  const note = h('div', 'note', text);
  note.setAttribute('role', 'status');
  root.append(style, note);
  // over a video that fills the screen too
  (document.fullscreenElement ?? document.documentElement).append(host);
  requestAnimationFrame(() => requestAnimationFrame(() => note.classList.add('in')));
  const mine = { host, timer: 0 };
  mine.timer = window.setTimeout(() => {
    note.classList.remove('in');
    mine.timer = window.setTimeout(() => {
      host.remove();
      if (page.__mizuneNoteShown === mine) page.__mizuneNoteShown = null;
    }, 200);
  }, ms);
  page.__mizuneNoteShown = mine;
}
