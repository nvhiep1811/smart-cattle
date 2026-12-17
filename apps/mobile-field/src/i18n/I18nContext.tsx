import './pluralRules';
import React, {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { I18nProvider as LinguiProvider } from '@lingui/react';
import type { Messages } from '@lingui/core';
import {
  activateLocale,
  createI18n,
  detectLocale,
  formatters,
  SOURCE_LOCALE,
  type Formatters,
  type SupportedLocale,
} from '@smartcattle/i18n';
import { getStorageItem, setStorageItem } from '@/lib/auth/token-storage';
import { messages as en } from './locales/en.ts';
import { messages as vi } from './locales/vi.ts';

// Every language ships in the bundle (a few KB each), so switching never waits on the network.
const CATALOGS: Record<SupportedLocale, Messages> = {
  vi,
  en,
  // Development aid only: release builds fold __DEV__ to false and leave the pseudo catalog out.
  // eslint-disable-next-line @typescript-eslint/no-require-imports -- a static import would ship it in release
  pseudo: __DEV__ ? (require('./locales/pseudo.ts') as { messages: Messages }).messages : vi,
};
const STORAGE_KEY = 'smartcattle_locale';
const i18n = createI18n();

/** The device's language, without a native module: Hermes reports it through Intl. */
const deviceLocale = (): string | undefined => {
  try {
    return Intl.DateTimeFormat().resolvedOptions().locale;
  } catch {
    return undefined;
  }
};

export interface I18nContextValue {
  locale: SupportedLocale;
  setLocale: (nextLocale: SupportedLocale) => void;
  toggleLocale: () => void;
  /** Number, money, weight and date formatting in the chosen language. Text comes from `useLingui()`. */
  format: Formatters;
}

const I18nContext = createContext<I18nContextValue>({
  locale: SOURCE_LOCALE,
  setLocale: () => {},
  toggleLocale: () => {},
  format: formatters(SOURCE_LOCALE),
});

/** The signed-in person, as far as language goes; wired from the session by providers/AppProviders. */
export interface I18nAccount {
  id: string;
  locale?: 'vi' | 'en';
}

export interface I18nProviderProps {
  children: React.ReactNode;
  initialLocale?: SupportedLocale;
  account?: I18nAccount | null;
  /** Saves a choice on the account so web and emails follow it; failures only cost that sync. */
  saveLocale?: (locale: 'vi' | 'en') => Promise<unknown>;
  /** Runs after a switch to another language is active, e.g. to refetch text the server already translated. */
  onLocaleChanged?: () => void;
}

export function I18nProvider({
  children,
  initialLocale,
  account,
  saveLocale,
  onLocaleChanged,
}: I18nProviderProps) {
  const [locale, setLocaleState] = useState<SupportedLocale>(
    () => initialLocale ?? detectLocale(deviceLocale()),
  );
  const [activeLocale, setActiveLocale] = useState<SupportedLocale | null>(null);

  // On sign-in the account's saved language wins (adjusted while rendering, so no flash of the old one).
  const [seenAccount, setSeenAccount] = useState<string | null>(null);
  if ((account?.id ?? null) !== seenAccount) {
    setSeenAccount(account?.id ?? null);
    if (account?.locale) setLocaleState(account.locale);
  }

  const persist = useCallback(
    (next: SupportedLocale) => {
      void setStorageItem(STORAGE_KEY, next);
      if (account && next !== 'pseudo') void saveLocale?.(next).catch(() => undefined);
    },
    [account, saveLocale],
  );

  // An account that never picked a language takes the one this phone shows, so emails match it too.
  const unsavedLocale = account && !account.locale && locale !== 'pseudo' ? locale : null;
  useEffect(() => {
    if (unsavedLocale) void saveLocale?.(unsavedLocale).catch(() => undefined);
  }, [unsavedLocale, saveLocale]);

  // This phone's saved choice beats the device language, unless the account already carries one.
  const accountLocale = account?.locale;
  useEffect(() => {
    if (initialLocale || accountLocale) return;
    let current = true;
    void getStorageItem(STORAGE_KEY).then((saved) => {
      if (current && saved) setLocaleState(detectLocale(saved, deviceLocale()));
    });
    return () => {
      current = false;
    };
  }, [initialLocale, accountLocale]);

  const activated = useRef<SupportedLocale | null>(null);
  const changed = useRef(onLocaleChanged);
  useEffect(() => {
    changed.current = onLocaleChanged;
  }, [onLocaleChanged]);
  useEffect(() => {
    let current = true;
    void activateLocale(
      i18n,
      locale,
      (l) => CATALOGS[l],
      () => current,
    ).then(() => {
      if (!current) return;
      setActiveLocale(locale);
      // Requests now carry the new Accept-Language; the first activation has nothing stale to replace.
      if (activated.current && activated.current !== locale) changed.current?.();
      activated.current = locale;
    });
    return () => {
      current = false;
    };
  }, [locale]);

  const setLocale = useCallback(
    (next: SupportedLocale) => {
      setLocaleState(next);
      persist(next);
    },
    [persist],
  );
  // Development builds cycle through the pseudo language too, to spot text that is not translated yet.
  const toggleLocale = useCallback(() => {
    const next = locale === 'vi' ? 'en' : locale === 'en' && __DEV__ ? 'pseudo' : 'vi';
    setLocaleState(next);
    persist(next);
  }, [locale, persist]);

  // Show the active catalog's language, not a preference that is still loading.
  const displayedLocale = activeLocale ?? SOURCE_LOCALE;
  const value = useMemo<I18nContextValue>(
    () => ({
      locale: displayedLocale,
      setLocale,
      toggleLocale,
      format: formatters(displayedLocale),
    }),
    [displayedLocale, setLocale, toggleLocale],
  );

  // Production builds strip source text from the code: wait for the first catalog (one microtask).
  if (!activeLocale) return null;
  return (
    <I18nContext.Provider value={value}>
      <LinguiProvider i18n={i18n}>{children}</LinguiProvider>
    </I18nContext.Provider>
  );
}

export function useI18n(): I18nContextValue {
  return useContext(I18nContext);
}
