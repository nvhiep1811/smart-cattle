import { t as tr } from '@lingui/core/macro';
import type { Formatters } from '@smartcattle/i18n';
import type { BarnOverview } from '@/api/tenant/barns';
import type { Diagnosis, Expense, Sale } from '@/api/tenant/dashboard';
import type { FieldRequest } from '@/api/tenant/fieldRequests';
import type { CaseSummary } from '@/api/tenant/healthCases';
import type { Cattle, ProductionBatch } from '@/api/tenant/herd';
import type { StockItem } from '@/api/tenant/inventory';
import type { MemberPoints, ReviewItem } from '@/api/tenant/taskAcceptance';
import type { Entitlements } from '@/api/tenant/workers';
import type { WorkTask } from '@/api/tenant/workTasks';

// Everything the overview shows is worked out here from the farm's own records, so the page only draws.
// Dates are farm-local 'yyyy-MM-dd' strings, compared as text.

const DAY = 86_400_000;

/** 'yyyy-MM-dd' of a local date. */
export const ymd = (d: Date) =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

/** Whole days from a to b ('yyyy-MM-dd'). */
const daysBetween = (a: string, b: string) =>
  Math.round((Date.parse(`${b}T00:00:00Z`) - Date.parse(`${a}T00:00:00Z`)) / DAY);

const addDays = (date: string, n: number) =>
  new Date(Date.parse(`${date}T00:00:00Z`) + n * DAY).toISOString().slice(0, 10);

/** 'dd/MM' of a 'yyyy-MM-dd…' string, never shifted by a time zone. */
export const dm = (date: string) => `${date.slice(8, 10)}/${date.slice(5, 7)}`;

/** The name people are called by: the last two words of a Vietnamese full name. */
export const callName = (full: string) => {
  const words = full.trim().split(/\s+/);
  return words.length > 2 ? words.slice(-2).join(' ') : full.trim();
};

/** A worker's short name in a crowded line: the last word. */
const shortName = (full: string) => full.trim().split(/\s+/).pop() ?? full;

/** Millions of đồng with one decimal: −63,7. */
export const millions = (fmt: Formatters, vnd: number) => {
  const text = fmt.number(Math.abs(vnd) / 1_000_000, {
    minimumFractionDigits: 1,
    maximumFractionDigits: 1,
  });
  return vnd < 0 ? `−${text}` : text;
};

// ---------------------------------------------------------------- money of a month

export interface CashDay {
  day: number;
  date: string;
  income: number;
  spend: number;
  /** Running difference at the end of the day. */
  balance: number;
  /** What happened that day, or null when nothing was recorded. */
  what: string | null;
}

export interface Cash {
  days: CashDay[];
  daysInMonth: number;
  /** Last day drawn: today in the current month, the month's last day in a past one. */
  lastDay: number;
  /** Today's day of month when the month is the current one, else null. */
  todayDay: number | null;
}

const EXPENSE_LABEL: Record<string, () => string> = {
  FEED: () => tr`thức ăn`,
  MEDICATION: () => tr`thuốc`,
  VACCINE: () => tr`vắc-xin`,
  LABOR: () => tr`nhân công`,
  UTILITY: () => tr`điện nước`,
};

/**
 * Each day of the month (yyyy-MM) with what came in (confirmed sales by soldAt) and what went out (active expense
 * records by incurredDate), and the running difference.
 */
