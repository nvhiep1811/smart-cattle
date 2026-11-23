import React, { useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { I18nProvider } from '@lingui/react';
import { activateLocale, detectLocale, formatters, type SupportedLocale } from '@smartcattle/i18n';
import { saveMyLocale } from '../api/authApi';
import { i18n, loadCatalog } from '../i18n';
import { AuthContext } from './auth-context';
import { PlatformSessionContext } from './platform-session-context';
import { LanguageContext, type LanguageContextType } from './language-context';

const STORAGE_KEY = 'smartcattle_lang';

const readSaved = (): string | null => {
  try {
    return localStorage.getItem(STORAGE_KEY);
  } catch {
    return null;
  }
};

const persist = (locale: SupportedLocale) => {
  if (locale === 'pseudo') return;
  // Best effort: the choice already applies on this device; a failed save only means emails keep the old language.
  void saveMyLocale(locale).catch(() => undefined);
};

export const LanguageProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [language, setLanguageState] = useState<SupportedLocale>(() =>
    detectLocale(readSaved(), ...(typeof navigator === 'undefined' ? [] : navigator.languages)),
  );
  // Whoever is signed in on this surface: the farm portal (AuthContext) or the Super Admin console.
  const farmUser = useContext(AuthContext)?.apiUser;
  const adminUser = useContext(PlatformSessionContext)?.user;
  const account = farmUser ?? adminUser ?? null;
  const signedIn = account !== null;

  // On sign-in the account's saved language wins (adjusted while rendering, so no flash of the old one).
  const [seenAccount, setSeenAccount] = useState<string | null>(null);
  if ((account?.id ?? null) !== seenAccount) {
    setSeenAccount(account?.id ?? null);
    if (account?.locale) setLanguageState(account.locale);
  }

  // An account that never picked a language takes the one this device shows, so emails match it too.
  const accountId = account?.id;
  const accountLocale = account?.locale;
  const unsavedLanguage = accountId && !accountLocale ? language : null;
  useEffect(() => {
    if (unsavedLanguage) persist(unsavedLanguage);
  }, [accountId, unsavedLanguage]);

  const setLanguage = useCallback(
    (next: SupportedLocale) => {
      setLanguageState(next);
      if (signedIn && accountLocale) persist(next);
    },
    [signedIn, accountLocale],
  );
  // Production builds strip source text from the code, so nothing renders before the first catalog is in.
  const [ready, setReady] = useState(() => i18n.locale === language);
  const queryClient = useQueryClient();
  const activated = useRef<SupportedLocale | null>(null);

  useEffect(() => {
    let current = true;
    void activateLocale(i18n, language, loadCatalog).then(() => {
      if (!current) return;
      document.documentElement.lang = language === 'pseudo' ? 'en' : language;
      setReady(true);
      // Notifications and catalogues come translated by the server: refetch them with the new Accept-Language.
      if (activated.current && activated.current !== language) void queryClient.invalidateQueries();
      activated.current = language;
    });
    try {
      localStorage.setItem(STORAGE_KEY, language);
    } catch {
      // Private mode: the choice lasts for this tab only.
    }
    return () => {
      current = false;
    };
  }, [language, queryClient]);

  // Changes only when the language does, so the rest of the app never re-renders because of this provider.
  const value = useMemo<LanguageContextType>(
    () => ({
      language,
      setLanguage,
      toggleLanguage: () => setLanguage(language === 'vi' ? 'en' : 'vi'),
      format: formatters(language),
    }),
    [language, setLanguage],
  );

  if (!ready) return null;
  return (
    <LanguageContext.Provider value={value}>
      <I18nProvider i18n={i18n}>
        {/* Labels read through getters and helpers do not subscribe to Lingui, so a language switch redraws the
            whole tree (like a reload, without losing the session or the query cache above this provider). */}
        <React.Fragment key={language}>{children}</React.Fragment>
      </I18nProvider>
    </LanguageContext.Provider>
  );
};
