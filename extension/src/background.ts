// The extension's background: the one connection to Mizune, or to the extension's own engine
// when the app isn't installed; the subtitle files each tab's page found; which tabs Mizune's
// on in, and the toolbar button that turns it on and off there; and the parts of a card only the
// background can make (a picture of the tab, and in Chrome the tab's audio).
import { loadLanguage, readCatalogue, tr } from './language';
import { askEngine, engineReady, engineRunsHere } from './engine-client';
import { landed, resumeInstalls, runInstaller } from './installs';
import { family } from './themes';
import { countUse } from './usage';
import { api, encodeStill, ENGINE_CHANNEL, FoundShow, FoundTrack, Hello, isGecko, isSitePage, keysFor, listen, loadSettings, meanLuma, mergeShow, sameTrack, Settings, siteOf, SiteKind, StillFormat, TabStatus, TabVideo, ToBackground, ToContent } from './shared';

const languageReady = loadLanguage(false, () => void refreshTitles());
const HOST = 'app.mizune.host';

// ---- Mizune ---------------------------------------------------------------------------------

let port: chrome.runtime.Port | null = null;
let nextId = 1;
const pending = new Map<string, (reply: any) => void>();

function connect(): chrome.runtime.Port {
  if (port) return port;
  const opened = api.runtime.connectNative(HOST);
  opened.onMessage.addListener((message: any) => {
    const resolve = pending.get(message.id);
    pending.delete(message.id);
    resolve?.(message);
  });
  opened.onDisconnect.addListener(() => {
    // Chrome says why in lastError, Firefox on the port
    const why = api.runtime.lastError?.message ?? (opened as any).error?.message ?? '';
    const message = /not found|no such native application/i.test(why)
      ? 'notInstalled'
      : tr("Mizune stopped{0}", why ? ': ' + why : '');
    for (const resolve of pending.values()) resolve({ type: 'error', message });
    pending.clear();
    if (port === opened) port = null;
  });
  port = opened;
  return opened;
}

function askHost(message: Record<string, unknown>): Promise<any> {
  const id = String(nextId++);
  return new Promise((resolve) => {
    pending.set(id, resolve);
    try {
      connect().postMessage({ ...message, id });
    } catch (e) {
      pending.delete(id);
      resolve({ type: 'error', message: 'notInstalled' });
    }
  });
}

// ---- the extension's own engine -------------------------------------------------------------

/** The app wasn't there when last asked; until the background starts again, the engine answers. */
let appMissing = false;

/** Firefox's background page runs the engine's worker itself; Chrome's offscreen document does. */
let worker: Worker | null = null;
if (isGecko) {
  engineRunsHere();
  // The installer runs here too (in Chrome, in the offscreen document). Firefox stops this page
  // once it's been idle half a minute, and the engine with it, and no page of the extension's
  // need be open while dictionaries go in: so meanwhile it stirs itself every few seconds.
  let stirring: ReturnType<typeof setInterval> | undefined;
  const stir = () => void api.storage.local.set({ installing: Date.now() });
  api.storage.onChanged.addListener(() => {});
  runInstaller({
    ready: () => startEngine(),
    landed,
    working(on) {
      clearInterval(stirring);
      if (on) {
        stir();
        stirring = setInterval(stir, 10_000);
      } else void api.storage.local.remove('installing');
    },
  });
}

/**
 * When a dictionary last said how its import's going, 0 once it's in. The engine answers nothing
 * while one goes in, which can take minutes, so meanwhile that's waited for rather than an error.
 */
let lastImportProgress = 0;
new BroadcastChannel(ENGINE_CHANNEL).onmessage = (event: MessageEvent) => {
  const data = event.data;
  if (data?.to !== 'client') return;
  if (data.kind === 'progress') lastImportProgress = Date.now();
  else if (data.kind === 'reply' && data.message?.type === 'dictionaries' && data.message.imported !== undefined) {
    lastImportProgress = 0;
    void settingsChanged();
  }
};
/** Whether a dictionary's going into the extension's own engine. */
const importing = () => Date.now() - lastImportProgress < 60_000;

async function startEngine() {
  if (isGecko) worker ??= new Worker('engine.js', { type: 'module' });
  else await offscreenDocument();
  await engineReady(15000, importing);
}

