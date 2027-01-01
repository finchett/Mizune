// First languages for the interface and peeking. Japanese remains the study language.
export const nativeLanguageNames = {
  ar: 'العربية', zh: '简体中文', nl: 'Nederlands', en: 'English', fr: 'Français', de: 'Deutsch',
  hi: 'हिन्दी', hu: 'Magyar', id: 'Bahasa Indonesia', it: 'Italiano', ko: '한국어', pl: 'Polski',
  pt: 'Português', ru: 'Русский', sl: 'Slovenščina', es: 'Español', sv: 'Svenska', th: 'ไทย',
  tr: 'Türkçe', uk: 'Українська', vi: 'Tiếng Việt',
} as const;

export type FirstLanguage = keyof typeof nativeLanguageNames;
export const firstLanguages = Object.keys(nativeLanguageNames) as FirstLanguage[];

export function normaliseLanguage(value: unknown): FirstLanguage | undefined {
  if (typeof value !== 'string') return undefined;
  // Accept browser tags and Android resource qualifiers such as pt-rBR and b+zh+Hans+CN.
  const tag = value.trim().toLowerCase().replace(/^b\+/, '').replace(/[+_]/g, '-');
  if (!/^[a-z]{2}(-[a-z0-9]{1,8})*$/.test(tag)) return undefined;
  const base = tag.split('-')[0];
  if (base === 'in') return 'id';
  return Object.hasOwn(nativeLanguageNames, base) ? base as FirstLanguage : undefined;
}
