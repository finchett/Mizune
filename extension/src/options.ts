// The options page, drawn as the app's Settings (SettingsScreen.kt): its panes, rows and words,
// with what the browser adds (whether to use the app). With the app in use, lookups and cards
// are its own, and the player's settings and keys are too. Without it, this is also where the
// extension's own engine gets its dictionaries and Anki setup.
import { language, loadLanguage, localise, saveLanguage, tr, website } from './language';
import { bindingName, capLabel } from './content/keys';
import { bandColour, frequencyIcon, presets } from './word-colours';
import { host } from './content/vocabulary';
import { AnkiWarning } from './content/anki-warning';
import { h } from './dom';
import { appInstalled, appVersion, changePlayer as changeSettings, crossFade, drawTheme, isShared, lookOf, ownPlayer, PlayerSettings, Read, readPlayer, systemDark } from './player-settings';
import {
  ANKI_CONNECTING, AnkiState, askAnki, dictionaryDetail, dictionaryName, installName, editions, CatalogEntry, connectAnki as connect, Dictionary, DOWNLOAD_ORIGINS,
  engine as askOwnEngine, importDictionary, languagePicker, LANGUAGES, themePicker as picker,
} from './setup';
import { followInstalls, Installs, requestInstalls, underWay } from './installs';
import { ANKICONNECT_CODE, api, DEFAULT_SETTINGS, Entry, loadSettings, MIZUNE_DECK, MIZUNE_NOTE_TYPE, QuietHelp, quietHelp, saveSettings, Settings, showAllHelp } from './shared';
import { setUsageOn, USAGE_DETAIL, usageOn } from './usage';
import { AppCard, PEEKS, Preview, preview } from './previews';

const $ = <T extends HTMLElement = HTMLElement>(id: string) => document.getElementById(id) as T;

const PANES = ['General', 'Dictionaries', 'Playback', 'Appearance', 'Anki', 'Keyboard'] as const;
/** The panes, and About, which Mizune's name at the sidebar's foot opens, as in the app. */
type Pane = (typeof PANES)[number] | 'About';
const paneNamed = (name: string): Pane | undefined => (name === 'About' ? 'About' : PANES.find((p) => p === name));

let settings: Settings;
let pane: Pane = paneNamed(decodeURIComponent(location.hash.slice(1))) ?? 'General';
/** The app's version while it answers lookups; undefined while the extension's own engine does. */
let app: string | undefined;
/** The app's version while it's on this computer and switched off here; undefined otherwise. */
let installed: string | undefined;
let checked = false;
/** Use the Mizune app was just switched, and the app or the extension's own engine hasn't answered yet. */
let switching = false;
/** Whether the anonymous usage counts are on (usage.ts). */
let counting = false;

// ---- the player's settings and keys: the app's while they're shared, else the extension's ---

let read: Read;
let player: PlayerSettings;
let syncError: string | null = null;

function use(next: Read) {
  read = next;
  player = next.player;
  syncError = next.error;
}

async function loadPlayer() {
  use(await readPlayer(settings, app));
}

async function changePlayer(change: Partial<PlayerSettings>) {
  use({ ...read, player: { ...player, ...change } });
  render();
  const done = await changeSettings(settings, app, read, change);
  settings = done.settings;
  use(done.read);
  render();
}

systemDark.addEventListener('change', render);
// a pane's opened by its name: the player's prompts ask for one
addEventListener('hashchange', () => {
  const asked = paneNamed(decodeURIComponent(location.hash.slice(1)));
  if (!asked || asked === pane) return;
  pane = asked;
  document.querySelector('.scroll')!.scrollTop = 0;
  render();
  if (pane === 'Anki' && app !== undefined) void askAppCard();
});

// ---- the design's parts ------------------------------------------------------------------------

type Child = Node | string | null | undefined | false;

function append(parent: HTMLElement, children: Child[]): HTMLElement {
  for (const child of children) if (child) parent.append(child);
  return parent;
}

/** Beside the name of a section whose settings are the app's too, while they're shared: a change in either shows in both. */
const sharedNote = () => (isShared(app) ? tr('Shared with the Mizune app') : null);

function section(title: string, note: string | null, ...children: Child[]): HTMLElement {
  const label = h('div', 'label');
  label.append(h('span', 'text', title));
  if (note) label.append(h('span', 'note', note));
  const el = append(h('section'), [label, ...children]);
  el.dataset.k = `s:${title}`;
  return el;
}

/** Rows on a card, a line between each. */
function card(...rows: Child[]): HTMLElement {
  const box = h('div', 'card');
  rows.filter(Boolean).forEach((row, i) => {
    if (i > 0) box.append(h('div', 'divider'));
    box.append(row as Node);
  });
  return box;
}

function row(title: string, detail: Child | Child[], ...controls: Child[]): HTMLElement {
  const words = h('div', 'words');
  words.append(h('div', 'title', title));
  const details = Array.isArray(detail) ? detail : [detail];
  if (details.some(Boolean)) words.append(append(h('div', 'detail'), details));
  const line = h('div', 'row');
  line.dataset.k = `r:${title}`;
  line.append(words);
  if (controls.some(Boolean)) line.append(append(h('div', 'controls'), controls));
  return line;
}

function toggle(on: boolean, change: (on: boolean) => void): HTMLButtonElement {
  const button = h('button', on ? 'toggle on' : 'toggle');
  button.setAttribute('role', 'switch');
  button.setAttribute('aria-checked', String(on));
  button.addEventListener('click', () => change(!on));
  return button;
}

function toggleRow(title: string, detail: string | null, on: boolean, change: (on: boolean) => void): HTMLElement {
  const button = toggle(on, change);
  button.setAttribute('aria-label', title);
  button.dataset.k = `t:${title}`;
  return row(title, detail, button);
}

function smallButton(text: string, onClick: () => void): HTMLButtonElement {
  const button = h('button', 'small', text);
  button.addEventListener('click', onClick);
  return button;
}

function textAction(text: string, kind: '' | 'primary' | 'error', onClick: () => void, enabled = true): HTMLButtonElement {
  const button = h('button', `text-action ${kind}`.trim(), text);
  button.disabled = !enabled;
  button.addEventListener('click', onClick);
  return button;
}

/** The design's select: the value and a ▾, opening a menu of [options]. */
function select(value: string, options: string[], onSelect: (index: number) => void, width: number, muted = false): HTMLElement {
  const box = h('div', 'select-box');
  box.style.width = `${width}px`;
  const button = h('button', muted ? 'select muted' : 'select');
  button.append(h('span', 'value', value), h('span', 'arrow', '▾'));
  button.addEventListener('click', (event) => {
    event.stopPropagation();
    const open = box.querySelector('.dropdown');
    closeMenus();
    if (open) return;
    const menu = h('div', 'dropdown');
    options.forEach((option, i) => {
      const item = h('button', undefined, option);
      item.addEventListener('click', () => {
        closeMenus();
        onSelect(i);
      });
      menu.append(item);
    });
    box.append(menu);
  });
  box.append(button);
  return box;
}

function closeMenus() {
  for (const menu of document.querySelectorAll('.dropdown')) menu.remove();
}

addEventListener('click', closeMenus);

/** A text field, saved once typing pauses; [key] keeps it focused while the pane's drawn again. */
function textInput(key: string, value: string, onChange: (value: string) => void, width: number, placeholder = ''): HTMLInputElement {
  const input = h('input', 'input');
  input.dataset.key = key;
  input.value = value;
  input.placeholder = placeholder;
  input.style.width = `${width}px`;
  let timer = 0;
  input.addEventListener('input', () => {
    clearTimeout(timer);
    timer = setTimeout(() => onChange(input.value), 600);
  });
  return input;
}

