import { TASK_PHASE, isOverdue, lateText, type PhaseItem } from '@smartcattle/task-core';
import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  CalendarDays,
  Check,
  ChevronLeft,
  ChevronRight,
  CircleCheck,
  Clock3,
  Columns3,
  History,
  Layers,
  ListChecks,
  Plus,
  Settings,
  ShieldAlert,
  Sparkles,
  Stethoscope,
  UserRound,
} from 'lucide-react';
import { ApiError } from '@/api/http';
import type { TaskCatalog } from '@/api/tenant/taskAcceptance';
import type { WorkTask } from '@/api/tenant/workTasks';
import { ActionMenu } from '@/components/ui/ActionMenu';
import { Button } from '@/components/ui/Button';
import {
  brandHeaderClass,
  glassBackdropClass,
  glassIconButtonClass,
  panelClass,
} from '@/components/ui/classes';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GlassToolbar, glassRoundClass } from '@/components/ui/GlassToolbar';
import { QueryState } from '@/components/ui/QueryState';
import { useBarnHerd } from '@/hooks/queries/tenant/useBarns';
import { useAssignTreatmentTask, useTreatmentWork } from '@/hooks/queries/tenant/useHealthCases';
import {
  useAssignCatchUps,
  useAssignPlanItem,
  useCarryOver,
  useCatchUps,
  useHandOutPlans,
  usePlanDay,
  useTaskSpecs,
  useTaskTypes,
  useWorkLinks,
  useTaskPhases,
} from '@/hooks/queries/tenant/useTaskPlan';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { TONE_TEXT } from '../phaseLook';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useReviewStates } from '@/hooks/queries/tenant/useTaskReviews';
import { lotPalette } from '@/modules/tenant/barns/barnLabels';
import { DAY_PLAN_TYPES } from '@/modules/tenant/lots/careCalendar';
import { dayMonth, lotCode } from '@/modules/tenant/lots/lotLabels';
import { LotSwitcher, OtherWorkInbox, type LotTab } from '../components/BandMenus';
import { BlockedLine, CarryRow } from '../components/CarryRow';
import { OffPlanRow } from '../components/OffPlanRow';
import { DayPlanSheet } from '../components/DayPlanSheet';
import { NewTaskSheet } from '../components/NewTaskSheet';
import { SaleTicketSheet } from '../components/SaleTicketSheet';
import { SaleMark } from '@/modules/tenant/lots/components/SaleMark';
import { PeopleBoard } from '../components/PeopleBoard';
import { PersonPicker } from '../components/PersonPicker';
import { PersonMark, TeamFreePanel } from '../components/TeamFreePanel';
import { ReviewJump, WorkActions } from '../components/WorkActions';
import { PERSON_COL, RIGHT_COLS, STATUS_COL, peopleOf, type Person } from '../dayModel';
import {
  TREATMENT_TAB,
  TREATMENT_TONE,
  catchUpRows,
  rowKey,
  treatmentRow,
  type DayRow,
} from '../treatmentRows';

/** The tab of work that needs the owner: left from the days before, or reported as not doable (Cần xử lý). */
const CARRY_TAB = 'carry';
import {
  EVIDENCE_ICON,
  EVIDENCE_LABEL,
  REVIEW_LABEL,
  TYPE_ICON,
  minutesOf,
  typeLook,
} from '../taskLabels';

// Design: "SmartCattle Cổng trang trại" · Giao việc › Theo lịch lô (TasksPlan), built like the other boards: a glass
// toolbar (find, filter, day, hand-out commands), one lot's work of the day on a green band (the day's progress ring,
// the lot switcher, the other work of the day as an inbox), each task handed out to a person picked with their free
// time, and "Đội còn trống" on the right.

const pad = (n: number) => String(n).padStart(2, '0');
const isoOf = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const shift = (date: string, days: number) => {
  const d = new Date(`${date}T00:00:00`);
  d.setDate(d.getDate() + days);
  return isoOf(d);
};
const weekday = (day: number) => [t`CN`, t`T2`, t`T3`, t`T4`, t`T5`, t`T6`, t`T7`][day];

type Show = 'all' | 'open' | 'handed' | 'done';

const STATUS: Record<string, { label: string; tone: string }> = {
  PLANNED: {
    get label() {
      return t`Đã giao`;
    },
    tone: 'text-ink-muted',
  },
  IN_PROGRESS: {
    get label() {
      return t`Đang làm`;
    },
    tone: 'text-[#0369a1] dark:text-[#7dd3fc]',
  },
  COMPLETED: { label: 'Xong', tone: 'text-brand-ink' },
  // The owner's review of handed-in work (Duyệt kết quả).
  SUBMITTED: {
    get label() {
      return t`Chờ duyệt`;
    },
    tone: 'text-[#6d28d9] dark:text-[#c4b5fd]',
  },
  RETURNED: {
    get label() {
      return t`Làm lại`;
    },
    tone: 'text-[#c2410c] dark:text-[#fdba74]',
  },
};

/** The day's progress on the band: a white ring of how many plan tasks have a person. */
const Ring: React.FC<{ handed: number; total: number }> = ({ handed, total }) => {
  const { t } = useLingui();
  const pct = total ? (handed / total) * 100 : 0;
  return (
    <span
      role="img"
      aria-label={t`Đã giao ${handed} trên ${total} việc theo lịch`}
      title={t`Việc theo lịch lô và phác đồ đã có người`}
      className="inline-flex h-[52px] w-[52px] shrink-0 items-center justify-center rounded-full"
      style={{ background: `conic-gradient(#fff ${pct}%, rgba(255,255,255,.22) 0)` }}
    >
      <span className="inline-flex h-[42px] w-[42px] items-center justify-center rounded-full bg-brand text-[12px] font-extrabold tabular-nums dark:bg-[#00875a]">
        {handed}/{total}
      </span>
    </span>
  );
};

