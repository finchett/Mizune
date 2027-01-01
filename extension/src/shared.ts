// What the parts of the extension say to each other and to Mizune.
import { normaliseLanguage } from './locales';
import { FAMILIES, ThemeMode } from './themes';

/**
 * Chrome's API, or Firefox's own where it has one (it answers with promises). The page's own
 * script has neither in Firefox, and doesn't use it.
 */
export const api: typeof chrome = (globalThis as any).browser ?? (globalThis as any).chrome;

/** The languages the app offers to peek in (SubtitleFiles.LANGUAGES). */
export const LANGUAGES: [string, string][] = [
  ['ar', 'Arabic'], ['zh', 'Chinese'], ['nl', 'Dutch'], ['en', 'English'], ['fr', 'French'], ['de', 'German'],
  ['hi', 'Hindi'], ['hu', 'Hungarian'], ['id', 'Indonesian'], ['it', 'Italian'], ['ja', 'Japanese'], ['ko', 'Korean'],
  ['pl', 'Polish'], ['pt', 'Portuguese'], ['ru', 'Russian'], ['sl', 'Slovenian'], ['es', 'Spanish'], ['sv', 'Swedish'],
  ['th', 'Thai'], ['tr', 'Turkish'], ['uk', 'Ukrainian'], ['vi', 'Vietnamese'],
];

// Prefer the browser's ordered language preferences, also used by the website.
export const browserLanguage = [...(navigator.languages ?? []), navigator.language, api?.i18n?.getUILanguage?.()]
  .map(normaliseLanguage).find(code => code !== undefined) ?? 'en';

export const isGecko = navigator.userAgent.includes('Firefox');

export interface Cue {
  start: number;
  end: number;
  text: string;
}

export interface Definition {
  dictionary: string;
  /** The Yomitan glossary as JSON, rendered by glossary.ts as the app renders it. */
  glossary: string;
  definitionTags: string;
  termTags: string;
}

export interface Entry {
  expression: string;
  reading: string;
  length: number;
  reasons: string[];
  pitch: number[];
  frequencies: { dictionary: string; display: string }[];
  definitions: Definition[];
}

export interface LookupResult {
  type: 'lookup';
  start: number;
  matchLength: number;
  entries: Entry[];
  /** Asked for with simple: the word a simple lookup shows; none from an app too old to say. */
  plain?: Plain | null;
}

/** What a mark on a word says (PlainWords.kt's MarkKind). */
export type MarkKind = 'common' | 'kana' | 'polite' | 'casual' | 'rude' | 'old' | 'dialect';

/**
 * The word a simple lookup shows (PlainWords.kt's PlainEntry): which of the entries it is, the
 * meaning its line uses where the translation gives it away, a name's readings, and its marks.
 */
export interface Plain {
  rank?: number | null;
  deckWord?: string | null;
  entry: number;
  meaning: string;
  inContext: boolean;
  /** Over the word, in place of its reading: a name's readings. */
  reading?: string | null;
  marks: { kind: MarkKind; says: string }[];
}

export interface Colors {
  primary: string;
  onPrimary: string;
  secondary: string;
  tertiary: string;
  background: string;
  surface: string;
  surfaceVariant: string;
  onSurface: string;
  onSurfaceVariant: string;
  error: string;
}

export interface Vocabulary {
  frequency: boolean;
  thresholds: number[];
  colours: (number | null)[];
  highlight: boolean;
  decks: string[] | null;
  matureOnly: boolean;
}

