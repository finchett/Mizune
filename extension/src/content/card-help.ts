// What a card's dialogs say (overlay.ts draws them): when Anki's closed, hasn't AnkiConnect or
// hasn't let this browser in, when Chrome wants the toolbar button for the line's audio, when the
// deck has the card already, and when cards are off. Each has the steps for someone who hasn't
// done it before, under "Show me how".
import ICON from '../../public/icons/32.png';
import { h } from '../dom';
import { ANKI_DOWNLOAD, ANKICONNECT_CODE } from '../shared';
import type { DialogSpec, PromptButton } from './overlay';


const PUZZLE = '<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linejoin="round"><path d="M6.5 2.5a1.5 1.5 0 0 1 3 0V4H12a.5.5 0 0 1 .5.5V7H11a1.5 1.5 0 0 0 0 3h1.5v2.5a.5.5 0 0 1-.5.5H9.5v-1.5a1.5 1.5 0 0 0-3 0V13H4a.5.5 0 0 1-.5-.5V10H5a1.5 1.5 0 0 0 0-3H3.5V4.5A.5.5 0 0 1 4 4h2.5z"/></svg>';
const PIN = '<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.2" stroke-linejoin="round"><path d="M9.5 2 14 6.5l-2 .5-2.5 2.5.5 3-1 1-3-3L3 13.5 2.5 13 6 9.5l-3-3 1-1 3 .5L9.5 3.5z"/></svg>';

/** A menu's path, as Anki shows it: Tools › Add-ons. */
function path(text: string): HTMLElement {
  return h('span', 'menu-path', text);
}

function icon(): HTMLImageElement {
  const img = h('img');
  img.src = ICON;
  img.alt = '';
  return img;
}

/** The browser's toolbar in miniature, with Mizune's button (or the puzzle piece) ringed. */
function minibar(pinned: boolean): HTMLElement {
  const bar = h('div', 'minibar');
  const puzzle = h('span', pinned ? 'button' : 'button ring');
  puzzle.innerHTML = PUZZLE;
  bar.append(h('span', 'address'));
  if (pinned) {
    const mizune = h('span', 'button ring');
    mizune.append(icon(), h('span', 'badge', '♪'));
    bar.append(mizune);
  }
  bar.append(puzzle);
  return bar;
}

/** The puzzle piece's list, Mizune in it. */
function minilist(): HTMLElement {
  const list = h('div', 'minilist');
  const item = h('div');
  item.append(icon(), 'Mizune');
  item.insertAdjacentHTML('beforeend', PIN);
  list.append(item);
  return list;
}

interface Quiet {
  quiet?: (quiet: boolean) => void;
}

/** Extension on its own: it can't start Anki, so it asks, and waits. */
export function ankiClosed(word: string, o: Quiet & { cancel: () => void; setUp: () => void }): DialogSpec {
  const setUp = h('a', undefined, 'Set it up');
  setUp.href = '#';
  setUp.addEventListener('click', (e) => {
    e.preventDefault();
    o.setUp();
  });
  return {
    title: 'Anki isn’t open',
    body: `Open Anki and ${word} goes in by itself.`,
    waiting: 'Waiting for Anki…',
    steps: [
      'Open Anki the way you open your other apps: from Applications on a Mac, or the Start menu on Windows.',
      'Leave it open while you watch. It can sit in the background.',
      ['Anki’s open and this is still waiting? It needs AnkiConnect. ', setUp],
    ],
    quiet: o.quiet,
    buttons: [{ label: 'Cancel', run: o.cancel }],
  };
}

/** Anki's running, but nothing answers: AnkiConnect's missing (or the profile isn't open yet). */
export function ankiConnect(word: string, o: { cancel: () => void }): DialogSpec {
  return {
    title: 'Anki needs AnkiConnect',
    body: 'Mizune adds cards through AnkiConnect, a free Anki add-on. Adding it takes a minute.',
    code: { label: 'Add-on code', value: ANKICONNECT_CODE },
    waiting: 'Waiting for AnkiConnect…',
    steps: [
      ['In Anki, choose ', path('Tools › Add-ons'), '.'],
      ['Click ', path('Get Add-ons…'), ', paste the code and click OK.'],
      `Close Anki and open it again. ${word} goes in once it’s back.`,
      'Anki showing its profiles? Open yours: AnkiConnect starts with it.',
    ],
    buttons: [{ label: 'Cancel', run: o.cancel }],
  };
}

/** AnkiConnect turned this browser away: Anki asks the person whether to let it in. */
export function notAllowed(o: { cancel: () => void }): DialogSpec {
  return {
    title: 'Let Mizune into Anki',
    body: 'Anki is asking whether this browser may add cards. Click Yes in Anki’s window.',
    waiting: 'Waiting for Anki…',
    steps: [
      ['Switch to Anki. A window there asks about a site starting ', path('chrome-extension://'), '.'],
      'Click Yes. Anki remembers, so this is only the once.',
    ],
    buttons: [{ label: 'Cancel', run: o.cancel }],
  };
}

/** Anki said no to letting the browser in. */
export function refused(o: { close: () => void; again: () => void }): DialogSpec {
  return {
    title: 'Anki didn’t let Mizune in',
    body: 'Cards can’t go in until it does. Ask again, and click Yes in Anki’s window this time.',
    buttons: [{ label: 'Close', run: o.close }, { label: 'Ask again', main: true, run: o.again }],
  };
}

