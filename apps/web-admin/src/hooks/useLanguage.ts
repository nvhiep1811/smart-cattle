import { useContext } from 'react';
import {
  LanguageContext,
  translations,
  type LanguageContextType,
} from '../contexts/language-context';

export const useLanguage = (): LanguageContextType => {
  const context = useContext(LanguageContext);
  if (!context) {
    // Fallback nếu component nằm ngoài Provider
    const fallbackT = (key: string) => translations.vi[key] || key;
    return {
      language: 'vi',
      setLanguage: () => {},
      toggleLanguage: () => {},
      t: fallbackT,
    };
  }
  return context;
};
