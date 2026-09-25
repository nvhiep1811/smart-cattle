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
  if (sameDay(date, yesterday)) return 'Hôm qua';
  return dateFmt.format(date);
};

/** Day divider in a chat thread: "Hôm nay", "Hôm qua", otherwise "24/09/2026". */
export const formatDayLabel = (iso: string, now = new Date()) => {
  const label = formatInboxTime(iso, now);
  return label.includes(':') ? 'Hôm nay' : label;
};