/** The app couldn't find Anki to start it. */
export function notFound(o: { close: () => void }): DialogSpec {
  return {
    title: 'Mizune couldn’t find Anki',
    body: 'Cards go into Anki, a free flashcard app. Once it’s installed, Mizune opens it when you add a card.',
    steps: [
      'Download Anki from apps.ankiweb.net and install it.',
      'Open it once and add AnkiConnect, the add-on Mizune talks to it through.',
    ],
    buttons: [{ label: 'Close', run: o.close }, { label: 'Get Anki ↗', main: true, href: ANKI_DOWNLOAD, run: o.close }],
  };
}

/** Where Mizune's button is from the dialog's right edge, for its arrow: left of the puzzle piece, or the piece. */
export const arrowFor = (pinned: boolean) => (pinned ? 94 : 64);

/**
 * As Mizune starts on Netflix: Chrome lets Mizune record the tab only after the toolbar button's
 * clicked there, once a tab, so it's asked for before the first card rather than after it.
 */
export function listenClick(o: Quiet & { pinned: boolean; fullscreen: boolean; notNow: () => void; leaveFullscreen: () => void }): DialogSpec {
  const where = o.pinned ? 'click Mizune’s button at the top right' : 'click the puzzle piece at the top right, then Mizune';
  const buttons: PromptButton[] = [{ label: 'Not now', run: o.notNow }];
  if (o.fullscreen) buttons.push({ label: 'Leave full screen', main: true, run: o.leaveFullscreen });
  return {
    title: 'One click, and cards get their line',
    body: `Chrome lets Mizune record this tab only once its button has been clicked here. ${o.fullscreen ? `Leave full screen and ${where}` : where[0].toUpperCase() + where.slice(1)}, and the cards you add get their line’s audio and picture.`,
    steps: [
      o.pinned
        ? ['Click Mizune’s button, beside the address bar.', minibar(true)]
        : ['Click the puzzle piece, beside the address bar, then Mizune in its list.', minibar(false), minilist()],
      'When you add a card, Mizune plays its line again quickly and records it, then carries on where you were.',
      'Chrome shows its recording icon on the tab while it does. Nothing leaves your computer.',
      o.pinned ? 'Chrome remembers until you close the tab.' : 'To keep the button in view, click the pin beside Mizune.',
    ],
    quiet: o.quiet,
    corner: true,
    arrow: arrowFor(o.pinned),
    buttons,
  };
}

/**
 * Chrome lets the page record the tab only after the toolbar button's clicked there (Netflix).
 * The card's in; the click records the line, and its picture if it went in without one.
 */
export function audioClick(word: string, o: Quiet & { pinned: boolean; fullscreen: boolean; picture: boolean; skip: () => void; leaveFullscreen: () => void }): DialogSpec {
  const where = o.pinned ? 'click Mizune’s button at the top right' : 'click the puzzle piece at the top right, then Mizune';
  const what = o.picture ? 'its audio and picture' : 'its audio';
  const buttons: PromptButton[] = [{ label: 'Skip', run: o.skip }];
  if (o.fullscreen) buttons.push({ label: 'Leave full screen', main: true, run: o.leaveFullscreen });
  return {
    title: 'One click to record the line',
    body: o.fullscreen
      ? `${word} is in Anki. For ${what}, leave full screen and ${where}. Chrome asks for this once a tab.`
      : `${word} is in Anki. For ${what}, ${where}. Chrome asks for this once a tab.`,
    steps: [
      o.pinned
        ? ['Click Mizune’s button, beside the address bar.', minibar(true)]
        : ['Click the puzzle piece, beside the address bar, then Mizune in its list.', minibar(false), minilist()],
      `Mizune plays the line again quickly, records it and adds ${what} to the card.`,
      o.pinned ? 'Chrome remembers until you close the tab, so the next cards here won’t ask.' : 'To keep the button in view, click the pin beside Mizune.',
    ],
    quiet: o.quiet,
    corner: true,
    arrow: arrowFor(o.pinned),
    buttons,
  };
}

export function duplicate(word: string, o: Quiet & { cancel: () => void; anyway: () => void }): DialogSpec {
  return {
    title: `${word} is already in your deck`,
    body: 'Add another card for it anyway?',
    quiet: o.quiet,
    buttons: [{ label: 'Cancel', run: o.cancel }, { label: 'Add anyway', main: true, run: o.anyway }],
  };
}

export function cardsOff(word: string, o: { notNow: () => void; turnOn: () => void }): DialogSpec {
  return {
    title: 'Anki cards are off',
    body: `Turn them on and ${word} goes in now.`,
    buttons: [{ label: 'Not now', run: o.notNow }, { label: 'Turn on', main: true, run: o.turnOn }],
  };
}

/**
 * A note type or deck still to choose. The extension's own are in its settings; the app's in
 * its own, which the extension can't open.
 */
export function setUp(word: string, o: { app: boolean; message: string; close: () => void; open: () => void }): DialogSpec {
  if (o.app) {
    return {
      title: 'Choose where cards go',
      body: `${o.message.replace('under Settings', 'under the Mizune app’s Settings')}, then add ${word} again.`,
      buttons: [{ label: 'Close', main: true, run: o.close }],
    };
  }
  return {
    title: 'Choose where cards go',
    body: `Pick a note type and a deck in Mizune’s Anki settings, then add ${word} again.`,
    buttons: [{ label: 'Close', run: o.close }, { label: 'Open settings', main: true, run: o.open }],
  };
}
