// The page that opens when the extension's installed: the app's onboarding (Onboarding.kt), cut
// to what the browser needs. Whether the app's there to look words up; a look; a language to
// peek in; without the app, the extension's own dictionaries and its way to Anki; then pinning
// the button and where to watch.
import { capLabel } from './content/keys';
import { h } from './dom';
import { appInstalled, appVersion, changePlayer, crossFade, drawTheme, lookOf, ownPlayer, PlayerSettings, Read, readPlayer, systemDark } from './player-settings';
import {
  ANKI_CONNECTING, AnkiState, askAnki, BUILT_IN, builtInInstalled, CatalogEntry, connectAnki, DOWNLOAD_ORIGINS,
  engine, LANGUAGES, NATIVE, themePicker,
} from './setup';
import { followInstalls, Install, Installs, requestBuiltIn, requestInstalls, underWay } from './installs';
import { ANKI_DOWNLOAD, ANKICONNECT_CODE, api, loadSettings, MIZUNE_DECK, saveSettings, Settings } from './shared';
import { siteList, WATCH_SITES } from './sites';
import { setUsageOn, USAGE_DETAIL, usageOn, welcomed } from './usage';

const $ = <T extends HTMLElement = HTMLElement>(id: string) => document.getElementById(id) as T;

type Step = 'welcome' | 'app' | 'look' | 'peek' | 'dictionaries' | 'anki' | 'words' | 'done';

let settings: Settings;
let read: Read;
let player: PlayerSettings;
/** The app's version while it answers lookups, undefined while the extension's own engine does; null until asked. */
let app: string | undefined | null = null;
/** The app's version if it's on this computer, whether or not it answers lookups; null until asked. */
let installed: string | undefined | null = null;
/** Whether the anonymous usage counts are on (usage.ts). */
let counting = false;
let step: Step = 'welcome';

/**
 * The steps there are. With the app in use there's nothing to set up here: the look, the peek
 * language, the dictionaries and Anki are the app's, and it's been asked all of that already.
 * Without it (or before it's been looked for), the extension's own.
 */
function steps(): Step[] {
  return typeof app === 'string'
    ? ['welcome', 'app', 'done']
    : ['welcome', 'app', 'look', 'peek', 'dictionaries', 'anki', 'words', 'done'];
}

async function change(next: Partial<PlayerSettings>) {
  read = { ...read, player: { ...read.player, ...next } };
  player = read.player;
  draw();
  const done = await changePlayer(settings, app ?? undefined, read, next);
  settings = done.settings;
  read = done.read;
  player = read.player;
  draw();
}

// ---- the parts ---------------------------------------------------------------------------------

type Child = Node | string | null | undefined | false;

function append<T extends HTMLElement>(parent: T, ...children: Child[]): T {
  for (const child of children) if (child) parent.append(child);
  return parent;
}

const eyebrow = (text: string) => h('div', 'eyebrow', text);
const headline = (text: string) => h('h1', undefined, text);
const body = (text: string) => h('p', 'body', text);
const gap = () => h('div', 'gap');

function mascot(smaller = false) {
  const img = h('img', smaller ? 'mascot smaller' : 'mascot');
  img.src = 'icons/512.png';
  img.alt = '';
  return img;
}

/** Rows on a card, a line between each. */
function box(...rows: Child[]): HTMLElement {
  const card = h('div', 'box');
  rows.filter(Boolean).forEach((row, i) => {
    if (i > 0) card.append(h('div', 'line'));
    card.append(row as Node);
  });
  return card;
}

function row(title: Child | Child[], detail: Child, ...trailing: Child[]): HTMLElement {
  const words = h('div', 'words');
  words.append(append(h('div', 'title'), ...(Array.isArray(title) ? title : [title])));
  if (detail) words.append(append(h('div', 'detail'), detail));
  return append(h('div', 'row'), words, ...trailing);
}

/** A switch. It goes over at the click, whatever [flip] has to wait for, and each click is the other way. */
function toggle(on: boolean, flip: (on: boolean) => void): HTMLButtonElement {
  const button = h('button', on ? 'toggle on' : 'toggle');
  button.setAttribute('role', 'switch');
  button.setAttribute('aria-checked', String(on));
  button.addEventListener('click', () => {
    on = !on;
    button.classList.toggle('on', on);
    button.setAttribute('aria-checked', String(on));
    flip(on);
  });
  return button;
}