/** What the engine needs of the settings: everything but which engine to use. */
function engineSettings(settings: Settings) {
  const { engine: _, ...rest } = settings;
  return rest;
}

/** The app when it's installed (unless the options say otherwise), and the extension's engine when not. */
async function ask(message: Record<string, unknown>): Promise<any> {
  // a player or a page of the extension's is in use
  countUse();
  const settings = await loadSettings();
  if (['cardLook', 'checkCard', 'addCard', 'addAudio'].includes(String(message.type))) {
    await languageReady;
    message = { ...message, translationHint: tr('Show translation') };
  }
  if (settings.engine !== 'browser' && !appMissing) {
    const reply = await askHost(message);
    if (!(reply?.type === 'error' && reply.message === 'notInstalled')) {
      return reply;
    }
    appMissing = true;
  }
  await startEngine();
  const answer = await askEngine({ kind: 'message', message: { ...message, settings: engineSettings(settings) } });
  const reply = answer.message;
  return reply?.type === 'hello' ? ownSettings(reply, settings) : reply;
}

/**
 * The extension's own settings over what its own engine's [hello] says. With the app, the app's
 * hello stands as it is.
 */
function ownSettings(hello: Hello, settings: Settings): Hello {
  const own = family(settings.themeFamily);
  return {
    ...hello,
    theme: { mode: settings.themeMode, family: own.name, light: own.light ?? undefined, dark: own.dark ?? undefined },
    vocabulary: settings.vocabulary,
    lineSize: settings.lineSize,
    peekLanguage: settings.peekLanguage || null,
    pauseOnLookup: settings.pauseOnLookup,
    simpleLookup: settings.simpleLookup,
    copyLines: settings.copyLines,
    scrollbars: settings.scrollbars,
    autoPause: settings.autoPause,
    keys: { ...hello.keys, ...settings.keys },
  };
}

/** Which engine answers, for the options page. */
async function whichEngine(): Promise<{ engine: 'app' | 'browser'; version?: string }> {
  const settings = await loadSettings();
  if (settings.engine !== 'browser') {
    const hello = await askHost({ type: 'hello' });
    if (hello?.type === 'hello') {
      appMissing = false;
      return { engine: 'app', version: hello.version };
    }
    appMissing = true;
  }
  await startEngine();
  return { engine: 'browser' };
}

/**
 * Chrome's offscreen document: it records the tab's audio and runs the engine's worker, and
 * there can only be one.
 */
async function offscreenDocument() {
  const contexts = await api.runtime.getContexts({ contextTypes: ['OFFSCREEN_DOCUMENT' as chrome.runtime.ContextType] });
  if (contexts.length) return;
  try {
    await api.offscreen.createDocument({
      url: 'offscreen.html',
      reasons: ['WORKERS' as chrome.offscreen.Reason, 'USER_MEDIA' as chrome.offscreen.Reason],
      justification: tr("Runs Mizune's dictionary engine, and records the line being spoken for an Anki card's audio"),
    });
  } catch (e) {
    // another call made it meanwhile
    if (!/single offscreen/i.test(String(e))) throw e;
  }
}

// ---- subtitle files the pages found ---------------------------------------------------------

const tracksByTab = new Map<number, FoundTrack[]>();

function addTrack(tabId: number, track: FoundTrack) {
  const tracks = tracksByTab.get(tabId) ?? [];
  // the same file again (pages ask for manifests more than once) replaces the old copy
  const kept = tracks.filter((t) => !sameTrack(t, track));
  tracksByTab.set(tabId, [...kept, track].slice(-40));
  api.tabs.sendMessage(tabId, { type: 'tracksChanged' }).catch(() => {});
}

/** The shows the pages found, for the player's list of episodes. */
const showsByTab = new Map<number, FoundShow[]>();

function addShow(tabId: number, show: FoundShow) {
  const known = showsByTab.get(tabId) ?? [];
  const same = known.find((s) => s.site === show.site && s.id === show.id);
  const kept = known.filter((s) => s !== same);
  showsByTab.set(tabId, [...kept, same ? mergeShow(same, show) : show].slice(-6));
  api.tabs.sendMessage(tabId, { type: 'showsChanged' }).catch(() => {});
}