export interface Hello {
  vocabulary?: Vocabulary;
  cardDeck?: string;
  type: 'hello';
  protocol: number;
  version: string;
  /** Answered by the extension's own engine, the app not being installed. */
  local?: boolean;
  dictionaries: number;
  anki: boolean;
  /** The app's theme; the extension's own engine has none, and the overlay keeps its colours. */
  theme?: { mode: ThemeMode; family?: string; light?: Colors; dark?: Colors };
  lineSize: number;
  /** The language peeking shows, and cards' translations are in; null while peeking's off. Older apps don't say. */
  peekLanguage?: string | null;
  pauseOnLookup: boolean;
  /** Shorter entries, and the panel shows the lines around the one playing. Older apps don't say. */
  simpleLookup?: boolean;
  /** Each line goes to the clipboard as it starts, for other tools to read. */
  copyLines?: boolean;
  /** Lists and pages that scroll show a thin scrollbar rather than hiding it. */
  scrollbars?: boolean;
  autoPause: boolean;
  audioPadding: number;
  /** With the extension's own engine: the height of a card's picture, which goes in as it's made here. */
  imageHeight?: number;
  /** With the extension's own engine: the picture moves, the whole line long, rather than being the one frame. */
  imageAnimated?: boolean;
  /** Key names as the app writes them ("Shift+Left", ";"), by player action. */
  keys: Record<string, string[]>;
}

export interface HostError {
  type: 'error';
  message: string;
}

/** The app's default theme, Jade (Themes.kt), for when the app isn't there to say. */
export const DEFAULT_THEME: NonNullable<Hello['theme']> = { mode: 'auto', family: FAMILIES[0].name, light: FAMILIES[0].light!, dark: FAMILIES[0].dark! };

/** The sites whose players Mizune knows. */
export type SiteKind = 'netflix' | 'youtube';

/** A subtitle file a site's page script found, before Mizune has parsed it. */
export interface FoundTrack {
  site: SiteKind;
  /** The site's ID for the video (Netflix's movie, YouTube's video), so a track is only used for its own video. */
  videoId: string;
  language: string;
  label: string;
  /** Closed captions, with sound descriptions, or (on YouTube) made by machine; plain subtitles are preferred. */
  captions: boolean;
  /** Made by machine (YouTube's automatic captions, or its translation of a track). */
  machine?: boolean;
  translated?: boolean;
  /** A file the site had already loaded, useful until the preferred regional track arrives. */
  fallbackVariant?: boolean;
  /** A file name whose extension tells Mizune how to read it. */
  name: string;
  /** Empty when the page couldn't fetch the file itself; then the background fetches [urls]. */
  text: string;
  urls?: string[];
}

/** A menu choice survives a change of video. YouTube can offer both automatic captions
 * in a language and a translation of the Japanese into that language. */
export const trackKey = (track: Pick<FoundTrack, 'language' | 'captions' | 'translated'>) =>
  track.language + (track.translated ? '+translated' : track.captions ? '+cc' : '');

export const sameTrack = (a: FoundTrack, b: FoundTrack) => a.videoId === b.videoId && trackKey(a) === trackKey(b);

/**
 * The extension's own settings, in storage.local. Without the app they're all there is; with it,
 * only [engine] counts, and the app's settings do the rest.
 */
export interface Settings {
  /**
   * "auto": the app when it's installed, otherwise the extension's own engine. With the app, the
   * player's settings and keys are the app's too, changed here or there alike.
   */
  engine: 'auto' | 'browser';
  /** The theme family (themes.ts), and light, dark, or as the system is; with the app's settings, its theme's. */
  themeFamily: string;
  themeMode: ThemeMode;
  anki: boolean;
  ankiUrl: string;
  vocabulary: Vocabulary;
  deck: string;
  noteType: string;
  /** What fills each field of the note types used so far, by note type: {field: CardSource name}. */
  cardFormats: Record<string, Record<string, string>>;
  tags: string;
  warnDuplicates: boolean;
  targetLanguage: string;
  lineSize: number;
  /** The language peeking shows and cards' translations come from: a language code, or empty for off. */
  peekLanguage: string;
  pauseOnLookup: boolean;
  /** Shorter entries, and the panel shows the lines around the one playing. */
  simpleLookup: boolean;
  copyLines: boolean;
  /** Lists and pages that scroll show a thin scrollbar rather than hiding it. */
  scrollbars: boolean;
  autoPause: boolean;
  audioPadding: number;
  /** The picture's height on cards, in pixels. */
  imageHeight: number;
  /** Cards' pictures move, the whole line long, rather than being the one frame. */
  imageAnimated: boolean;
  keys: Record<string, string[]>;
  /** Whether the anonymous usage counts are sent (usage.ts); on unless turned off. Firefox asks for a permission instead. */
  usageStats: boolean;
}