/** When the app step's answer came in: what it brings comes in gently from then, however often the step's drawn meanwhile. */
let answeredAt = -Infinity;
const ARRIVING = 360;

/** [el] coming in by the animation of [name], from where it had got to, if the answer's only just come. */
function arriving<T extends HTMLElement>(el: T, name: string): T {
  const gone = performance.now() - answeredAt;
  if (gone < ARRIVING) {
    el.classList.add(name);
    el.style.animationDelay = `${-gone}ms`;
  }
  return el;
}

/** What the answer brings, in a wrapper that opens to its height and fades in rather than popping in. */
function reveal(...children: Child[]): HTMLElement {
  return arriving(append(h('div', 'reveal'), append(h('div'), ...children)), 'in');
}

/** One of two wordings in the room of the longer, so the page doesn't move when it's the other. */
function either(first: boolean, a: string, b: string): HTMLElement {
  const words = h('div', 'either');
  words.append(h('span', first ? undefined : 'out', a), h('span', first ? 'out' : undefined, b));
  return words;
}

function action(text: string, run: () => void): HTMLButtonElement {
  const button = h('button', 'text-action primary', text);
  button.addEventListener('click', run);
  return button;
}

function link(text: string, url: string): HTMLAnchorElement {
  const a = h('a', 'link', text);
  a.href = url;
  a.target = '_blank';
  a.rel = 'noopener';
  return a;
}

function stepOf(): HTMLElement {
  const list: Step[] = steps().filter((s) => s !== 'welcome' && s !== 'done');
  const at = list.indexOf(step) + 1;
  // (its place kept while the app's looked for: how many there are isn't known yet)
  if (installed === null) return eyebrow('\u00a0');
  return eyebrow(`Step ${at} of ${list.length}${step === 'anki' ? ' · Optional' : ''}`);
}

const keycap = (text: string) => h('span', 'keycap', text);
const keyOf = (action: string, fallback: string) => capLabel(player.keys[action]?.[0] ?? fallback);

// ---- the steps ---------------------------------------------------------------------------------

function welcome(): Child[] {
  const start = h('button', 'big', 'Let’s get started');
  start.addEventListener('click', () => go(1));
  return [
    mascot(),
    eyebrow('ようこそ'),
    headline('Welcome to Mizune'),
    body('Watch Netflix and YouTube in Japanese, look up any word with a click, and keep the ones you want as flashcards. A minute of setting up and you’re watching.'),
    start,
  ];
}

function appStep(): Child[] {
  const looking = installed === null;
  const found = typeof installed === 'string';
  const status = row(
    looking ? 'Looking for the Mizune app…' : found ? `Mizune ${installed} is on this computer` : 'The Mizune app isn’t on this computer',
    looking || found ? null : reveal('The extension looks words up itself and adds cards to Anki directly. You’ll set that up next.'),
    !looking && !found && arriving(action('Check again', findApp), 'fade-in'),
  );
  status.prepend(h('i', looking ? 'dot looking' : found ? 'dot on' : 'dot off'));
  const withApp = app !== undefined && app !== null;
  return [
    arriving(stepOf(), 'fade-in'),
    headline('With the app, or on its own'),
    body('Mizune works in the browser by itself. With the Mizune app installed, the extension can use the app’s dictionaries and Anki settings, so both look words up the same way.'),
    gap(),
    append(
      box(status),
      // one switch here for what the settings split in two: who looks words up and makes the
      // cards, and whose player settings they are
      found && reveal(h('div', 'line'), append(
        row('Use the Mizune app', either(withApp,
          'Its dictionaries, Anki settings, look and keys are used here too. Nothing more to set up.',
          'The extension keeps its own dictionaries, Anki settings and look. You’ll set those up next.')),
        toggle(withApp, useApp),
      )),
    ),
    !looking && !found && reveal(
      h('div', 'small-note', 'Got the app since? Open it once, then check again. If it’s still not found, turn on Browser extension in its Settings, under General.'),
      link('Get the Mizune app ↗', 'https://mizune.app'),
    ),
  ];
}

function look(): Child[] {
  return [
    stepOf(),
    headline('Pick a look'),
    body('Your eyes, your call. It’s the player’s look over the video, and these pages’. Auto follows your computer’s light and dark mode.'),
    gap(),
    append(h('div', 'theme'), themePicker(player, change)),
  ];
}

