import { t } from '@lingui/core/macro';
const vnd = new Intl.NumberFormat('vi-VN', {
  style: 'currency',
  currency: 'VND',
  maximumFractionDigits: 0,
});
const number = new Intl.NumberFormat('vi-VN');
const dateFmt = new Intl.DateTimeFormat('vi-VN', {
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
});
const timeFmt = new Intl.DateTimeFormat('vi-VN', { hour: '2-digit', minute: '2-digit' });

/** 25510775.06 → "25.510.775 ₫" */
export const formatVnd = (value: number | null | undefined) =>
  value == null ? '—' : vnd.format(value);

/** 1234.5 → "1.234,5" */
export const formatNumber = (value: number | null | undefined) =>
  value == null ? '—' : number.format(value);

/** 0.125 → "12,5%" */
export const formatPercent = (ratio: number | null | undefined, digits = 1) =>
  ratio == null
    ? '—'
    : new Intl.NumberFormat('vi-VN', { style: 'percent', maximumFractionDigits: digits }).format(
        ratio,
      );

/** ISO date/instant → "24/09/2026" */
export const formatDate = (iso: string | null | undefined) =>
  iso ? dateFmt.format(new Date(iso)) : '—';

/** ISO instant → "15:48 · 24/09/2026" */
export const formatDateTime = (iso: string | null | undefined) =>
  iso ? `${timeFmt.format(new Date(iso))} · ${dateFmt.format(new Date(iso))}` : '—';

/** ISO instant → "15:48" */
export const formatTime = (iso: string | null | undefined) =>
  iso ? timeFmt.format(new Date(iso)) : '—';

const sameDay = (a: Date, b: Date) =>
  a.getFullYear() === b.getFullYear() &&
  a.getMonth() === b.getMonth() &&
  a.getDate() === b.getDate();

/** Inbox timestamp: "15:48" today, "Hôm qua", otherwise "24/09/2026". */
export const formatInboxTime = (iso: string | null | undefined, now = new Date()) => {
  if (!iso) return '—';
  const date = new Date(iso);
  if (sameDay(date, now)) return timeFmt.format(date);
  const yesterday = new Date(now);
  yesterday.setDate(now.getDate() - 1);
  if (sameDay(date, yesterday)) return t`Hôm qua`;
  return dateFmt.format(date);
};

/** Day divider in a chat thread: "Hôm nay", "Hôm qua", otherwise "24/09/2026". */
export const formatDayLabel = (iso: string, now = new Date()) => {
  const label = formatInboxTime(iso, now);
  return label.includes(':') ? t`Hôm nay` : label;
};

const shortDate = new Intl.DateTimeFormat('vi-VN', { day: '2-digit', month: '2-digit' });

/** ISO instant → "12:30 24/09" (compact, for steppers and timelines). */
export const formatShortDateTime = (iso: string | null | undefined) =>
  iso ? `${timeFmt.format(new Date(iso))} ${shortDate.format(new Date(iso))}` : '';

/** Milliseconds → "3 ngày 22 giờ", "5 giờ 10 phút", "12 phút". */
export const formatDuration = (ms: number) => {
  const minutes = Math.max(0, Math.floor(ms / 60_000));
  const days = Math.floor(minutes / 1440);
  const hours = Math.floor((minutes % 1440) / 60);
  const mins = minutes % 60;
  if (days > 0) return hours > 0 ? t`${days} ngày ${hours} giờ` : t`${days} ngày`;
  if (hours > 0) return mins > 0 ? t`${hours} giờ ${mins} phút` : t`${hours} giờ`;
  return t`${mins} phút`;
};