const keycap = (text: string) => h('span', 'keycap', text);

/** Words for something still on its way, breathing while they're there. */
const waiting = (text: string) => h('span', 'waiting', text);

/** How far along something is: [fraction] of the way, or a sweep while that's not known. */
function bar(fraction?: number): HTMLElement {
  const track = h('div', fraction == null ? 'bar unknown' : 'bar');
  track.dataset.k = 'bar';
  const fill = h('i');
  if (fraction != null) fill.style.width = `${Math.round(fraction * 1000) / 10}%`;
  track.append(fill);
  fill.dataset.k = 'bar-fill';
  return track;
}

/** A row's shape while what goes in it is still loading. */
function skeleton(): HTMLElement {
  const line = h('div', 'row skeleton');
  const words = h('div', 'words');
  words.append(h('i', 'bone'), h('i', 'bone short'));
  line.append(words);
  return line;
}

function below(text: string, error = false): HTMLElement {
  return h('div', error ? 'below error' : 'below', text);
}

// ---- the panes -------------------------------------------------------------------------------

/** Opens [p], from the sidebar. */
function openPane(p: Pane) {
  if (p === pane) return;
  pane = p;
  history.replaceState(null, '', `#${p}`);
  document.querySelector('.scroll')!.scrollTop = 0;
  render();
  if (p === 'Anki') {
    if (app !== undefined) void askAppCard();
    else void connectAnki(true);
  }
}

$('about').addEventListener('click', () => openPane('About'));

/** The open pane's preview, beside it. */
let shownPreview: Preview | null = null;

// pointing at a row in the pane picks it out in the preview (the keyboard's keys)
let pointedAt: string | null = null;
$('content').addEventListener('mouseover', (event) => {
  const row = (event.target as HTMLElement).closest<HTMLElement>('.row.key');
  const title = row?.querySelector('.title')?.textContent ?? null;
  if (title === pointedAt) return;
  pointedAt = title;
  shownPreview?.point?.(title);
});
$('content').addEventListener('mouseleave', () => {
  pointedAt = null;
  shownPreview?.point?.(null);
});

/** The pane last drawn, so a new one rises in and the same one is only changed. */
let shownPane: Pane | null = null;

/**
 * Draws the open pane. It's built afresh each time, so for what changed to move rather than jump,
 * each keyed part (data-k) is first drawn as it was, then, a frame on, as it is now; parts that
 * weren't there before fade in.
 */
function render() {
  if (!player) return;
  drawTheme(read);
  const decks = pane === 'Playback' && checked && !switching && read.ankiEnabled && !!player.vocabulary?.highlight;
  if (decks && !showingDecks) void loadDecks();
  showingDecks = decks;
  const before = snapshot();
  const entering = shownPane !== pane;
  shownPane = pane;

  const nav = $('nav');
  const items = PANES.map((p) => {
    const item = h('button', p === pane ? 'nav on' : 'nav', tr(p));
    item.dataset.k = `n:${p}`;
    item.addEventListener('click', () => openPane(p));
    return item;
  });
  $('about').classList.toggle('on', pane === 'About');
  // the highlight stays the one element throughout, so it glides on from wherever it is
  for (const old of nav.querySelectorAll(':scope > .nav')) old.remove();
  nav.append(...items);

  const name = $('pane-name');
  if (entering) {
    const title = h('span', 'pane-title', tr(pane));
    name.replaceChildren(title);
  }
  const content = $('content');
  // a field being typed in stays so
  const typing = document.activeElement instanceof HTMLInputElement ? document.activeElement : null;
  const sections = {
    General: general, Dictionaries: dictionariesPane, Playback: playback, Appearance: appearance, Anki: ankiPane, Keyboard: keyboard, About: about,
  }[pane]().filter((s): s is HTMLElement => !!s);
  const warning = availability.items[0];
  if (warning && pane !== 'Anki') {
    const banner = h('button', 'anki-banner', warning.title);
    banner.append(h('span', '', '›'));
    banner.onclick = () => openPane('Anki');
    sections.unshift(banner);
  }
  sections.forEach((section, i) => section.style.setProperty('--i', String(i)));
  content.classList.remove('entering');
  content.replaceChildren(...sections);
  // and beside it, how its settings look
  shownPreview?.stop?.();
  shownPreview = preview({
    pane, settings, player, app, ankiEnabled: read.ankiEnabled, dictionaries, example, anki, appCard, appAnimated: !!read?.animated, fill, rounded,
    actions: shortcutActions(), fixed: fixedKeys().filter((f) => f.caps.length),
  });
  const side = $('preview');
  side.classList.remove('entering');
  side.replaceChildren(...(shownPreview ? [shownPreview.element] : []));
  if (pointedAt) shownPreview?.point?.(pointedAt);
  // nothing new may be measured before this, or it's drawn as it is now, and moves from there
  carryOver(before, entering);
  if (entering) {
    void content.offsetWidth;
    content.classList.add('entering');
    side.classList.add('entering');
    // once it's in, it lets go of the animation, which otherwise can leave it unpainted
    side.firstElementChild?.addEventListener('animationend', () => side.classList.remove('entering'), { once: true });
  }
  movePill(pane === 'About' ? null : items[PANES.indexOf(pane)]);
  const again = typing?.dataset.key && content.querySelector<HTMLInputElement>(`[data-key="${typing.dataset.key}"]`);
  if (again && typing) {
    again.value = typing.value;
    again.focus();
    again.setSelectionRange(typing.selectionStart, typing.selectionEnd);
  }
}

/** The open pane's highlight, onto [item]: put there the first time, gliding there after. About has none. */
function movePill(item: HTMLElement | null) {
  let pill = $('nav').querySelector<HTMLElement>(':scope > .pill');
  const first = !pill;
  if (!pill) {
    pill = h('div', 'pill');
    pill.style.transition = 'none';
    $('nav').prepend(pill);
  }
  pill.classList.toggle('away', !item);
  if (!item) return;
  pill.style.transform = `translateY(${item.offsetTop}px)`;
  pill.style.height = `${item.offsetHeight}px`;
  if (first) {
    void pill.offsetWidth;
    pill.style.transition = '';
  }
}

interface Looks { className: string; style: string }

const looksOf = (el: HTMLElement): Looks => ({
  className: el.className.replace(/\s*\bappear\b/g, ''),
  style: (el.getAttribute('style') ?? '').replace(/\s*animation-delay:[^;]*;?/, ''),
});

/** When each part that's fading in started to, so drawing it again carries on the fade. */
const appearing = new Map<string, number>();
const APPEAR_MS = 300;

function snapshot(): Map<string, Looks> {
  const looks = new Map<string, Looks>();
  for (const el of document.querySelectorAll<HTMLElement>('[data-k]')) looks.set(el.dataset.k!, looksOf(el));
  return looks;
}

function carryOver(before: Map<string, Looks>, entering: boolean) {
  if (!before.size) return;
  const changed: [HTMLElement, Looks][] = [];
  const now = performance.now();
  for (const el of document.querySelectorAll<HTMLElement>('[data-k]')) {
    const key = el.dataset.k!;
    const was = before.get(key);
    if (!was) {
      // new here: it fades in, unless a whole new pane is rising in, or what it's in is already fading in
      if (!entering && !el.parentElement?.closest('.appear')) {
        el.classList.add('appear');
        appearing.set(key, now);
      }
      continue;
    }
    const since = appearing.has(key) ? now - appearing.get(key)! : Infinity;
    if (since < APPEAR_MS && !entering) {
      el.classList.add('appear');
      el.style.animationDelay = `${-since}ms`;
      continue;
    }
    appearing.delete(key);
    const looks = looksOf(el);
    if (was.className === looks.className && was.style === looks.style) continue;
    el.className = was.className;
    el.setAttribute('style', was.style);
    changed.push([el, looks]);
  }
  if (!changed.length) return;
  void document.body.offsetWidth;
  for (const [el, looks] of changed) {
    el.className = looks.className;
    el.setAttribute('style', looks.style);
  }
}