function peek(): Child[] {
  const tiles = h('div', 'langs');
  for (const [code, name] of LANGUAGES) {
    if (code === 'ja') continue;
    const tile = h('button', player.peekLanguage === code ? 'lang on' : 'lang');
    tile.append(h('b', undefined, name));
    if (NATIVE[code] && NATIVE[code] !== name) tile.append(h('span', undefined, NATIVE[code]));
    tile.addEventListener('click', () => change({ peekLanguage: code }));
    tiles.append(tile);
  }
  const none = h('button', player.peekLanguage ? 'lang wide' : 'lang wide on');
  none.append(h('b', undefined, 'No peeking'), h('span', undefined, `Holding ${keyOf('Peek', 'KeyI')} shows nothing. For the strong-willed.`));
  none.addEventListener('click', () => change({ peekLanguage: '' }));
  tiles.append(none);
  return [
    stepOf(),
    headline('Peek in your language'),
    body(`Stuck on a line? Hold ${keyOf('Peek', 'KeyI')} and it shows in a language you know, from the site’s own subtitles. Pick yours, or turn peeking off if you’d rather not be tempted.`),
    gap(),
    tiles,
    h('div', 'small-note', 'You can change this any time in the settings, or from the player’s ⚙ menu.'),
  ];
}

// Dictionaries ----------------------------------------------------------------------------------

/** What's fetched without being asked for: the catalog's recommended entries (the frequency list and the names). The rest are in the settings. */
let catalog: CatalogEntry[] = [];
/**
 * How each dictionary asked for is getting on, as the installer says (installs.ts): it runs
 * beside the engine, not in this page, so they go in whether or not this tab stays open.
 */
let installs = new Map<string, Install>();
/** Asked for here, and not yet in what the installer's said: shown as waiting meanwhile. */
const asked = new Set<string>();
/** The built-in JMdict was in already when this page looked. */
let builtInThere = false;
let downloadsRefused = false;

async function loadCatalog() {
  const entries: CatalogEntry[] = (await engine(settings, { type: 'catalog' }))?.entries ?? [];
  catalog = entries.filter((e) => e.recommended);
  draw();
}

/** Those of them not in yet and not on their way. */
const toFetch = () => catalog.filter((e) => e.installed == null && (!installs.has(e.name) || installs.get(e.name)!.state === 'failed'));

/** The browser was asked, as the dictionaries' step came, whether Mizune may reach GitHub. */
let askedBrowser = false;

/**
 * The recommended dictionaries aren't a choice: they're fetched as the dictionaries' step comes. The browser
 * still asks whether Mizune may reach GitHub, which it only does in a click, so this is called
 * in the click that brings the step, and by the row's own Download if that was refused.
 */
function fetchRecommended(again = false) {
  const wanted = toFetch();
  if (!wanted.length || (askedBrowser && !again)) return;
  askedBrowser = true;
  api.permissions.request({ origins: DOWNLOAD_ORIGINS }).catch(() => false).then((allowed) => {
    downloadsRefused = !allowed;
    if (allowed) install(wanted);
    draw();
  });
}

/** What the installer says of them, drawn. */
function heardInstalls(said: Installs) {
  installs = new Map(Object.entries(said));
  for (const name of asked) {
    if (installs.has(name)) asked.delete(name);
    else installs.set(name, { state: 'queued' });
  }
  drawInstalls();
}

function drawInstalls() {
  // only the step that shows them is drawn again, so a menu open on another isn't shut; and on
  // the last, only the list of them, until they're all done
  if (step === 'dictionaries') draw();
  else if (step === 'done') {
    if (busy() && meter && running?.isConnected) fillMeter();
    else draw();
  }
}

/** Something's still downloading or being set up. */
const busy = () => [...installs.values()].some(underWay);
const failed = () => [...installs.values()].some((i) => i.state === 'failed');

/** The built-in JMdict, put in as the page opens, unless it's in already. */
async function startBuiltIn() {
  if (await builtInInstalled()) {
    builtInThere = true;
    return drawInstalls();
  }
  await requestBuiltIn();
}

function install(entries: CatalogEntry[]) {
  for (const e of entries) {
    asked.add(e.name);
    installs.set(e.name, { state: 'queued' });
  }
  void requestInstalls(entries);
}

