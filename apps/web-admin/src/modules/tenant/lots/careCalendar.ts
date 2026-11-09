import { t } from '@lingui/core/macro';
import type { CarePhase, CareProtocol, CareTask, CareTaskKind } from '@/api/tenant/careTemplates';

/** A task in the editor, with a local key so rows can be edited before saving. */
export interface DraftTask extends CareTask {
  key: string;
}

export interface Draft {
  id?: string;
  name: string;
  lengthDays: number;
  phases: CarePhase[];
  tasks: DraftTask[];
  /** LOT (a lot method) unless it is a treatment protocol for one cow. */
  scope?: 'LOT' | 'CATTLE';
  protocol?: CareProtocol | null;
}

export const MAX_DAYS = 366;

let seq = 0;
export const newKey = () => `t${Date.now().toString(36)}${(seq++).toString(36)}`;

/** Each kind's label, default task name and colour (the legend of the calendar). */
export const KIND: Record<CareTaskKind, { label: string; title: string; color: string }> = {
  FEED: {
    get label() {
      return t`Cho ăn`;
    },
    get title() {
      return t`Cho ăn`;
    },
    color: '#7c3aed',
  },
  WATER: {
    get label() {
      return t`Cho uống`;
    },
    get title() {
      return t`Kiểm tra máng uống`;
    },
    color: '#0284c7',
  },
  CARE: {
    get label() {
      return t`Chăm sóc`;
    },
    get title() {
      return t`Đo nhiệt độ`;
    },
    color: '#db2777',
  },
  VACCINE: {
    get label() {
      return t`Tiêm`;
    },
    get title() {
      return t`Tiêm phòng`;
    },
    color: '#2563eb',
  },
  WEIGH: {
    get label() {
      return t`Cân`;
    },
    get title() {
      return t`Cân bò`;
    },
    color: '#0f766e',
  },
  CLEAN: {
    get label() {
      return t`Dọn chuồng`;
    },
    get title() {
      return t`Dọn chuồng`;
    },
    color: '#64748b',
  },
};

export const KIND_ORDER: CareTaskKind[] = ['FEED', 'WATER', 'CARE', 'VACCINE', 'WEIGH', 'CLEAN'];

/**
 * The shared task types (GET /task-types) a lot's daily plan uses, in the order the form lists them; one-off work
 * (lifecycle, stock, site) is handed out from "Giao việc" instead.
 */
export const PLAN_TYPES = [
  'feed',
  'water',
  'clean',
  'groom',
  'temp',
  'weigh',
  'skin',
  'headcount',
  'vacc',
  'deworm',
  'exam',
  'treat',
] as const;

/** Each plan type's calendar kind (its colour and filter) and the name a new task takes. */
/** What a treatment protocol may hold: veterinary and measuring work on one cow, no feeding. */
export const PROTOCOL_TYPES = [
  'treat',
  'temp',
  'exam',
  'skin',
  'vacc',
  'deworm',
  'weigh',
  'groom',
  'clean',
] as const;

export const PLAN_TYPE: Record<string, { kind: CareTaskKind; title: string }> = {
  feed: {
    kind: 'FEED',
    get title() {
      return t`Cho ăn`;
    },
  },
  water: {
    kind: 'WATER',
    get title() {
      return t`Kiểm tra máng uống`;
    },
  },
  clean: {
    kind: 'CLEAN',
    get title() {
      return t`Dọn chuồng`;
    },
  },
  groom: {
    kind: 'CARE',
    get title() {
      return t`Tắm, chải bò`;
    },
  },
  temp: {
    kind: 'CARE',
    get title() {
      return t`Đo nhiệt độ`;
    },
  },
  weigh: {
    kind: 'WEIGH',
    get title() {
      return t`Cân bò`;
    },
  },
  skin: {
    kind: 'CARE',
    get title() {
      return t`Quét da AI`;
    },
  },
  headcount: {
    kind: 'CARE',
    get title() {
      return t`Kiểm đếm đàn`;
    },
  },
  vacc: {
    kind: 'VACCINE',
    get title() {
      return t`Tiêm phòng`;
    },
  },
  deworm: {
    kind: 'CARE',
    get title() {
      return t`Tẩy giun`;
    },
  },
  exam: {
    kind: 'CARE',
    get title() {
      return t`Khám bệnh`;
    },
  },
  treat: {
    kind: 'CARE',
    get title() {
      return t`Điều trị`;
    },
  },
};