api.tabs.onRemoved.addListener((tabId) => {
  tracksByTab.delete(tabId);
  showsByTab.delete(tabId);
  invoked.delete(tabId);
  void onRead.then(() => {
    if (onTabs.delete(tabId)) void saveOn();
  });
});

// ---- Mizune on or off in each tab ---------------------------------------------------------------

/**
 * The tabs Mizune's on in, and where each was when it was started. It's off in every tab until
 * it's started there, with the toolbar button or its shortcut. On Netflix and YouTube
 * it then stays on through the tab's pages on that site; anywhere else, until the page that had
 * it goes. Kept for the browser's session, as the browser stops the background whenever it's idle.
 */
const onTabs = new Map<number, SiteKind | 'other'>();
const onRead: Promise<void> = api.storage.session.get('onTabs').then(
  ({ onTabs: kept }: any) => {
    for (const [id, where] of Array.isArray(kept) ? kept : []) onTabs.set(Number(id), where);
  },
  () => {},
);
const saveOn = () => api.storage.session.set({ onTabs: [...onTabs] }).catch(() => {});

/** Tabs the button was clicked on or its shortcut pressed on: Chrome lets the extension record those tabs. */
const invoked = new Set<number>();

/** The shortcut that turns Mizune on or off in a tab, as it's written here; empty if it has none. */
async function shortcut(): Promise<string> {
  const set = (await api.commands.getAll().catch(() => [])).find((c) => c.name === 'toggle')?.shortcut;
  return set ? keysFor(set) : '';
}

/**
 * The toolbar button, or its shortcut, in [tabId]: Mizune on there if it's off, and off if it's
 * on. Where the click would seem to have done nothing, the page says why.
 */
async function toggleTab(tabId: number) {
  await onRead;
  invoked.add(tabId);
  if (onTabs.has(tabId)) return void setTab(tabId, false);
  if (await setTab(tabId, true)) {
    // on a video Mizune has nothing to show for, the click would seem to have done nothing
    const status: TabStatus | null = await send(tabId, { type: 'status' });
    const none = onTabs.get(tabId) !== 'other' && status?.type === 'status' && status.watching && status.japanese === false;
    if (none) await say(tabId, tr('This video has no Japanese subtitles'));
    return;
  }
  const url = (await api.tabs.get(tabId).catch(() => null))?.url;
  // a tab of Netflix's or YouTube's from before Mizune was installed or updated: its page hasn't
  // Mizune till it's loaded again, which is left to whoever's watching (it starts the video again)
  if (siteOf(url)) await say(tabId, tr('Reload this tab to start Mizune'));
  else if (!(await say(tabId, tr('This page has no video')))) {
    // a page of the browser's own, which nothing can be put in: the button's tooltip is all there is
    // to say so with (and only once it's been clicked there: which page a tab's on isn't Mizune's to know before)
    await api.action.setTitle({ tabId, title: tr('Mizune can’t run on this page') }).catch(() => {});
  }
}

/**
 * A line in the corner of [tabId]'s page, from the background: the page may have nothing of
 * Mizune's to show one. Whether it could be put there.
 */
async function say(tabId: number, text: string): Promise<boolean> {
  try {
    await api.scripting.executeScript({ target: { tabId }, files: ['note.js'] });
    await api.scripting.executeScript({ target: { tabId }, func: (line: string) => (globalThis as any).__mizuneNote?.(line), args: [text] });
    return true;
  } catch {
    return false;
  }
}

/**
 * Mizune on or off in [tabId]; whether it's on there after. A page that isn't Netflix or YouTube
 * is let in first, which the button's click or the shortcut allows.
 */
async function setTab(tabId: number, on: boolean): Promise<boolean> {
  await onRead;
  if (!on) {
    if (onTabs.delete(tabId)) void saveOn();
    await send(tabId, { type: 'set', on: false });
    await drawButton(tabId);
    return false;
  }
  const url = (await api.tabs.get(tabId).catch(() => null))?.url;
  const site = siteOf(url);
  const message: ToContent = { type: 'set', on: true };
  let answered = await send(tabId, message);
  // Netflix's and YouTube's pages have Mizune from their start, or need loading again to have it
  if (!answered && !site) {
    try {
      await api.scripting.executeScript({ target: { tabId, allFrames: true }, files: ['content.js'] });
      answered = await send(tabId, message);
    } catch (e) {
      console.warn(tr('Mizune could not start on this page'), e);
    }
  }
  if (answered) {
    onTabs.set(tabId, site ?? 'other');
    void saveOn();
  }
  await drawButton(tabId);
  return onTabs.has(tabId);
}