export const buildCash = (
  month: string,
  today: string,
  expenses: Expense[],
  sales: Sale[],
  lotOfCow: Map<string, string>,
  fmt: Formatters,
): Cash => {
  const [y, m] = month.split('-').map(Number);
  const daysInMonth = new Date(y, m, 0).getDate();
  const current = today.startsWith(month);
  const todayDay = current ? Number(today.slice(8, 10)) : null;
  const lastDay = todayDay ?? daysInMonth;
  const days: CashDay[] = [];
  let balance = 0;
  for (let day = 1; day <= lastDay; day++) {
    const date = `${month}-${String(day).padStart(2, '0')}`;
    const sold = sales.filter((s) => s.soldAt.slice(0, 10) === date);
    const spent = expenses.filter((e) => e.incurredDate === date);
    const income = sold.reduce((sum, s) => sum + s.totalAmount, 0);
    const spend = spent.reduce((sum, e) => sum + e.amount, 0);
    balance += income - spend;
    const parts: string[] = [];
    if (sold.length) {
      const cows = sold.reduce((sum, s) => sum + s.cattleCount, 0);
      const lots = [
        ...new Set(sold.flatMap((s) => (s.items ?? []).map((i) => lotOfCow.get(i.cattleId) ?? ''))),
      ].filter(Boolean);
      parts.push(lots.length ? tr`Bán ${cows} con (${lots.join(', ')})` : tr`Bán ${cows} con`);
    }
    const intake = spent.filter((e) => e.category === 'INTAKE').length;
    if (intake) parts.push(tr`Nhập ${intake} con`);
    const others = [
      ...new Set(
        spent
          .filter((e) => e.category !== 'INTAKE')
          .map((e) => EXPENSE_LABEL[e.category]?.() ?? tr`chi khác`),
      ),
    ];
    if (others.length) parts.push(tr`Chi ${others.join(', ')}`);
    const money = [
      income ? tr`thu ${fmt.money(income)}` : null,
      spend ? tr`chi ${fmt.money(spend)}` : null,
    ].filter(Boolean);
    days.push({
      day,
      date,
      income,
      spend,
      balance,
      what: parts.length ? `${parts.join(' · ')} · ${money.join(', ')}` : null,
    });
  }
  return { days, daysInMonth, lastDay, todayDay };
};

// ---------------------------------------------------------------- herd over 30 days

export interface HerdEvent {
  date: string;
  change: number;
  /** Head count after the change. */
  count: number;
  what: string;
}

export interface Herd {
  from: string;
  to: string;
  /** Head count at the start of the window. */
  start: number;
  events: HerdEvent[];
  now: number;
  intake: number;
  sold: number;
}

/**
 * The herd over the 30 days to today: every intake (entry dates) and sale (sold cows by sale day) as a step. The
 * count at the start is worked back from today's active cows, so the line always ends on the real number.
 */
export const buildHerd = (
  today: string,
  cattle: Cattle[],
  sales: Sale[],
  lotName: Map<string, string>,
): Herd => {
  const from = addDays(today, -30);
  const byDay = new Map<string, { in: Cattle[]; out: string[] }>();
  const slot = (date: string) => {
    let s = byDay.get(date);
    if (!s) byDay.set(date, (s = { in: [], out: [] }));
    return s;
  };
  for (const c of cattle) {
    if (c.entryDate && c.entryDate > from && c.entryDate <= today) slot(c.entryDate).in.push(c);
  }
  const lotOf = new Map(cattle.map((c) => [c.id, c.productionBatchId ?? ''] as const));
  for (const s of sales) {
    const date = s.soldAt.slice(0, 10);
    if (date > from && date <= today) {
      slot(date).out.push(...(s.items ?? []).map((i) => lotOf.get(i.cattleId) ?? ''));
    }
  }
  const now = cattle.filter((c) => c.status === 'ACTIVE').length;
  const intake = [...byDay.values()].reduce((n, d) => n + d.in.length, 0);
  const sold = [...byDay.values()].reduce((n, d) => n + d.out.length, 0);
  const start = now - intake + sold;
  const names = (ids: string[]) =>
    [...new Set(ids.map((id) => lotName.get(id) ?? '').filter(Boolean))].join(', ');
  let count = start;
  const events: HerdEvent[] = [];
  for (const date of [...byDay.keys()].sort()) {
    const d = byDay.get(date)!;
    if (d.in.length) {
      count += d.in.length;
      const lots = names(d.in.map((c) => c.productionBatchId ?? ''));
      events.push({
        date,
        change: d.in.length,
        count,
        what: lots ? tr`Nhập ${lots}` : tr`Nhập bò`,
      });
    }
    if (d.out.length) {
      count -= d.out.length;
      const lots = names(d.out);
      events.push({
        date,
        change: -d.out.length,
        count,
        what: lots ? tr`Bán ${lots}` : tr`Bán bò`,
      });
    }
  }
  return { from, to: today, start, events, now, intake, sold };
};