// General ----------------------------------------------------------------------------------------

function general(): Child[] {
  const title = tr('Use the Mizune app');
  const using = settings.engine !== 'browser';
  const version = app ?? installed;
  const useApp = !checked ? row(title, waiting(tr('Finding Mizune…')))
    : version === undefined && !switching
      ? row(title, tr('Mizune isn’t installed, so the extension keeps its own dictionaries, Anki settings and look'))
    : toggleRow(
      title,
      using
        ? tr("{0} is installed. Its dictionaries, Anki settings, look and keys are used here too", version ? `Mizune ${version}` : 'Mizune')
        : tr('The extension keeps its own dictionaries, Anki settings and look'),
      using,
      setEngine,
    );
  const peekKey = player.keys.Peek?.[0];
  const peekOptions = [['', tr('Off')], ...LANGUAGES.map(([code, name]) => [code, tr(name)])];
  const peek = peekOptions.find(([code]) => code === player.peekLanguage)?.[1] ?? player.peekLanguage;
  const locale = languagePicker(async code => {
    await saveLanguage(code, settings.peekLanguage);
  });
  return [
    section(tr('App'), null,
      card(row(tr('Interface language'), null, locale), useApp),
      syncError && below(syncError, true),
    ),
    section(tr('Languages'), sharedNote(),
      card(row(tr('Peek language'),
        peekKey ? tr('Hold {0} to show subtitles in this language').split(/(\{0\})/)
          .map(part => part === '{0}' ? keycap(capLabel(peekKey)) : part)
          : tr('Hold the line to show subtitles in this language'),
        select(peek, peekOptions.map(([, name]) => name), (i) => changePlayer({ peekLanguage: peekOptions[i][0] }), 150))),
    ),
    section(tr('Privacy'), null,
      card(toggleRow(tr('Send anonymous usage counts'), tr(USAGE_DETAIL), counting, (on) => {
        setUsageOn(on).then((now) => {
          counting = now;
          render();
        });
      })),
    ),
  ];
}

/**
 * Use the Mizune app, switched. The switch and its words change at once; the rest follows when
 * the app, or the extension's own engine (which takes a moment to start), has answered.
 */
async function setEngine(on: boolean) {
  deckRequest++;
  availableDecks = undefined;
  switching = true;
  availability.stop();
  settings = await saveSettings({ engine: on ? 'auto' : 'browser' });
  api.runtime.sendMessage({ type: 'settingsChanged' }).catch(() => {});
  render();
  await findEngine();
}

/** Counts the looks for the app: an earlier one's answer, come late, doesn't undo a later one's. */
let finds = 0;

/** Whether the app answers lookups, and with it, whose settings these are. */
async function findEngine() {
  const find = ++finds;
  const version = await appVersion();
  // (switched off here, the app may still be on this computer, to switch back to)
  const there = version === undefined && settings.engine === 'browser' ? await appInstalled() : undefined;
  if (find !== finds) return;
  example = null;
  app = version;
  installed = there;
  // (whose settings these are may have changed, and the look with it)
  const before = read;
  await loadPlayer();
  if (find !== finds) return;
  checked = true;
  switching = false;
  watchAnki();
  crossFade(!!before && lookOf(before) !== lookOf(read), render);
  if (app !== undefined) {
    void askAppCard();
    void loadExample();
  } else {
    await loadDictionaries();
    // with cards off too, for the preview: Anki's note type, or Mizune's own while Anki's away
    await connectAnki();
  }
}

// Dictionaries -----------------------------------------------------------------------------------

/** A message to the extension's own engine. */
const engine = (message: Record<string, unknown>) => askOwnEngine(settings, message);

let dictionaries: Dictionary[] | null = null;
let example: Entry | null = null;
let exampleRequest = 0;

/** Show the same word the player would, with definitions in the installed dictionaries' order. */
async function loadExample() {
  const request = ++exampleRequest;
  const result = await host({ type: 'lookup', text: '天気', start: 0, length: 2 }).catch(() => null);
  if (request !== exampleRequest) return;
  example = result?.entries?.find((e: Entry) => e.expression === '天気' && e.reading === 'てんき') ?? null;
  if (pane === 'Dictionaries' || pane === 'Playback') render();
}
let catalog: CatalogEntry[] = [];
/** What's being downloaded or imported, and how far along, while something is. */
let importing: { text: string; fraction?: number } | null = null;
let importError: string | null = null;
/**
 * The dictionaries being downloaded and put in by the installer (installs.ts), which runs beside
 * the engine: asked for here or on the welcome page, and going in whether or not either's open.
 */
let installs: Installs = {};
/** What's on the strip is the installer's, not a file being imported here. */
let installerShown = false;
/** Why the last of the installer's didn't go in. */
let installError: string | null = null;

async function loadDictionaries(reply?: any) {
  if (reply?.type === 'dictionaries' && !reply.imported) void api.runtime.sendMessage({ type: 'settingsChanged' });
  const list = reply?.type === 'dictionaries' ? reply : await engine({ type: 'dictionaries' });
  dictionaries = list?.dictionaries ?? [];
  catalog = (await engine({ type: 'catalog' }))?.entries ?? [];
  if (app === undefined) {
    void loadExample();
    if (pane === 'Anki') void connectAnki(true);
  }
  render();
}

const count = (n: number) => n.toLocaleString(language());

function dictionariesPane(): Child[] {
  if (app !== undefined) {
    return [section(tr('Installed dictionaries'), null,
      card(row(tr('The app’s dictionaries'), tr('Words are looked up in the dictionaries installed in Mizune. Change them in its settings')))),
    ];
  }
  const list = dictionaries ?? [];
  const rows: HTMLElement[] = list.map((d, i) => {
    const line = h('div', 'row dictionary');
    line.dataset.k = `d:${d.id}`;
    const arrows = h('div', 'arrows');
    arrows.append(
      textAction('▲', '', async () => loadDictionaries(await engine({ type: 'moveDictionary', id: d.id, direction: -1 })), i > 0),
      textAction('▼', '', async () => loadDictionaries(await engine({ type: 'moveDictionary', id: d.id, direction: 1 })), i < list.length - 1),
    );
    const words = h('div', 'words');
    words.append(
      h('div', 'title strong', d.title),
      h('div', 'detail', `${count(d.terms)} ${tr(d.terms === 1 ? 'term' : 'terms')}${d.meta ? tr(" · {0} frequency/pitch", count(d.meta)) : ''}`),
    );
    const enabled = toggle(d.enabled, async (on) => loadDictionaries(await engine({ type: 'enableDictionary', id: d.id, enabled: on })));
    enabled.dataset.k = `td:${d.id}`;
    enabled.setAttribute('aria-label', d.title);
    line.append(arrows, words, enabled,
      textAction(tr('Remove'), 'error', async () => {
        if (!confirm(tr("Remove {0} from this browser?", d.title))) return;
        await loadDictionaries(await engine({ type: 'deleteDictionary', id: d.id }));
      }));
    return line;
  });
  if (!dictionaries) rows.push(skeleton(), skeleton());
  else if (!list.length) rows.push(row(tr('No dictionaries yet'), tr('Download one below, or import a Yomitan dictionary')));
  const strip = h('div', 'strip');
  strip.append(textAction(tr('+ Import Yomitan dictionary…'), 'primary', () => $('zip').click(), !importing));
  if (importing) {
    strip.append(h('span', 'status', importing.text), bar(importing.fraction));
  }
  return [
    section(tr('Installed dictionaries'), tr('Looked up in order, top first'),
      append(card(...rows), [rows.length ? h('div', 'divider') : null, strip]),
      (importError ?? installError) && below((importError ?? installError)!, true)),
    catalog.length > 0 && section(tr('Download'), null,
      card(...editions(catalog, player.peekLanguage || language()).map((entry) => {
        const now = installs[entry.name];
        return row(
          dictionaryName(entry),
          dictionaryDetail(entry),
          underWay(now)
            ? h('span', 'queued', now!.state === 'queued' ? tr('Waiting its turn…') : now!.state === 'downloading' ? tr('Downloading…') : tr('Setting up…'))
            : entry.installed == null ? smallButton(tr('Download'), () => download(entry)) : h('span', 'queued', tr('Installed')),
        );
      }))),
  ];
}