function installStatus(name: string, installed: boolean): Child {
  const i = installs.get(name);
  if (!i) return installed ? h('span', 'status done', '✓  Installed') : null;
  switch (i.state) {
    case 'queued': return h('span', 'status', 'Waiting its turn…');
    case 'downloading': {
      const bar = h('div', 'bar');
      const track = h('i');
      const fill = h('b');
      fill.style.width = `${(i.fraction ?? 0) * 100}%`;
      track.append(fill);
      bar.append(h('span', 'status', 'Downloading'), track);
      return bar;
    }
    case 'importing': {
      if (i.fraction == null) return h('span', 'status', `Setting up… ${i.terms.toLocaleString()}`);
      const bar = h('div', 'bar');
      const track = h('i');
      const fill = h('b');
      fill.style.width = `${i.fraction * 100}%`;
      track.append(fill);
      bar.append(h('span', 'status', 'Setting up'), track);
      return bar;
    }
    case 'done': return h('span', 'status done', '✓  Installed');
    case 'failed': {
      const failed = h('span', 'status error', 'Couldn’t install');
      failed.title = i.message;
      return failed;
    }
  }
}

function dictionariesStep(): Child[] {
  const rows = catalog.map((entry) => row(
    entry.name,
    entry.description,
    // (not on its way: the browser's question went unanswered or was refused; or it didn't come)
    ...(installs.get(entry.name)?.state === 'failed'
      ? [installStatus(entry.name, false), action('Try again', () => fetchRecommended(true))]
      : [installStatus(entry.name, entry.installed != null) ?? action('Download', () => fetchRecommended(true))]),
  ));
  return [
    stepOf(),
    headline('Your dictionaries'),
    body('Words are looked up in dictionaries kept in this browser. JMdict comes built in, and a frequency list and a dictionary of names are downloaded from their makers.'),
    gap(),
    box(row([BUILT_IN.name, h('span', 'badge', 'Built in')], BUILT_IN.description, installStatus(BUILT_IN.name, builtInThere)),
      ...(catalog.length ? rows : [row('Getting the list…', null)])),
    h('div', 'small-note', downloadsRefused
      ? 'Mizune needs to reach GitHub to download these. Allow it here, or add them later in the settings.'
      : 'Jitendex and any other Yomitan dictionary can be added in the settings.'),
  ];
}

// Anki ------------------------------------------------------------------------------------------

let anki: AnkiState | null = null;

async function checkAnki() {
  anki = ANKI_CONNECTING;
  draw();
  anki = await connectAnki(settings);
  draw();
}

/** While Anki isn't answering on the Anki step, it's asked again every couple of seconds. */
setInterval(async () => {
  if (step !== 'anki' || !anki || anki.connected || anki.refused || anki.status === ANKI_CONNECTING.status) return;
  const now = await connectAnki(settings);
  if (step !== 'anki') return;
  if (now.connected || now.refused || now.status !== anki.status) {
    anki = now;
    draw();
  }
}, 2000);

/** One step of setting Anki up: its number, what to do, and something to do it with. */
function setupRow(number: number, text: string, ...trailing: Child[]): HTMLElement {
  const r = row(text, null, ...trailing);
  r.classList.add('setup');
  r.prepend(h('span', 'number', String(number)));
  return r;
}

/** AnkiConnect's code, copied with a click. */
function codeChip(code: string): HTMLButtonElement {
  const chip = h('button', 'code-chip');
  const copy = h('span', 'copy', 'Copy');
  chip.append(h('code', undefined, code), copy);
  chip.addEventListener('click', async () => {
    await navigator.clipboard.writeText(code).catch(() => {});
    copy.textContent = 'Copied';
    setTimeout(() => (copy.textContent = 'Copy'), 1500);
  });
  return chip;
}