// ---------------------------------------------------------------- lots

export type Tone = 'ok' | 'watch' | 'sick';

export interface LotPin {
  at: number;
  label: string;
  upcoming: boolean;
}

export interface LotRow {
  id: string;
  name: string;
  barn: string;
  left: number;
  width: number;
  done: number;
  /** No planned end: the bar fades out. */
  open: boolean;
  cows: number;
  sub: string;
  avg: string;
  day: string;
  pins: LotPin[];
  tone: Tone;
  flag: string;
  note: string;
}

export interface Lots {
  rows: LotRow[];
  months: { label: string; at: number }[];
  todayAt: number;
  cows: number;
}

export const buildLots = (
  today: string,
  lots: ProductionBatch[],
  cattle: Cattle[],
  weighed: Map<string, { latestWeightKg: number | null }>,
  overview: BarnOverview | undefined,
  cases: CaseSummary[],
  sales: Sale[],
  fmt: Formatters,
): Lots => {
  const running = lots.filter((l) => l.status === 'ACTIVE');
  const barns = new Map((overview?.barns ?? []).map((b) => [b.id, b] as const));
  const soldOn = new Map<string, { date: string; price: number }>();
  for (const s of sales)
    for (const i of s.items ?? [])
      soldOn.set(i.cattleId, { date: s.soldAt.slice(0, 10), price: i.pricePerKg });

  const firstStart = running.reduce((m, l) => (l.startDate < m ? l.startDate : m), today);
  const lastEnd = running.reduce(
    (m, l) => (l.expectedEndDate && l.expectedEndDate > m ? l.expectedEndDate : m),
    today,
  );
  const rangeFrom = `${firstStart.slice(0, 7)}-01`;
  const endMonth = new Date(Date.parse(`${lastEnd.slice(0, 7)}-01T00:00:00Z`));
  endMonth.setUTCMonth(endMonth.getUTCMonth() + 1);
  const rangeTo = endMonth.toISOString().slice(0, 10);
  const span = Math.max(1, daysBetween(rangeFrom, rangeTo));
  const at = (date: string) =>
    Math.min(100, Math.max(0, (daysBetween(rangeFrom, date) / span) * 100));

  const months: Lots['months'] = [];
  for (
    const d = new Date(Date.parse(`${rangeFrom}T00:00:00Z`));
    d.toISOString().slice(0, 10) < rangeTo;
    d.setUTCMonth(d.getUTCMonth() + 1)
  ) {
    const month = d.getUTCMonth() + 1;
    months.push({ label: tr`TH${month}`, at: at(d.toISOString().slice(0, 10)) });
  }

  const rows = running.map((lot): LotRow => {
    const herd = cattle.filter((c) => c.productionBatchId === lot.id);
    const active = herd.filter((c) => c.status === 'ACTIVE');
    const sold = herd.filter((c) => c.status === 'SOLD');
    const barn = lot.barnId ? barns.get(lot.barnId) : undefined;
    const weights = active
      .map((c) => weighed.get(c.id)?.latestWeightKg ?? c.initialWeightKg ?? null)
      .filter((w): w is number => w != null);
    const avg = weights.length ? weights.reduce((a, b) => a + b, 0) / weights.length : null;
    const day = daysBetween(lot.startDate, today) + 1;
    const length = lot.expectedEndDate ? daysBetween(lot.startDate, lot.expectedEndDate) : null;

    const salesByDay = new Map<string, { n: number; price: number }>();
    for (const c of sold) {
      const s = soldOn.get(c.id);
      if (!s) continue;
      const d = salesByDay.get(s.date) ?? { n: 0, price: s.price };
      d.n += 1;
      salesByDay.set(s.date, d);
    }
    const intakeByDay = new Map<string, number>();
    for (const c of herd)
      if (c.entryDate) intakeByDay.set(c.entryDate, (intakeByDay.get(c.entryDate) ?? 0) + 1);

    const pins: LotPin[] = [...salesByDay].map(([date, s]) => ({
      at: at(date),
      label: tr`Bán ${s.n} con ${dm(date)}`,
      upcoming: false,
    }));
    if (lot.expectedEndDate && lot.expectedEndDate > today)
      pins.push({
        at: at(lot.expectedEndDate),
        label: tr`Xuất dự kiến ${dm(lot.expectedEndDate)}`,
        upcoming: true,
      });

    const open = cases.filter((c) => c.lotName === lot.name && c.status !== 'CLOSED');
    const sick = open.filter((c) => c.status !== 'MONITORING');
    const watch = open.filter((c) => c.status === 'MONITORING');
    const tone: Tone = sick.length ? 'sick' : watch.length ? 'watch' : 'ok';
    const flag = sick.length
      ? tr`${sick.length} nghi bệnh`
      : watch.length
        ? tr`${watch.length} theo dõi`
        : tr`Ổn định`;

    const note = [
      tr`Bắt đầu ${dm(lot.startDate)}`,
      ...[...intakeByDay].sort().map(([date, n]) => tr`nhập ${n} con ${dm(date)}`),
      ...[...salesByDay]
        .sort()
        .map(([date, s]) => tr`bán ${s.n} con ${dm(date)}, ${fmt.money(s.price)}/kg`),
      lot.expectedEndDate ? tr`xuất dự kiến ${dm(lot.expectedEndDate)}` : tr`chưa đặt ngày xuất`,
      ...sick.map((c) => tr`${c.cattleCode} nghi bệnh`),
      ...watch.map((c) => tr`${c.cattleCode} đang theo dõi`),
    ].join(' · ');

    const left = at(lot.startDate);
    return {
      id: lot.id,
      name: lot.name,
      barn: barn ? tr`${barn.name} · ${barn.occupancy}/${barn.capacity} chỗ` : tr`Chưa gán chuồng`,
      left,
      width: (lot.expectedEndDate ? at(lot.expectedEndDate) : 100) - left,
      done: Math.max(0, at(today) - left),
      open: !lot.expectedEndDate,
      cows: active.length,
      sub: sold.length
        ? tr`${sold.length} đã bán`
        : herd[0]?.entryDate
          ? tr`nhập ${dm(herd[0].entryDate)}`
          : '',
      avg: avg == null ? '—' : fmt.weight(avg),
      day: length ? tr`ngày ${day}/${length}` : tr`ngày ${day}`,
      pins,
      tone,
      flag,
      note,
    };
  });
  return {
    rows,
    months,
    todayAt: at(today),
    cows: rows.reduce((n, r) => n + r.cows, 0),
  };
};

