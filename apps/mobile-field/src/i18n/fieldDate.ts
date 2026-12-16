import { i18n } from '@smartcattle/i18n';

// Keep local calendar dates as parts: parsing a date-only key as UTC can shift the day.
export function shortDate(day: string, month: string, locale = i18n.locale, separator = '/') {
  return locale === 'en' ? `${month}${separator}${day}` : `${day}${separator}${month}`;
}
