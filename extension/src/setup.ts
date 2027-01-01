// What the options page and the welcome page both set up: the theme, the languages to peek in,
// and, without the app, the extension's own engine's dictionaries and its way to Anki.
import { Choice, interfaceLanguage, language, languageNames, languages, localise, tr } from './language';
import type { CardLook } from './anki-card';
import { nativeLanguageNames } from './locales';
import { h } from './dom';
import { askEngine } from './engine-client';
import { PlayerSettings } from './player-settings';
import { api, Settings } from './shared';
import { family, FAMILIES, supports, ThemeMode } from './themes';

export { LANGUAGES } from './shared';

export const NATIVE: Record<string, string> = { ...nativeLanguageNames, ja: '日本語' };

export function languagePicker(save: (code: Choice) => Promise<void>): HTMLSelectElement {
  const select = h('select', 'interface-language');
  select.setAttribute('aria-label', tr('Interface language'));
  languageNames().forEach((name, i) => {
    const option = h('option', undefined, name);
    const code = languages[i];
    localise(option, code === 'auto' ? language() : code);
    select.append(option);
  });
  select.selectedIndex = languages.indexOf(interfaceLanguage());
  select.onchange = async () => {
    select.disabled = true;
    try {
      await save(languages[select.selectedIndex]);
    } finally {
      select.disabled = false;
    }
  };
  return select;
}


// ---- the theme -----------------------------------------------------------------------------------

const MODES: [ThemeMode, string][] = [['auto', 'Auto'], ['light', 'Light'], ['dark', 'Dark']];

/** Each theme family as its light side beside its dark one, then Auto, Light or Dark. */
export function themePicker(player: PlayerSettings, change: (change: Partial<PlayerSettings>) => void): HTMLElement {
  const picker = h('div', 'theme-picker');
  const families = h('div', 'families');
  for (const f of FAMILIES) {
    const item = h('button', f.name === player.themeFamily ? 'family on' : 'family');
    // keyed, so the settings page can move the choice rather than redraw it
    item.dataset.k = `family:${f.name}`;
    const tile = h('div', 'tile');
    const sides = h('div', 'sides');
    for (const colors of [f.light, f.dark]) {
      if (!colors) continue;
      const side = h('div', 'side');
      side.style.background = colors.background;
      const accent = h('div', 'accent');
      accent.style.background = colors.primary;
      const kana = h('div', 'kana', 'あ');
      kana.style.color = colors.onSurface;
      side.append(accent, kana);
      sides.append(side);
    }
    tile.append(sides);
    item.append(tile, h('span', 'name', f.label));
    item.addEventListener('click', () => {
      // a family without the side asked for shows the one it has
      const mode = supports(f, player.themeMode) ? player.themeMode : f.light ? 'light' : 'dark';
      change({ themeFamily: f.name, themeMode: mode });
    });
    families.append(item);
  }
  const modes = h('div', 'modes');
  const current = family(player.themeFamily);
  for (const [mode, label] of MODES) {
    const button = h('button', mode === player.themeMode ? 'on' : undefined, tr(label));
    button.dataset.k = `mode:${mode}`;
    button.disabled = !supports(current, mode);
    button.addEventListener('click', () => change({ themeMode: mode }));
    modes.append(button);
  }
  picker.append(families, modes);
  return picker;
}

// ---- the extension's own engine ------------------------------------------------------------------

/** A message to the extension's own engine, with the settings it needs. */
export async function engine(settings: Settings, message: Record<string, unknown>): Promise<any> {
  const { engine: _, ...rest } = settings;
  return (await askEngine({ kind: 'message', message: { ...message, settings: rest } })).message;
}

export interface Dictionary { id: number; title: string; terms: number; meta: number; enabled: boolean }
export interface CatalogEntry { language?: string; name: string; url: string; description: string; megabytes: number; recommended?: boolean; installed?: unknown }

/** Show the preferred edition first and English as an optional second dictionary. */
export function editions(catalog: CatalogEntry[], preferred: string): CatalogEntry[] {
  if (!catalog.some(entry => entry.language === preferred)) preferred = language();
  const rank = (entry: CatalogEntry) => entry.language === preferred ? 0 : entry.language === 'en' ? 1 : entry.language ? 3 : 2;
  return [...catalog].sort((a, b) => rank(a) - rank(b));
}

export function installName(catalog: CatalogEntry[], name: string) {
  const entry = catalog.find(item => item.name === name);
  return entry ? dictionaryName(entry) : name;
}

export function dictionaryName(entry: CatalogEntry) {
  return entry.language ? 'JMdict · ' + tr(entry.name.split(' · ')[1]) : tr(entry.name);
}

export function dictionaryDetail(entry: CatalogEntry) {
  const edition = entry.language && tr(entry.name.split(' · ')[1]);
  const details = edition ? tr('Japanese–{0} dictionary.', language() === 'es' ? edition.toLowerCase() : edition) : tr(entry.description);
  return tr('{0} About {1} MB.', details, entry.megabytes.toLocaleString(language()));
}

export { DOWNLOAD_ORIGINS, importDictionary } from './installs';


// ---- Anki, through AnkiConnect -----------------------------------------------------------------

export interface AnkiState {
  connected: boolean;
  /** What to say about AnkiConnect: connecting, connected, or why it isn't. */
  status: string;
  /** AnkiConnect refused this browser, which Anki can be asked to allow. */
  refused?: boolean;
  decks: string[];
  noteTypes: string[];
  /** The chosen note type's fields, in Anki's order, and what fills each (a source's name). */
  fields?: string[] | null;
  format?: Record<string, string> | null;
  /** What the fields would be filled with, set up afresh. */
  suggested?: Record<string, string> | null;
  /** The note type's fields are a known format's. */
  preset?: boolean | null;
  /** What can fill a field: its name, and what it's called. */
  sources?: { name: string; label: string }[];
  /** How a card of the chosen note type looks, with a sample word in it. */
  look?: CardLook | null;
}

export const ANKI_CONNECTING: AnkiState = { connected: false, status: 'Connecting…', decks: [], noteTypes: [] };

/** Whether AnkiConnect answers, and if so, the collection's decks and note types. */
/** [translation] is the sample card's, in the peek language. */
export async function connectAnki(settings: Settings, translation = ''): Promise<AnkiState> {
  const reply = await engine(settings, { type: 'anki', noteType: settings.noteType, translation, translationHint: tr('Show translation') });
  if (reply?.type === 'anki') {
    const { decks, noteTypes, fields, format, suggested, preset, sources, look } = reply;
    return { connected: true, status: tr('Connected'), decks, noteTypes, fields, format, suggested, preset, sources, look };
  }
  const message: string = reply?.message ?? tr('Couldn’t connect');
  // AnkiConnect refuses an origin it hasn't been told to trust
  const refused = /403|forbidden|origin|permission/i.test(message);
  // Mizune's own note type's look comes without Anki, for the preview
  return { connected: false, status: refused ? tr('Anki hasn’t allowed this browser yet') : message, refused, decks: [], noteTypes: [], look: reply?.look };
}

/** Asks Anki to trust this browser; it asks the person at the computer. */
export async function askAnki(settings: Settings): Promise<{ granted: boolean; message?: string }> {
  const reply = await engine(settings, { type: 'ankiPermission' });
  return { granted: !!reply?.granted, message: reply?.message };
}

