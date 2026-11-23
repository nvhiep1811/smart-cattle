import type { DayWeather } from '../types';

/** Monday 00:00 of the week holding `date` (weeks run Monday to Sunday). */
export function startOfWeek(date: Date): Date {
  const d = new Date(date.getFullYear(), date.getMonth(), date.getDate());
  const day = d.getDay(); // 0 is Sunday
  d.setDate(d.getDate() + (day === 0 ? -6 : 1 - day));
  return d;
}

/** `date` moved by whole days, at local midnight-safe arithmetic (setDate handles month ends and DST). */
export function addDays(date: Date, days: number): Date {
  const d = new Date(date);
  d.setDate(d.getDate() + days);
  return d;
}

/** Whole weeks from the week of `from` to the week of `to` (negative when `to` is earlier). */
export function weeksBetween(from: Date, to: Date): number {
  return Math.round((startOfWeek(to).getTime() - startOfWeek(from).getTime()) / (7 * 86_400_000));
}

/**
 * The seven days of a week, Monday first: today and past days marked against `baseDate`, `selectedDate` (default
 * today) marked selected. The week shown is the one holding `weekOf` (default: `baseDate`'s week).
 */
export function buildCurrentWeekDays(
  baseDate: Date = new Date(),
  selectedDate?: Date,
  weekOf: Date = baseDate,
): DayWeather[] {
  const dayNames = ['CN', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7'];

  const days: DayWeather[] = [];
  const monday = startOfWeek(weekOf);

  const targetSelect = selectedDate ?? baseDate;

  for (let i = 0; i < 7; i++) {
    const d = new Date(monday);
    d.setDate(monday.getDate() + i);

    const isToday =
      d.getDate() === baseDate.getDate() &&
      d.getMonth() === baseDate.getMonth() &&
      d.getFullYear() === baseDate.getFullYear();

    const isSelected =
      d.getDate() === targetSelect.getDate() &&
      d.getMonth() === targetSelect.getMonth() &&
      d.getFullYear() === targetSelect.getFullYear();

    const isPast = d < baseDate && !isToday;

    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const dayNum = String(d.getDate()).padStart(2, '0');
    const dateStr = `${y}-${m}-${dayNum}`;

    days.push({
      dayOfWeek: dayNames[d.getDay()],
      dayNumber: dayNum,
      isSelected,
      isPast,
      date: dateStr,
      fullDate: d,
    });
  }

  return days;
}
