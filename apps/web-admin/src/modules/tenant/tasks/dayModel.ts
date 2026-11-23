import { t } from '@lingui/core/macro';
import type { Worker } from '@/api/tenant/workers';
import type { WorkTask } from '@/api/tenant/workTasks';
import { nameOf } from '@/modules/tenant/staff/staffLabels';

// The working day the team is planned in ("Đội còn trống"): from 06:00, or now on today, to 18:00.
export const DAY_START = 6 * 60;
export const DAY_END = 18 * 60;
// The timeline under each person runs 05:00–19:00.
export const LINE_FROM = 5 * 60;
export const LINE_SPAN = 14 * 60;

const TONES = ['#0f766e', '#7c3aed', '#c2410c', '#0369a1', '#be123c', '#4d7c0f'];
const pad = (n: number) => String(n).padStart(2, '0');

/** Minutes since midnight of a local "yyyy-mm-ddThh:mm…" stamp. */
const minuteOf = (at: string) => Number(at.slice(11, 13)) * 60 + Number(at.slice(14, 16));

/** "8:15" for 495 minutes. */
export const hm = (minutes: number) =>
  `${Math.floor(minutes / 60)}:${pad(Math.round(minutes % 60))}`;
/** "09:40" for 580 minutes. */
export const clock = (minutes: number) => `${pad(Math.floor(minutes / 60))}:${pad(minutes % 60)}`;

export interface Span {
  from: number;
  to: number;
  task: WorkTask;
}

export interface Person {
  id: string;
  name: string;
  short: string;
  tone: string;
  tasks: WorkTask[];
  /** The day's live work as minute spans, earliest first. */
  spans: Span[];
  /** The barns this person looks after. */
  barnIds?: string[];
}

/** The farm's working people with their live (not cancelled) work of the day. */
export const peopleOf = (workers: Worker[], work: WorkTask[]): Person[] =>
  workers
    .filter((w) => w.status === 'ACTIVE' && !w.invitationPending)
    .map((w, i) => {
      const name = w.farmDisplayName || nameOf(w);
      const tasks = work.filter((t) => t.assignedMembershipId === w.id && t.status !== 'CANCELLED');
      const spans = tasks
        .map((t) => {
          const from = minuteOf(t.plannedStartsAt ?? t.scheduledAt);
          const end = t.plannedEndsAt ?? t.dueAt;
          return { from, to: end ? Math.max(from + 5, minuteOf(end)) : from + 30, task: t };
        })
        .sort((a, b) => a.from - b.from);
      return {
        id: w.id,
        name,
        short: name.split(/\s+/).at(-1) ?? name,
        tone: TONES[i % TONES.length],
        tasks,
        spans,
        barnIds: (w.barns ?? []).map((b) => b.id),
      };
    });

/** The part of the working day still to plan: from now (today) or 06:00, to 18:00. */
export const windowOf = (nowMin: number | null) => ({
  from: Math.min(DAY_END, Math.max(DAY_START, nowMin ?? DAY_START)),
  to: DAY_END,
});

const overlap = (a: number, b: number, c: number, d: number) =>
  Math.max(0, Math.min(b, d) - Math.max(a, c));

/** Minutes of the window the person has nothing planned. */
export const freeOf = (p: Person, w: { from: number; to: number }) =>
  Math.max(0, w.to - w.from - p.spans.reduce((n, s) => n + overlap(s.from, s.to, w.from, w.to), 0));

/** The person's work overlapping [from, to), if any (a plan item would clash with it). */
export const clashOf = (p: Person, from: number, to: number) =>
  p.spans.find((s) => s.task.status !== 'COMPLETED' && overlap(s.from, s.to, from, to) > 0);

/** "Đang: Tiêm …", "Rảnh tới 14:00", "Rảnh cả buổi" (today); "3 việc" on another day. */
export const statusOf = (p: Person, nowMin: number | null) => {
  if (nowMin == null)
    return { text: p.tasks.length ? t`${p.tasks.length} việc` : t`Chưa có việc`, busy: false };
  const now = p.spans.find(
    (s) => s.from <= nowMin && nowMin < s.to && s.task.status !== 'COMPLETED',
  );
  if (now) return { text: t`Đang: ${now.task.title ?? t`việc theo lịch`}`, busy: true };
  const next = p.spans.find((s) => s.from > nowMin);
  if (next) return { text: t`Rảnh tới ${clock(next.from)}`, busy: false };
  return { text: nowMin >= DAY_END ? t`Hết giờ làm` : t`Rảnh cả buổi`, busy: false };
};

/** A minute of the day as a left offset on the 05:00–19:00 line. */
export const linePct = (minute: number) =>
  `${Math.max(0, Math.min(100, ((minute - LINE_FROM) / LINE_SPAN) * 100))}%`;
