import { i18n, translate } from '@smartcattle/i18n';
import type { TicketCategory, TicketStatus } from '@smartcattle/support-core';
import { colors } from '../../../constants/colors.ts';
import { shortDate } from '../../../i18n/fieldDate.ts';

/** Field workers never bill; the create form offers the three categories the canvas draws. */
export const FIELD_CATEGORIES: TicketCategory[] = ['TECHNICAL', 'ACCOUNT', 'OTHER'];

/** Status line colour: green while support works, ink when it is the member's turn. */
export const STATUS_COLOR: Record<TicketStatus, string> = {
  OPEN: colors.inkMuted,
  IN_PROGRESS: colors.brandInk,
  RESOLVED: colors.ink,
  CLOSED: colors.inkMuted,
};

const pad = (n: number) => String(n).padStart(2, '0');
const ticketDate = (d: Date) =>
  shortDate(pad(d.getDate()), pad(d.getMonth() + 1), i18n.locale, '-');

/** "hôm nay 08:15", "hôm qua 21:40", else "03-10" — how the canvas dates a ticket. */
export function when(iso: string | null | undefined, now = new Date()) {
  if (!iso) return '';
  const d = new Date(iso);
  const day = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const diff = Math.round((day(now) - day(d)) / 86_400_000);
  const hm = `${pad(d.getHours())}:${pad(d.getMinutes())}`;
  if (diff === 0) return i18n.locale === 'en' ? `Today ${hm}` : `hôm nay ${hm}`;
  if (diff === 1) return i18n.locale === 'en' ? `Yesterday ${hm}` : `hôm qua ${hm}`;
  return ticketDate(d);
}

/**
 * "21:29 29-10" under a step of the ticket timeline: the step columns are narrow, so the stamp
 * keeps the canvas / Super Admin desk format instead of "hôm nay 21:29".
 */
export function stepStamp(iso: string | null | undefined) {
  if (!iso) return '';
  const d = new Date(iso);
  return `${pad(d.getHours())}:${pad(d.getMinutes())} ${ticketDate(d)}`;
}

/** "29-10", for a deadline under a step ("trước 01-11"). */
export function stepDay(iso: string | null | undefined) {
  if (!iso) return '';
  return ticketDate(new Date(iso));
}

/** "08:20" for a message stamp. */
export const clock = (iso: string) => {
  const d = new Date(iso);
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

/** "còn 2 ngày" / "còn 5 giờ" until a resolved ticket closes itself. */
export function left(iso: string | null | undefined, now = Date.now()) {
  if (!iso) return '';
  const ms = new Date(iso).getTime() - now;
  if (ms <= 0)
    return translate(/*i18n*/ { id: 'field.timeFormat.closing', message: 'sắp tự đóng' });
  const h = Math.ceil(ms / 3_600_000);
  return h >= 24
    ? i18n.locale === 'en'
      ? `${Math.ceil(h / 24)} day${h === 24 ? '' : 's'} left`
      : `còn ${Math.ceil(h / 24)} ngày`
    : i18n.locale === 'en'
      ? `${h} hour${h === 1 ? '' : 's'} left`
      : `còn ${h} giờ`;
}

/** "Tháng 10" heading for the history list. */
export const monthOf = (iso: string, locale = i18n.locale) =>
  locale === 'en'
    ? new Date(iso).toLocaleString('en', { month: 'long' })
    : `Tháng ${new Date(iso).getMonth() + 1}`;
