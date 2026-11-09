import type { DayWeather } from '../types';

/** Generates dynamic week days centered on the current date, with optional selectedDate */
export function buildCurrentWeekDays(
  baseDate: Date = new Date(),
  selectedDate?: Date,
): DayWeather[] {
  const dayNames = ['CN', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7'];
  const weatherIcons: DayWeather['weatherIcon'][] = ['sun', 'sun-cloud', 'rain', 'cloud', 'wind'];

  const days: DayWeather[] = [];
  const currentDayOfWeek = baseDate.getDay(); // 0 is Sunday
  // Calculate Monday of current week
  const mondayOffset = currentDayOfWeek === 0 ? -6 : 1 - currentDayOfWeek;
  const monday = new Date(baseDate);
  monday.setDate(baseDate.getDate() + mondayOffset);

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
      tempCelsius: 26 + (i % 4),
      weatherIcon: weatherIcons[i % weatherIcons.length],
      isSelected,
      isPast,
      date: dateStr,
      fullDate: d,
    });
  }

  return days;
}