/** [message] to [tabId]'s frames; null where none answers. */
const send = (tabId: number, message: ToContent): Promise<any> => api.tabs.sendMessage(tabId, message).catch(() => null);

/** The button's icons: faded while Mizune's off in a tab, with a dot where the video has Japanese subtitles, and itself while it's on. */
const ICONS = {
  off: { 16: 'icons/off-16.png', 32: 'icons/off-32.png' },
  can: { 16: 'icons/can-16.png', 32: 'icons/can-32.png' },
  on: { 16: 'icons/16.png', 32: 'icons/32.png' },
};

function buttonTitle(on: boolean, keys: string) {
  const action = tr(on ? 'Mizune: click to turn it off in this tab' : 'Mizune: click to turn it on in this tab');
  return action + (keys ? ` (${keys})` : '');
}

/** Tooltips survive the background going to sleep. Refresh them on a language change
 * without asking any players to wake or reload. */
async function refreshTitles() {
  await onRead;
  const [keys, previous] = await Promise.all([shortcut(), api.action.getTitle({})]);
  const title = buttonTitle(false, keys);
  if (previous === title) return;
  await api.action.setTitle({ title });
  for (const { id } of await api.tabs.query({})) {
    if (id != null) void api.action.setTitle({ tabId: id, title: buttonTitle(onTabs.has(id), keys) }).catch(() => {});
  }
}

/**
 * The button as Mizune is in [tabId]: its icon, and its tooltip. The browser forgets both when
 * the tab's page changes, so they're set again for each page.
 */
async function drawButton(tabId: number) {
  await Promise.all([onRead, languageReady]);
  const status: TabStatus | null = await send(tabId, { type: 'status' });
  const on = onTabs.has(tabId);
  const look = on ? 'on' : status?.type === 'status' && status.watching && status.japanese ? 'can' : 'off';
  const keys = await shortcut();
  const title = buttonTitle(on, keys);
  await Promise.all([api.action.setIcon({ tabId, path: ICONS[look] }), api.action.setTitle({ tabId, title })]).catch(() => {});
}

// the button has no popup: it's Mizune's switch for the tab, as its shortcut is
api.action.onClicked.addListener((tab) => {
  if (tab.id != null) void toggleTab(tab.id);
});

api.commands.onCommand.addListener(async (command, tab) => {
  if (command !== 'toggle') return;
  const id = tab?.id ?? (await api.tabs.query({ active: true, currentWindow: true }))[0]?.id;
  if (id != null) await toggleTab(id);
});

api.tabs.onUpdated.addListener(async (tabId, change, tab) => {
  if (change.url === undefined && change.status === undefined) return;
  await onRead;
  const where = onTabs.get(tabId);
  if (where === undefined) return;
  // off once the tab leaves the site it was started on; on other sites, once the page that had it has gone
  const gone = where === 'other' ? !(await send(tabId, { type: 'status' }))?.on : siteOf(tab.url) !== where;
  if (gone && onTabs.delete(tabId)) void saveOn();
  await drawButton(tabId);
});

/** The settings at [pane], in their tab if they're open already. */
async function openOptionsAt(pane: string) {
  const url = api.runtime.getURL(`options.html#${pane}`);
  const [open] = await api.tabs.query({ url: api.runtime.getURL('options.html*') }).catch(() => []);
  if (open?.id != null) {
    await api.tabs.update(open.id, { url, active: true });
    if (open.windowId != null) await api.windows.update(open.windowId, { focused: true });
  } else {
    await api.tabs.create({ url });
  }
}

/** Every tab Mizune's playing in takes up changed settings. */
async function settingsChanged() {
  for (const tab of await api.tabs.query({})) {
    if (tab.id != null) api.tabs.sendMessage(tab.id, { type: 'settingsChanged' }).catch(() => {});
  }
}