/** Mizune's own deck and note type (MizuneNoteType.kt), made in Anki when they're first needed. */
export const MIZUNE_DECK = 'Mizune';
export const MIZUNE_NOTE_TYPE = 'Mizune';

/** AnkiConnect's code on AnkiWeb, and where Anki comes from. */
export const ANKICONNECT_CODE = '2055492159';
export const ANKI_DOWNLOAD = 'https://apps.ankiweb.net';

/** The app's own defaults (desktop Settings.kt and KeyMap.kt). */
export const DEFAULT_SETTINGS: Settings = {
  engine: 'auto',
  themeFamily: 'Jade',
  themeMode: 'auto',
  anki: true,
  vocabulary: {
    frequency: true, thresholds: [2000, 10000, 30000], colours: [null, null, null, null],
    highlight: true, decks: null, matureOnly: true,
  },
  ankiUrl: 'http://127.0.0.1:8765',
  deck: MIZUNE_DECK,
  noteType: MIZUNE_NOTE_TYPE,
  cardFormats: {},
  tags: 'mizune',
  warnDuplicates: true,
  targetLanguage: 'ja',
  lineSize: 30,
  peekLanguage: browserLanguage,
  pauseOnLookup: true,
  simpleLookup: false,
  copyLines: false,
  scrollbars: false,
  autoPause: false,
  audioPadding: 0.3,
  imageHeight: 360,
  imageAnimated: true,
  keys: {
    PreviousLineAsSet: ['Up'],
    NextLineAsSet: ['Down'],
    PreviousLine: ['H'],
    NextLine: ['L'],
    PreviousLineStop: ['J'],
    NextLineStop: ['K'],
    ReplayLine: [';'],
    PreviousWord: [',', 'Left'],
    NextWord: ['.', 'Right'],
    Peek: ['I', '/'],
    SubtitlesEarlier: ['N'],
    SubtitlesLater: ['M'],
    StopEveryLine: ["'", 'U'],
    Panel: ['S'],
    AddCard: ['A'],
    FillFit: ['Z'],
    SeekBack: ['Y', 'Shift+Left'],
    SeekForward: ['O', 'Shift+Right'],
  },
  usageStats: true,
};

/**
 * [keys], with the default keys for the actions it doesn't name, less any it gives to another:
 * an action added since the keys were saved doesn't take one.
 */
export function withDefaultKeys(keys: Record<string, string[]>): Record<string, string[]> {
  const given = new Set(Object.values(keys).flat());
  const defaults = Object.entries(DEFAULT_SETTINGS.keys).map(([action, own]) => [action, own.filter((key) => !given.has(key))]);
  return { ...Object.fromEntries(defaults), ...keys };
}

/**
 * Default keys that have since changed, as they were (KeyMap.kt): before ↑ and ↓ took over moving
 * between lines, ← and → went to the words, ' to stopping at every line and / to peeking.
 */
const DEFAULTS_BEFORE: Record<string, string[]>[] = [
  {
    PreviousLine: ['H', 'Left'], NextLine: ['L', 'Right'], ReplayLine: [';', 'Down'],
    PreviousWord: [','], NextWord: ['.'], StopEveryLine: ['U'],
  },
  { Peek: ['I'] },
];

/**
 * [keys] as saved, less each group's keys that are all still as they were (or not saved at all):
 * every setting saved stores the keys too, so keys no one changed move to the new ones.
 */
function withoutOldDefaults(keys: Record<string, string[]>): Record<string, string[]> {
  let left = keys;
  for (const group of DEFAULTS_BEFORE) {
    const unchanged = Object.entries(group).every(([action, before]) => !left[action] || left[action].join() === before.join());
    if (unchanged) left = Object.fromEntries(Object.entries(left).filter(([action]) => !(action in group)));
  }
  return left;
}

