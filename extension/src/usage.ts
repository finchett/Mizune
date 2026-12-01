// Anonymous usage counts, as the apps send them (core's UsageStats): one event a day to Google
// Analytics' Measurement Protocol, carrying a random id made for this install, the browser, the
// system and the extension's version. Nothing about what's watched, looked up or saved.
//
// In Chrome they're on unless turned off, as in the apps. Firefox only allows them as an optional
// data permission ("technicalAndInteraction"), offered when the extension's installed and asked
// for again when the switch is turned on, so there they're sent only once it's granted.
//
// The measurement id and API secret are the apps' (build.mjs puts them in); without them nothing's sent.
import { api, isGecko, loadSettings, saveSettings } from './shared';

declare const ANALYTICS_MEASUREMENT_ID: string;
declare const ANALYTICS_API_SECRET: string;

/** What's said beside the switch, wherever it is. */
export const USAGE_DETAIL = 'Once a day: a random id for this install, your browser and system, and the extension’s version. Nothing you watch or look up.';

const configured = ANALYTICS_MEASUREMENT_ID !== '' && ANALYTICS_API_SECRET !== '';
const DAY = 24 * 60 * 60 * 1000;
const EVENT = 'app_open';
/** Firefox's optional data permission for the counts. */
const DATA = { data_collection: ['technicalAndInteraction'] } as unknown as chrome.permissions.Permissions;

/** This install's id, when the counts may start, and when one was last sent. */
interface Usage {
  installId: string;
  from: number;
  lastSent?: number;
}

async function usage(): Promise<Usage> {
  const stored = ((await api.storage.local.get('usage')) as { usage?: Usage }).usage;
  if (stored) return stored;
  // until the welcome's done, or a day's gone by without it, so turning them off there sends nothing
  const made: Usage = { installId: crypto.randomUUID(), from: Date.now() + DAY };
  await api.storage.local.set({ usage: made });
  return made;
}

/** Whether the counts are on: in Firefox, whether its data permission's granted. */
export async function usageOn(): Promise<boolean> {
  if (isGecko) {
    const all = (await api.permissions.getAll()) as { data_collection?: string[] };
    return !!all.data_collection?.includes('technicalAndInteraction');
  }
  return (await loadSettings()).usageStats;
}

/**
 * Turns the counts on or off, and says which they are now. In Firefox it asks for the permission,
 * which it can only do from a click: call it straight from the handler, before anything's awaited.
 */
export function setUsageOn(on: boolean): Promise<boolean> {
  if (isGecko) {
    return on
      ? api.permissions.request(DATA).catch(() => false)
      : api.permissions.remove(DATA).catch(() => false).then(() => false);
  }
  return saveSettings({ usageStats: on }).then((s) => s.usageStats);
}

/** The welcome's done: the counts may start now, rather than a day after installing. */
export async function welcomed() {
  const now = Date.now();
  const stored = await usage();
  if (stored.from > now) await api.storage.local.set({ usage: { ...stored, from: now } });
}

let checked = 0;

/** Counts this install as in use, at most once a day (and looked at at most once an hour). */
export function countUse() {
  if (!configured || Date.now() - checked < 60 * 60 * 1000) return;
  checked = Date.now();
  send().catch(() => {});
}

async function send() {
  const now = Date.now();
  const stored = await usage();
  if (now < stored.from || (stored.lastSent != null && now - stored.lastSent < DAY)) return;
  if (!(await usageOn())) return;
  const platform = isGecko ? 'firefox-extension' : 'chrome-extension';
  const os = (await api.runtime.getPlatformInfo()).os;
  const version = api.runtime.getManifest().version;
  await fetch(
    `https://www.google-analytics.com/mp/collect?measurement_id=${encodeURIComponent(ANALYTICS_MEASUREMENT_ID)}&api_secret=${encodeURIComponent(ANALYTICS_API_SECRET)}`,
    // the answer can't be read without a permission for the site, and isn't needed
    { method: 'POST', mode: 'no-cors', body: payload(stored.installId, platform, os, version, now) },
  );
  await api.storage.local.set({ usage: { ...stored, lastSent: now } });
}

/** The request body, as the apps send it: the engagement time and session count the install as an active user. */
export function payload(installId: string, platform: string, os: string, version: string, now: number): string {
  return JSON.stringify({
    client_id: installId,
    user_properties: { platform: { value: platform }, app_version: { value: version } },
    events: [{
      name: EVENT,
      params: { platform, os_version: os, app_version: version, session_id: String(Math.floor(now / 1000)), engagement_time_msec: 100 },
    }],
  });
}
