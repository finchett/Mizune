// The extension's own interface follows the browser unless explicitly changed. The app,
// the language for peeking, the dictionary order and the words in cards remain independent.
import spanish from './es.json';
import { api, browserLanguage, Settings } from './shared';

export const languages = ['auto', 'en', 'es'] as const;
export type Choice = typeof languages[number];
let choice: Choice = 'auto';

export function useLanguage(value: unknown) {
  choice = value === 'es' || value === 'en' ? value : 'auto';
}

export async function loadLanguage() {
  useLanguage((await api.storage.local.get('interfaceLanguage')).interfaceLanguage);
  api.storage.onChanged.addListener((changes, area) => {
    if (area === 'local' && changes.interfaceLanguage) useLanguage(changes.interfaceLanguage.newValue);
  });
}

export async function saveLanguage(value: Choice, keepPeek?: string) {
  // Setup suggests a matching peek language until one has been chosen. A later switch in
  // Settings leaves the existing choice, including the browser default or no peeking, alone.
  const { settings } = await api.storage.local.get('settings') as { settings?: Partial<Settings> };
  const preserve = keepPeek !== undefined && settings?.peekLanguage === undefined;
  await api.storage.local.set({
    interfaceLanguage: value,
    ...(preserve ? { settings: { ...settings, peekLanguage: keepPeek } } : {}),
  });
  useLanguage(value);
}

export const interfaceLanguage = () => choice;
export const language = () => choice === 'auto' ? (browserLanguage === 'es' ? 'es' : 'en') : choice;
export const languageNames = () => [tr('Browser language'), 'English', 'Español'];

// The English copy is the key. Substitute after lookup so values such as filenames, dictionary
// entries and user-defined Anki fields are never translated or interpreted as message syntax.
export function tr(text: string, ...values: unknown[]): string {
  const template = language() === 'es' && Object.hasOwn(spanish, text) ? spanish[text as keyof typeof spanish] : text;
  return values.length ? template.replace(/\{(\d+)\}/g, (_, i) => String(values[i])) : template;
}
