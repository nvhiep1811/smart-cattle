import { createContext } from 'react';
import type { Formatters, SupportedLocale } from '@smartcattle/i18n';

export type Language = SupportedLocale;

/**
 * The chosen language and its formatters. Text itself comes from Lingui macros (`useLingui`, `<Trans>`),
 * catalogs in src/locales/*.po; this context only carries the choice and number/date formatting.
 */
export interface LanguageContextType {
  language: Language;
  setLanguage: (lang: Language) => void;
  toggleLanguage: () => void;
  format: Formatters;
}

export const LanguageContext = createContext<LanguageContextType | undefined>(undefined);
