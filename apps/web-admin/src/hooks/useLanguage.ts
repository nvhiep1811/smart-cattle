import { useContext } from 'react';
import { formatters } from '@smartcattle/i18n';
import { LanguageContext, type LanguageContextType } from '../contexts/language-context';

const FALLBACK: LanguageContextType = {
  language: 'vi',
  setLanguage: () => {},
  toggleLanguage: () => {},
  format: formatters('vi'),
};

/** The chosen language, a setter and locale-bound formatters. For text use `useLingui()` from '@lingui/react/macro'. */
export const useLanguage = (): LanguageContextType => useContext(LanguageContext) ?? FALLBACK;
