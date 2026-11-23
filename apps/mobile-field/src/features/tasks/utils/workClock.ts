import type { FarmWorkSchedule } from '@/api/farm.api';

/** A field worker's day: one shift with breaks inside it, in minutes from midnight. */
export interface WorkSchedule {
  start: number;
  end: number;
  breaks: { start: number; end: number }[];
}

/** How early the "sắp đến…" heads-up appears. */
export const SOON_MINUTES = 10;

export type WorkClock =
  | { kind: 'beforeWork' | 'soonWork' | 'soonBreak' | 'soonEnd'; minutes: number }
  | { kind: 'working' | 'onBreak' | 'afterWork' };

/** "06:00:00" / "06:00" → 360. */
const minutesOf = (time: string) => {
  const [h, m] = time.split(':');
  return Number(h) * 60 + Number(m);
};

/** The farm schedule from the API in minutes; the backend already orders and validates breaks. */
export function toWorkSchedule(schedule: FarmWorkSchedule): WorkSchedule {
  return {
    start: minutesOf(schedule.startsAt),
    end: minutesOf(schedule.endsAt),
    breaks: schedule.breaks.map((b) => ({
      start: minutesOf(b.startsAt),
      end: minutesOf(b.endsAt),
    })),
  };
}

/** Where `now` falls in the schedule, with the minutes left when a change is coming. */
export function workClock(now: number, schedule: WorkSchedule): WorkClock {
  if (now >= schedule.end) return { kind: 'afterWork' };
  if (now < schedule.start) {
    const minutes = schedule.start - now;
    return { kind: minutes <= SOON_MINUTES ? 'soonWork' : 'beforeWork', minutes };
  }

  const breaks = schedule.breaks.slice().sort((a, b) => a.start - b.start);
  const pause = breaks.find((b) => now >= b.start && now < b.end);
  if (pause) {
    const minutes = pause.end - now;
    return minutes <= SOON_MINUTES ? { kind: 'soonWork', minutes } : { kind: 'onBreak' };
  }

  const nextBreak = breaks.find((b) => b.start > now);
  const minutes = (nextBreak ? nextBreak.start : schedule.end) - now;
  if (minutes <= SOON_MINUTES) return { kind: nextBreak ? 'soonBreak' : 'soonEnd', minutes };
  return { kind: 'working' };
}