/** Asks the installer for [entry]: it waits its turn behind any already asked for. */
async function download(entry: CatalogEntry) {
  // asked for here, before anything is awaited, while the click still counts
  const allowed = await api.permissions.request({ origins: DOWNLOAD_ORIGINS });
  if (!allowed) return failImport(tr("Mizune needs to reach GitHub to download {0}", dictionaryName(entry)));
  installError = null;
  await requestInstalls([entry]);
}

/** What the installer says: the one going in shows on the strip, and the list's read again as each lands. */
function heardInstalls(said: Installs) {
  const before = installs;
  installs = said;
  const kinds = (all: Installs) => Object.entries(all).map(([name, i]) => `${name}:${i.state}`).join();
  const landed = Object.keys(said).some((name) => said[name].state === 'done' && underWay(before[name]));
  for (const [name, i] of Object.entries(said)) {
    if (i.state === 'failed' && underWay(before[name])) installError = tr("Couldn’t download {0}: {1}", installName(catalog, name), i.message);
  }
  const going = Object.entries(said).find(([, i]) => i.state === 'downloading' || i.state === 'importing')
    ?? Object.entries(said).find(([, i]) => i.state === 'queued');
  if (going) {
    const [key, i] = going;
    const name = installName(catalog, key);
    installerShown = true;
    const verb = tr('Importing');
    importing = i.state === 'importing' ? { text: `${verb} ${name}…${i.terms ? tr(" {0} terms", count(i.terms)) : ''}` }
      : i.state === 'downloading' ? { text: tr("Downloading {0}…{1}", name, i.bytes ? ` ${(i.bytes / 1e6).toFixed(1)} MB` : ''), fraction: i.fraction }
      : { text: tr("Downloading {0}…", name) };
  } else if (installerShown) {
    installerShown = false;
    importing = null;
  }
  // The numbers change many times a second, and only the strip's drawn for those. The page is
  // drawn again when one starts, lands or fails, and only on the pane that shows them: drawing
  // it starts its preview again.
  if (pane === 'Dictionaries' && (kinds(before) !== kinds(said) || !drawStrip() && going)) render();
  if (landed) void loadDictionaries();
}

async function importZip(name: string, data: ArrayBuffer) {
  progress(tr("Importing {0}…", name));
  let reply: any;
  try {
    reply = await importDictionary(name, data, (terms) => progress(tr("Importing {0}… {1} terms", name, count(terms))));
  } catch (e) {
    return failImport((e as Error).message);
  }
  importing = null;
  await loadDictionaries(reply);
}

/**
 * How a download or an import is going. Only the line that says so is drawn again: the page is
 * drawn whole just as it starts, since drawing it starts its preview again, and this comes many
 * times a second.
 */
function progress(text: string, fraction?: number) {
  const starting = !importing || importError != null;
  importing = { text, fraction };
  importError = null;
  // (no other pane shows it)
  if (pane !== 'Dictionaries') return;
  if (starting || !drawStrip()) render();
}

/** The strip's words and bar as they are now, where they stand. False if there's no strip drawn to change. */
function drawStrip(): boolean {
  const strip = $('content').querySelector<HTMLElement>('.strip');
  const status = strip?.querySelector<HTMLElement>('.status');
  const track = strip?.querySelector<HTMLElement>('.bar');
  if (!importing || !status || !track) return false;
  status.textContent = importing.text;
  track.classList.toggle('unknown', importing.fraction == null);
  track.querySelector('i')!.style.width = importing.fraction == null ? '' : `${Math.round(importing.fraction * 1000) / 10}%`;
  return true;
}

function failImport(message: string) {
  importing = null;
  importError = message;
  render();
}

$<HTMLInputElement>('zip').addEventListener('change', async () => {
  const file = $<HTMLInputElement>('zip').files?.[0];
  $<HTMLInputElement>('zip').value = '';
  if (file) await importZip(file.name, await file.arrayBuffer());
});

// Playback ---------------------------------------------------------------------------------------

const rankChoices = [[1000, 2000, 3000, 4000], [5000, 10000, 15000, 20000], [25000, 30000, 35000, 50000, 75000]];
type Vocabulary = Settings['vocabulary'];

function changeWords(values: Partial<Vocabulary>) {
  return changePlayer({ vocabulary: { ...player.vocabulary!, ...values } });
}

function wordPicker(label: string, face: HTMLElement, width: number, fill: (menu: HTMLElement) => void) {
  const box = h('div', 'select-box');
  box.style.width = `${width}px`;
  const button = h('button', 'select');
  button.setAttribute('aria-label', label);
  button.append(face, h('span', 'arrow', '▾'));
  button.onclick = (event) => {
    event.stopPropagation();
    const open = box.querySelector('.dropdown');
    closeMenus();
    if (open) return;
    const menu = h('div', 'dropdown word-picker');
    menu.onclick = (e) => e.stopPropagation();
    fill(menu);
    box.append(menu);
    const rect = button.getBoundingClientRect();
    const below = innerHeight - rect.bottom - 8;
    const above = rect.top - 48;
    if (below < menu.scrollHeight && above > below) {
      menu.classList.add('above');
      menu.style.maxHeight = `${Math.min(360, above)}px`;
    } else menu.style.maxHeight = `${Math.min(360, below)}px`;
    menu.onkeydown = (e) => {
      if (e.key === 'Escape') {
        closeMenus();
        button.focus();
      }
    };
    menu.querySelector('button')?.focus({ preventScroll: true });
  };
  box.append(button);
  return box;
}

function wordColour(name: string, index: number, v: Vocabulary) {
  const light = document.documentElement.classList.contains('light');
  const colour = bandColour(v, index, light) || getComputedStyle(document.documentElement).getPropertyValue('--onSurface').trim();
  function apply(rgb: number | null) {
    closeMenus();
    void changeWords({ colours: v.colours.map((c, i) => i === index ? rgb : c) });
  }
  return wordPicker(tr("{0} word colour", name), frequencyIcon(index, colour), 56, (menu) => {
    const swatches = h('div', 'swatches');
    const labels = [tr('Lavender'), tr('Blue'), tr('Jade'), tr('Amber'), tr('Rose'), light ? tr('Black') : tr('White')];
    presets(light).forEach((value, i) => {
      const button = h('button');
      button.title = labels[i];
      button.setAttribute('aria-label', labels[i]);
      button.style.backgroundColor = value;
      button.onclick = () => apply(parseInt(value.slice(1), 16));
      swatches.append(button);
    });
    const custom = h('div', 'custom-colour');
    const hex = h('input', 'input word-hex');
    hex.setAttribute('aria-label', tr('Hex colour'));
    hex.placeholder = '#RRGGBB';
    hex.value = colour.toUpperCase();
    const save = textAction(tr('Apply'), '', () => apply(parseInt(hex.value.replace('#', ''), 16)));
    hex.oninput = () => {
      hex.value = hex.value.trim();
      save.disabled = !/^#?[0-9a-f]{6}$/i.test(hex.value);
    };
    hex.onkeydown = (e) => { if (e.key === 'Enter') save.click(); };
    custom.append(hex, save);
    const reset = h('button', '', tr('Use theme default'));
    reset.onclick = () => apply(null);
    menu.append(swatches, custom, reset);
  });
}

