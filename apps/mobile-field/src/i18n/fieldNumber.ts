import { i18n } from '@smartcattle/i18n';

// Never add grouping separators: a displayed weight may be read back by a numeric input.
export function fieldDecimal(value: number | string): string {
  const text = String(value);
  return i18n.locale === 'en' ? text.replace(',', '.') : text.replace('.', ',');
}

export function readingNumber(value: number): string {
  return fieldDecimal(Math.round(value * 10) / 10);
}
