import { i18n, type I18n, type Messages } from '@lingui/core';
import { intlLocale, type SupportedLocale } from './locale.ts';

/** Loads one app's compiled catalog; web code-splits it, mobile bundles every locale. */
export type CatalogLoader = (locale: SupportedLocale) => Messages | Promise<Messages>;

// Both bundlers replace process.env.NODE_ENV with a literal; typed here so web (no Node types) compiles too.
declare const process: { env: { NODE_ENV?: string } };

// Text shared by both apps (errors, statuses) lives in this package's own catalog, compiled by `pnpm compile`.
const SHARED: Record<SupportedLocale, () => Promise<{ messages: Messages }>> = {
  vi: () => import('../locales/vi.ts'),
  en: () => import('../locales/en.ts'),
  // The pseudo language is a development aid; release bundles fold this branch away and ship no pseudo text.
  pseudo: () =>
    process.env.NODE_ENV === 'production'
      ? import('../locales/vi.ts')
      : import('../locales/pseudo.ts'),
};

/**
 * The app's one Lingui instance. It is Lingui's global, so shared packages (support-core labels, error text)
 * and code outside React (API clients) translate with the same catalog as the screens.
 */
export function createI18n(): I18n {
  return i18n;
}

/**
 * Loads the shared and the app catalog for `locale` and switches to it in one step, so the screen never shows
 * half-translated text. Production builds strip source text from the code: render only after the first call.
 * A caller can skip activation when a newer choice supersedes this load.
 */
export async function activateLocale(
  i18n: I18n,
  locale: SupportedLocale,
  app: CatalogLoader,
  isCurrent?: () => boolean,
): Promise<void> {
  const [shared, own] = await Promise.all([SHARED[locale](), app(locale)]);
  if (isCurrent && !isCurrent()) return;
  i18n.loadAndActivate({
    locale,
    locales: [intlLocale(locale)],
    messages: { ...shared.messages, ...own },
  });
}