function ankiStep(): Child[] {
  const looking = !anki || anki.status === ANKI_CONNECTING.status;
  const running = anki?.connected;
  const deck = settings.deck || MIZUNE_DECK;
  const cards = row(
    'Make Anki cards',
    !settings.anki ? 'Turn them on whenever you like, in Mizune’s settings.'
      : deck === MIZUNE_DECK ? 'They go in the Mizune deck.'
      : `They go in ${deck}.`,
    toggle(settings.anki, async (on) => {
      settings = await saveSettings({ anki: on });
      // turned on: Anki is asked again, which makes Mizune's deck and note type there
      if (on) return checkAnki();
      draw();
    }),
  );
  const status = row(
    looking ? 'Looking for Anki…' : running ? 'Anki is open and ready' : anki!.refused ? 'Anki hasn’t allowed this browser yet' : 'Anki isn’t answering',
    looking ? 'Cards go into Anki, a free flashcard app.'
      : running ? 'Cards go straight into it as you add them.'
      : anki!.refused ? 'Allow it, and answer the question Anki asks.'
      : 'Cards need Anki open, with the AnkiConnect add-on. Set it up now, or when you add your first card.',
    !looking && !running && anki!.refused && action('Allow in Anki', async () => {
      anki = { ...anki!, status: 'Answer the question in Anki…' };
      draw();
      const reply = await askAnki(settings);
      if (reply.granted) return checkAnki();
      anki = { ...anki!, status: reply.message ?? 'Anki didn’t allow it' };
      draw();
    }),
  );
  status.prepend(h('i', looking ? 'dot looking' : running ? 'dot on' : 'dot off'));
  // the first time: Anki, then AnkiConnect, then Anki again so the add-on starts
  const setup = settings.anki && !looking && !running && !anki!.refused;
  return [
    stepOf(),
    headline('Make flashcards with Anki'),
    body(`Look up a word, press ${keyOf('AddCard', 'KeyA')}, and it becomes an Anki card with the sentence, its audio and a still from the scene.`),
    gap(),
    box(
      cards,
      settings.anki && status,
      setup && setupRow(1, 'Get Anki, if you haven’t already. It’s free.', link('apps.ankiweb.net ↗', ANKI_DOWNLOAD)),
      setup && setupRow(2, 'In Anki, choose Tools › Add-ons › Get Add-ons…, paste this code and click OK.', codeChip(ANKICONNECT_CODE)),
      setup && setupRow(3, 'Close Anki and open it again. This step notices once it’s ready.'),
    ),
    h('div', 'small-note', 'Cards go in a deck called Mizune, with Mizune’s own note type, both made in Anki for you. Choose others in the settings.'),
  ];
}

// Word highlighting for a standalone browser. With the app, the welcome uses its choices.
function wordsStep(): Child[] {
  const v = player.vocabulary ?? settings.vocabulary;
  const update = (patch: Partial<Settings['vocabulary']>) => change({ vocabulary: { ...v, ...patch } });
  const decks = settings.anki && v.highlight;
  return [
    stepOf(),
    headline('Word highlighting'),
    body('Choose which words stand out in Japanese subtitles and which words Mizune looks up first.'),
    gap(),
    box(
      row('Colour words by frequency', 'Less common words appear in blue and rare words in purple. Automatic lookup favours common words.',
        toggle(v.frequency, (frequency) => update({ frequency }))),
      settings.anki && row('Highlight words with Anki', 'Dim words you know and look up unfamiliar words first.',
        toggle(v.highlight, (highlight) => update({ highlight }))),
      decks && deckChoices(v.decks, (decks) => update({ decks })),
      decks && row('Mature cards only', 'Count a word as known when a card has a review interval of at least 21 days.',
        toggle(v.matureOnly, (matureOnly) => update({ matureOnly }))),
    ),
  ];
}

function deckChoices(decks: string[] | null, save: (decks: string[] | null) => void): HTMLElement {
  if (!anki || anki === ANKI_CONNECTING) return row('Decks to check', 'Loading decks from Anki…');
  if (!anki.connected) return row('Decks to check', 'Open Anki to choose decks, or choose them later in Settings.', action('Retry', checkAnki));
  const selected = decks ?? [settings.deck || MIZUNE_DECK];
  const list = h('div', 'deck-list');
  for (const name of new Set([...anki.decks, ...selected])) {
    const check = h('input');
    check.type = 'checkbox';
    check.checked = selected.includes(name);
    check.addEventListener('change', () => save(check.checked ? [...selected, name] : selected.filter((d) => d !== name)));
    list.append(append(h('label'), check, name));
  }
  const available = anki.decks;
  return append(h('div'),
    row('Decks to check', 'Mizune includes subdecks. New cards still go to the deck set in Anki settings.',
      available.length > 0 && action('Select all decks', () => save(available))),
    row('Follow the deck for new cards', null, toggle(decks == null, (on) => save(on ? null : selected))),
    list);
}