/**
 * One plan task: time (a dot when late), type tile, title with lot amount and evidence, then who, or "Giao". A treated
 * cow's task names the cow (its case opens from the title), the protocol's day, the dose and its barn.
 */
const ItemRow: React.FC<{
  item: DayRow;
  catalog: TaskCatalog | undefined;
  people: Person[];
  owner: boolean;
  nowMin: number | null;
  primary: boolean;
  busy: boolean;
  error: string | undefined;
  onAssign: (membershipId: string) => void;
  /** Handed in and waiting for the owner, or sent back. */
  review?: 'SUBMITTED' | 'RETURNED';
  /** The assignee said it cannot be done ("Không làm được"). */
  blocked?: { reason: string; note?: string | null } | null;
  /** The owner's ⋯ on handed-out work. */
  actions?: React.ReactNode;
  /** The server's phase and lateness of its task (one meaning everywhere); absent while loading or unassigned. */
  phase?: PhaseItem;
}> = ({
  item,
  catalog,
  people,
  owner,
  nowMin,
  primary,
  busy,
  error,
  onAssign,
  review,
  blocked,
  actions,
  phase,
}) => {
  const { t } = useLingui();
  const look = typeLook(catalog, item.taskType);
  const handIn = item.evidence
    .map((e) => (e.optional ? t`${{ label: e.label }} (tuỳ chọn)` : e.label))
    .join(', ');
  const reviewLevel = REVIEW_LABEL[item.reviewLevel];
  const Icon = TYPE_ICON[item.taskType] ?? TYPE_ICON.other;
  const who = people.find((p) => p.id === item.assignedMembershipId);
  // A lot's two keepers share the task: either does it, once.
  const helpers = (item.helperMembershipIds ?? []).flatMap((id) => {
    const p = people.find((x) => x.id === id);
    return p ? [p] : [];
  });
  const from = minutesOf(item.time);
  const to = from + item.durationMinutes;
  const done = item.status === 'COMPLETED';
  // Before the server answers (or for an item nobody has yet): the old reading, kept to compare while it runs side by side.
  const guessed = review ? STATUS[review] : item.status ? STATUS[item.status] : undefined;
  const guessedLate =
    nowMin != null &&
    !done &&
    review !== 'SUBMITTED' &&
    (item.workTaskId ? to < nowMin : from < nowMin);
  const status = phase
    ? { label: TASK_PHASE[phase.phase].label, tone: TONE_TEXT[TASK_PHASE[phase.phase].tone] }
    : guessed;
  const late = phase ? isOverdue(phase.lateness) : guessedLate;
  const lateLine = phase ? lateText(phase.lateness) : null;
  if (import.meta.env.DEV && phase && guessedLate !== late)
    console.info('[phase-shadow]', item.title, { guessedLate, server: phase.lateness });
  const dose =
    item.quantity != null
      ? `${item.itemName ? `${item.itemName} ` : ''}${item.quantity.toLocaleString('vi-VN')} ${item.unit ?? ''}`
      : '';
  const sick = item.case;
  const missed = item.catchUp?.[0]?.missedOn;
  const held = item.heldCodes ?? [];
  const detail = sick
    ? [t`Ngày ${{ day: sick.day }}/${{ lengthDays: sick.lengthDays }}`, dose, item.lotName]
        .filter(Boolean)
        .join(' · ')
    : item.catchUp
      ? [item.lotName, dose, missed ? t`nhỡ ngày ${{ missedDate: dayMonth(missed) }}` : null]
          .filter(Boolean)
          .join(' · ')
      : `${look.name} · ${dose ? t`${dose} × ${{ heads: item.heads }} con` : t`${{ heads: item.heads }} con`} · ${t`${{ minutes: item.durationMinutes }} phút`}${
          held.length ? t` · hoãn ${{ heldNames: held.join(', ') }}` : ''
        }`;
  return (
    <div className={`flex min-h-[66px] items-center gap-4 px-5 py-2.5 ${done ? 'opacity-55' : ''}`}>
      <span className="flex w-14 shrink-0 items-center gap-1 text-[16px] font-semibold text-ink tabular-nums">
        {item.time.slice(0, 5)}
        {late && (
          <span
            title={t`Trễ giờ`}
            aria-label={t`Trễ giờ`}
            className="h-1.5 w-1.5 rounded-full bg-[#d70015] dark:bg-[#ff6961]"
          />
        )}
      </span>
      <span
        aria-hidden
        style={{
          color: look.color,
          background: `color-mix(in srgb, ${look.color} 12%, var(--color-surface))`,
        }}
        className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px]"
      >
        <Icon className="h-[18px] w-[18px]" />
      </span>
      <span className="flex min-w-0 flex-1 flex-col">
        {sick ? (
          <span className="flex min-w-0 items-center gap-1.5">
            <Link
              to={`/app/health?id=${sick.caseId}`}
              title={t`Mở ca trong Sổ bệnh · ${{ planName: sick.planName ?? t`phác đồ` }}`}
              className="truncate text-[15.5px] font-semibold text-ink no-underline hover:underline"
            >
              {item.title}
            </Link>
            {sick.contagious && (
              <ShieldAlert
                className="h-4 w-4 shrink-0 text-[#d70015] dark:text-[#ff6961]"
                aria-label={t`Bệnh lây`}
              />
            )}
          </span>
        ) : (
          <span className="truncate text-[15.5px] font-semibold text-ink">{item.title}</span>
        )}
        <span className="flex min-w-0 items-center gap-2 text-[12.5px] text-ink-muted">
          <span className="truncate">{detail}</span>
          {lateLine && (
            <span className={`shrink-0 font-semibold ${TONE_TEXT[lateLine.tone]}`}>
              {lateLine.text}
            </span>
          )}
          <span
            className="flex shrink-0 items-center gap-1"
            title={t`Nộp khi xong: ${handIn} · ${reviewLevel}`}
          >
            {item.evidence.map((e, i) => {
              const E = EVIDENCE_ICON[e.kind];
              return (
                <E
                  key={i}
                  aria-label={EVIDENCE_LABEL[e.kind]}
                  className={`h-3.5 w-3.5 ${e.optional ? 'opacity-45' : ''}`}
                />
              );
            })}
          </span>
        </span>
        {blocked && !done && <BlockedLine reason={blocked.reason} note={blocked.note} />}
        {error && (
          <span className="text-[12.5px] font-semibold text-[#d70015] dark:text-[#ff6961]">
            {error}
          </span>
        )}
      </span>
      {item.workTaskId ? (
        <span className={RIGHT_COLS}>
          <span
            className={`${PERSON_COL} text-[14px] font-semibold text-ink`}
            title={helpers.length ? t`Việc chung: ai làm cũng được, nộp một lần` : undefined}
          >
            {who && (
              <>
                <span className="flex shrink-0 -space-x-2">
                  <PersonMark person={who} />
                  {helpers.map((h) => (
                    <span key={h.id} className="rounded-full ring-2 ring-surface">
                      <PersonMark person={h} />
                    </span>
                  ))}
                </span>
                <span className="truncate">{[who, ...helpers].map((p) => p.short).join(', ')}</span>
              </>
            )}
          </span>
          {review && owner ? (
            <Link
              to={`/app/approvals?id=${item.workTaskId}`}
              title={t`Mở trong Duyệt kết quả`}
              className={`${STATUS_COL} text-[13.5px] font-bold no-underline hover:underline ${status?.tone ?? ''}`}
            >
              {status?.label}
            </Link>
          ) : (
            <span
              className={`${STATUS_COL} text-[13.5px] font-bold ${
                blocked && !done
                  ? 'text-[#c2410c] dark:text-[#fdba74]'
                  : (status?.tone ?? 'text-ink-muted')
              }`}
            >
              {done && <Check className="h-4 w-4" strokeWidth={2.6} aria-hidden />}
              {blocked && !done ? t`Báo kẹt` : status?.label}
            </span>
          )}
          {actions}
        </span>
      ) : owner ? (
        <PersonPicker
          people={people}
          suggestedId={item.suggestedMembershipId}
          from={from}
          to={to}
          nowMin={nowMin}
          primary={primary}
          busy={busy}
          label={t`Giao ${{ title: item.title }} lúc ${{ time: item.time.slice(0, 5) }}`}
          onPick={onAssign}
        />
      ) : (
        <span className="text-[13px] text-ink-muted">
          <Trans>Chưa giao</Trans>
        </span>
      )}
    </div>
  );
};

