// Putting dictionaries into the extension's own engine, one at a time.
// The installer runs beside the engine (Chrome's
// offscreen document, Firefox's background page), not in the page that asked, so that page can
// be closed while they go in. Pages ask over INSTALL_CHANNEL and hear there how each is getting on.
import { askEngine } from './engine-client';
import { api } from './shared';

export const INSTALL_CHANNEL = 'mizune-installs';

/** The dictionaries come from GitHub, which the extension may only reach once it's been allowed. */
export const DOWNLOAD_ORIGINS = ['https://github.com/*', 'https://*.githubusercontent.com/*'];

/** How one dictionary's getting on. */
export type Install =
  | { state: 'queued' }
  | { state: 'downloading'; bytes: number; fraction?: number }
  /** [fraction]: how many of the zip's files have been read, where that can be told. */
  | { state: 'importing'; terms: number; fraction?: number }
  | { state: 'done' }
  | { state: 'failed'; message: string };

/** Each dictionary asked for since the installer started, by its name. */
export type Installs = Record<string, Install>;

/** Whether [install] is still waiting or going in. */
export const underWay = (install: Install | undefined) => !!install && install.state !== 'done' && install.state !== 'failed';

/** A Yomitan dictionary's zip into the engine, saying how many terms it's taken so far. Answers its dictionaries after. */
export async function importDictionary(name: string, data: ArrayBuffer, terms: (count: number, file?: string) => void): Promise<any> {
  const answer = await askEngine({ kind: 'import', name, data }, (p) => terms(p.terms, p.file));
  const reply = answer.message;
  if (reply?.type === 'error') throw new Error(reply.message);
  return reply;
}

/** The zip at [url], saying how much of it has come. */
async function download(url: string, progress: (bytes: number, total: number) => void): Promise<ArrayBuffer> {
  const response = await fetch(url);
  if (!response.ok || !response.body) throw new Error(`GitHub answered ${response.status}`);
  const total = Number(response.headers.get('content-length')) || 0;
  const reader = response.body.getReader();
  const chunks: Uint8Array[] = [];
  let done = 0;
  for (;;) {
    const { value, done: finished } = await reader.read();
    if (finished) break;
    chunks.push(value);
    done += value.length;
    progress(done, total);
  }
  const data = new Uint8Array(done);
  let at = 0;
  for (const c of chunks) {
    data.set(c, at);
    at += c.length;
  }
  return data.buffer;
}

/**
 * How many of a Yomitan dictionary's files the importer reads (its banks of terms, kanji and
 * their metadata), from the list at the zip's end. 0 if it can't be told.
 */
function banksIn(zip: ArrayBuffer): number {
  try {
    const bytes = new DataView(zip);
    let end = -1;
    for (let at = bytes.byteLength - 22; at >= Math.max(0, bytes.byteLength - 65557); at--) {
      if (bytes.getUint32(at, true) === 0x06054b50) {
        end = at;
        break;
      }
    }
    if (end < 0) return 0;
    const files = bytes.getUint16(end + 10, true);
    let at = bytes.getUint32(end + 16, true);
    let banks = 0;
    const text = new TextDecoder();
    for (let i = 0; i < files && bytes.getUint32(at, true) === 0x02014b50; i++) {
      const name = bytes.getUint16(at + 28, true), extra = bytes.getUint16(at + 30, true), comment = bytes.getUint16(at + 32, true);
      if (/(^|\/)(term|kanji)(_meta)?_bank_\d+\.json$/.test(text.decode(new Uint8Array(zip, at + 46, name)))) banks++;
      at += 46 + name + extra + comment;
    }
    return banks;
  } catch {
    return 0;
  }
}

// ---- the pages' side -----------------------------------------------------------------------------

/** Hears how the installs are getting on, starting with how they are now. Answers what stops it. */
export function followInstalls(changed: (installs: Installs) => void): () => void {
  const channel = new BroadcastChannel(INSTALL_CHANNEL);
  channel.onmessage = (event: MessageEvent) => {
    if (event.data?.to === 'client') changed(event.data.installs);
  };
  channel.postMessage({ to: 'installer', kind: 'state' });
  return () => channel.close();
}

const asking = new BroadcastChannel(INSTALL_CHANNEL);

/**
 * What's been asked for and hasn't landed, kept in storage: the installer's work stops with the
 * browser, and the background asks for these again when the browser next starts ([resumeInstalls]).
 */
interface Wanted { dictionaries?: { name: string; url: string }[] }

async function wanted(): Promise<Wanted> {
  return ((await api.storage.local.get('wantedInstalls')) as { wantedInstalls?: Wanted }).wantedInstalls ?? {};
}