/**
 * Dictionaries that were on their way when the browser was closed, or the extension updated, are
 * asked for again: nothing's lost by closing it, only put off. Not while the app answers.
 */
function resumeUnfinished() {
  resumeInstalls(async () => {
    if ((await whichEngine()).engine !== 'browser') throw new Error('the app answers');
  }).catch(() => {});
}
api.runtime.onStartup.addListener(resumeUnfinished);

// the welcome page, once, when the extension's first installed
api.runtime.onInstalled.addListener(({ reason }) => {
  if (reason === 'update') resumeUnfinished();
  // (#first: it hasn't been asked yet whether to use the app, if that's here)
  if (reason === 'install') api.tabs.create({ url: api.runtime.getURL('welcome.html#first') });
  // (a development build, reloaded, leaves the tabs alone: loading a video again starts it streaming.
  // The button's click says to reload a tab that needs it.)
});

// ---- a development build (node build.mjs --dev) reloads itself when it's built again ----------

declare const DEV_BUILD: string;

if (DEV_BUILD) {
  const check = async () => {
    const latest = await fetch(api.runtime.getURL('build-id.txt'), { cache: 'no-store' }).then((r) => r.text()).catch(() => DEV_BUILD);
    if (latest.trim() && latest.trim() !== DEV_BUILD) api.runtime.reload();
  };
  // a newer build's background, started by itself, with the old one's pages still about
  void api.storage.session.get('devBuild').then(({ devBuild }) => {
    if (devBuild && devBuild !== DEV_BUILD) api.runtime.reload();
    else void api.storage.session.set({ devBuild: DEV_BUILD });
  });
  setInterval(check, 1500);
  const alarms = (api as any).alarms;
  alarms?.create('devReload', { periodInMinutes: 0.5 });
  alarms?.onAlarm.addListener((alarm: { name: string }) => alarm.name === 'devReload' && void check());
}

// ---- messages from the pages ----------------------------------------------------------------

listen<ToBackground>((message, sender) => {
  const tabId = sender.tab?.id;
  switch (message.type) {
    case 'localisation':
      return readCatalogue(message.code);
    case 'host':
      return ask(message.message);
    case 'engine':
      return whichEngine();
    case 'engineBusy':
      return Promise.resolve({ importing: importing() });
    case 'appInstalled':
      return askHost({ type: 'hello' }).then((hello) => ({ version: hello?.type === 'hello' ? hello.version ?? '' : null }));
    case 'tabOn':
      return onRead.then(async () => {
        // a page starting in the tab: its button's drawn for it
        if (tabId != null && sender.frameId === 0) void drawButton(tabId);
        return { on: tabId != null && onTabs.has(tabId) };
      });
    case 'tabChanged':
      if (tabId != null) void drawButton(tabId);
      return Promise.resolve({ ok: true });
    case 'tabOff':
      return tabId != null ? setTab(tabId, false).then(() => ({ ok: true })) : Promise.resolve({ ok: false });
    case 'settingsChanged':
      return settingsChanged().then(() => ({ ok: true }));
    case 'keepAlive':
      // A page waiting on the engine (Firefox) wakes this page and keeps it from stopping.
      return startEngine().then(() => ({ ok: true }));
    case 'installDictionaries':
      return resumeInstalls(startEngine, message.names).then(() => ({ ok: true }));
    case 'installLanded':
      return landed(message.name).then(() => ({ ok: true }));
    case 'openOptions':
      return (message.pane ? openOptionsAt(message.pane) : api.runtime.openOptionsPage()).then(() => ({ ok: true }));
    case 'trackFound':
      if (tabId != null) addTrack(tabId, message.track);
      return Promise.resolve({ ok: true });
    case 'tracks':
      return Promise.resolve(tabId != null ? tracksByTab.get(tabId) ?? [] : []);
    case 'showFound':
      if (tabId != null) addShow(tabId, message.show);
      return Promise.resolve({ ok: true });
    case 'shows':
      return Promise.resolve(tabId != null ? showsByTab.get(tabId) ?? [] : []);
    case 'openPage':
      if (tabId == null || !isSitePage(message.url)) return Promise.resolve({ ok: false });
      return api.tabs.update(tabId, { url: message.url }).then(() => ({ ok: true }));
    case 'still':
      return sender.tab ? still(sender.tab, message.rect, message.viewportWidth, message.format) : undefined;
    case 'canRecord':
      return tabId != null ? canRecord(tabId).then((ok) => ({ ok })) : Promise.resolve({ ok: false });
    case 'recordStart':
      return tabId != null ? recordStart(tabId, message.video, message.film, message.listen) : undefined;
    case 'recordStop':
      return recordStop();
    case 'recordGrab':
      return recording != null ? api.runtime.sendMessage({ target: 'offscreen', type: 'grab', format: message.format }) : Promise.resolve({ type: 'error', message: 'not recording' });
    case 'fetchText':
      return fetch(message.url).then((r) => r.text());
  }
  return undefined;
});