const TodayTasksPage: React.FC = () => {
  const { t } = useLingui();
  const { currentFarmId, isLoading: farmLoading, role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const reviews = useReviewStates(owner);
  const today = isoOf(new Date());
  const [date, setDate] = useState(today);
  const { day, work } = usePlanDay(date);
  // Opening the day hands the lots' plans out to their keepers a week ahead (nothing twice).
  useHandOutPlans(today, owner && date === today);
  const types = useTaskTypes();
  const workers = useWorkers();
  const assign = useAssignPlanItem(date);
  const treatment = useTreatmentWork(date, owner);
  const assignTreatment = useAssignTreatmentTask();
  // Vaccine doses sick cows missed, due now (tiêm bù).
  const catchUps = useCatchUps(date, owner);
  const giveCatchUp = useAssignCatchUps(date);
  // Work of the days before still open, on today's board only.
  const carry = useCarryOver(today, owner && date === today);
  const herd = useBarnHerd();
  const [lotId, setLotId] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [show, setShow] = useState<Show>('all');
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [pending, setPending] = useState<Set<string>>(new Set());
  const [bulk, setBulk] = useState<{ done: number; of: number } | null>(null);
  // Giao việc: for a person (at a free time), as a type; a lot's care opens the lot's day sheet (DayPlanSheet).
  const [giving, setGiving] = useState<{ workerId?: string; start?: number; type?: string } | null>(
    null,
  );
  // Two ways to look at the day: by the lots' plans, or by person on one time axis ("?view=people").
  const [params, setParams] = useSearchParams();
  const byPeople = params.get('view') === 'people';
  // "Giao việc cho con này" (?cow=<id>) or "Giao cập nhật thông số cho cả lô" (?lot=<id>) opens Việc mới pre-filled.
  const forCow = owner ? params.get('cow') : null;
  const forLot = owner ? params.get('lot') : null;
  const lotCattleIds = useMemo(
    () =>
      forLot
        ? (herd.data?.cattle ?? []).filter((c) => c.productionBatchId === forLot).map((c) => c.id)
        : [],
    [forLot, herd.data],
  );
  const targetCattleIds = forCow ? [forCow] : lotCattleIds.length > 0 ? lotCattleIds : undefined;
  const setView = (people: boolean) =>
    setParams(people ? { view: 'people' } : {}, { replace: true });

  // The treated cows' tasks first (a missed dose costs more than a late chore), then the lots' plans.
  const items = useMemo<DayRow[]>(
    () => [
      ...(treatment.data ?? []).map(treatmentRow),
      ...catchUpRows(
        catchUps.data ?? [],
        types.data?.types.find((t) => t.key === 'vacc')?.evidence ?? [],
      ),
      ...(day.data?.items ?? []),
    ],
    [treatment.data, catchUps.data, types.data, day.data],
  );
  const palette = useMemo(() => lotPalette(herd.data?.lots ?? []), [herd.data]);
  const people = useMemo(
    () => peopleOf(workers.data?.items ?? [], work.data ?? []),
    [workers.data, work.data],
  );
  const nowMin = date === today ? new Date().getHours() * 60 + new Date().getMinutes() : null;
  const carried = useMemo(() => carry.data ?? [], [carry.data]);

  // Who said their handed-out work cannot be done, read from the tasks' specs.
  const workById = useMemo(() => new Map((work.data ?? []).map((t) => [t.id, t])), [work.data]);
  // One phase and one lateness a task, from the server, for every task the day shows.
  const phases = useTaskPhases(
    useMemo(
      () => [
        ...(work.data ?? []).map((w) => w.id),
        ...(day.data?.items ?? []).flatMap((i) => (i.workTaskId ? [i.workTaskId] : [])),
      ],
      [work.data, day.data],
    ),
  );
  const handedIds = useMemo(
    () => [
      ...(work.data ?? [])
        .filter((t) => t.status === 'PLANNED' || t.status === 'IN_PROGRESS')
        .map((t) => t.id),
      ...carried.map((t) => t.id),
    ],
    [work.data, carried],
  );
  const specs = useTaskSpecs(handedIds, owner);
  // Work done today: whether it was handed in and accepted, so its ⋯ opens it in Duyệt kết quả.
  const doneIds = useMemo(
    () => (work.data ?? []).filter((t) => t.status === 'COMPLETED').map((t) => t.id),
    [work.data],
  );
  const doneSpecs = useTaskSpecs(doneIds, owner);
  const reviewOf = (id: string) =>
    reviews.get(id) ??
    (doneSpecs.data ?? []).find((s) => s.workTaskId === id)?.review.state ??
    null;
  // The plan day each task was for: one from a passed day is missed, not moved.
  const planDayOf = useMemo(
    () => new Map((specs.data ?? []).map((sp) => [sp.workTaskId, sp.planDate ?? null])),
    [specs.data],
  );
  const blockedOf = useMemo(() => {
    const map = new Map<string, { reason: string; note?: string | null }>();
    for (const s of specs.data ?? [])
      if (s.review.blockedReason)
        map.set(s.workTaskId, { reason: s.review.blockedReason, note: s.review.blockedNote });
    return map;
  }, [specs.data]);
  // What needs the owner (Cần xử lý): work left from the days before, and today's own work reported as not doable
  // (a plan's task reported so stays in its lot or treatment tab, where it shows the same report).
  const attention = useMemo(() => {
    const plan = new Set(items.flatMap((i) => (i.workTaskId ? [i.workTaskId] : [])));
    const stuck = (work.data ?? []).filter(
      (t) =>
        !plan.has(t.id) &&
        (t.status === 'PLANNED' || t.status === 'IN_PROGRESS') &&
        blockedOf.has(t.id) &&
        !carried.some((c) => c.id === t.id),
    );
    return date === today ? [...carried, ...stuck] : [];
  }, [carried, work.data, items, blockedOf, date, today]);
  const blockedIds = useMemo(() => new Set(blockedOf.keys()), [blockedOf]);
  const excused = useMemo(
    () =>
      new Set((specs.data ?? []).flatMap((s) => (s.review.lateExcuseReason ? [s.workTaskId] : []))),
    [specs.data],
  );
  // Past its time (not started by its start, not done by its end) and not excused yet: the owner may excuse it.
  const lateOf = (t: WorkTask) => {
    if (excused.has(t.id)) return false;
    const at = t.status === 'PLANNED' ? t.scheduledAt : (t.dueAt ?? t.scheduledAt);
    const day = at.slice(0, 10);
    const minute = Number(at.slice(11, 13)) * 60 + Number(at.slice(14, 16));
    return (
      day < today ||
      (day === today && minute < new Date().getHours() * 60 + new Date().getMinutes())
    );
  };
  const busyAs = (k: string) => (on: boolean) =>
    setPending((s) => {
      const n = new Set(s);
      if (on) n.add(k);
      else n.delete(k);
      return n;
    });
  const errorAs = (k: string) => (message: string) => setErrors((e) => ({ ...e, [k]: message }));

  const planTasks = useMemo(
    () => new Set(items.flatMap((i) => (i.workTaskId ? [i.workTaskId] : []))),
    [items],
  );
  const other = useMemo(
    () =>
      (work.data ?? [])
        .filter((t) => !planTasks.has(t.id) && t.status !== 'CANCELLED')
        .sort((a, b) => a.scheduledAt.localeCompare(b.scheduledAt)),
    [work.data, planTasks],
  );
  // Where the work off the plans belongs: a cow's ticket of a run is inside that run (not listed), work of a lot goes
  // among that lot's day at its time, and only work of no lot stays in the inbox.
  const links = useWorkLinks(useMemo(() => other.map((t) => t.id), [other]));
  const linkOf = useMemo(
    () => new Map((links.data ?? []).map((l) => [l.workTaskId, l])),
    [links.data],
  );
  const { offByLot, offNoLot } = useMemo(() => {
    const byLot = new Map<string, WorkTask[]>();
    const none: WorkTask[] = [];
    for (const task of other) {
      const l = linkOf.get(task.id);
      if (l?.partOfTaskId) continue;
      if (l?.lotId) byLot.set(l.lotId, [...(byLot.get(l.lotId) ?? []), task]);
      else none.push(task);
    }
    return { offByLot: byLot, offNoLot: none };
  }, [other, linkOf]);

  // The lots of the day in time order of their first task, each with how much of it has a person.
  const lots = useMemo<LotTab[]>(() => {
    const out = new Map<string, LotTab>();
    for (const i of items) {
      const l =
        out.get(i.productionBatchId) ??
        (i.case || i.catchUp
          ? {
              id: TREATMENT_TAB,
              name: t`Bò bệnh · điều trị, tiêm bù`,
              code: t`ĐT`,
              tone: TREATMENT_TONE,
              icon: <Stethoscope className="h-4 w-4" aria-hidden />,
              handed: 0,
              total: 0,
            }
          : {
              id: i.productionBatchId,
              name: i.lotName,
              code: lotCode(i.lotName),
              tone: palette.get(i.productionBatchId)?.color[0] ?? '#b4532a',
              handed: 0,
              total: 0,
              day: i.day,
              lengthDays: i.lengthDays,
            });
      l.total += 1;
      if (i.workTaskId) l.handed += 1;
      out.set(i.productionBatchId, l);
    }
    // Work off the plan, handed out already, counts with its lot; a lot with only such work gets its own tab.
    for (const [lotKey, tasks] of offByLot) {
      const name = (herd.data?.lots ?? []).find((x) => x.id === lotKey)?.name ?? t`Lô`;
      const l = out.get(lotKey) ?? {
        id: lotKey,
        name,
        code: lotCode(name),
        tone: palette.get(lotKey)?.color[0] ?? '#b4532a',
        handed: 0,
        total: 0,
      };
      l.total += tasks.length;
      l.handed += tasks.length;
      out.set(lotKey, l);
    }
    // Work left from the days before comes first: it is already late.
    const left: LotTab[] = attention.length
      ? [
          {
            id: CARRY_TAB,
            name: t`Cần xử lý`,
            code: t`TỒN`,
            tone: '#b45309',
            icon: <History className="h-4 w-4" aria-hidden />,
            handed: 0,
            total: attention.length,
          },
        ]
      : [];
    return [...left, ...out.values()];
  }, [items, palette, attention, t, offByLot, herd.data]);
  // The lot in view: the one picked, else the first with work still to hand out.
  const current =
    lots.find((l) => l.id === lotId) ?? lots.find((l) => l.handed < l.total) ?? lots[0];
  const at = current ? lots.indexOf(current) : -1;

  const needle = query.trim().toLocaleLowerCase('vi');
  // Search and filter, the same in both views; the plan view shows the lot in view only.
  const matches = (i: DayRow) => {
    if (show === 'open' && i.workTaskId) return false;
    if (show === 'handed' && (!i.workTaskId || i.status === 'COMPLETED')) return false;
    if (show === 'done' && i.status !== 'COMPLETED') return false;
    if (!needle) return true;
    const who = people.find((p) => p.id === i.assignedMembershipId)?.name ?? '';
    return [
      i.title,
      typeLook(types.data, i.taskType).name,
      i.itemName ?? '',
      i.case ? i.lotName : '',
      who,
    ].some((s) => s.toLocaleLowerCase('vi').includes(needle));
  };
  const rows = items.filter((i) => (!current || i.productionBatchId === current.id) && matches(i));
  // The lot's work off its plan, by the same search and filter (it is always handed out).
  const offRows = (current ? (offByLot.get(current.id) ?? []) : []).filter((task) => {
    if (show === 'open') return false;
    if (show === 'handed' && task.status === 'COMPLETED') return false;
    if (show === 'done' && task.status !== 'COMPLETED') return false;
    if (!needle) return true;
    const who = people.find((p) => p.id === task.assignedMembershipId)?.name ?? '';
    return [task.title ?? '', task.description ?? '', who].some((x) =>
      x.toLocaleLowerCase('vi').includes(needle),
    );
  });
  const entries = [
    ...rows.map((row) => ({ kind: 'plan' as const, row, min: minutesOf(row.time) })),
    ...offRows.map((task) => ({
      kind: 'off' as const,
      task,
      min: minutesOf((task.plannedStartsAt ?? task.scheduledAt).slice(11, 16)),
    })),
  ].sort((a, b) => a.min - b.min);

  const open = items.filter((i) => !i.workTaskId);
  const ready = open.filter(
    (i) => i.suggestedMembershipId && people.some((p) => p.id === i.suggestedMembershipId),
  );
  const handed = items.length - open.length;
  const openRows = rows.filter((i) => !i.workTaskId);
  const nextOpen = (
    openRows.find((i) => nowMin == null || minutesOf(i.time) >= nowMin) ?? openRows[0]
  )?.slot;
  const key = rowKey;

  // A task's colour on the team lines: its plan type's, else the brand's.
  const colorOf = (t: WorkTask) => {
    const item = items.find((i) => i.workTaskId === t.id);
    return item ? typeLook(types.data, item.taskType).color : 'var(--color-brand)';
  };

  const handOut = async (i: DayRow, membershipId: string) => {
    const k = key(i);
    setPending((s) => new Set(s).add(k));
    setErrors((e) => ({ ...e, [k]: '' }));
    try {
      // A treated cow's task goes out through its case (the same as Giao in Sổ bệnh); a lot's through its plan.
      if (i.case)
        await assignTreatment.mutateAsync({
          id: i.case.caseId,
          body: { date, slot: i.slot, membershipId },
        });
      else if (i.catchUp)
        await giveCatchUp.mutateAsync({
          ids: i.catchUp.map((c) => c.id),
          membershipId,
          at: `${date}T${i.time.slice(0, 5)}:00`,
        });
      else
        await assign.mutateAsync({
          productionBatchId: i.productionBatchId,
          slot: i.slot,
          membershipId,
        });
    } catch (e) {
      const code = e instanceof ApiError ? e.code : '';
      setErrors((x) => ({
        ...x,
        [k]:
          code === 'WORK_TASK_TIME_CONFLICT'
            ? t`Người này đã có việc trùng giờ. Chọn người khác.`
            : code === 'WORK_TASK_TIME_UNVERIFIED'
              ? t`Lịch của người này chưa rõ giờ. Chọn người khác.`
              : e instanceof ApiError && e.status === 409
                ? t`Việc này vừa được giao. Đã tải lại danh sách.`
                : e instanceof ApiError && e.status === 403
                  ? t`Chỉ chủ trại được giao việc.`
                  : t`Chưa giao được. Thử lại.`,
      }));
    } finally {
      setPending((s) => {
        const n = new Set(s);
        n.delete(k);
        return n;
      });
    }
  };

  const handOutAll = async (list: DayRow[]) => {
    setBulk({ done: 0, of: list.length });
    for (const [n, i] of list.entries()) {
      await handOut(i, i.suggestedMembershipId!);
      setBulk({ done: n + 1, of: list.length });
    }
    setBulk(null);
  };

  if (!farmLoading && !currentFarmId) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<CalendarDays className="h-6 w-6" />}
          title={t`Tài khoản chưa thuộc trang trại nào`}
          description={t`Việc hôm nay theo từng trang trại.`}
        />
      </div>
    );
  }

  const d = new Date(`${date}T00:00:00`);
  const dateText =
    `${date === today ? t`Hôm nay` : date === shift(today, 1) ? t`Ngày mai` : date === shift(today, -1) ? t`Hôm qua` : ''} ${weekday(d.getDay())}, ${dayMonth(date)}`.trim();
  let lineAt = nowMin == null ? -1 : entries.findIndex((e) => e.min > nowMin);
  if (nowMin != null && lineAt < 0) lineAt = entries.length;
  const nowLabel =
    nowMin != null
      ? t`Bây giờ ${{ hours: pad(Math.floor(nowMin / 60)) }}:${{ minutes: pad(nowMin % 60) }}`
      : '';

  return (
    <section
      aria-label={t`Giao việc hôm nay`}
      className="relative isolate flex h-full min-h-0 flex-col bg-ground"
    >
      <h1 className="sr-only">
        <Trans>Giao việc hôm nay</Trans>
      </h1>
      <div
        aria-hidden
        className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
      />
      <GlassToolbar
        label={t`Công cụ giao việc`}
        query={query}
        onQuery={setQuery}
        searchLabel={t`Tìm việc, người làm`}
        hidden={false}
        stuck={false}
        onReveal={() => undefined}
        filter={
          <FilterMenu
            variant="glass"
            label={t`Lọc việc`}
            value={show}
            allKey="all"
            onChange={setShow}
            options={[
              { key: 'all', label: t`Mọi việc`, icon: Layers, count: items.length },
              { key: 'open', label: t`Chưa giao`, icon: Clock3, count: open.length },
              {
                key: 'handed',
                label: t`Đã giao, chưa xong`,
                icon: UserRound,
                count: items.filter((i) => i.workTaskId && i.status !== 'COMPLETED').length,
              },
              {
                key: 'done',
                label: t`Đã xong`,
                icon: CircleCheck,
                count: items.filter((i) => i.status === 'COMPLETED').length,
              },
            ]}
          />
        }
        actions={
          <>
            <span
              role="radiogroup"
              aria-label={t`Cách xem`}
              className="inline-flex h-10 items-center gap-0.5 rounded-[11px] bg-surface-sunken p-0.5"
            >
              {[
                { on: !byPeople, label: t`Theo lịch lô`, icon: ListChecks, go: false },
                { on: byPeople, label: t`Theo người`, icon: Columns3, go: true },
              ].map((v) => (
                <button
                  key={v.label}
                  type="button"
                  role="radio"
                  aria-checked={v.on}
                  title={v.label}
                  onClick={() => setView(v.go)}
                  className={`inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[9px] border-0 px-3 text-[13px] font-bold ${
                    v.on
                      ? 'bg-surface text-ink shadow-[0_1px_2px_rgba(0,0,0,.08),0_0_0_1px_var(--color-line)]'
                      : 'bg-transparent text-ink-muted hover:text-ink'
                  }`}
                >
                  <v.icon className="h-4 w-4" aria-hidden />
                  <span className="hidden xl:inline">{v.label}</span>
                </button>
              ))}
            </span>
            <span className="flex items-center gap-1">
              <button
                type="button"
                aria-label={t`Ngày trước`}
                onClick={() => setDate(shift(date, -1))}
                className={glassRoundClass}
              >
                <ChevronLeft className="h-4 w-4" aria-hidden />
              </button>
              <button
                type="button"
                onClick={() => setDate(today)}
                aria-label={t`Ngày đang xem`}
                title={t`Về hôm nay`}
                className={`inline-flex h-10 cursor-pointer items-center gap-2 whitespace-nowrap rounded-[10px] border-0 px-3.5 text-[13.5px] font-bold ${date === today ? 'bg-brand text-on-brand' : 'bg-surface-sunken text-ink hover:bg-line'}`}
              >
                <CalendarDays className="h-4 w-4" aria-hidden />
                {dateText}
              </button>
              <button
                type="button"
                aria-label={t`Ngày sau`}
                onClick={() => setDate(shift(date, 1))}
                className={glassRoundClass}
              >
                <ChevronRight className="h-4 w-4" aria-hidden />
              </button>
            </span>
            {owner && bulk && (
              <span
                role="status"
                className="px-1 text-[13px] font-semibold text-ink-muted tabular-nums"
              >
                {t`Đang giao ${{ completed: bulk.done }}/${{ total: bulk.of }}`}
              </span>
            )}
            {owner && (
              <ActionMenu
                label={t`Thiết lập việc hôm nay`}
                icon={Settings}
                triggerClassName={glassRoundClass}
                items={[
                  {
                    key: 'add',
                    label: t`Giao việc mới`,
                    icon: Plus,
                    onSelect: () => setGiving({}),
                    primary: true,
                  },
                  ...(ready.length > 0
                    ? [
                        {
                          key: 'bulk',
                          label: t`Giao hết theo gợi ý · ${{ readyCount: ready.length }}`,
                          icon: Sparkles,
                          disabled: !!bulk,
                          onSelect: () => void handOutAll(ready),
                        },
                      ]
                    : []),
                ]}
              />
            )}
          </>
        }
      />

      <QueryState
        isLoading={day.isLoading || work.isLoading || workers.isLoading || treatment.isLoading}
        error={day.error ?? work.error ?? workers.error ?? treatment.error}
        onRetry={() =>
          void Promise.all([day.refetch(), work.refetch(), workers.refetch(), treatment.refetch()])
        }
      >
        {byPeople ? (
          <div className="flex min-h-0 flex-1 px-4 pb-4">
            <section
              aria-label={t`Việc theo người`}
              className={`${panelClass} flex min-h-0 min-w-0 flex-1 flex-col overflow-visible! bg-surface`}
            >
              <header
                className={`relative z-30 flex min-h-20 shrink-0 items-center gap-3 rounded-t-2xl py-3 pl-4 pr-4 ${brandHeaderClass}`}
              >
                <Ring handed={handed} total={items.length} />
                <span className="flex min-w-0 flex-1 flex-col">
                  <strong className="text-[17px] font-extrabold">
                    <Trans>Việc theo người</Trans>
                  </strong>
                  <span className="truncate text-[13px] text-white/80">
                    {people.length} <Trans>người ·</Trans>{' '}
                    {open.length
                      ? t`${{ openCount: open.length }} việc theo lịch chưa có người`
                      : t`mọi việc theo lịch đã có người`}
                  </span>
                </span>
                <OtherWorkInbox
                  tasks={offNoLot}
                  people={people}
                  owner={owner}
                  blocked={blockedIds}
                  onAdd={() => setGiving({})}
                />
              </header>
              <PeopleBoard
                phases={phases.data}
                items={items.filter(matches)}
                people={people}
                catalog={types.data}
                nowMin={nowMin}
                owner={owner}
                pending={pending}
                errors={errors}
                keyOf={key}
                colorOf={colorOf}
                reviews={reviews}
                onAssign={(i, m) => void handOut(i, m)}
                onGive={(workerId, start) => setGiving({ workerId, start })}
              />
            </section>
          </div>
        ) : (
          <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 max-lg:auto-rows-max max-lg:overflow-y-auto lg:grid-cols-[minmax(0,1fr)_clamp(320px,30vw,380px)]">
            <section
              aria-label={t`Lịch lô trong ngày`}
              className={`${panelClass} flex min-h-0 min-w-0 flex-col overflow-visible! bg-surface`}
            >
              {/* Green band: the day's ring, the lot in view and its neighbours, the day's other work. */}
              <header
                className={`relative z-30 flex min-h-20 shrink-0 items-center gap-3 rounded-t-2xl py-3 pl-4 pr-4 ${brandHeaderClass}`}
              >
                <Ring handed={handed} total={items.length} />
                {current ? (
                  <>
                    <LotSwitcher lots={lots} current={current} onPick={setLotId} />
                    {owner && <SaleMark lotId={current.id} />}
                  </>
                ) : (
                  <span className="flex min-w-0 flex-1 flex-col">
                    <strong className="text-[17px] font-extrabold">
                      <Trans>Lịch lô trong ngày</Trans>
                    </strong>
                    <span className="text-[13px] text-white/80">
                      <Trans>Không lô nào có việc theo lịch</Trans>
                    </span>
                  </span>
                )}
                {lots.length > 1 && (
                  <span className="flex shrink-0 items-center gap-1">
                    <button
                      type="button"
                      aria-label={t`Lô trước`}
                      disabled={at <= 0}
                      onClick={() => setLotId(lots[at - 1].id)}
                      className={`${glassIconButtonClass} disabled:cursor-not-allowed disabled:opacity-40`}
                    >
                      <ChevronLeft className="h-4 w-4" aria-hidden />
                    </button>
                    <span className="w-11 text-center text-[14px] font-bold tabular-nums">
                      {at + 1} / {lots.length}
                    </span>
                    <button
                      type="button"
                      aria-label={t`Lô sau`}
                      disabled={at >= lots.length - 1}
                      onClick={() => setLotId(lots[at + 1].id)}
                      className={`${glassIconButtonClass} disabled:cursor-not-allowed disabled:opacity-40`}
                    >
                      <ChevronRight className="h-4 w-4" aria-hidden />
                    </button>
                  </span>
                )}
                <OtherWorkInbox
                  tasks={offNoLot}
                  people={people}
                  owner={owner}
                  blocked={blockedIds}
                  onAdd={() => setGiving({})}
                />
              </header>

              <div className="min-h-0 flex-1 overflow-y-auto">
                {current?.id === CARRY_TAB ? (
                  <div className="divide-y divide-line">
                    {attention.map((t) => (
                      <CarryRow
                        key={t.id}
                        task={t}
                        person={people.find((p) => p.id === t.assignedMembershipId)}
                        review={reviews.get(t.id)}
                        blocked={blockedOf.get(t.id) ?? null}
                        error={errors[`carry:${t.id}`] || undefined}
                        actions={
                          <WorkActions
                            task={t}
                            people={people}
                            nowMin={nowMin}
                            fromPlan={!!planDayOf.get(t.id)}
                            late={lateOf(t)}
                            missedOn={(() => {
                              const d = planDayOf.get(t.id);
                              return d ? `${d.slice(8, 10)}/${d.slice(5, 7)}` : null;
                            })()}
                            onBusy={busyAs(`carry:${t.id}`)}
                            onError={errorAs(`carry:${t.id}`)}
                          />
                        }
                      />
                    ))}
                  </div>
                ) : items.length === 0 && entries.length === 0 && !offByLot.size ? (
                  <div className="flex h-full items-center justify-center p-8">
                    <EmptyState
                      icon={<CalendarDays className="h-6 w-6" />}
                      title={t`Ngày này không có việc theo lịch`}
                      description={t`Việc hằng ngày của lô (Lịch chăm sóc) và của bò đang điều trị (phác đồ trong Sổ bệnh) hiện ở đây.`}
                      action={
                        owner ? (
                          <Button
                            variant="brand"
                            size="compact"
                            onClick={() => setGiving({})}
                            icon={<Plus className="h-4 w-4" aria-hidden />}
                          >
                            {t`Giao việc mới`}
                          </Button>
                        ) : undefined
                      }
                    />
                  </div>
                ) : entries.length === 0 ? (
                  <p className="m-0 px-5 py-10 text-center text-sm text-ink-muted">
                    <Trans>Không có việc nào khớp trong lô này.</Trans>
                  </p>
                ) : (
                  <div className="divide-y divide-line">
                    {entries.map((e, n) => (
                      <React.Fragment key={e.kind === 'plan' ? key(e.row) : `off:${e.task.id}`}>
                        {n === lineAt && nowMin != null && (
                          <div
                            role="separator"
                            aria-label={nowLabel}
                            className="relative h-0 border-t-[1.5px] border-[#d70015]"
                          >
                            <span className="absolute -top-2.5 left-3 rounded-full bg-[#d70015] px-2 text-[11px] font-bold leading-5 text-white">
                              {nowLabel}
                            </span>
                          </div>
                        )}
                        {e.kind === 'off' ? (
                          <OffPlanRow
                            task={e.task}
                            taskType={linkOf.get(e.task.id)?.taskType ?? null}
                            catalog={types.data}
                            person={people.find((p) => p.id === e.task.assignedMembershipId)}
                            review={reviews.get(e.task.id)}
                            blocked={blockedOf.get(e.task.id) ?? null}
                            error={errors[`off:${e.task.id}`] || undefined}
                            actions={
                              !owner ? null : e.task.status === 'COMPLETED' ||
                                reviews.get(e.task.id) === 'SUBMITTED' ? (
                                <ReviewJump task={e.task} state={reviewOf(e.task.id)} />
                              ) : (
                                <WorkActions
                                  task={e.task}
                                  people={people}
                                  nowMin={nowMin}
                                  fromPlan={false}
                                  late={lateOf(e.task)}
                                  onBusy={busyAs(`off:${e.task.id}`)}
                                  onError={errorAs(`off:${e.task.id}`)}
                                />
                              )
                            }
                          />
                        ) : (
                          <ItemRow
                            item={e.row}
                            catalog={types.data}
                            people={people}
                            owner={owner}
                            nowMin={nowMin}
                            primary={e.row.slot === nextOpen}
                            busy={pending.has(key(e.row))}
                            error={errors[key(e.row)] || undefined}
                            onAssign={(m) => void handOut(e.row, m)}
                            review={e.row.workTaskId ? reviews.get(e.row.workTaskId) : undefined}
                            phase={
                              e.row.workTaskId ? phases.data?.get(e.row.workTaskId) : undefined
                            }
                            blocked={e.row.workTaskId ? blockedOf.get(e.row.workTaskId) : null}
                            actions={(() => {
                              const t = e.row.workTaskId
                                ? workById.get(e.row.workTaskId)
                                : undefined;
                              if (!owner || !t) return null;
                              if (e.row.status === 'COMPLETED' || reviews.get(t.id) === 'SUBMITTED')
                                return <ReviewJump task={t} state={reviewOf(t.id)} />;
                              return (
                                <WorkActions
                                  task={t}
                                  people={people}
                                  nowMin={nowMin}
                                  fromPlan
                                  late={lateOf(t)}
                                  onBusy={busyAs(key(e.row))}
                                  onError={errorAs(key(e.row))}
                                />
                              );
                            })()}
                          />
                        )}
                      </React.Fragment>
                    ))}
                    {lineAt === entries.length && nowMin != null && (
                      <div
                        role="separator"
                        aria-label={nowLabel}
                        className="relative h-0 border-t-[1.5px] border-[#d70015]"
                      />
                    )}
                  </div>
                )}
              </div>
            </section>

            <TeamFreePanel
              phases={phases.data}
              people={people}
              nowMin={nowMin}
              colorOf={colorOf}
              owner={owner}
              onAdd={(p) => setGiving({ workerId: p.id })}
            />
          </div>
        )}
      </QueryState>

      {giving && !targetCattleIds && giving.type === 'sell' ? (
        // Xuất bán: a ticket of a lot's cows and its Cân & giao bò, at the buyer's time.
        <SaleTicketSheet date={date} people={people} onClose={() => setGiving(null)} />
      ) : giving && !targetCattleIds && DAY_PLAN_TYPES.has(giving.type ?? 'feed') ? (
        // Giao việc mới opens as the calendar's sheet does (Cho ăn), its date locked to this day.
        <DayPlanSheet
          date={date}
          nowMin={nowMin}
          people={people}
          workerId={giving.workerId}
          type={giving.type ?? 'feed'}
          onOther={(type) => setGiving({ ...giving, type })}
          onClose={() => setGiving(null)}
        />
      ) : (
        (giving || targetCattleIds) && (
          <NewTaskSheet
            date={date}
            nowMin={nowMin}
            people={people}
            workerId={giving?.workerId}
            start={giving?.start}
            cattleIds={targetCattleIds}
            type={giving?.type ?? (targetCattleIds ? 'readings' : undefined)}
            onLotWork={targetCattleIds ? undefined : (type) => setGiving({ ...giving, type })}
            onClose={() => {
              setGiving(null);
              if (forCow || forLot) setParams({}, { replace: true });
            }}
          />
        )
      )}
    </section>
  );
};

export default TodayTasksPage;