// Same reading as the server (TaskTaxonomy.ofPlanTask) for tasks saved before they named a type.
const BY_NAME: [RegExp, string][] = [
  [/tẩy giun|ký sinh/, 'deworm'],
  [/nhiệt/, 'temp'],
  [/tiêm|vắc|vac|lmlm|tụ huyết/, 'vacc'],
  [/quét da/, 'skin'],
  [/cân/, 'weigh'],
  [/khám/, 'exam'],
  [/điều trị|thuốc/, 'treat'],
  [/tắm|chải|móng/, 'groom'],
  [/khử trùng|sát trùng/, 'sanit'],
  [/dọn|vệ sinh chuồng/, 'clean'],
  [/máng uống|nước/, 'water'],
  [/cho ăn|cám|khẩu phần|rơm|cỏ/, 'feed'],
  [/đếm/, 'headcount'],
];
const BY_KIND: Record<CareTaskKind, string> = {
  FEED: 'feed',
  WATER: 'water',
  CARE: 'groom',
  VACCINE: 'vacc',
  WEIGH: 'weigh',
  CLEAN: 'clean',
};

/** A plan task's type: the one it names, else read from its title, else its kind's. */
export const planTypeOf = (t: Pick<CareTask, 'type' | 'title' | 'kind'>) => {
  if (t.type) return t.type;
  const name = t.title.toLowerCase();
  return BY_NAME.find(([re]) => re.test(name))?.[1] ?? BY_KIND[t.kind];
};

/** The colours a phase can take; a phase without its own takes the one at its place. */
export const PHASE_COLORS = [
  '#2f7d76',
  '#a8741a',
  '#b4532a',
  '#4b5d8a',
  '#7b4b94',
  '#6b7a2e',
  '#0e7490',
  '#9f1239',
];

export const phaseColor = (phase: CarePhase, index: number) =>
  phase.color ?? PHASE_COLORS[index % PHASE_COLORS.length];

/** "06:00:00" → "06:00". */
export const hhmm = (time: string) => time.slice(0, 5);

/** "06:00" → "6h", "15:30" → "15h30", for the compact calendar cells. */
export const shortTime = (time: string) => {
  const [h, m] = hhmm(time).split(':');
  return m === '00' ? `${Number(h)}h` : `${Number(h)}h${m}`;
};

// Leading verbs dropped in the cells so names fit: "Kiểm tra máng uống" → "Máng uống", "Đo nhiệt độ" → "Nhiệt độ".
const VERBS = /^(kiểm tra|theo dõi|đo|cho bò|vệ sinh)\s+/i;

/** A task's name as a calendar cell shows it: the part before " · ", without a leading verb. */
export const cellName = (title: string) => {
  const name = title.split(' · ')[0].replace(VERBS, '');
  return name.charAt(0).toUpperCase() + name.slice(1);
};

/** A single-day task is a milestone (mốc); one spanning days is a daily routine (việc hằng ngày). */
export const isMilestone = (t: CareTask) => t.fromDay === t.toDay;

export const onDay = (t: CareTask, day: number) => t.fromDay <= day && day <= t.toDay;

const byTime = (a: CareTask, b: CareTask) => hhmm(a.time).localeCompare(hhmm(b.time));

export const milestonesOn = <T extends CareTask>(tasks: T[], day: number) =>
  tasks.filter((t) => isMilestone(t) && onDay(t, day)).sort(byTime);

export const routineOn = <T extends CareTask>(tasks: T[], day: number) =>
  tasks.filter((t) => !isMilestone(t) && onDay(t, day)).sort(byTime);

export interface CellLine {
  title: string;
  kind: CareTaskKind;
  /** "6·16h" for up to two times a day, "×3" beyond. */
  times: string;
}

