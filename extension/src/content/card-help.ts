// What a card's dialogs say (overlay.ts draws them): when Anki's closed, hasn't AnkiConnect or
// hasn't let this browser in, when the deck has the card already, and when cards are off. Each
// has the steps for someone who hasn't done it before, under "Show me how".
import { h } from '../dom';
import { ANKI_DOWNLOAD, ANKICONNECT_CODE } from '../shared';
import type { DialogSpec } from './overlay';

/** A menu's path, as Anki shows it: Tools › Add-ons. */
function path(text: string): HTMLElement {
  return h('span', 'menu-path', text);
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
