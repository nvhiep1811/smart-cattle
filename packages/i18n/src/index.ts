export {
  LOCALES,
  LOCALE_NAMES,
  SOURCE_LOCALE,
  acceptLanguage,
  detectLocale,
  intlLocale,
  matchLocale,
  type SupportedLocale,
} from './locale.ts';
export { agentFieldLabel, agentValueLabel } from './agentFacts.ts';
export { errorMessage } from './errors.ts';
export { translate } from './translate.ts';
export { formatters, type DateStyle, type Formatters } from './format.ts';
export { activateLocale, createI18n, type CatalogLoader } from './setup.ts';
export { i18n, type MessageDescriptor } from '@lingui/core';