// Done ------------------------------------------------------------------------------------------

/** Whether Mizune's button is out on the toolbar, where the browser can say. */
let pinned: boolean | null = null;

async function checkPinned() {
  const settings = await (api.action as any).getUserSettings?.().catch(() => null);
  const now = typeof settings?.isOnToolbar === 'boolean' ? settings.isOnToolbar : null;
  if (now !== pinned) {
    pinned = now;
    if (step === 'done') draw();
  }
}

const PUZZLE = '<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linejoin="round"><path d="M6.5 2.5a1.5 1.5 0 0 1 3 0V4H12a.5.5 0 0 1 .5.5V7H11a1.5 1.5 0 0 0 0 3h1.5v2.5a.5.5 0 0 1-.5.5H9.5v-1.5a1.5 1.5 0 0 0-3 0V13H4a.5.5 0 0 1-.5-.5V10H5a1.5 1.5 0 0 0 0-3H3.5V4.5A.5.5 0 0 1 4 4h2.5z"/></svg>';

function toolbar(): HTMLElement {
  const bar = h('div', 'toolbar');
  const puzzle = h('span', 'button');
  puzzle.innerHTML = PUZZLE;
  const mizune = h('span', 'button mizune');
  const icon = h('img');
  icon.src = 'icons/32.png';
  icon.alt = '';
  mizune.append(icon);
  bar.append(h('span', 'address'), puzzle, mizune);
  return bar;
}

/** On the last step, the dictionaries still on their way, or the ones that didn't make it. */
let running: HTMLElement | null = null;
/** The parts of it that change as they go in, changed where they stand so the bar moves smoothly. */
let meter: { count: HTMLElement; fill: HTMLElement; detail: HTMLElement } | null = null;

/** The one downloading or going in, else the next to. */
const going = () => {
  const all = [...installs];
  return all.find(([, i]) => i.state === 'downloading' || i.state === 'importing') ?? all.find(([, i]) => i.state === 'queued');
};

/** How far along each is, 0 to 1: a downloaded one's download is the first two fifths of it. */
function fractionOf(name: string, i: Install): number {
  const download = name === BUILT_IN.name ? 0 : 0.4;
  switch (i.state) {
    case 'queued': return 0;
    case 'downloading': return download * (i.fraction ?? 0);
    case 'importing': return download + (1 - download) * (i.fraction ?? 0);
    default: return 1;
  }
}

function fillMeter() {
  const now = going();
  if (!meter || !now) return;
  const [name, i] = now;
  const all = [...installs];
  const settled = all.filter(([, each]) => !underWay(each)).length;
  meter.count.textContent = `${settled + 1} of ${all.length}`;
  meter.fill.style.width = `${(all.reduce((sum, [n, each]) => sum + fractionOf(n, each), 0) / all.length) * 100}%`;
  const doing = i.state === 'downloading' ? `downloading${i.bytes ? `, ${(i.bytes / 1e6).toFixed(1)} MB` : ''}`
    : i.state === 'importing' ? `setting up${i.terms ? `, ${i.terms.toLocaleString()} terms` : ''}`
    : 'starting';
  meter.detail.textContent = `${name}: ${doing}. Keep your browser open until they’re done.`;
}

/** All of them as one: how many are in, a bar for how far along they are together, and what's happening now. */
function runningBox(): HTMLElement {
  meter = null;
  if (!going()) {
    const lost = [...installs].filter(([, i]) => i.state === 'failed').map(([name]) => name);
    return lost.length
      ? box(row(`Couldn’t install ${lost.join(', ')}`, 'Try again in the settings, under Dictionaries.'))
      : box(row('Your dictionaries are ready', null, h('span', 'status done', '✓')));
  }
  const count = h('span', 'status');
  const fill = h('b');
  const detail = h('div', 'detail');
  meter = { count, fill, detail };
  fillMeter();
  const head = append(h('div', 'title'), h('span', 'grow', 'Setting up your dictionaries'), count);
  return append(h('div', 'box'), append(h('div', 'meter'), head, append(h('i'), fill), detail));
}