let availableDecks: string[] | null | undefined;
let deckRequest = 0;
let showingDecks = false;

async function loadDecks() {
  const request = ++deckRequest;
  availableDecks = undefined;
  const answer = await host({ type: 'ankiDecks' }).catch(() => null);
  if (request !== deckRequest) return;
  availableDecks = answer?.decks ?? null;
  if (pane === 'Playback') render();
}

function deckRow(v: Vocabulary) {
  if (availableDecks === undefined) return row(tr('Decks to check'), tr('Loading decks from Anki…'));
  if (!availableDecks) return row(tr('Decks to check'), tr('Mizune could not load your decks. Check that Anki is open.'),
    smallButton(tr('Retry'), () => { void loadDecks(); render(); }));
  const destination = app === undefined ? settings.deck || MIZUNE_DECK : read.cardDeck;
  const selected = v.decks ?? (destination ? [destination] : []);
  const label = v.decks == null ? tr('Follow card deck') : selected.join(', ') || tr('No decks');
  const names = [...new Set([...availableDecks, ...selected])];
  const picker = wordPicker(tr('Decks to check'), h('span', 'value', label), 220, (menu) => {
    menu.classList.add('deck-picker');
    function checkbox(name: string, on: boolean, change: () => void) {
      const item = h('button', '', name);
      item.setAttribute('role', 'checkbox');
      item.setAttribute('aria-checked', String(on));
      item.onclick = change;
      menu.append(item);
    }
    checkbox(tr('Follow card deck'), v.decks == null, () => void changeWords({ decks: null }));
    if (availableDecks?.length) {
      const all = h('button', '', tr('Select all decks'));
      all.onclick = () => void changeWords({ decks: availableDecks });
      menu.append(all);
    }
    menu.append(h('div', 'divider'));
    for (const name of names) {
      const on = selected.includes(name);
      checkbox(name, on, async () => {
        const scroll = menu.scrollTop;
        const decks = on ? selected.filter((d) => d !== name) : [...selected, name];
        await changeWords({ decks });
        if (pane !== 'Playback') return;
        const button = document.querySelector<HTMLButtonElement>('[aria-label="Decks to check"]');
        button?.click();
        const list = document.querySelector<HTMLElement>('.deck-picker');
        if (list) list.scrollTop = scroll;
      });
    }
  });
  return row(tr('Decks to check'), !selected.length && v.decks != null ? tr('Choose at least one deck to check subtitle words.')
    : tr('Mizune includes subdecks. New cards still go to the deck set in Anki settings.'), picker);
}

function highlighting(v: Vocabulary) {
  const limit = (n: number) => tr("Up to {0}", n.toLocaleString('en-GB'));
  const bands = [tr('Most common'), tr('Common'), tr('Less common'), tr('Rare')].map((name, i) => {
    const choices = rankChoices[i];
    return row(name, null, choices ? select(limit(v.thresholds[i]), choices.map(limit), (choice) =>
      changeWords({ thresholds: v.thresholds.map((n, j) => j === i ? choices[choice] : n) }), 118)
      : h('span', 'above-rank', tr("Above {0}", v.thresholds[2].toLocaleString('en-GB'))), wordColour(name, i, v));
  });
  const nested = v.highlight && read.ankiEnabled ? [
    deckRow(v),
    toggleRow(tr('Mature cards only'), tr('A word counts as known if at least one card in the selected decks has a review interval of 21 days or more.'),
      v.matureOnly, (matureOnly) => changeWords({ matureOnly })),
  ] : [];
  nested.forEach((el) => el.classList.add('nested'));
  return section(tr('Subtitle words'), sharedNote(), card(
    toggleRow(tr('Colour words by frequency'), tr('Automatic lookup favours the most common words. Words without a rank keep their usual colour.'),
      v.frequency, (frequency) => changeWords({ frequency })),
    ...(v.frequency ? bands : []),
    toggleRow(tr('Highlight words with Anki'), read.ankiEnabled
      ? tr('Known words appear dimmer. Automatic lookup prioritises words you’re still learning.')
      : tr('Turn on Anki in Settings to check your decks.'), v.highlight, (highlight) => changeWords({ highlight })),
    ...nested,
  ));
}

function playback(): Child[] {
  return [
    section(tr('Playback'), sharedNote(), card(
      toggleRow(tr('Stop at the end of each line'), tr('Pauses after every subtitle so you can read it'), player.autoPause, (on) => changePlayer({ autoPause: on })),
      toggleRow(tr('Pause when you look up a word'), null, player.pauseOnLookup, (on) => changePlayer({ pauseOnLookup: on })),
      toggleRow(tr('Simple lookup'), tr('Shorter entries, and the panel shows the lines around the one playing'), player.simpleLookup, (on) => changePlayer({ simpleLookup: on })),
      toggleRow(tr('Copy each line to the clipboard'), null, player.copyLines, (on) => changePlayer({ copyLines: on })),
    )),
    player.vocabulary && highlighting(player.vocabulary),
  ];
}

// Appearance -------------------------------------------------------------------------------------

/** The picture fills the area, and the video and panel are rounded cards: kept with the player's layout (main.ts saveView). */
let fill = false;
let rounded = false;

/** Changes the player's layout in the tabs playing. */
async function changeView(change: { fill?: boolean; rounded?: boolean }) {
  const { view } = (await api.storage.local.get('view')) as { view?: object };
  await api.storage.local.set({ view: { ...view, ...change } });
  api.runtime.sendMessage({ type: 'settingsChanged' }).catch(() => {});
}

function appearance(): Child[] {
  return [
    section(tr('Theme'), sharedNote(), card(
      themePicker(),
      toggleRow(tr('Show scrollbars'), tr('Shows a scrollbar beside lists and pages that scroll'), player.scrollbars, (on) => changePlayer({ scrollbars: on })),
    )),
    section(tr('Video'), null, card(
      toggleRow(tr('Fill the video area'), tr('Crops the edges instead of letterboxing'), fill, async (on) => {
        fill = on;
        await changeView({ fill: on });
        render();
      }),
      toggleRow(tr('Frame'), tr('Rounded corners and a gap round the video and panel'), rounded, async (on) => {
        rounded = on;
        await changeView({ rounded: on });
        render();
      }),
    )),
    section(tr('Subtitles'), sharedNote(), append(h('div', 'card'), subtitleSize())),
  ];
}

const themePicker = () => picker(player, changePlayer);

const SIZE_MIN = 18;
const SIZE_MAX = 56;

