// A task's phase and lateness (spec docs/superpowers/specs/2026-11-29-trang-thai-viec-design.md): the server works them
// out (GET /work-tasks/phases); the owner portal and the field app only word them, and the field app moves work on by
// the clock while offline. Pure TypeScript, no UI: each app maps `tone` to its own colours.
import { i18n, translate, type MessageDescriptor } from '@smartcattle/i18n';

/** Where the work stands. Only the server decides the phases people make (started, handed in, sent back, done). */
export type TaskPhase =
  | 'UPCOMING'
  | 'DUE'
  | 'IN_PROGRESS'
  | 'BLOCKED'
  | 'SUBMITTED'
  | 'RETURNED'
  | 'DONE'
  | 'CANCELLED';

/** OVERDUE is the only lateness that costs points (shown as "Trễ"); START_LATE is told, never charged. */
export type LateKind = 'NONE' | 'START_LATE' | 'OVERDUE';

export interface Lateness {
  kind: LateKind;
  minutes: number;
  charged: boolean;
  excused: boolean;
}

/** One task as GET /work-tasks/phases answers it; times are the farm's local date-times. */
export interface PhaseItem {
  taskId: string;
  phase: TaskPhase;
  startsAt?: string | null;
  dueAt?: string | null;
  lateness: Lateness;
}

export interface Phases {
  serverTime: string;
  items: PhaseItem[];
}

/** Semantic tone; each app maps it to its colours. */
export type Tone = 'neutral' | 'info' | 'success' | 'warning' | 'danger';

const OPEN: ReadonlySet<TaskPhase> = new Set(['UPCOMING', 'DUE', 'IN_PROGRESS', 'BLOCKED', 'RETURNED']);

const minutesBetween = (from: string, to: string) =>
  Math.max(0, Math.floor((Date.parse(to) - Date.parse(from)) / 60_000));

/**
 * The phone's clock against the server's: add it to the phone's time to read the server's. `serverTime` is the
 * answer's time, `receivedAt` when the phone got it (ms since epoch).
 */
export const clockOffset = (serverTime: string, receivedAt: number) => Date.parse(serverTime) - receivedAt;

/** The server's local date-time now, from the phone's clock and the offset (ISO, no zone, like the server's). */
export const serverNow = (offset: number, now = Date.now()) => {
  const d = new Date(now + offset);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
};

/**
 * What the server would say now, from what it said before (offline): work not started moves from upcoming to due by
 * the clock, and open work past its end turns overdue. Phases people make are kept as they were; a charge the server
 * made stands as it said.
 */
export const rollForward = (item: PhaseItem, now: string): PhaseItem => {
  let phase = item.phase;
  if ((phase === 'UPCOMING' || phase === 'DUE') && item.startsAt)
    phase = Date.parse(now) >= Date.parse(item.startsAt) ? 'DUE' : 'UPCOMING';
  let lateness = item.lateness;
  if (!lateness.charged && OPEN.has(phase)) {
    if (item.dueAt && Date.parse(now) > Date.parse(item.dueAt))
      lateness = { ...lateness, kind: 'OVERDUE', minutes: minutesBetween(item.dueAt, now) };
    else if (phase === 'DUE' && item.startsAt && Date.parse(now) > Date.parse(item.startsAt)) {
      const minutes = minutesBetween(item.startsAt, now);
      lateness = minutes >= 1 ? { ...lateness, kind: 'START_LATE', minutes } : lateness;
    }
  }
  return { ...item, phase, lateness };
};

/** Translated with values; before a language is active (tests, import time) the Vietnamese source is filled in. */
const say = (d: MessageDescriptor, values: Record<string, string | number>) =>
  i18n.locale
    ? i18n._({ ...d, values })
    : (d.message ?? '').replace(/\{(\w+)\}/g, (_, k: string) => String(values[k] ?? ''));

/** 40 → "40 phút", 90 → "1 giờ 30", 120 → "2 giờ", two days and more → "2 ngày" (as the field app has said it). */
const span = (minutes: number) => {
  if (minutes < 60) return say(/*i18n*/ { id: 'task.span.minutes', message: '{m} phút' }, { m: minutes });
  if (minutes < 24 * 60) {
    const h = Math.floor(minutes / 60);
    const m = minutes % 60;
    return m
      ? say(/*i18n*/ { id: 'task.span.hours', message: '{h} giờ {m}' }, { h, m: String(m).padStart(2, '0') })
      : say(/*i18n*/ { id: 'task.span.hoursOnly', message: '{h} giờ' }, { h });
  }
  return say(/*i18n*/ { id: 'task.span.days', message: '{d} ngày' }, { d: Math.floor(minutes / (24 * 60)) });
};

/** Labels translate when read, so `TASK_PHASE[p].label` stays a plain string in the current language. */
const toned = (label: MessageDescriptor, tone: Tone) => ({
  get label() {
    return translate(label);
  },
  tone,
});

export const TASK_PHASE: Record<TaskPhase, { label: string; tone: Tone }> = {
  UPCOMING: toned(/*i18n*/ { id: 'task.phase.upcoming', message: 'Sắp tới' }, 'neutral'),
  DUE: toned(/*i18n*/ { id: 'task.phase.due', message: 'Chưa bắt đầu' }, 'warning'),
  IN_PROGRESS: toned(/*i18n*/ { id: 'task.phase.inProgress', message: 'Đang làm' }, 'info'),
  BLOCKED: toned(/*i18n*/ { id: 'task.phase.blocked', message: 'Báo kẹt' }, 'warning'),
  SUBMITTED: toned(/*i18n*/ { id: 'task.phase.submitted', message: 'Chờ duyệt' }, 'info'),
  RETURNED: toned(/*i18n*/ { id: 'task.phase.returned', message: 'Trả lại' }, 'danger'),
  DONE: toned(/*i18n*/ { id: 'task.phase.done', message: 'Xong' }, 'success'),
  CANCELLED: toned(/*i18n*/ { id: 'task.phase.cancelled', message: 'Đã huỷ' }, 'neutral'),
};

/**
 * The lateness line: "Trễ 45'" (costs points) in danger, "Bắt đầu muộn 15'" (told only) as a warning, an excused
 * lateness plainly; nothing when on time.
 */
export const lateText = (l: Lateness): { text: string; tone: Tone } | null => {
  if (l.kind === 'OVERDUE')
    return l.excused
      ? { text: translate(/*i18n*/ { id: 'task.late.excused', message: 'Đã miễn trễ' }), tone: 'neutral' }
      : { text: say(/*i18n*/ { id: 'task.late.overdue', message: 'Trễ {span}' }, { span: span(l.minutes) }), tone: 'danger' };
  if (l.kind === 'START_LATE')
    return {
      text: say(/*i18n*/ { id: 'task.late.start', message: 'Bắt đầu muộn {span}' }, { span: span(l.minutes) }),
      tone: 'warning',
    };
  return null;
};

/** Whether the work is late in the way that costs points (the red dot). */
export const isOverdue = (l: Lateness) => l.kind === 'OVERDUE' && !l.excused;