function done(): Child[] {
  // what's on its way, what didn't make it, or that they're all in
  running = installs.size ? runningBox() : null;
  // (what its button does is in the words above, and the keys are in the player's tour)
  const pin = pinned
    ? row('Mizune’s pinned to the toolbar', null, h('span', 'status done', '✓'))
    : row('Pin Mizune to the toolbar', 'Click the puzzle piece by the address bar, then the pin beside Mizune.', toolbar());
  return [
    mascot(true),
    eyebrow('準備完了'),
    headline('You’re all set!'),
    body('Open a show with Japanese subtitles and click Mizune’s button. The first time, a short tour shows you round.'),
    siteList(WATCH_SITES),
    gap(),
    running,
    running && h('div', 'gap tight'),
    box(pin),
    // the counts start once this is closed, so turning them off here means none are sent
    h('div', 'gap tight'),
    box(row('Send anonymous usage counts', USAGE_DETAIL, toggle(counting, (on) => {
      setUsageOn(on).then((now) => {
        counting = now;
        draw();
      });
    }))),
  ];
}

// ---- moving through ----------------------------------------------------------------------------

function draw(direction: -1 | 0 | 1 = 0) {
  drawTheme(read);
  const list = steps();
  const at = list.indexOf(step);
  $('dots').replaceChildren(...list.map((_, i) => h('i', i === at ? 'on' : i < at ? 'done' : undefined)));
  const parts = { welcome, app: appStep, look, peek, dictionaries: dictionariesStep, anki: ankiStep, words: wordsStep, done }[step]();
  const page = $('step');
  const scroll = page.parentElement!.scrollTop;
  page.replaceChildren(...parts.filter((p): p is Node | string => !!p));
  if (direction) {
    page.classList.remove('in-next', 'in-back');
    void page.offsetWidth;
    page.classList.add(direction > 0 ? 'in-next' : 'in-back');
    page.parentElement!.scrollTop = 0;
  } else {
    page.parentElement!.scrollTop = scroll;
  }

  $('footer').hidden = step === 'welcome';
  $('back').hidden = at <= 0;
  $('next').textContent = nextLabel();
}

function nextLabel(): string {
  switch (step) {
    case 'app': return app === null ? 'Skip' : 'Continue';
    case 'anki': return 'Continue';
    case 'done': return 'Close';
    default: return 'Continue';
  }
}

function go(by: -1 | 1) {
  const list = steps();
  const next = list[Math.min(list.length - 1, Math.max(0, list.indexOf(step) + by))];
  if (next === step) return;
  step = next;
  draw(by);
  // the app's looked for when its step comes, not before: till then the page is the extension's own
  if (step === 'app' && !looked) findApp();
  if (step === 'anki' && !anki) checkAnki();
  if (step === 'done') {
    confetti();
    checkPinned();
  }
}

$('back').addEventListener('click', () => go(-1));
$('next').addEventListener('click', () => {
  const list = steps();
  if (list[list.indexOf(step) + 1] === 'dictionaries') fetchRecommended();
  if (step === 'done') {
    welcomed().finally(() => api.tabs.getCurrent().then((tab) => (tab?.id != null ? api.tabs.remove(tab.id) : window.close())));
    return;
  }
  go(1);
});

addEventListener('keydown', (event) => {
  if (event.target instanceof HTMLSelectElement) return;
  if (event.key === 'ArrowRight' && step !== 'done' && step !== 'welcome') $('next').click();
  if (event.key === 'ArrowLeft' && step !== 'welcome') go(-1);
});

// a pin made while the page is up shows on it
addEventListener('focus', checkPinned);
setInterval(() => step === 'done' && checkPinned(), 1500);

// ---- confetti ----------------------------------------------------------------------------------