export async function loadSettings(): Promise<Settings> {
  const { settings, interfaceLanguage } = await api.storage.local.get(['settings', 'interfaceLanguage']);
  const stored: Partial<Settings> = settings ?? {};
  const peekLanguage = normaliseLanguage(interfaceLanguage) ?? DEFAULT_SETTINGS.peekLanguage;
  return { ...DEFAULT_SETTINGS, peekLanguage, ...stored, keys: withDefaultKeys(withoutOldDefaults(stored.keys ?? {})) };
}

export async function saveSettings(changes: Partial<Settings>): Promise<Settings> {
  const settings = { ...(await loadSettings()), ...changes };
  await api.storage.local.set({ settings });
  return settings;
}

/**
 * The extension's own engine (engine.ts) listens here, in a worker: Chrome's offscreen document
 * starts it, Firefox's background page. Requests go { to: 'engine', id, kind, ... } and answers
 * come back { to: 'client', id, kind: 'reply' | 'progress', ... }.
 */
export const ENGINE_CHANNEL = 'mizune-engine';

/**
 * How a card's picture is made: a full-size PNG for the app, which makes its own AVIF from it,
 * or with the extension's engine the card's own WebP, [height] pixels high.
 */
export type StillFormat = { type: 'image/png' } | { type: 'image/webp'; height: number };

/** An animated picture's frames a second, and each frame's WebP quality: the size is mostly these. */
export const ANIMATION = { fps: 8, quality: 0.6 };

/**
 * Where the video is in the tab, for frames taken from the tab's capture while the line replays:
 * its place and the page's size in CSS pixels, and the picture's height on the card.
 */
export interface TabVideo {
  rect: { x: number; y: number; width: number; height: number };
  viewportWidth: number;
  viewportHeight: number;
  pixelRatio: number;
  height: number;
}

/** [canvas] as [format] asks, scaled down to its height; WebP where the browser can't is a JPEG. */
export async function encodeStill(source: CanvasImageSource, width: number, height: number, format: StillFormat): Promise<{ image: string; type: string }> {
  const scale = format.type === 'image/webp' ? Math.min(1, format.height / height) : 1;
  const canvas = new OffscreenCanvas(Math.round(width * scale), Math.round(height * scale));
  const context = canvas.getContext('2d')!;
  context.imageSmoothingQuality = 'high';
  context.drawImage(source, 0, 0, canvas.width, canvas.height);
  let blob = await canvas.convertToBlob(format.type === 'image/webp' ? { type: 'image/webp', quality: 0.85 } : { type: 'image/png' });
  if (format.type === 'image/webp' && blob.type !== 'image/webp') blob = await canvas.convertToBlob({ type: 'image/jpeg', quality: 0.85 });
  return { image: await blobBase64(blob), type: blob.type };
}

/**
 * A Blob's bytes as base64, read as a data: URL. In a Firefox content script a Blob can belong
 * to the page, and the script isn't allowed to wrap the page's ArrayBuffers in a typed array.
 */
export function blobBase64(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const url = String(reader.result);
      resolve(url.slice(url.indexOf(',') + 1));
    };
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(blob);
  });
}

/** A show's seasons and episodes, as its site's page had them, for the player's list of episodes. */
export interface FoundShow {
  site: SiteKind;
  /** The show's ID on the site. */
  id: string;
  title: string;
  /** The show's own page on the site. */
  home?: string;
  seasons: FoundSeason[];
  /** A film's own ID: it has no episodes, but it's this show's. */
  videoIds: string[];
}

export interface FoundSeason {
  id: string;
  /** What the site calls it, or empty if the list needs to label it by number. */
  title: string;
  number?: string;
  /** "S1", where the site has a short name for it. */
  short?: string;
  episodes: FoundEpisode[];
}

export interface FoundEpisode {
  id: string;
  /** "3", or null where the site doesn't number them. */
  number: string | null;
  title: string;
  /** Where it plays on the site. */
  url: string;
  minutes?: number;
  /** A still from it, where the site has one. */
  still?: string;
}

