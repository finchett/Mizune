// The interface follows the browser unless explicitly changed. App settings, the
// language for peeking, dictionary order and card fields are kept separately.
import { firstLanguages, FirstLanguage, nativeLanguageNames, normaliseLanguage } from './locales';
import { api, browserLanguage, Settings } from './shared';

export const languages = ['auto', ...firstLanguages] as const;
export type Choice = typeof languages[number];
type Catalogue = Readonly<Record<string, string>>;
const english: Catalogue = {};
const catalogues = new Map<FirstLanguage, Promise<Catalogue>>();
let choice: Choice = 'auto';
let messages = english;
let reading = 0;

const asChoice = (value: unknown): Choice => normaliseLanguage(value) ?? 'auto';

export function useLanguage(value: unknown, catalogue: Catalogue = english) {
  ++reading;
  choice = asChoice(value);
  messages = catalogue;
}

/** Serve the packaged catalogue from an extension context, including to injected pages. */
export function readCatalogue(value: unknown): Promise<Catalogue> {
  const code = normaliseLanguage(value);
  if (!code || code === 'en') return Promise.resolve(english);
  let catalogue = catalogues.get(code);
  if (!catalogue) {
    catalogue = fetch(api.runtime.getURL(`localisation/${code}.json`))
      .then(reply => reply.ok ? reply.json() : english)
      .catch(() => english);
    catalogues.set(code, catalogue);
  }
  return catalogue;
}

export async function loadLanguage(injected = false, onChange?: () => void) {
  const select = async (value: unknown) => {
    const next = asChoice(value);
    const code = next === 'auto' ? browserLanguage : next;
    const request = ++reading;
    const catalogue: Catalogue = code === 'en' ? english : injected
      ? await api.runtime.sendMessage({ type: 'localisation', code }).catch(() => english) ?? english
      : await readCatalogue(code);
    if (request === reading) {
      choice = next;
      messages = catalogue;
      onChange?.();
    }
  };
  let pending: Promise<void> | undefined;
  api.storage.onChanged.addListener((changes, area) => {
    if (area === 'local' && changes.interfaceLanguage) pending = select(changes.interfaceLanguage.newValue);
  });
  const { interfaceLanguage } = await api.storage.local.get('interfaceLanguage');
  pending ??= select(interfaceLanguage);
  // The setting can change while its initial read or catalogue is still in flight.
  let initial;
  do {
    initial = pending;
    await initial;
  } while (pending !== initial);
}

export async function saveLanguage(value: Choice, keepPeek?: string) {
  // Setup suggests a matching peek language until one has been chosen. A later switch in
  // Settings leaves the existing choice, including the browser default or no peeking, alone.
  const catalogue = await readCatalogue(value === 'auto' ? browserLanguage : value);
  // Another settings page may have saved a choice while the catalogue was being read.
  const { settings } = await api.storage.local.get('settings') as { settings?: Partial<Settings> };
  const preserve = keepPeek !== undefined && settings?.peekLanguage === undefined;
  await api.storage.local.set({
    interfaceLanguage: value,
    ...(preserve ? { settings: { ...settings, peekLanguage: keepPeek } } : {}),
  });
  useLanguage(value, catalogue);
}

export const interfaceLanguage = () => choice;
export const language = () => choice === 'auto' ? browserLanguage : choice;

export function website() {
  const code = language();
  return code === 'en' ? 'https://mizune.app/?lang=en' : 'https://mizune.app/' + code + '/';
}

export function localise(element: HTMLElement, code = language()) {
  element.lang = code === 'zh' ? 'zh-Hans' : code === 'pt' ? 'pt-BR' : code;
  element.dir = code === 'ar' ? 'rtl' : 'ltr';
}

export function stepKeys(direction: string) {
  return direction === 'rtl' ? { next: 'ArrowLeft', back: 'ArrowRight' } : { next: 'ArrowRight', back: 'ArrowLeft' };
}

/** Names stay readable before the user has found their own interface language. */
export const languageNames = () => [tr('Browser language'), ...firstLanguages.map(code => nativeLanguageNames[code])];

// The English copy is the key. Substitute after lookup so values such as filenames, dictionary
// entries and user-defined Anki fields are never translated or interpreted as message syntax.
export function tr(text: string, ...values: unknown[]): string {
  const template = Object.hasOwn(messages, text) ? messages[text] : text;
  return values.length ? template.replace(/\{(\d+)\}/g, (_, i) => String(values[i])) : template;
}