/** A burst of paper confetti in the theme's colours, falling once (the app's Confetti). */
function confetti() {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  const canvas = h('canvas', 'confetti');
  document.body.append(canvas);
  const ratio = devicePixelRatio || 1;
  canvas.width = innerWidth * ratio;
  canvas.height = innerHeight * ratio;
  const context = canvas.getContext('2d')!;
  const style = getComputedStyle(document.documentElement);
  const colour = (name: string) => style.getPropertyValue(`--${name}`).trim() || '#B9DFC8';
  const colours = [colour('primary'), colour('secondary'), colour('tertiary'), colour('primary')];
  let seed = 7;
  const random = () => ((seed = (seed * 16807) % 2147483647) - 1) / 2147483646;
  const pieces = Array.from({ length: 90 }, (_, i) => ({
    x: random(), delay: random() * 0.35, drift: (random() - 0.5) * 0.25, spin: (random() - 0.5) * 900, colour: colours[i % 4], wide: random() > 0.5,
  }));
  const start = performance.now();
  const frame = (now: number) => {
    const t = (now - start) / 2600;
    context.clearRect(0, 0, canvas.width, canvas.height);
    if (t >= 1) return canvas.remove();
    for (const p of pieces) {
      const local = (t - p.delay) / (1 - p.delay);
      if (local <= 0 || local >= 1) continue;
      const x = canvas.width * (p.x + p.drift * local);
      const y = canvas.height * (-0.1 + 1.15 * local * local);
      const w = (p.wide ? 9 : 5) * ratio, ht = 6 * ratio;
      context.save();
      context.globalAlpha = local > 0.75 ? (1 - local) / 0.25 : 1;
      context.translate(x, y);
      context.rotate((p.spin * local * Math.PI) / 180);
      context.fillStyle = p.colour;
      context.fillRect(-w / 2, -ht / 2, w, ht);
      context.restore();
    }
    requestAnimationFrame(frame);
  };
  requestAnimationFrame(frame);
}

// ---- starting ----------------------------------------------------------------------------------

/** Whether the app's been looked for yet. */
let looked = false;

/** A welcome opened by the install, which hasn't been asked yet whether to use the app. */
async function unasked(): Promise<boolean> {
  if (location.hash !== '#first') return false;
  const stored = (await api.storage.local.get('settings')).settings as Partial<Settings> | undefined;
  return stored?.engine === undefined;
}

/**
 * Looks for the app. Found on a first run, it's there to be turned on: nothing of the app's comes
 * into the page till it's asked for, so the look doesn't change under someone who's only arrived.
 */
async function findApp() {
  looked = true;
  app = null;
  installed = null;
  draw();
  let there = await appInstalled();
  if (typeof there === 'string' && await unasked()) await keep({ engine: 'browser' });
  // (the extension's own engine isn't waited for: it can take a while to start)
  const answers = settings.engine === 'browser' ? undefined : await appVersion();
  if (answers !== undefined) there = answers;
  show(answers, there, await readPlayer(settings, answers));
}

async function keep(changes: Partial<Settings>) {
  settings = await saveSettings(changes);
  api.runtime.sendMessage({ type: 'settingsChanged' }).catch(() => {});
}


/** Who answers, and whose settings these are, drawn: a change of look comes in over the old one. */
function show(answers: string | undefined, there: string | undefined, next: Read) {
  if (installed === null && step === 'app') answeredAt = performance.now();
  crossFade(lookOf(next) !== lookOf(read), () => {
    app = answers;
    installed = there;
    read = next;
    player = read.player;
    // (a step that's no longer one of them: back to the one that says why)
    if (!steps().includes(step)) step = 'app';
    draw();
  });
  if (answers === undefined) startOwn();
}

/**
 * The extension's own engine, then its list of dictionaries and the one built in. Nothing runs
 * the engine until the background's asked which engine answers, so that's asked first: the list
 * asked of an engine that isn't there would never come.
 */
async function startOwn() {
  // (the switch was put back on meanwhile: the app answers, and none of this is wanted)
  if (await appVersion() !== undefined) return;
  // the list first: while a dictionary goes in, the engine answers nothing else
  if (!catalog.length) await loadCatalog();
  startBuiltIn();
}

/** The latest flip of the app step's switch: one still being answered gives way to it. */
let flips = 0;

/** The app step's switch. The app's been found already, so nothing's looked for: only who answers changes. */
async function useApp(on: boolean) {
  const flip = ++flips;
  // the switch slides over first, then the page changes under it
  const slid = new Promise((done) => setTimeout(done, 200));
  await keep({ engine: on ? 'auto' : 'browser' });
  // off, it's all here already; on, the app's asked for its settings
  const answers = on ? await appVersion() : undefined;
  const next = on ? await readPlayer(settings, answers) : ownPlayer(settings);
  const there = on && answers === undefined ? await appInstalled() : answers ?? installed ?? undefined;
  await slid;
  if (flip === flips) show(answers, there, next);
}

async function start() {
  settings = await loadSettings();
  counting = await usageOn();
  read = ownPlayer(settings);
  player = read.player;
  systemDark.addEventListener('change', () => drawTheme(read));
  draw();
  followInstalls(heardInstalls);
}

start();