/** Whether [show] is the one [videoId] is in. */
export const showHas = (show: FoundShow, videoId: string) =>
  show.videoIds.includes(videoId) || show.seasons.some((s) => s.episodes.some((e) => e.id === videoId));

/**
 * Two descriptions of the same show, [older] and [newer], as one: what either has, the newer's
 * word first. A site sometimes describes a show again with less in it (Netflix, at the credits),
 * which mustn't lose the episodes it had.
 */
export function mergeShow(older: FoundShow, newer: FoundShow): FoundShow {
  return {
    ...older, ...defined(newer),
    title: newer.title || older.title,
    videoIds: [...new Set([...older.videoIds, ...newer.videoIds])],
    seasons: mergeById(older.seasons, newer.seasons, (o, n) => ({
      ...o, ...defined(n), title: n.title || o.title, episodes: mergeById(o.episodes, n.episodes, (a, b) => ({ ...a, ...defined(b) })),
    })),
  };
}

/** [older]'s and [newer]'s items in one list, in the order they came, those in both merged by [merge]. */
function mergeById<T extends { id: string }>(older: T[], newer: T[], merge: (o: T, n: T) => T): T[] {
  const merged = older.map((o) => {
    const n = newer.find((x) => x.id === o.id);
    return n ? merge(o, n) : o;
  });
  return [...merged, ...newer.filter((n) => !older.some((o) => o.id === n.id))];
}

/** [o] without the fields it doesn't have, so they don't hide another's. */
function defined<T extends object>(o: T): Partial<T> {
  return Object.fromEntries(Object.entries(o).filter(([, v]) => v !== undefined && v !== null)) as Partial<T>;
}

/** The site Mizune knows that [url] is on, or null for any other page (or none). */
export function siteOf(url: string | undefined): SiteKind | null {
  let host = '';
  try {
    host = url ? new URL(url).hostname : '';
  } catch {
    // (not an address)
  }
  if (/(^|\.)netflix\.com$/.test(host)) return 'netflix';
  if (/(^|\.)youtube\.com$/.test(host)) return 'youtube';
  return null;
}

/**
 * A shortcut as a Mac writes it (⌥⇧M), where the browser gives it in words, as Firefox does
 * (Alt+Shift+M; its Ctrl is the Mac's ⌘, and MacCtrl its ⌃).
 */
export function keysFor(shortcut: string): string {
  if (!/Mac/.test(navigator.platform) || !shortcut.includes('+')) return shortcut;
  const MAC: Record<string, string> = { Alt: '⌥', Shift: '⇧', Ctrl: '⌘', Command: '⌘', MacCtrl: '⌃' };
  return shortcut.split('+').map((key) => MAC[key] ?? key).join('');
}

/** Whether [url] is a page on a site Mizune plays: the only places the player's episode list goes. */
export function isSitePage(url: string): boolean {
  try {
    const u = new URL(url);
    return u.protocol === 'https:' && /(^|\.)netflix\.com$/.test(u.hostname);
  } catch {
    return false;
  }
}

/** Messages to the background script. */
export type ToBackground =
  | { type: 'localisation'; code: string }
  | { type: 'host'; message: Record<string, unknown> }
  | { type: 'engine' }
  /** Whether a dictionary's going into the extension's own engine, which answers nothing meanwhile. */
  | { type: 'engineBusy' }
  /** The app's version if it's on this computer, whichever engine answers lookups; null if it isn't. */
  | { type: 'appInstalled' }
  | { type: 'keepAlive' }
  | { type: 'installDictionaries'; names: string[] }
  /** From Chrome's offscreen document, which has no storage: a dictionary has gone in. */
  | { type: 'installLanded'; name: string }
  /** The settings, at [pane] ("Anki") if it's given. */
  | { type: 'openOptions'; pane?: string }
  | { type: 'trackFound'; track: FoundTrack }
  | { type: 'tracks' }
  | { type: 'showFound'; show: FoundShow }
  | { type: 'shows' }
  /** The tab goes to [url], one of [isSitePage]'s: an episode from the list, or the show's page. */
  | { type: 'openPage'; url: string }
  | { type: 'still'; rect: { x: number; y: number; width: number; height: number }; viewportWidth: number; format: StillFormat }
  | { type: 'canRecord' }
  /** With [video], the tab's picture too: filmed with [film], else for [recordGrab]'s still. */
  | { type: 'recordStart'; video?: TabVideo; film?: boolean; listen?: number }
  | { type: 'recordStop' }
  /** A still of the video's part of the tab being recorded, from its next frames. */
  | { type: 'recordGrab'; format: StillFormat }
  | { type: 'fetchText'; url: string }
  /** From a page's frame as it starts: whether Mizune's on in its tab. */
  | { type: 'tabOn' }
  /** From a page's frame: what it would answer to "status" has changed, so the button's icon is drawn again. */
  | { type: 'tabChanged' }
  /** From a page's frame: Mizune's player closed itself there (it can't start), so it's off in the tab. */
  | { type: 'tabOff' }
  /** The player's settings changed: the tabs playing take them up. */
  | { type: 'settingsChanged' };

