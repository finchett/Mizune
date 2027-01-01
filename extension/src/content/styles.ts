// The overlay's look: the app's line over the video, and its dictionary panel (Panels.kt).
import { EASE } from './motion';
import { CARD_RADIUS } from './panel';

// with scrollbars on: the thumb's width, and how far it sits from the scroller's edges (the same from the
// side and from the top or bottom, clear of the rounded corners)
const SCROLLBAR_THUMB = 6;
const SCROLLBAR_INSET = 4;
const SCROLLERS = ':host([data-scrollbars]) :is(.lookup, .panel .dict, .episode-list .ep-rows, .t-frame)';

const FONT = '"Hiragino Sans", "Hiragino Kaku Gothic ProN", "Noto Sans JP", "Yu Gothic UI", Meiryo, system-ui, sans-serif';

export const STYLES = `
:host {
  all: initial;
  /* the app's labels and body text (Material's type scale), and its outlines */
  --ui-font: system-ui, -apple-system, "Segoe UI", sans-serif;
  --outline: color-mix(in srgb, var(--onSurface) 16%, transparent);
}
* { box-sizing: border-box; }
/* with scrollbars on, a thin one in the vertical scrollers (not the season strip). Chrome draws it
   set in from the edges, which needs scrollbar-width back to auto; Firefox has only the standard properties */
@supports selector(::-webkit-scrollbar) { ${SCROLLERS} { scrollbar-width: auto; } }
@supports not selector(::-webkit-scrollbar) {
  ${SCROLLERS} { scrollbar-width: thin; scrollbar-color: color-mix(in srgb, var(--onSurface) 30%, transparent) transparent; }
}
${SCROLLERS}::-webkit-scrollbar { display: block; width: ${SCROLLBAR_THUMB + 2 * SCROLLBAR_INSET}px; background: transparent; }
${SCROLLERS}::-webkit-scrollbar-track { background: transparent; }
${SCROLLERS}::-webkit-scrollbar-thumb {
  background: color-mix(in srgb, var(--onSurface) 30%, transparent) padding-box;
  border: ${SCROLLBAR_INSET}px solid transparent; border-radius: ${SCROLLBAR_THUMB / 2 + SCROLLBAR_INSET}px; min-height: 40px;
}
${SCROLLERS}::-webkit-scrollbar-thumb:hover { background-color: color-mix(in srgb, var(--onSurface) 50%, transparent); }
${SCROLLERS}::-webkit-scrollbar-corner { background: transparent; }
.root {
  position: fixed; left: 0; top: 0; width: 0; height: 0; z-index: 2147483646;
  pointer-events: none; font-family: ${FONT};
  color: var(--onSurface); -webkit-font-smoothing: antialiased;
}
.root { transition: opacity 0.25s ${EASE}; }
/* out of the tab's picture while it's filmed: faded for a card's take, at once for a still */
.root.capturing { opacity: 0; }
.root.capturing.instant { transition: none; visibility: hidden; }
/* while a card's line plays again: all but the notice saying so */
.root > * { transition: opacity 0.25s ${EASE}; }
.root.taking > :not(.notice) { opacity: 0; pointer-events: none; }
.root.in-card { border-radius: ${CARD_RADIUS}px; overflow: hidden; }
/* the gutter around the video's card: everything but a rounded hole over the card, which the page shows through */
.frame {
  position: fixed; z-index: 2147483646; pointer-events: none; border-radius: ${CARD_RADIUS}px;
  box-shadow: 0 0 0 100vmax var(--gutter);
}
.frame[hidden] { display: none; }
/* over the video, not the panel beside it, which the pointer's still being used for */
.root.no-cursor, .root.no-cursor *:not(.panel, .panel *) { cursor: none !important; }
.stack {
  position: absolute; left: 40px; right: 40px; bottom: var(--rest, 32px);
  display: flex; flex-direction: column; align-items: center; transition: bottom 0.3s ${EASE};
}
/* as the app: clear of the bar, which only moves a line resting lower than that */
.root.bar-up .stack { bottom: max(var(--rest, 32px), 56px); }
.stack > * { pointer-events: auto; }

/* the line */
.line {
  max-width: 100%; border-radius: 10px; background: rgba(0, 0, 0, 0.6);
  padding: 8px 16px; color: #fff; text-align: center; line-height: 1.3;
  text-shadow: 0 2px 6px #000; user-select: none; cursor: default; white-space: pre-wrap;
}
.line[hidden] { display: none; }
.line .c { border-radius: 0; padding: 1px 0; }
.line .c.hl { --lit: color-mix(in srgb, var(--primary) 38%, transparent); background: var(--lit); }
.line .c.sel { --lit: color-mix(in srgb, var(--tertiary) 40%, transparent); background: var(--lit); }
/* the word's rounded ends reach past it as shadows, which take no room: as padding (and a margin
   to make up for it) they can push a word onto the next row as it lights */
.line .c.first { border-top-left-radius: 8px; border-bottom-left-radius: 8px; box-shadow: -5px 0 0 var(--lit); }
.line .c.last { border-top-right-radius: 8px; border-bottom-right-radius: 8px; box-shadow: 5px 0 0 var(--lit); }
/* while a word's pinned, the word under the pointer, faintly: a click looks it up */
.line .c.hv:not(.hl, .sel) { --lit: rgba(255, 255, 255, 0.14); background: var(--lit); cursor: pointer; }
.line .c.hv-first:not(.hl, .sel) { border-top-left-radius: 8px; border-bottom-left-radius: 8px; box-shadow: -5px 0 0 var(--lit); }
.line .c.hv-last:not(.hl, .sel) { border-top-right-radius: 8px; border-bottom-right-radius: 8px; box-shadow: 5px 0 0 var(--lit); }
.line .c.hv-first.hv-last:not(.hl, .sel) { box-shadow: -5px 0 0 var(--lit), 5px 0 0 var(--lit); }
.line .c.first.last { box-shadow: -5px 0 0 var(--lit), 5px 0 0 var(--lit); }
.line .peek { font-size: 0.7em; }
.line .peek.none { opacity: 0.7; }

/* the lookup above it */
.lookup-box { width: min(460px, 100%); padding-bottom: 12px; }
.lookup-box[hidden] { display: none; }
.lookup-card { position: relative; }
/* the switch, in the corner as far in from the bottom as the end, level with Save word; backed with the box's colour */
.lookup-card > .layout-switch {
  position: absolute; right: 20px; bottom: 20px; z-index: 1; border: none; cursor: pointer; padding: 5px; border-radius: 6px;
  display: flex; background: color-mix(in srgb, var(--primary) calc(var(--full, 0%) * 0.16), var(--surface));
}
.lookup-card > .layout-switch:hover { background: color-mix(in srgb, var(--primary) calc(var(--full, 0%) * 0.16), color-mix(in srgb, var(--onSurface) 8%, var(--surface))); }
/* switching: the one going fades out at the bottom, over the one coming */
.lookup-leaving {
  position: absolute; inset: 0; overflow: hidden; border-radius: 12px; z-index: 1; pointer-events: none;
  display: flex; flex-direction: column; justify-content: flex-end; transition: opacity 150ms ${EASE};
}
.lookup-leaving.gone { opacity: 0; }
.lookup.coming > * { opacity: 0; transition: none; }
.lookup > * { transition: opacity 150ms ${EASE} 150ms; }
.lookup.simple-pop { height: auto; max-height: var(--lookup-height, 360px); }
.pop-entry { padding: 18px 20px; }
.lookup {
  transition: height 300ms ${EASE};
  height: var(--lookup-height, 360px); overflow-y: auto; border-radius: 12px; background: var(--surface);
  box-shadow: 0 8px 28px rgba(0, 0, 0, 0.45); overscroll-behavior: contain;
  /* no scrollbar, as in the app: one would square off the right corners */
  scrollbar-width: none;
}
.lookup::-webkit-scrollbar { display: none; }
.message { height: 100%; display: flex; align-items: center; justify-content: center; padding: 24px; text-align: center; color: var(--onSurfaceVariant); font-size: 14px; line-height: 1.5; }
.term { padding: 12px; display: flex; flex-direction: column; gap: 6px; border-bottom: 1px solid color-mix(in srgb, var(--onSurface) 12%, transparent); }
.term:last-child { border-bottom: none; }
.head { display: flex; align-items: flex-end; gap: 8px; }
.head .words { flex: 1; min-width: 0; }
.reading { color: var(--onSurfaceVariant); font-size: 14px; font-weight: 500; }
.expression { font-size: 28px; line-height: 1.25; color: var(--onSurface); }
.row { display: flex; flex-wrap: wrap; gap: 4px 6px; align-items: center; }
.reasons { color: var(--onSurfaceVariant); font-size: 12px; font-weight: 500; }
.chip { font-size: 11px; font-weight: 500; border-radius: 4px; padding: 2px 6px; line-height: 1.35; }
.chip.primary { color: var(--primary); background: color-mix(in srgb, var(--primary) 14%, transparent); }
.chip.secondary { color: var(--secondary); background: color-mix(in srgb, var(--secondary) 14%, transparent); }
.chip.tertiary { color: var(--tertiary); background: color-mix(in srgb, var(--tertiary) 14%, transparent); }
.dictionary { display: flex; flex-direction: column; gap: 4px; }
.sense { display: flex; gap: 6px; }
.sense .number { width: 18px; flex: none; color: var(--primary); font-size: 14px; font-weight: 500; }
.sense .body { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.glossary { font-size: 15px; line-height: 1.45; white-space: pre-wrap; color: var(--onSurface); overflow-wrap: anywhere; }
.glossary .g-rt { font-size: 0.7em; color: var(--onSurfaceVariant); }
.glossary .g-link { color: var(--primary); }
.glossary .g-tag { font-size: 0.8em; font-weight: 700; color: var(--secondary); }
.glossary .g-example { color: var(--onSurfaceVariant); font-style: italic; }
.glossary .g-quiet { font-size: 0.85em; color: var(--onSurfaceVariant); }
.forms { font-size: 12px; color: var(--onSurfaceVariant); }

/* what a key or a card just did */
.notice {
  position: absolute; top: 24px; left: 50%; transform: translateX(-50%); max-width: calc(100% - 48px);
  display: flex; align-items: center; gap: 10px; padding: 7px 14px; border-radius: 999px;
  background: rgba(0, 0, 0, 0.72); color: #fff; font-size: 14px; font-weight: 500; text-shadow: 0 1px 4px #000;
  transition: opacity 0.12s ${EASE}; pointer-events: auto;
}
.notice[hidden] { display: none; }
.notice.fading { opacity: 0; transition: opacity 0.4s ${EASE}; }
.notice.error { color: color-mix(in srgb, var(--error) 70%, #fff); }
.notice button {
  border: none; border-radius: 999px; padding: 3px 10px; cursor: pointer; font: inherit; font-size: 13px;
  background: var(--primary); color: var(--onPrimary); text-shadow: none;
}
.notice button.plain { background: rgba(255, 255, 255, 0.16); color: #fff; }
.notice .spin { border-color: rgba(255, 255, 255, 0.3); border-top-color: #fff; }
/* the line's being recorded */
.notice .rec { width: 9px; height: 9px; border-radius: 50%; flex: none; background: #ff4b3e; animation: mz-rec 1.2s ease-in-out infinite; }
@keyframes mz-rec { 50% { opacity: 0.35; } }
@media (prefers-reduced-motion: reduce) { .notice .rec { animation: none; } }

/* asking for a subtitle file, or saying what to set up */
.prompt {
  position: absolute; left: 50%; top: 50%; transform: translate(-50%, -50%); width: min(420px, calc(100% - 48px));
  background: var(--surface); color: var(--onSurface); border-radius: 14px; padding: 18px 20px;
  box-shadow: 0 10px 36px rgba(0, 0, 0, 0.5); pointer-events: auto; font-size: 14px; line-height: 1.5;
}
.prompt[hidden] { display: none; }
.prompt h2 { margin: 0 0 6px; font-size: 16px; font-weight: 600; }
.prompt p { margin: 0 0 14px; color: var(--onSurfaceVariant); }
.prompt .buttons { display: flex; gap: 8px; justify-content: flex-end; }
.prompt button, .prompt a.button {
  border: none; border-radius: 8px; padding: 6px 14px; cursor: pointer; font: inherit; font-weight: 500; text-decoration: none;
  background: color-mix(in srgb, var(--onSurface) 9%, transparent); color: var(--onSurface);
}
.prompt button.main, .prompt a.button.main { background: var(--primary); color: var(--onPrimary); }
.prompt .buttons { align-items: center; }
.prompt .buttons button, .prompt .buttons a.button, .prompt .tick { overflow-wrap: anywhere; }

/* a card's dialog: what it's waiting for, a code to copy, the steps, and "Don't show this again" */
.spin {
  width: 14px; height: 14px; border-radius: 50%; flex: none; animation: mz-spin 0.9s linear infinite;
  border: 2px solid color-mix(in srgb, var(--primary) 25%, transparent); border-top-color: var(--primary);
}
@keyframes mz-spin { to { transform: rotate(360deg); } }
@media (prefers-reduced-motion: reduce) { .spin { animation-duration: 3s; } }
.prompt .waiting { display: flex; align-items: center; gap: 10px; margin: -4px 0 14px; font-size: 13.5px; color: var(--onSurfaceVariant); }
.prompt .code { display: flex; align-items: center; gap: 10px; margin: -2px 0 14px; padding: 8px 8px 8px 12px; border-radius: 10px; background: var(--surfaceVariant); }
.prompt .code .label { font-size: 12.5px; color: var(--onSurfaceVariant); }
.prompt .code .value { flex: 1; font: 600 16px/1 ui-monospace, "SF Mono", Menlo, Consolas, monospace; letter-spacing: 0.06em; user-select: all; }
.prompt .code button { padding: 4px 12px; font-size: 13px; }
.prompt details.how { margin: 0 0 14px; border-radius: 10px; background: var(--surfaceVariant); }
.prompt details.how summary {
  list-style: none; cursor: pointer; padding: 8px 12px; font-weight: 500; color: var(--primary);
  display: flex; align-items: center; gap: 6px;
}
.prompt details.how summary::-webkit-details-marker { display: none; }
.prompt details.how summary::after {
  content: ''; width: 6px; height: 6px; border: solid currentColor; border-width: 0 1.6px 1.6px 0;
  transform: rotate(45deg) translate(-2px, -2px); margin-left: 2px;
}
.prompt details.how[open] summary::after { transform: rotate(-135deg) translate(-1px, -1px); }
.prompt details.how ol { margin: 0; padding: 0 14px 12px; list-style: none; counter-reset: step; }
.prompt details.how li { counter-increment: step; display: grid; grid-template-columns: 22px 1fr; gap: 8px; margin-top: 10px; font-size: 13.5px; }
.prompt details.how li::before {
  content: counter(step); width: 20px; height: 20px; border-radius: 50%; margin-top: 1px;
  display: flex; align-items: center; justify-content: center; font-size: 12px; font-weight: 600;
  background: color-mix(in srgb, var(--primary) 18%, transparent); color: var(--primary);
}
.prompt details.how a { color: var(--primary); }
.prompt .menu-path {
  display: inline-flex; padding: 1px 7px; border-radius: 6px; font-size: 12.5px; white-space: nowrap;
  background: color-mix(in srgb, var(--onSurface) 9%, transparent); color: var(--onSurface);
}
.prompt .tick { display: flex; align-items: center; gap: 8px; margin-right: auto; font-size: 13px; color: var(--onSurfaceVariant); cursor: pointer; }
.prompt .tick input { accent-color: var(--primary); margin: 0; width: 15px; height: 15px; }
/* out of the tab's picture while it's taken */
.prompt.out { visibility: hidden; }
/* no pointer in the tab's picture either: it's recorded with the tab */
.root.no-pointer, .root.no-pointer * { cursor: none !important; }
.drop {
  position: absolute; inset: 0; border: 3px dashed var(--primary); border-radius: 12px;
  background: color-mix(in srgb, var(--primary) 18%, transparent); pointer-events: none;
}
.drop[hidden] { display: none; }
`;
