import { intlLocale, type SupportedLocale } from './locale.ts';

// Building an Intl formatter is the costly part (notably on Hermes), so each locale + options pair is built once
// and reused; a 500-row list then formats with no allocation beyond the output strings.
const cache = new Map<string, Intl.NumberFormat | Intl.DateTimeFormat | Intl.RelativeTimeFormat>();

function cached<T extends Intl.NumberFormat | Intl.DateTimeFormat | Intl.RelativeTimeFormat>(
  kind: string,
  locale: SupportedLocale,
  options: object,
  make: (tag: string) => T,
): T {
  const key = `${kind}|${locale}|${JSON.stringify(options)}`;
  let formatter = cache.get(key) as T | undefined;
  if (!formatter) {
    formatter = make(intlLocale(locale));
    cache.set(key, formatter);
  }
  return formatter;
}

const number = (locale: SupportedLocale, options: Intl.NumberFormatOptions = {}) =>
  cached('n', locale, options, (tag) => new Intl.NumberFormat(tag, options));
const dateTime = (locale: SupportedLocale, options: Intl.DateTimeFormatOptions) =>
  cached('d', locale, options, (tag) => new Intl.DateTimeFormat(tag, options));
const relative = (locale: SupportedLocale) =>
  cached('r', locale, {}, (tag) => new Intl.RelativeTimeFormat(tag, { numeric: 'auto' }));

export type DateStyle =
  'date' | 'dateShort' | 'time' | 'dateTime' | 'month' | 'monthYear' | 'weekday';

const DATE_OPTIONS: Record<DateStyle, Intl.DateTimeFormatOptions> = {
  date: { day: '2-digit', month: '2-digit', year: 'numeric' },
  dateShort: { day: '2-digit', month: '2-digit' },
  time: { hour: '2-digit', minute: '2-digit', hour12: false },
  dateTime: {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  },
  month: { month: 'long' },
  monthYear: { month: 'long', year: 'numeric' },
  weekday: { weekday: 'long' },
};

const RELATIVE_STEPS: [Intl.RelativeTimeFormatUnit, number][] = [
  ['second', 60],
  ['minute', 60],
  ['hour', 24],
  ['day', 7],
  ['week', 4.345],
  ['month', 12],
  ['year', Number.POSITIVE_INFINITY],
];

/** Formatters bound to one locale; apps take them from their i18n hook so components never pass the locale. */
export function formatters(locale: SupportedLocale) {
  return {
    number: (value: number, options?: Intl.NumberFormatOptions) =>
      number(locale, options).format(value),
    /** Whole đồng: 1.250.000 ₫ (vi) / ₫1,250,000 (en). */
    money: (amountVnd: number) =>
      number(locale, { style: 'currency', currency: 'VND', maximumFractionDigits: 0 }).format(
        amountVnd,
      ),
    /** Kilograms with up to one decimal. */
    weight: (kg: number) => `${number(locale, { maximumFractionDigits: 1 }).format(kg)} kg`,
    percent: (ratio: number) =>
      number(locale, { style: 'percent', maximumFractionDigits: 0 }).format(ratio),
    /** Dates in the farm's time zone, never the device's, so a shift reads the same on every phone. */
    date: (value: Date | string | number, style: DateStyle = 'date', timeZone?: string) =>
      dateTime(
        locale,
        timeZone ? { ...DATE_OPTIONS[style], timeZone } : DATE_OPTIONS[style],
      ).format(new Date(value)),
    /** "3 phút trước" / "3 minutes ago"; "hôm qua" / "yesterday". */
    relative: (value: Date | string | number, now: number = Date.now()) => {
      // Hermes may ship without RelativeTimeFormat; an absolute date is a correct, if plainer, answer.
      if (typeof Intl.RelativeTimeFormat === 'undefined')
        return dateTime(locale, DATE_OPTIONS.dateTime).format(new Date(value));
      let delta = (new Date(value).getTime() - now) / 1000;
      for (const [unit, size] of RELATIVE_STEPS) {
        if (Math.abs(delta) < size) return relative(locale).format(Math.round(delta), unit);
        delta /= size;
      }
      return relative(locale).format(Math.round(delta), 'year');
    },
  };
}

export type Formatters = ReturnType<typeof formatters>;
