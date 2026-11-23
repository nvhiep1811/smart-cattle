/** Languages a person can pick. Vietnamese is the source language every message is written in. */
export const LOCALES = ['vi', 'en'] as const;
export type SupportedLocale = (typeof LOCALES)[number] | 'pseudo';
export const SOURCE_LOCALE: SupportedLocale = 'vi';

/** Self-names: each language is shown in itself, so they are never translated. */
export const LOCALE_NAMES: Record<SupportedLocale, string> = {
  vi: 'Tiếng Việt',
  en: 'English',
  pseudo: 'Pseudo',
};

/** "en-US" → "en", "vi" → "vi", anything else → null. */
export function matchLocale(tag: string | null | undefined): SupportedLocale | null {
  if (!tag) return null;
  const base = tag.toLowerCase().split(/[-_]/)[0];
  if (base === 'pseudo') return 'pseudo';
  return (LOCALES as readonly string[]).includes(base) ? (base as SupportedLocale) : null;
}

/** The first supported language among a saved choice and the device's languages, else Vietnamese. */
export function detectLocale(
  ...candidates: readonly (string | null | undefined)[]
): SupportedLocale {
  for (const tag of candidates) {
    const locale = matchLocale(tag);
    if (locale) return locale;
  }
  return SOURCE_LOCALE;
}

/** BCP 47 tag for Intl formatting; the pseudo locale formats like English so lengths stay realistic. */
export const intlLocale = (locale: SupportedLocale): string =>
  locale === 'vi' ? 'vi-VN' : 'en-US';

/** Value for the Accept-Language request header. */
export const acceptLanguage = (locale: SupportedLocale): string =>
  locale === 'vi' ? 'vi-VN,vi;q=0.9,en;q=0.5' : 'en-US,en;q=0.9,vi;q=0.5';