// ---------------------------------------------------------------- work

export interface WeekDay {
  date: string;
  label: string;
  total: number;
  done: number;
  cancelled: number;
}

export interface Week {
  days: WeekDay[];
  total: number;
  done: number;
  cancelled: number;
  late: number;
}

const weekday = (date: string) => {
  const d = new Date(`${date}T00:00:00`).getDay();
  return d === 0 ? tr`CN` : tr`T${d + 1}`;
};

/** The 7 days to today: tasks given, done and cancelled each day, and the work now past its deadline. */
export const buildWeek = (today: string, tasks: WorkTask[]): Week => {
  const days: WeekDay[] = [];
  for (let i = 6; i >= 0; i--) {
    const date = addDays(today, -i);
    const of = tasks.filter((t) => t.scheduledAt.slice(0, 10) === date);
    days.push({
      date,
      label: `${weekday(date)} ${date.slice(8, 10)}`,
      total: of.filter((t) => t.status !== 'CANCELLED').length,
      done: of.filter((t) => t.status === 'COMPLETED').length,
      cancelled: of.filter((t) => t.status === 'CANCELLED').length,
    });
  }
  return {
    days,
    total: days.reduce((n, d) => n + d.total, 0),
    done: days.reduce((n, d) => n + d.done, 0),
    cancelled: days.reduce((n, d) => n + d.cancelled, 0),
    late: tasks.filter(
      (t) => t.deadlineOverdue && t.status !== 'COMPLETED' && t.status !== 'CANCELLED',
    ).length,
  };
};