/** A day's routine for its calendar cell: one line per task name, its times folded together. */
export const cellLines = (tasks: CareTask[], day: number): CellLine[] => {
  const groups = new Map<string, CareTask[]>();
  for (const t of routineOn(tasks, day)) {
    const label = cellName(t.title);
    groups.set(label, [...(groups.get(label) ?? []), t]);
  }
  return [...groups].map(([title, list]) => ({
    title,
    kind: list[0].kind,
    times:
      list.length > 2
        ? t`×${list.length}`
        : `${list.map((t) => Number(hhmm(t.time).slice(0, 2))).join('·')}h`,
  }));
};

export const phaseOf = (phases: CarePhase[], day: number) =>
  phases.find((p) => p.fromDay <= day && day <= p.toDay);

/** Task occurrences and milestones over the whole length, for the summary ("220 việc · 6 mốc"). */
export const totals = (draft: { tasks: readonly CareTask[]; lengthDays: number }) => {
  let work = 0;
  let marks = 0;
  for (const t of draft.tasks) {
    const days = Math.max(0, Math.min(t.toDay, draft.lengthDays) - t.fromDay + 1);
    work += days;
    if (isMilestone(t)) marks += 1;
  }
  return { work, marks };
};

/** Splits picked days into runs of consecutive days, so one task covers each run. */
export const runs = (days: number[]) => {
  const sorted = [...new Set(days)].sort((a, b) => a - b);
  const out: [number, number][] = [];
  for (const d of sorted) {
    const last = out[out.length - 1];
    if (last && d === last[1] + 1) last[1] = d;
    else out.push([d, d]);
  }
  return out;
};

/**
 * Changes the length: tasks and phases are clipped to the new last day (those starting after it go away); the
 * last phase and the daily tasks that ran to the old end grow to the new one. A milestone stays on its day.
 */
export const resize = (draft: Draft, length: number): Draft => {
  const days = Math.max(1, Math.min(MAX_DAYS, length));
  const last = draft.phases[draft.phases.length - 1];
  return {
    ...draft,
    lengthDays: days,
    phases: draft.phases
      .filter((p) => p.fromDay <= days)
      .map((p) => ({
        ...p,
        toDay: p === last && p.toDay === draft.lengthDays ? days : Math.min(p.toDay, days),
      })),
    tasks: draft.tasks
      .filter((t) => t.fromDay <= days)
      .map((t) => ({
        ...t,
        toDay: !isMilestone(t) && t.toDay === draft.lengthDays ? days : Math.min(t.toDay, days),
      })),
  };
};

/** A phase row in the editor: its end day and what it carries; it starts the day after the previous one ends. */
export type PhaseRow = Pick<CarePhase, 'name' | 'toDay' | 'color' | 'note'>;

/** Phases from ordered rows: each starts the day after the previous one ends, the last runs to the end. */
export const chainPhases = (rows: PhaseRow[], length: number): CarePhase[] => {
  const out: CarePhase[] = [];
  let from = 1;
  for (const [i, r] of rows.entries()) {
    if (from > length) break;
    const to = i === rows.length - 1 ? length : Math.max(from, Math.min(r.toDay, length));
    out.push({
      name: r.name.trim() || t`Giai đoạn ${i + 1}`,
      fromDay: from,
      toDay: to,
      color: r.color ?? null,
      note: r.note?.trim() || null,
    });
    from = to + 1;
  }
  return out;
};

export const toInput = (d: Draft) => ({
  scope: d.scope ?? 'LOT',
  protocol: d.protocol ?? null,
  name: d.name.trim(),
  lengthDays: d.lengthDays,
  phases: d.phases,
  tasks: d.tasks.map((t) => ({
    kind: t.kind,
    title: t.title,
    time: hhmm(t.time),
    durationMinutes: t.durationMinutes,
    fromDay: t.fromDay,
    toDay: t.toDay,
    quantity: t.quantity ?? null,
    unit: t.unit ?? null,
    type: t.type ?? null,
    reviewLevel: t.reviewLevel ?? null,
    evidence: t.evidence ?? null,
    feedTypeId: t.feedTypeId ?? null,
    medicationId: t.medicationId ?? null,
  })),
});