/** Messages from the background script to the page's frames. */
export type ToContent = { type: 'tracksChanged' } | { type: 'showsChanged' } | { type: 'status' } | { type: 'settingsChanged' }
  /** Mizune on or off in the tab. */
  | { type: 'set'; on: boolean };

/**
 * The card dialogs hidden with "Don't show this again", which show as a notice instead:
 * "ankiClosed", "duplicate". Kept apart from the settings, which the app can share.
 */
export type QuietHelp = 'ankiClosed' | 'duplicate';

export async function quietHelp(): Promise<QuietHelp[]> {
  return ((await api.storage.local.get('quietHelp').catch(() => ({}))) as { quietHelp?: QuietHelp[] }).quietHelp ?? [];
}

export async function setQuietHelp(kind: QuietHelp, quiet: boolean) {
  const now = (await quietHelp()).filter((k) => k !== kind);
  await api.storage.local.set({ quietHelp: quiet ? [...now, kind] : now });
}

export async function showAllHelp() {
  await api.storage.local.set({ quietHelp: [] });
}

/** What Mizune's doing in a tab, for the toolbar's button: answered by the frame with the video. */
export interface TabStatus {
  type: 'status';
  site: SiteKind | 'other';
  /** On one of the site's pages for watching, rather than browsing. */
  watching: boolean;
  /** Mizune's on in the tab: started with the toolbar button or its shortcut. */
  on: boolean;
  /** Whether the site has Japanese subtitles for what's playing; null while it can't say. */
  japanese: boolean | null;
  /** The show and episode, where the site says. */
  title: string | null;
  /** How many lines the subtitles have; null while there are none yet. */
  lines: number | null;
  /** Which line that is, from 0. */
  at: number;
}

/** Between the page's own world (page.ts) and the content script, over window.postMessage. */
export const PAGE = 'mizune-page';
export const CONTENT = 'mizune-content';

/** Answers runtime messages in a way both Chrome and Firefox accept. */
export function listen<T>(handler: (message: T, sender: chrome.runtime.MessageSender) => Promise<unknown> | undefined) {
  api.runtime.onMessage.addListener((message: T, sender, sendResponse) => {
    const reply = handler(message, sender);
    if (!reply) return false;
    reply.then(sendResponse, (e) => sendResponse({ type: 'error', message: String(e?.message ?? e) }));
    return true;
  });
}

export function toBase64(bytes: Uint8Array): string {
  let binary = '';
  for (let i = 0; i < bytes.length; i += 0x8000) binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(binary);
}

/** How bright a picture is on average, 0 to 255, from a sample of its pixels; video with DRM reads as 0. */
export function meanLuma(pixels: Uint8ClampedArray): number {
  let sum = 0, count = 0;
  for (let i = 0; i < pixels.length; i += 4 * 97) {
    sum += 0.2126 * pixels[i] + 0.7152 * pixels[i + 1] + 0.0722 * pixels[i + 2];
    count++;
  }
  return count ? sum / count : 0;
}