/** The workers furthest below zero this month, lowest first. */
export const lowPoints = (points: MemberPoints[]) =>
  points
    .filter((p) => p.total < 0)
    .sort((a, b) => a.total - b.total)
    .slice(0, 2)
    .map((p) => ({ name: shortName(p.name), total: p.total }));

export type AgendaState = 'late' | 'doing' | 'done' | 'next';

export interface AgendaRow {
  key: string;
  at: string;
  what: string;
  state: AgendaState;
}

/** Today's work grouped by start time and title, with who does it; open work first, in time order. */
export const buildAgenda = (tasks: WorkTask[], names: Map<string, string>): AgendaRow[] => {
  const groups = new Map<string, WorkTask[]>();
  for (const t of tasks) {
    if (t.status === 'CANCELLED') continue;
    const at = (t.plannedStartsAt ?? t.scheduledAt).slice(11, 16);
    const key = `${at}|${t.title}`;
    groups.set(key, [...(groups.get(key) ?? []), t]);
  }
  const rows = [...groups].map(([key, of]): AgendaRow => {
    const [at, title] = key.split('|');
    const who = [
      ...new Set(
        of.map((t) => shortName(names.get(t.assignedMembershipId ?? '') ?? '')).filter(Boolean),
      ),
    ];
    const state: AgendaState = of.every((t) => t.status === 'COMPLETED')
      ? 'done'
      : of.some((t) => t.status === 'IN_PROGRESS')
        ? 'doing'
        : of.some((t) => t.deadlineOverdue && t.status !== 'COMPLETED')
          ? 'late'
          : 'next';
    return { key, at, what: who.length ? `${title} · ${who.join(', ')}` : title, state };
  });
  const order = (r: AgendaRow) => (r.state === 'done' ? 1 : 0);
  return rows.sort((a, b) => order(a) - order(b) || a.at.localeCompare(b.at));
};

// ---------------------------------------------------------------- what needs the owner

export type NeedKind = 'review' | 'case' | 'request' | 'quota' | 'stock';

export interface Need {
  kind: NeedKind;
  title: string;
  detail: string;
  count: number;
  to: string;
}

const STATUS_WORD: Record<string, () => string> = {
  SUSPECTED: () => tr`nghi`,
  MONITORING: () => tr`theo dõi`,
  TREATING: () => tr`điều trị`,
  REVIEW: () => tr`chờ đánh giá`,
};

/** "Cập nhật thông số · QA-04" ×3 → "Cập nhật thông số QA-04, QA-02, TB-03". */
const groupTitles = (titles: string[]) => {
  const groups = new Map<string, string[]>();
  for (const title of titles) {
    const cut = title.lastIndexOf(' · ');
    const head = cut < 0 ? title : title.slice(0, cut);
    const tail = cut < 0 ? '' : title.slice(cut + 3);
    groups.set(head, [...(groups.get(head) ?? []), tail].filter(Boolean));
  }
  return [...groups]
    .map(([head, tails]) => (tails.length ? `${head} ${tails.join(', ')}` : head))
    .join(' · ');
};

