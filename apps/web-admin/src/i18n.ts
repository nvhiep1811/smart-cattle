import {
  acceptLanguage,
  createI18n,
  type CatalogLoader,
  type SupportedLocale,
} from '@smartcattle/i18n';

// One Lingui instance for the page; both app surfaces (admin and farm) mount LanguageProvider around it.
export const i18n = createI18n();

// Vietnamese ships in the main bundle path; other languages load as their own chunk when picked.
const CATALOGS: Record<
  SupportedLocale,
  () => Promise<{ messages: Awaited<ReturnType<CatalogLoader>> }>
> = {
  vi: () => import('./locales/vi.ts'),
  en: () => import('./locales/en.ts'),
  // Development aid; production builds drop the pseudo catalog.
  pseudo: () => (import.meta.env.DEV ? import('./locales/pseudo.ts') : import('./locales/vi.ts')),
};
export const loadCatalog: CatalogLoader = async (locale) => (await CATALOGS[locale]()).messages;

/** Accept-Language for API calls, so server text (emails, catalogues) follows the person's choice. */
export const acceptLanguageHeader = (): string =>
  acceptLanguage((i18n.locale as SupportedLocale) || 'vi');