/**
 * What's wanted, changed: one change at a time, whichever page makes it (a page asks for one as
 * the background takes another off, and each would write over the other's). [change] answers
 * what to keep in storage.
 */
async function changeWanted(change: (now: Wanted) => Record<string, unknown>): Promise<void> {
  const run = async () => api.storage.local.set(change(await wanted()));
  // (the extension's pages and its background share their locks)
  if (navigator.locks) await navigator.locks.request('mizune-wanted', run);
  else await run();
}

/** Has each of [entries] downloaded and put in, after what's already waiting. Reaching GitHub has to have been allowed. */
export async function requestInstalls(entries: { name: string; url: string }[]) {
  const asked = entries.map(({ name, url }) => ({ name, url }));
  await changeWanted((now) => {
    const others = (now.dictionaries ?? []).filter((d) => !asked.some((a) => a.name === d.name));
    return { wantedInstalls: { ...now, dictionaries: [...others, ...asked] } };
  });
  // Let the background wait for the engine. Setup can close while a previous import is busy.
  await api.runtime.sendMessage({ type: 'installDictionaries', names: asked.map(entry => entry.name) });
}

/** The background forgets each requested download as it completes. */
export async function landed(name: string) {
  await changeWanted((now) => ({ wantedInstalls: { dictionaries: (now.dictionaries ?? []).filter((d) => d.name !== name) } }));
}

/**
 * What was asked for and never landed, asked for again: for the background, as the browser
 * starts. [start] has the engine and the installer running; it's only called if there's something to do.
 */
export async function resumeInstalls(start: () => Promise<void>, names?: string[]) {
  const now = await wanted();
  // (GitHub may have been disallowed since: then they wait for a Download in the settings)
  const allowed = now.dictionaries?.length ? await api.permissions.contains({ origins: DOWNLOAD_ORIGINS }).catch(() => false) : false;
  const dictionaries = allowed ? now.dictionaries! : [];
  if (!dictionaries.length) return;
  await start();
  // A previous request may have completed while we were waiting for the engine.
  const entries = (await wanted()).dictionaries?.filter(item => !names || names.includes(item.name));
  if (entries?.length) asking.postMessage({ to: 'installer', kind: 'install', entries });
}

// ---- the installer -------------------------------------------------------------------------------

export interface InstallerHost {
  /** The engine's there to be asked. */
  ready(): Promise<void>;
  /** [name] has gone in, so it isn't asked for again when the browser next starts. */
  landed(name: string): Promise<unknown>;
  /** Told as work starts and as the last of it ends. */
  working?(on: boolean): void;
}

/** Runs the installer in this page, which is the one the engine's worker runs in. */
export function runInstaller(host: InstallerHost) {
  const channel = new BroadcastChannel(INSTALL_CHANNEL);
  const installs = new Map<string, Install>();
  const waiting: { name: string; url: string }[] = [];
  let working = false;
  let told = 0;

  const tell = () => {
    told = Date.now();
    channel.postMessage({ to: 'client', installs: Object.fromEntries(installs) });
  };
  /** [often]: one of many a second (a download's progress), which needn't each be told. */
  const set = (name: string, install: Install, often = false) => {
    installs.set(name, install);
    if (!often || Date.now() - told > 100) tell();
  };

  function queue(item: { name: string; url: string }) {
    if (underWay(installs.get(item.name))) return;
    installs.set(item.name, { state: 'queued' });
    waiting.push(item);
  }

  async function work() {
    if (working) return;
    working = true;
    host.working?.(true);
    for (let next = waiting.shift(); next; next = waiting.shift()) {
      const { name, url } = next;
      try {
        await host.ready();
        set(name, { state: 'downloading', bytes: 0 });
        const data = await download(url, (bytes, total) => set(name, { state: 'downloading', bytes, fraction: total ? bytes / total : undefined }, true));
        set(name, { state: 'importing', terms: 0, fraction: 0 });
        const banks = banksIn(data);
        const read = new Set<string>();
        await importDictionary(`${name}.zip`, data, (terms, file) => {
          if (file) read.add(file);
          // (the one being read counts as half read)
          set(name, { state: 'importing', terms, fraction: banks ? Math.min(1, Math.max(0, read.size - 0.5) / banks) : undefined });
        });
        await host.landed(name);
        set(name, { state: 'done' });
      } catch (e) {
        set(name, { state: 'failed', message: (e as Error)?.message ?? String(e) });
      }
    }
    working = false;
    host.working?.(false);
  }

  channel.onmessage = (event: MessageEvent) => {
    const request = event.data;
    if (request?.to !== 'installer') return;
    if (request.kind === 'install') for (const entry of request.entries ?? []) queue({ name: entry.name, url: entry.url });
    tell();
    void work();
  };
}