function subtitleSize(): HTMLElement[] {
  const line = h('div', 'size');
  const slider = h('input', 'slider');
  slider.type = 'range';
  slider.min = String(SIZE_MIN);
  slider.max = String(SIZE_MAX);
  const value = h('span', 'value');
  const preview = h('div', 'preview');
  const text = h('span', undefined, '今日はいい天気ですね');
  preview.append(text);
  const show = (size: number) => {
    slider.value = String(size);
    slider.style.setProperty('--at', `${((size - SIZE_MIN) / (SIZE_MAX - SIZE_MIN)) * 100}%`);
    value.textContent = `${size} pt`;
    text.style.fontSize = `${size}px`;
  };
  show(Math.min(SIZE_MAX, Math.max(SIZE_MIN, player.lineSize)));
  slider.addEventListener('input', () => show(Number(slider.value)));
  slider.addEventListener('change', () => changePlayer({ lineSize: Number(slider.value) }));
  const small = h('span', 'a', 'A');
  small.style.fontSize = '11px';
  const large = h('span', 'a', 'A');
  large.style.fontSize = '17px';
  line.append(h('span', 'name', tr('Size')), small, slider, large, value);
  return [line, preview];
}

// Anki -------------------------------------------------------------------------------------------

let anki: AnkiState | null = null;
const availability = new AnkiWarning(render, () => {
  if (showingDecks) void loadDecks();
  if (app === undefined) void connectAnki(true);
  else void askAppCard();
});

function watchAnki() {
  if (read.ankiEnabled && player.vocabulary && !syncError) availability.start();
  else availability.stop();
}

/** With the app in use: how it makes a card, for the preview. */
let appCard: AppCard | 'unknown' | null = null;

/** Asks the app how its card looks: as it's found, and each time the Anki pane's opened, as Anki may have been opened since. */
async function askAppCard() {
  const find = finds;
  const reply = await api.runtime.sendMessage({ type: 'host', message: { type: 'cardLook', translation: PEEKS[read?.player.peekLanguage ?? ''] ?? '' } }).catch(() => null);
  if (find !== finds || app === undefined) return;
  // (an app from before it could say answers that it doesn't know the question)
  const next: AppCard | 'unknown' = reply?.type === 'cardLook' ? reply : 'unknown';
  const same = JSON.stringify(next) === JSON.stringify(appCard);
  appCard = next;
  if (!same && pane === 'Anki') render();
}

let ankiRequest = 0;
/** Asks AnkiConnect for the collection again. With [quietly], the current preview stays until it answers. */
async function connectAnki(quietly = false) {
  if (!quietly || !anki?.connected) {
    anki = ANKI_CONNECTING;
    render();
  }
  const find = finds;
  const current = settings;
  const request = ++ankiRequest;
  const result = await connect(current, PEEKS[current.peekLanguage] ?? '');
  if (request !== ankiRequest || find !== finds || current.ankiUrl !== settings.ankiUrl || current.noteType !== settings.noteType) return;
  anki = result;
  await keepFormat();
  render();
}

/** The chosen note type's fields kept as they're filled, so a later guess doesn't change them. */
async function keepFormat() {
  const { noteType } = settings;
  const format = anki?.format;
  if (!noteType || !format) return;
  const saved = settings.cardFormats[noteType] ?? {};
  const same = Object.keys(saved).length === Object.keys(format).length && Object.entries(format).every(([field, source]) => saved[field] === source);
  if (!same) settings = await saveSettings({ cardFormats: { ...settings.cardFormats, [noteType]: format } });
}

/** Fills the chosen note type's fields with [format]: one changed, or all of them reset. */
async function saveFormat(format: Record<string, string>) {
  anki = { ...anki!, format };
  // the preview's card is filled again, by the engine, to match
  await changeAnki({ cardFormats: { ...settings.cardFormats, [settings.noteType]: format } }, 'quietly');
}

async function allowInAnki() {
  anki = { ...anki!, status: tr('Answer the question in Anki…') };
  render();
  const reply = await askAnki(settings);
  if (reply.granted) return connectAnki();
  anki = { ...anki!, status: reply.message ?? tr('Anki didn’t allow it') };
  render();
}

async function changeAnki(change: Partial<Settings>, reconnect: boolean | 'quietly' = false) {
  settings = await saveSettings(change);
  api.runtime.sendMessage({ type: 'settingsChanged' }).catch(() => {});
  use(ownPlayer(settings));
  if ('anki' in change || 'ankiUrl' in change) watchAnki();
  if (reconnect) await connectAnki(reconnect === 'quietly');
  else render();
}

const seconds = (value: number) => `${value} s`;

/** The card dialogs hidden with "Don't show this again". */
let quiet: QuietHelp[] = [];

/** The hidden card dialogs back, while any are. */
function helpSection(): Child {
  if (!quiet.length) return null;
  return section(tr('Help with cards'), null, card(row(tr('Card help'), tr('Hidden messages about creating cards ({0})', quiet.length),
    smallButton(tr('Show them again'), async () => {
      await showAllHelp();
      quiet = [];
      render();
    }))));
}

function ankiPane(): Child[] {
  const warning = availability.items[0];
  if (app !== undefined) {
    return [section(tr('Anki cards'), null,
      card(row(tr('From the Mizune app'), tr('Cards are made by the app, with its own Anki settings. Change them in its settings')),
        !syncError && read.ankiEnabled && player.vocabulary && row('AnkiConnect', warning?.title ?? (availability.checking ? waiting(tr('Connecting…')) : tr('Connected')),
          warning && smallButton(warning.action, warning.run)))),
    helpSection()];
  }
  const on = settings.anki;
  const failed = on && anki && (warning || !anki.connected) && anki.status !== 'Connecting…';
  const out: Child[] = [
    section(tr('Anki cards'), null,
      card(
        toggleRow(tr('Make Anki cards'), tr('Press A in the player, or + on a word. Anki has to be open'), on, async (next) => {
          await changeAnki({ anki: next }, next);
        }),
        on && row('AnkiConnect', warning && !anki?.refused ? warning.title : !anki || anki.status === 'Connecting…' || anki.status.endsWith('…') ? waiting(tr(anki?.status ?? 'Connecting…')) : anki.status,
          textInput('ankiUrl', settings.ankiUrl, (url) => changeAnki({ ankiUrl: url.trim() || DEFAULT_SETTINGS.ankiUrl }, true), 190, DEFAULT_SETTINGS.ankiUrl),
          anki?.refused && smallButton(tr('Allow in Anki'), allowInAnki),
          smallButton(tr('Retry'), warning?.run ?? connectAnki)),
      ),
      failed && !anki!.refused && below(tr("Cards are added through Anki, so it has to be open, with the AnkiConnect add-on (code {0}, under Tools › Add-ons › Get Add-ons).", ANKICONNECT_CODE)),
    ),
  ];
  if (!on || warning || !anki?.connected) return [...out, helpSection()];
  // Mizune's own are offered before they're in Anki; choosing one makes it there
  const decks = [...new Set([...anki.decks, MIZUNE_DECK])];
  const noteTypes = [...new Set([...anki.noteTypes, MIZUNE_NOTE_TYPE])];
  out.push(
    section(tr('Cards'), null, card(
      row(tr('Note type'), null, select(settings.noteType || MIZUNE_NOTE_TYPE, noteTypes, (i) => {
        // the old note type's fields go until the new one's come
        anki = { ...anki!, fields: null, format: null, suggested: null };
        changeAnki({ noteType: noteTypes[i] }, 'quietly');
      }, 220)),
      row(tr('Deck'), null, select(settings.deck || MIZUNE_DECK, decks, (i) => changeAnki({ deck: decks[i] }, !anki!.decks.includes(decks[i]) && 'quietly'), 220)),
      row(tr('Tags'), tr('Separated by spaces'), textInput('tags', settings.tags, (tags) => changeAnki({ tags: tags.trim() }), 220)),
      toggleRow(tr('Warn about duplicates'), tr('Ask before adding a card the deck already has. Off, it’s added again'),
        settings.warnDuplicates, (warn) => changeAnki({ warnDuplicates: warn })),
    ), below(tr('Mizune makes its own deck and note type in Anki for cards, unless you choose others. Japanese sentences, Lapis, JP Mining Note and Senren are known field by field too.'))),
  );
  // what goes into each of the note type's fields, as in the app
  const { fields, format, suggested } = anki;
  const sources = anki.sources ?? [];
  if (settings.noteType && fields?.length && format) {
    const label = (name: string) => tr(sources.find((s) => s.name === name)?.label ?? name);
    const strip = h('div', 'strip');
    if (suggested) {
      strip.append(textAction(anki.preset ? tr("Reset to the {0} defaults", settings.noteType) : tr('Reset to the suggested fields'), 'primary',
        () => saveFormat({ ...suggested })));
    }
    out.push(section(tr('Fields'), anki.preset ? tr('A known format: set up already') : tr('Guessed from the field names'),
      card(
        ...fields.map((field) => {
          const source = format[field] ?? 'None';
          return row(field, null, select(label(source), sources.map((s) => tr(s.label)), (i) => saveFormat({ ...format, [field]: sources[i].name }), 240, source === 'None'));
        }),
        strip,
      )));
  }
  out.push(
    section(tr('Media'), null, card(
      row(tr('Audio around the line'), tr('Kept before and after it, so the first and last sounds aren’t cut'),
        select(seconds(settings.audioPadding), PADDINGS.map(seconds), (i) => changeAnki({ audioPadding: PADDINGS[i] }), 100)),
      row(tr('Screenshot'), settings.imageAnimated ? tr('The whole line, moving, like a GIF') : tr('The frame on screen when you add the card'),
        select(settings.imageAnimated ? tr('Animated') : tr('Still'), [tr('Animated'), tr('Still')], (i) => changeAnki({ imageAnimated: i === 0 }), 100)),
      row(tr('Screenshot height'), settings.imageAnimated ? tr('WebP: around 55 KB a second at 360 px, by motion') : tr('WebP: about 10 KB at 360 px'),
        select(`${settings.imageHeight} px`, HEIGHTS.map((px) => `${px} px`), (i) => changeAnki({ imageHeight: HEIGHTS[i] }), 100)),
    )),
  );
  return [...out, helpSection()];
}

