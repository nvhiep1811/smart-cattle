import { i18n } from '@smartcattle/i18n';
// How late a work is before the server has answered for it, worded as the server would (spec 2026-11-29-trang-thai-viec):
// "Bắt đầu muộn 15 phút" when it is not started past its time (told, never charged), "Trễ 40 phút" when it is not done
// past its end (the lateness that costs points). Times are the farm's local time.

export type Lateness = { kind: 'start' | 'due'; text: string } | null;

/** 40 → "40 phút", 90 → "1 giờ 30", 120 → "2 giờ", two days and more → "2 ngày". */
function span(minutes: number) {
  if (minutes < 60) return i18n.locale === 'en' ? `${minutes} min` : `${minutes} phút`;
  if (minutes < 24 * 60) {
    const h = Math.floor(minutes / 60);
    const m = minutes % 60;
    return m
      ? i18n.locale === 'en'
        ? `${h} h ${String(m).padStart(2, '0')} min`
        : `${h} giờ ${String(m).padStart(2, '0')}`
      : i18n.locale === 'en'
        ? `${h} h`
        : `${h} giờ`;
  }
  return i18n.locale === 'en'
    ? `${Math.floor(minutes / (24 * 60))} d`
    : `${Math.floor(minutes / (24 * 60))} ngày`;
}

export function lateness(
  task: { status: string; scheduledAt: string; dueAt?: string | null },
  nowAt: number,
): Lateness {
  if (task.status !== 'PLANNED' && task.status !== 'IN_PROGRESS') return null;
  const past = (at: string) => Math.floor((nowAt - new Date(at).getTime()) / 60_000);
  if (task.dueAt && past(task.dueAt) > 0)
    return {
      kind: 'due',
      text:
        i18n.locale === 'en'
          ? `Overdue by ${span(past(task.dueAt))}`
          : `Trễ ${span(past(task.dueAt))}`,
    };
  if (task.status === 'PLANNED' && past(task.scheduledAt) > 0)
    return {
      kind: 'start',
      text:
        i18n.locale === 'en'
          ? `Started late by ${span(past(task.scheduledAt))}`
          : `Bắt đầu muộn ${span(past(task.scheduledAt))}`,
    };
  return null;
}