// ---- a picture of the video -----------------------------------------------------------------

/**
 * The visible tab cropped to the video, as a PNG. Video with DRM can come out black, depending
 * on the machine: then there's no picture rather than a black one.
 */
async function still(tab: chrome.tabs.Tab, rect: { x: number; y: number; width: number; height: number }, viewportWidth: number, format: StillFormat) {
  const dataUrl = await api.tabs.captureVisibleTab(tab.windowId, { format: 'png' });
  const bitmap = await createImageBitmap(await (await fetch(dataUrl)).blob());
  const scale = bitmap.width / viewportWidth;
  const x = Math.max(0, rect.x * scale), y = Math.max(0, rect.y * scale);
  const width = Math.min(bitmap.width - x, rect.width * scale), height = Math.min(bitmap.height - y, rect.height * scale);
  if (width < 16 || height < 16) return { type: 'still', image: null, reason: tr('The video is too small for a picture') };
  const canvas = new OffscreenCanvas(Math.round(width), Math.round(height));
  const context = canvas.getContext('2d')!;
  context.drawImage(bitmap, x, y, width, height, 0, 0, canvas.width, canvas.height);

  if (meanLuma(context.getImageData(0, 0, canvas.width, canvas.height).data) < 3) return { type: 'still', image: null, reason: tr('The browser shows this video to extensions as black') };

  const picture = await encodeStill(canvas, canvas.width, canvas.height, format);
  return { type: 'still', image: picture.image, imageType: picture.type };
}

// ---- the tab's audio (Chrome) ---------------------------------------------------------------
// Firefox has no tabCapture: there the content script records the video element itself.

/**
 * Whether Chrome lets [tabId] be recorded now: after the toolbar button or its shortcut there.
 * Asked before a line's replayed, so a card that can't have its take yet isn't played for nothing.
 * The background forgets the clicks when Chrome puts it to sleep, so it asks Chrome then; the
 * stream it gets goes unused, and Chrome drops it after a few seconds.
 */
async function canRecord(tabId: number): Promise<boolean> {
  if (isGecko || !api.tabCapture?.getMediaStreamId) return false;
  if (invoked.has(tabId)) return true;
  try {
    await api.tabCapture.getMediaStreamId({ targetTabId: tabId });
    invoked.add(tabId);
    return true;
  } catch {
    return false;
  }
}

/** The tab being recorded. */
let recording: number | null = null;

async function recordStart(tabId: number, video?: TabVideo, film = false, listen = 1) {
  if (isGecko || !api.tabCapture?.getMediaStreamId) return { type: 'error', message: 'unsupported' };
  let streamId: string;
  try {
    streamId = await api.tabCapture.getMediaStreamId({ targetTabId: tabId });
  } catch (e) {
    // only after the toolbar button or its shortcut on this tab
    return { type: 'error', message: invoked.has(tabId) ? String(e) : 'needsClick' };
  }
  await offscreenDocument();
  const started = await api.runtime.sendMessage({ target: 'offscreen', type: 'start', streamId, video, film, listen });
  if (started?.type !== 'error') recording = tabId;
  return started;
}

async function recordStop() {
  if (isGecko) return { type: 'error', message: 'unsupported' };
  try {
    return await api.runtime.sendMessage({ target: 'offscreen', type: 'stop' });
  } finally {
    recording = null;
  }
}
