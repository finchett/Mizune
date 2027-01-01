// What a card's dialogs say (overlay.ts draws them): when Anki's closed, hasn't AnkiConnect or
// hasn't let this browser in, when the deck has the card already, and when cards are off. Each
// has the steps for someone who hasn't done it before, under "Show me how".
import { tr } from '../language';
import { h } from '../dom';
import { ANKI_DOWNLOAD, ANKICONNECT_CODE } from '../shared';
import type { DialogSpec } from './overlay';

/** Older apps named the missing media only in their English message. */
export function added(word: string, reply: { missing?: string[]; message: string }, note?: string) {
  const missing = reply.missing ?? reply.message.match(/ \(no (audio|screenshot|audio or screenshot)\)$/)?.[1].split(' or ') ?? [];
  const audio = missing.includes('audio');
  const image = missing.includes('screenshot');
  const text = audio && image ? tr('Added {0} to Anki without audio or a screenshot', word)
    : audio ? tr('Added {0} to Anki without audio', word)
    : image ? tr('Added {0} to Anki without a screenshot', word)
    : tr('Added {0} to Anki', word);
  return { said: note ? `${text} (${note})` : text, whole: !note && !missing.length };
}

/** A menu's path, as Anki shows it: Tools › Add-ons. */
function path(text: string): HTMLElement {
  return h('span', 'menu-path', text);
}

interface Quiet {
  quiet?: (quiet: boolean) => void;
}

/** Extension on its own: it can't start Anki, so it asks, and waits. */
export function ankiClosed(word: string, o: Quiet & { cancel: () => void; setUp: () => void }): DialogSpec {
  const setUp = h('a', undefined, tr('Set it up'));
  setUp.href = '#';
  setUp.addEventListener('click', (e) => {
    e.preventDefault();
    o.setUp();
  });
  return {
    title: tr('Anki isn’t open'),
    body: tr("Open Anki and {0} goes in by itself.", word),
    waiting: tr('Waiting for Anki…'),
    steps: [
      tr('Open Anki the way you open your other apps: from Applications on a Mac, or the Start menu on Windows.'),
      tr('Leave it open while you watch. It can sit in the background.'),
      [tr('Anki’s open and this is still waiting? It needs AnkiConnect. '), setUp],
    ],
    quiet: o.quiet,
    buttons: [{ label: tr('Cancel'), run: o.cancel }],
  };
}

/** Anki's running, but nothing answers: AnkiConnect's missing (or the profile isn't open yet). */
export function ankiConnect(word: string, o: { cancel: () => void }): DialogSpec {
  return {
    title: tr('Anki needs AnkiConnect'),
    body: tr('Mizune adds cards through AnkiConnect, a free Anki add-on. Adding it takes a minute.'),
    code: { label: tr('Add-on code'), value: ANKICONNECT_CODE },
    waiting: tr('Waiting for AnkiConnect…'),
    steps: [
      [tr('In Anki, choose '), path(tr('Tools › Add-ons')), '.'],
      [tr('Click '), path(tr('Get Add-ons…')), tr(', paste the code and click OK.')],
      tr("Close Anki and open it again. {0} goes in once it’s back.", word),
      tr('Anki showing its profiles? Open yours: AnkiConnect starts with it.'),
    ],
    buttons: [{ label: tr('Cancel'), run: o.cancel }],
  };
}

/** AnkiConnect turned this browser away: Anki asks the person whether to let it in. */
export function notAllowed(o: { cancel: () => void }): DialogSpec {
  return {
    title: tr('Let Mizune into Anki'),
    body: tr('Anki is asking whether this browser may add cards. Click Yes in Anki’s window.'),
    waiting: tr('Waiting for Anki…'),
    steps: [
      [tr('Switch to Anki. A window there asks about a site starting '), path('chrome-extension://'), '.'],
      tr('Click Yes. Anki remembers, so this is only the once.'),
    ],
    buttons: [{ label: tr('Cancel'), run: o.cancel }],
  };
}

/** Anki said no to letting the browser in. */
export function refused(o: { close: () => void; again: () => void }): DialogSpec {
  return {
    title: tr('Anki didn’t let Mizune in'),
    body: tr('Cards can’t go in until it does. Ask again, and click Yes in Anki’s window this time.'),
    buttons: [{ label: tr('Close'), run: o.close }, { label: tr('Ask again'), main: true, run: o.again }],
  };
}

/** The app couldn't find Anki to start it. */
export function notFound(o: { close: () => void }): DialogSpec {
  return {
    title: tr('Mizune couldn’t find Anki'),
    body: tr('Cards go into Anki, a free flashcard app. Once it’s installed, Mizune opens it when you add a card.'),
    steps: [
      tr('Download Anki from apps.ankiweb.net and install it.'),
      tr('Open it once and add AnkiConnect, the add-on Mizune talks to it through.'),
    ],
    buttons: [{ label: tr('Close'), run: o.close }, { label: tr('Get Anki ↗'), main: true, href: ANKI_DOWNLOAD, run: o.close }],
  };
}

export function duplicate(word: string, o: Quiet & { cancel: () => void; anyway: () => void }): DialogSpec {
  return {
    title: tr("{0} is already in your deck", word),
    body: tr('Add another card for it anyway?'),
    quiet: o.quiet,
    buttons: [{ label: tr('Cancel'), run: o.cancel }, { label: tr('Add anyway'), main: true, run: o.anyway }],
  };
}

export function cardsOff(word: string, o: { notNow: () => void; turnOn: () => void }): DialogSpec {
  return {
    title: tr('Anki cards are off'),
    body: tr("Turn them on and {0} goes in now.", word),
    buttons: [{ label: tr('Not now'), run: o.notNow }, { label: tr('Turn on'), main: true, run: o.turnOn }],
  };
}

/**
 * A note type or deck still to choose. The extension's own are in its settings; the app's in
 * its own, which the extension can't open.
 */
export function setUp(word: string, o: { app: boolean; message: string; close: () => void; open: () => void }): DialogSpec {
  if (o.app) {
    return {
      title: tr('Choose where cards go'),
      body: tr("{0}, then add {1} again.", o.message.replace(tr('under Settings'), tr('under the Mizune app’s Settings')), word),
      buttons: [{ label: tr('Close'), main: true, run: o.close }],
    };
  }
  return {
    title: tr('Choose where cards go'),
    body: tr("Pick a note type and a deck in Mizune’s Anki settings, then add {0} again.", word),
    buttons: [{ label: tr('Close'), run: o.close }, { label: tr('Open settings'), main: true, run: o.open }],
  };
}