const PADDINGS = [0, 0.15, 0.3, 0.5, 0.75];
const HEIGHTS = [240, 360, 480, 720];

// Keyboard ---------------------------------------------------------------------------------------

/** The player's actions that work in the browser, in the app's order, with its words (KeyMap.kt). */
const shortcutActions = (): { name: string; label: string; note?: string }[] => [
  { name: 'PreviousLineAsSet', label: tr('Previous line'), note: tr('stops at its end while stopping at every line is on') },
  { name: 'NextLineAsSet', label: tr('Next line'), note: tr('while paused, carries on playing first') },
  { name: 'PreviousLine', label: tr('Previous line, then keep playing') },
  { name: 'NextLine', label: tr('Next line, then keep playing'), note: tr('while paused, carries on playing first') },
  { name: 'PreviousLineStop', label: tr('Previous line, stop at its end') },
  { name: 'NextLineStop', label: tr('Next line, stop at its end'), note: tr('while paused, carries on playing first') },
  { name: 'ReplayLine', label: tr('Replay this line, stop at its end') },
  { name: 'PreviousWord', label: tr('Look up the previous word') },
  { name: 'NextWord', label: tr('Look up the next word') },
  { name: 'Peek', label: tr('Show the peek language'), note: tr('hold, or hold the line') },
  { name: 'SeekBack', label: tr('Seek 5 s back') },
  { name: 'SeekForward', label: tr('Seek 5 s forward') },
  { name: 'SubtitlesEarlier', label: tr('Shift subtitles 0.1 s earlier') },
  { name: 'SubtitlesLater', label: tr('Shift subtitles 0.1 s later') },
  { name: 'StopEveryLine', label: tr('Stop at the end of every line, on or off'), note: tr('or the button under the panel') },
  { name: 'Panel', label: tr('Put the panel away, or bring it back'), note: tr('the line then goes over the video') },
  { name: 'FillFit', label: tr('Fill the area, or fit the whole picture') },
  { name: 'AddCard', label: tr('Add the looked-up word to Anki'), note: tr('when Anki cards are on') },
];
/** The app's actions the browser leaves to the site, which a key map file from the app has too. */
const APP_ONLY = new Set(['PlayPause', 'FullScreen', 'PlayNext']);
const MAX_KEYS = 2;

/** Keys the player and the site keep for themselves, and why. */
const KEPT: Record<string, string> = {
  Space: 'Space is kept for playing and pausing',
  Escape: 'Esc is kept for closing things',
  Enter: 'That key can’t be used',
  Tab: 'That key can’t be used',
};

/** Keys that stay as they are, with the app's words where it has them. */
const fixedKeys = (): { caps: string[]; action: string; note?: string }[] => [
  { caps: ['Space'], action: tr('Play / pause') },
  { caps: ['F'], action: tr('Full screen'), note: tr('the site’s own') },
  { caps: ['Esc'], action: tr('Close the menu or a lookup over the video') },
  { caps: [], action: tr('Look up a word'), note: tr('click or drag it; over the video, point at it') },
];

let tutorialSeen = false;
/** The key being set (an action and which of its keys), and what to say in a row after a change. */
let recording: { action: string; slot: number } | null = null;
let said: { action: string; text: string } | null = null;
let imported: string[] | null = null;

const label = (action: string) => shortcutActions().find((a) => a.name === action)?.label ?? action;

function keyboard(): Child[] {
  const isDefault = shortcutActions().every(({ name }) => (player.keys[name] ?? []).join() === (DEFAULT_SETTINGS.keys[name] ?? []).join());
  const buttons = h('div', 'buttons');
  append(buttons, [
    smallButton(tr('Export…'), exportKeys),
    smallButton(tr('Import…'), () => $('key-file').click()),
    !isDefault && smallButton(tr('Reset to defaults'), () => {
      said = null;
      imported = null;
      changePlayer({ keys: { ...DEFAULT_SETTINGS.keys } });
    }),
  ]);
  return [
    section(tr('Getting started'), null, card(row(tr('Welcome and setup'), tr('The steps shown when the extension was installed'),
      smallButton(tr('Open'), () => api.tabs.create({ url: api.runtime.getURL('welcome.html') }))), row(tr('Player tutorial'),
      tutorialSeen ? tr('The short tour of the player shown the first time a video opens') : tr('Shows the next time a video opens'),
      tutorialSeen && smallButton(tr('Show again'), async () => {
        await api.storage.local.set({ tutorialSeen: false });
        tutorialSeen = false;
        render();
      })))),
    section(tr('In the player'), sharedNote(),
      card(...shortcutActions().map(({ name, label: text, note }) => {
        const message = said?.action === name ? said.text : null;
        const keys = player.keys[name] ?? [];
        return keyRow(text, message ?? note, !!message, [
          ...keys.map((binding, slot) => keyButton(name, slot, binding)),
          keys.length < MAX_KEYS && keyButton(name, keys.length, null),
        ]);
      })),
      buttons,
      imported && below(imported.length ? tr("Imported, except: {0}.", imported.join('; ')) : tr('Imported.')),
    ),
    section(tr('Always'), null, card(...fixedKeys().map(({ caps, action, note }) => keyRow(action, note, false, caps.map(keycap))))),
  ];
}

