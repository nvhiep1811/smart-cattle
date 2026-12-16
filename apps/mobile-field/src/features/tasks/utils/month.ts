import { isCarried } from './carry.ts';

// A worker's month (design: "Lịch làm tháng" + "Lịch sử việc"): the days as a grid from Monday, each day's state from
// its own work, and three counts for the head. Late work stays on its day; nothing is moved to another one here.

type Review = 'SUBMITTED' | 'RETURNED';
interface TaskLike {
  id: string;
  scheduledAt: string;
  status: string;
}

export type DayState = 'done' | 'late' | 'open';

const pad = (n: number) => String(n).padStart(2, '0');

/** The month (0-based) as weeks from Monday: "yyyy-mm-dd" for each day, null for the blanks around it. */
export function monthCells(year: number, month: number): (string | null)[] {
  const days = new Date(year, month + 1, 0).getDate();
  const lead = (new Date(year, month, 1).getDay() + 6) % 7;
  const cells: (string | null)[] = Array.from({ length: lead }, () => null);
  for (let d = 1; d <= days; d++) cells.push(`${year}-${pad(month + 1)}-${pad(d)}`);
  while (cells.length % 7) cells.push(null);
  return cells;
}

/** Done or handed in: nothing left for the worker. */
const finished = (t: TaskLike, review: ReadonlyMap<string, Review>) =>
  t.status === 'COMPLETED' || review.get(t.id) === 'SUBMITTED';

/**
 * Each day with work (called-off work aside): done when all of it is done or handed in, late when a day before today
 * still has its own work open, else open (work still to do today or later).
 */
export function dayStates(
  tasks: readonly TaskLike[],
  review: ReadonlyMap<string, Review>,
  plan: ReadonlyMap<string, string | null | undefined>,
  today: string,
): Map<string, DayState> {
  const byDay = new Map<string, TaskLike[]>();
  for (const t of tasks) {
    if (t.status === 'CANCELLED') continue;
    const day = t.scheduledAt.slice(0, 10);
    byDay.set(day, [...(byDay.get(day) ?? []), t]);
  }
  const states = new Map<string, DayState>();
  byDay.forEach((list, day) => {
    if (list.every((t) => finished(t, review))) states.set(day, 'done');
    else if (day < today && list.some((t) => isCarried(t, review.get(t.id), plan.get(t.id))))
      states.set(day, 'late');
    else states.set(day, 'open');
  });
  return states;
}

/** Days all done, work still ahead (today on), and work left open on the days before. */
export function monthStats(
  tasks: readonly TaskLike[],
  review: ReadonlyMap<string, Review>,
  plan: ReadonlyMap<string, string | null | undefined>,
  today: string,
) {
  const states = dayStates(tasks, review, plan, today);
  let ahead = 0;
  let late = 0;
  for (const t of tasks) {
    if (t.scheduledAt.slice(0, 10) >= today) {
      if (t.status !== 'CANCELLED' && !finished(t, review)) ahead += 1;
    } else if (isCarried(t, review.get(t.id), plan.get(t.id))) {
      late += 1;
    }
  }
  return { doneDays: [...states.values()].filter((s) => s === 'done').length, ahead, late };
}

/** "Chuồng A" from "Chuồng A - Bò vỗ béo · thùng nước", "Chuồng cách ly" whole; null when no barn is named. */
export function barnName(text?: string | null): string | null {
  return text?.match(/Chuồng\s+[^·,\n]+?(?=\s+-\s|\s*[·,\n]|$)/)?.[0].trim() ?? null;
}