const requestText = (r: FieldRequest) => {
  const who = shortName(r.requesterName);
  if (r.type === 'SUPPLY')
    return tr`Xin ${r.supplyName ?? ''} ${r.supplyQuantity ?? ''} ${r.supplyUnit ?? ''} · ${who}`;
  if (r.type === 'ISOLATION') return tr`Cách ly ${r.cattle.length} con · ${who}`;
  return tr`Chuyển ${r.cattle.length} con · ${who}`;
};

export const buildNeeds = (
  today: string,
  reviews: ReviewItem[],
  cases: CaseSummary[],
  requests: FieldRequest[],
  entitlements: Entitlements | undefined,
  stock: StockItem[],
): Need[] => {
  const needs: Need[] = [];
  if (reviews.length)
    needs.push({
      kind: 'review',
      title: tr`Duyệt kết quả`,
      detail: groupTitles(reviews.map((r) => r.title)),
      count: reviews.length,
      to: '/app/approvals',
    });
  if (cases.length)
    needs.push({
      kind: 'case',
      title: tr`Ca bệnh cần quyết`,
      detail: cases
        .map((c) => `${c.cattleCode} ${STATUS_WORD[c.status]?.() ?? ''}`.trim())
        .join(' · '),
      count: cases.length,
      to: '/app/health',
    });
  const pending = requests.filter((r) => r.status === 'PENDING');
  if (pending.length)
    needs.push({
      kind: 'request',
      title: tr`Yêu cầu hiện trường`,
      detail: [...new Set(pending.map(requestText))].join(' · '),
      count: pending.length,
      to: '/app/approvals',
    });
  const over = (entitlements?.aiUsage?.meters ?? []).filter(
    (m) => m.limit != null && m.used >= m.limit,
  );
  if (over.length) {
    const end = entitlements?.aiUsage?.period.end;
    const meters = over
      .map((m) => `${m.meter === 'AGENT' ? tr`Trợ lý` : tr`Quét`} ${m.used}/${m.limit}`)
      .join(' · ');
    needs.push({
      kind: 'quota',
      title: tr`Hạn mức AI đã hết`,
      detail: end ? tr`${meters} · mới ${dm(end)}` : meters,
      count: over.length,
      to: '/app/billing',
    });
  }
  const soon = stock.filter((s) => s.runsOutOn && daysBetween(today, s.runsOutOn) <= 7);
  if (soon.length)
    needs.push({
      kind: 'stock',
      title: tr`Kho sắp hết`,
      detail: soon
        .map((s) =>
          s.toBuy
            ? tr`${s.name} hết ${dm(s.runsOutOn!)} · cần mua ${s.toBuy} ${s.unit}`
            : tr`${s.name} hết ${dm(s.runsOutOn!)}`,
        )
        .join(' · '),
      count: soon.length,
      to: '/app/inventory',
    });
  return needs;
};

/** Days until the first tracked item runs out, or null when nothing in stock has a run-out date. */
export const stockDays = (today: string, stock: StockItem[]) => {
  const dates = stock
    .map((s) => s.runsOutOn)
    .filter((d): d is string => !!d)
    .sort();
  return dates.length ? Math.max(0, daysBetween(today, dates[0])) : null;
};

// ---------------------------------------------------------------- health

export interface Health {
  scans: number;
  healthy: number;
  lsd: number;
  open: number;
  closed: number;
}

/** Skin scans and cases over the 30 days to today. */
export const buildHealth = (
  today: string,
  scans: Diagnosis[],
  open: CaseSummary[],
  closed: CaseSummary[],
): Health => {
  const from = addDays(today, -30);
  const recent = scans.filter((s) => s.analyzedAt.slice(0, 10) > from);
  return {
    scans: recent.length,
    healthy: recent.filter((s) => s.result.isHealthy).length,
    lsd: recent.filter((s) => !s.result.isHealthy).length,
    open: open.length,
    closed: closed.filter((c) => c.closedAt && c.closedAt.slice(0, 10) > from).length,
  };
};