function keyRow(action: string, note: string | undefined | null, highlight: boolean, keys: Child[]): HTMLElement {
  const line = row(action, note ?? null, append(h('div', 'keys'), keys));
  line.classList.add('key');
  if (highlight) line.querySelector('.detail')!.classList.add('highlight');
  return line;
}

/** One of an action's keys ([binding] null: the + for adding one). Clicked, it waits for a key; hovered, an × takes it off. */
function keyButton(action: string, slot: number, binding: string | null): HTMLElement {
  const waiting = recording?.action === action && recording.slot === slot;
  const button = h('button', `key-button${binding ? '' : ' add'}${waiting ? ' recording' : ''}`);
  button.append(waiting ? h('span', 'plain', tr('Press a key…')) : binding ? keycap(capLabel(binding)) : h('span', 'plain', '+'));
  button.title = binding ? tr('Change this key') : tr('Add a key');
  button.addEventListener('click', () => {
    recording = { action, slot };
    said = null;
    render();
  });
  if (binding) {
    const remove = h('span', 'remove', '×');
    remove.title = tr('Remove this key');
    remove.addEventListener('click', (event) => {
      event.stopPropagation();
      said = null;
      changePlayer({ keys: { ...player.keys, [action]: (player.keys[action] ?? []).filter((_, i) => i !== slot) } });
    });
    button.append(remove);
  }
  return button;
}

addEventListener('keydown', (event) => {
  if (!recording) return;
  event.preventDefault();
  event.stopPropagation();
  const { action, slot } = recording;
  if (event.code === 'Escape') {
    recording = null;
    return render();
  }
  const name = bindingName(event);
  // a modifier on its own: wait for the key that goes with it
  if (!name) return;
  recording = null;
  if (KEPT[name]) {
    said = { action, text: tr(KEPT[name]) };
    return render();
  }
  // as in the app, a key another action had moves here, and the row says so
  const keys: Record<string, string[]> = {};
  let from: string | null = null;
  for (const [other, bound] of Object.entries(player.keys)) {
    if (other !== action && bound.includes(name)) from = other;
    keys[other] = bound.filter((b) => b !== name);
  }
  const own = [...(keys[action] ?? [])];
  if (slot < own.length) own[slot] = name;
  else own.push(name);
  keys[action] = own.slice(0, MAX_KEYS);
  said = from ? { action, text: tr("{0} was {1}", capLabel(name), label(from)) } : null;
  changePlayer({ keys });
}, true);

/** The keys as the app's key map file has them (KeyMap.toJson), for the app or another browser. */
function exportKeys() {
  const keys = Object.fromEntries(shortcutActions().map(({ name }) => [name, player.keys[name] ?? []]));
  const file = new Blob([JSON.stringify({ mizune: 'keys', version: 1, keys }, null, 2)], { type: 'application/json' });
  const link = h('a');
  link.href = URL.createObjectURL(file);
  link.download = 'Mizune keys.json';
  link.click();
  URL.revokeObjectURL(link.href);
}

/** A key map file read as the app reads one (KeyMap.fromJson), with what it couldn't take. */
function readKeys(text: string): { keys: Record<string, string[]>; problems: string[] } {
  let json: any;
  try { json = JSON.parse(text); } catch { json = null; }
  if (typeof json?.keys !== 'object' || !json.keys) return { keys: player.keys, problems: [tr('This isn’t a Mizune key map file')] };
  const problems: string[] = [];
  const known = new Set(shortcutActions().map((a) => a.name));
  for (const name of Object.keys(json.keys).sort()) if (!known.has(name) && !APP_ONLY.has(name)) problems.push(tr("Unknown action \"{0}\"", name));
  const keys: Record<string, string[]> = {};
  const taken = new Map<string, string>();
  for (const { name, label: text } of shortcutActions()) {
    keys[name] = [];
    const names = json.keys[name];
    if (!Array.isArray(names)) continue;
    for (const binding of names.map(String)) {
      if (KEPT[binding]) problems.push(`${text}: ${tr(KEPT[binding])}`);
      else if (taken.has(binding)) problems.push(tr("{0}: {1} is already {2}", text, capLabel(binding), label(taken.get(binding)!)));
      else if (keys[name].length === MAX_KEYS) problems.push(tr("{0}: only {1} keys, so {2} is left out", text, MAX_KEYS, capLabel(binding)));
      else {
        keys[name].push(binding);
        taken.set(binding, name);
      }
    }
  }
  return { keys, problems };
}

$<HTMLInputElement>('key-file').addEventListener('change', async () => {
  const file = $<HTMLInputElement>('key-file').files?.[0];
  $<HTMLInputElement>('key-file').value = '';
  if (!file) return;
  const read = readKeys(await file.text());
  imported = read.problems;
  said = null;
  await changePlayer({ keys: read.keys });
});

// About ------------------------------------------------------------------------------------------

const REPO_PAGE = 'https://github.com/finchett/Mizune';

/** A link out, as the app's: a quiet outlined button with an arrow. */
function linkButton(text: string, url: string): HTMLAnchorElement {
  const link = h('a', 'link-button', `${text} ↗`);
  link.href = url;
  link.target = '_blank';
  link.rel = 'noopener';
  return link;
}

function about(): Child[] {
  const hero = h('section', 'about-hero');
  hero.dataset.k = 's:about';
  const icon = h('img');
  icon.src = 'icons/128.png';
  icon.alt = '';
  const words = h('div', 'words');
  words.append(
    h('div', 'name', 'Mizune'),
    h('div', 'line', tr("Extension version {0}", api.runtime.getManifest().version)),
    h('div', 'line', app !== undefined
      ? tr("Working with the Mizune app {0}, which looks words up and makes the cards.", app)
      : checked ? tr('Working on its own, with its own dictionaries and Anki through AnkiConnect.') : ''),
    h('div', 'line', tr('Mizune’s player and dictionary, over Netflix and YouTube.')),
  );
  hero.append(icon, words);
  const links = append(h('section', 'about-links'), [
    linkButton('GitHub', REPO_PAGE),
    linkButton(tr('Report an issue'), `${REPO_PAGE}/issues`),
    app === undefined && linkButton(tr('Get the Mizune app'), website()),
  ]);
  links.dataset.k = 's:about-links';
  const credits = h('section', 'about-credits',
    tr('Mizune is free software under the Mozilla Public License 2.0. JMdict © Electronic Dictionary Research and Development Group, CC BY-SA 4.0 (edrdg.org/edrdg/licence.html). Netflix and YouTube are trademarks of their owners.'));
  credits.dataset.k = 's:about-credits';
  return [hero, links, credits];
}

// ---- starting ----------------------------------------------------------------------------------

async function start() {
  // Recreate the panes and previews for local changes and changes from other tabs.
  let loaded = false;
  await loadLanguage(false, () => { if (loaded) location.reload(); });
  loaded = true;
  localise(document.documentElement);
  document.title = tr('Mizune settings');
  document.querySelector('.head')!.textContent = tr('Settings');
  document.querySelector('.preview-pane header')!.textContent = tr('Preview');
  $('about').title = tr('About Mizune');
  settings = await loadSettings();
  counting = await usageOn();
  use(ownPlayer(settings));
  $('version').textContent = tr("Version {0}", api.runtime.getManifest().version);
  const stored = (await api.storage.local.get(['tutorialSeen', 'view'])) as { tutorialSeen?: boolean; view?: { fill?: boolean; rounded?: boolean } };
  tutorialSeen = !!stored.tutorialSeen;
  quiet = await quietHelp();
  fill = !!stored.view?.fill;
  rounded = !!stored.view?.rounded;
  render();
  followInstalls(heardInstalls);
  await findEngine();
}

start();
