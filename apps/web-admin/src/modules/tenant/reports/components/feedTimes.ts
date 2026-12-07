import { t } from '@lingui/core/macro';

/** A feeding this close to its meal is on time (the server's punctuality.onTimeMinutes). */
export const ON_TIME_MINUTES = 30;
/** A hand-in received this long after the feeding waited for signal (the server's punctuality.sentLaterMinutes). */
export const SENT_LATER_MINUTES = 15;

/** "8 giờ 30", "2 ngày 6 giờ", "40 phút". */
export const gapText = (minutes: number) => {
  const abs = Math.abs(Math.round(minutes));
  const days = Math.floor(abs / 1440);
  const hours = Math.floor((abs % 1440) / 60);
  const mins = abs % 60;
  if (days > 0) return hours > 0 ? t`${days} ngày ${hours} giờ` : t`${days} ngày`;
  if (hours > 0) return mins > 0 ? t`${hours} giờ ${mins}` : t`${hours} giờ`;
  return t`${mins} phút`;
};

/** "trễ 8 giờ 30" / "sớm 40 phút" against the meal; null when within ON_TIME_MINUTES. */
export const mealOffsetText = (lateMinutes: number | null) => {
  if (lateMinutes == null || Math.abs(lateMinutes) <= ON_TIME_MINUTES) return null;
  const gap = gapText(lateMinutes);
  return lateMinutes > 0 ? t`trễ ${gap}` : t`sớm ${gap}`;
};

/** Minutes between two local ISO date-times (b − a). */
export const minutesBetween = (a: string, b: string) =>
  Math.round((new Date(b).getTime() - new Date(a).getTime()) / 60000);

/** "4 giờ 5" when the server received the hand-in more than SENT_LATER_MINUTES after the feeding; else null. */
export const receivedLaterText = (fedAt: string, receivedAt: string | null) => {
  if (!receivedAt) return null;
  const m = minutesBetween(fedAt, receivedAt);
  return m > SENT_LATER_MINUTES ? gapText(m) : null;
};

/** dd/MM of a local ISO date-time. */
export const dayMonthOf = (iso: string) => `${iso.slice(8, 10)}/${iso.slice(5, 7)}`;
