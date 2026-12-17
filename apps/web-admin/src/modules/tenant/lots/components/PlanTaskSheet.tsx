import { Trans, useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { CalendarDays, Check, ChevronDown, Clock, Layers, Minus, Plus, X } from 'lucide-react';
import type { Evidence, EvidenceKind } from '@/api/tenant/taskAcceptance';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { menuItemClass, menuPanelClass } from '@/components/ui/classes';
import { Select } from '@/components/ui/Select';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { useInventory } from '@/hooks/queries/tenant/useInventory';
import { useMedicationDays } from '@/hooks/queries/tenant/useMedications';
import { useTaskTypes } from '@/hooks/queries/tenant/useTaskPlan';
import {
  EVIDENCE_ICON,
  EVIDENCE_LABEL,
  TYPE_ICON,
  typeLook,
} from '@/modules/tenant/tasks/taskLabels';
import {
  DAY_PLAN_TYPES,
  PLAN_TYPE,
  PLAN_TYPES,
  hhmm,
  newKey,
  planTypeOf,
  stepOf,
  type DraftTask,
} from '../careCalendar';
import { addDays, dayMonth } from '../lotLabels';
import { SaleMenuItem } from '@/modules/tenant/tasks/components/SaleMenuItem';
import { useDialogDraft } from '@/hooks/useDialogDraft';

/** Types dosed from a medicine of the stock book, a dose a head. */
const MEDICINE_TYPES = new Set(['vacc', 'deworm']);
const STEP_KINDS: EvidenceKind[] = ['cam', 'num', 'doc', 'ok'];
const MINUTES = [15, 30, 45, 60, 90, 120];

/** A control of the sheet (text, select, stepper): its height, ring and focus. */
export const sheetField =
  'h-10 rounded-lg border-0 bg-surface text-[15px] text-ink shadow-[inset_0_0_0_1px_var(--color-line-strong)] outline-none focus-visible:shadow-[inset_0_0_0_2px_var(--color-brand)]';
const field = sheetField;
const stepBtn =
  'inline-flex h-10 w-9 cursor-pointer items-center justify-center border-0 bg-transparent text-ink hover:bg-surface-sunken disabled:cursor-not-allowed disabled:text-ink-placeholder disabled:hover:bg-transparent';
const summaryReset = 'cursor-pointer list-none [&::-webkit-details-marker]:hidden';

/** A row of a giao-việc sheet: the label left (112px), its control right, an optional note at the far right. */
export const Row: React.FC<{
  label: React.ReactNode;
  side?: React.ReactNode;
  top?: boolean;
  children: React.ReactNode;
}> = ({ label, side, top, children }) => (
  <div className={`grid grid-cols-[112px_1fr] gap-4 ${top ? 'items-start' : 'items-center'}`}>
    <span className={`text-[14px] text-ink-muted ${top ? 'leading-10' : ''}`}>{label}</span>
    <div className="flex min-w-0 items-center gap-3">
      <div className="flex min-w-0 flex-1 items-center gap-2.5">{children}</div>
      {side != null && (
        <span className="shrink-0 text-right text-[14px] text-ink-muted tabular-nums">{side}</span>
      )}
    </div>
  </div>
);

export const Stepper: React.FC<{
  value: React.ReactNode;
  label: string;
  onLess: () => void;
  onMore: () => void;
  lessOff?: boolean;
  moreOff?: boolean;
  wide?: boolean;
}> = ({ value, label, onLess, onMore, lessOff, moreOff, wide }) => {
  const { t } = useLingui();
  return (
    <span className={`inline-flex shrink-0 items-center overflow-hidden ${field}`}>
      <button
        type="button"
        onClick={onLess}
        disabled={lessOff}
        aria-label={t`Bớt ${label}`}
        className={stepBtn}
      >
        <Minus className="h-4 w-4" aria-hidden />
      </button>
      <strong
        className={`${wide ? 'min-w-[84px]' : 'min-w-[36px]'} text-center text-[15px] font-bold tabular-nums`}
      >
        {value}
      </strong>
      <button
        type="button"
        onClick={onMore}
        disabled={moreOff}
        aria-label={t`Thêm ${label}`}
        className={stepBtn}
      >
        <Plus className="h-4 w-4" aria-hidden />
      </button>
    </span>
  );
};

/** Parse "23:35", "2335", "23h35", "23.35", "9:5", "9" → minutes since midnight (0..1439). */
const parseClockMinutes = (text: string): number | null => {
  const s = text.trim().toLowerCase().replace(/\s+/g, '');
  const m =
    s.match(/^(\d{1,2})[:h.](\d{1,2})$/) ?? s.match(/^(\d{1,2})(\d{2})$/) ?? s.match(/^(\d{1,2})$/);
  if (!m) return null;
  const h = Number(m[1]);
  const min = Number(m[2] ?? 0);
  return h < 24 && min < 60 ? h * 60 + min : null;
};

const formatClockMinutes = (m: number) => {
  const clamped = Math.max(0, Math.min(23 * 60 + 59, Math.round(m)));
  return `${String(Math.floor(clamped / 60)).padStart(2, '0')}:${String(clamped % 60).padStart(2, '0')}`;
};

/**
 * 24-hour clock input that lets the user freely type HH:MM / HHMM (e.g. "23:35" or "2335") without mid-keystroke
 * clamping or browser AM/PM quirks; Up/Down nudges by 5 minutes (Shift: 15 minutes).
 */
export const ClockInput: React.FC<{
  value: string;
  label: string;
  min?: string;
  max?: string;
  className?: string;
  onChange: (hhmmValue: string) => void;
}> = ({ value, label, min, max, className, onChange }) => {
  const [draft, setDraft] = useState<string | null>(null);
  const minMin = min ? (parseClockMinutes(min) ?? 0) : 0;
  const maxMin = max ? (parseClockMinutes(max) ?? 23 * 60 + 59) : 23 * 60 + 59;

  const clamp = (m: number) => Math.max(minMin, Math.min(maxMin, m));

  const commit = (raw: string) => {
    const parsed = parseClockMinutes(raw);
    if (parsed != null) {
      onChange(formatClockMinutes(clamp(parsed)));
    }
    setDraft(null);
  };

  return (
    <label
      className={`inline-flex w-[120px] shrink-0 items-center gap-1.5 px-3 focus-within:shadow-[inset_0_0_0_2px_var(--color-brand)] ${field} ${className ?? ''}`}
    >
      <input
        type="text"
        inputMode="numeric"
        autoComplete="off"
        spellCheck={false}
        maxLength={5}
        placeholder="00:00"
        value={draft ?? value}
        onFocus={(e) => {
          setDraft(value);
          e.currentTarget.select();
        }}
        onChange={(e) => {
          const next = e.target.value.replace(/[^\d:hH.]/g, '').slice(0, 5);
          setDraft(next);
          // Sync live only when a complete 2-digit minute is entered and valid, never overwriting draft mid-typing.
          if (/^\d{1,2}[:hH.]\d{2}$/.test(next) || /^\d{4}$/.test(next)) {
            const parsed = parseClockMinutes(next);
            if (parsed != null && parsed >= minMin && parsed <= maxMin) {
              onChange(formatClockMinutes(parsed));
            }
          }
        }}
        onBlur={(e) => commit(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            commit(e.currentTarget.value);
            return;
          }
          if (e.key === 'Escape') {
            setDraft(null);
            return;
          }
          if (e.key === 'ArrowUp' || e.key === 'ArrowDown') {
            e.preventDefault();
            const base = parseClockMinutes(draft ?? value) ?? minMin;
            const delta = (e.shiftKey ? 15 : 5) * (e.key === 'ArrowUp' ? 1 : -1);
            const next = formatClockMinutes(clamp(base + delta));
            setDraft(next);
            onChange(next);
          }
        }}
        aria-label={label}
        className="w-full min-w-0 border-0 bg-transparent text-[15px] font-bold text-ink outline-none tabular-nums"
      />
      <Clock aria-hidden className="h-4 w-4 shrink-0 text-ink-muted" />
    </label>
  );
};

/** A time of day with how long it takes. */
export const TimeAndMinutes: React.FC<{
  time: string;
  minutes: number;
  label: string;
  min?: string;
  max?: string;
  /** The length is set by the work itself (a case's culling): shown, not picked. */
  fixed?: boolean;
  onTime: (time: string) => void;
  onMinutes: (minutes: number) => void;
}> = ({ time, minutes, label, min, max, fixed, onTime, onMinutes }) => {
  const { t } = useLingui();
  return (
    <>
      <ClockInput value={time} label={label} min={min} max={max} onChange={onTime} />
      {fixed ? (
        <span className="shrink-0 text-[15px] text-ink-muted tabular-nums">{t`${minutes} phút`}</span>
      ) : (
        <Select
          value={String(minutes)}
          onChange={(v) => onMinutes(Number(v))}
          aria-label={t`Thời lượng ${{ label: label.toLowerCase() }}`}
          className="w-[120px] shrink-0"
          options={[...new Set([...MINUTES, minutes])]
            .sort((a, b) => a - b)
            .map((m) => ({ value: String(m), label: t`${m} phút` }))}
        />
      )}
    </>
  );
};

/** What a cow task turns in, as its type sets it: shown, not changed (a feeding: the trough, Còn/Hết, the bags). */
export const EvidenceList: React.FC<{ items: Evidence[]; extra?: React.ReactNode }> = ({
  items,
  extra,
}) => {
  const { t } = useLingui();
  return (
    <div className="flex w-full flex-col divide-y divide-line rounded-lg shadow-[inset_0_0_0_1px_var(--color-line-strong)]">
      {items.map((e, i) => {
        const Icon = EVIDENCE_ICON[e.kind] ?? EVIDENCE_ICON.ok;
        return (
          <div key={i} className="flex items-center gap-3 px-3 py-2">
            <span
              aria-hidden
              className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-surface-sunken text-ink-muted"
            >
              <Icon className="h-4 w-4" />
            </span>
            <span className="min-w-0 flex-1 truncate text-[15px] text-ink">{e.label}</span>
            <span className="shrink-0 text-[13px] text-ink-muted">
              {e.optional ? t`tuỳ chọn` : EVIDENCE_LABEL[e.kind]}
            </span>
          </div>
        );
      })}
      {extra}
    </div>
  );
};

/** The steps of a site chore, each its kind and its words; video is shown, not open yet. */
export const StepsEditor: React.FC<{
  steps: Evidence[];
  onChange: (steps: Evidence[]) => void;
  kinds?: EvidenceKind[];
}> = ({ steps, onChange, kinds = STEP_KINDS }) => {
  const { t } = useLingui();
  return (
    <div className="flex w-full flex-col gap-2">
      {steps.map((e, i) => (
        <div key={i} className="grid grid-cols-[120px_1fr_32px] items-center gap-2">
          <Select
            value={e.kind}
            onChange={(kind) =>
              onChange(steps.map((x, j) => (j === i ? { ...x, kind: kind as EvidenceKind } : x)))
            }
            aria-label={t`Loại bước ${{ number: i + 1 }}`}
            className="w-full"
            // The app takes photos only: no video step is offered (an old one keeps showing as it was).
            options={[...new Set<EvidenceKind>([...kinds, e.kind])].map((k) => {
              const Icon = EVIDENCE_ICON[k] ?? EVIDENCE_ICON.ok;
              return {
                value: k,
                label: EVIDENCE_LABEL[k],
                icon: <Icon className="h-4 w-4" aria-hidden />,
              };
            })}
          />
          <input
            value={e.label}
            onChange={(ev) =>
              onChange(steps.map((x, j) => (j === i ? { ...x, label: ev.target.value } : x)))
            }
            maxLength={80}
            aria-label={t`Bước ${{ number: i + 1 }}`}
            placeholder={t`Nhập tên bước`}
            className={`${field} min-w-0 px-3`}
          />
          <button
            type="button"
            onClick={() => onChange(steps.filter((_, j) => j !== i))}
            disabled={steps.length <= 1}
            aria-label={t`Bỏ bước ${{ number: i + 1 }}`}
            className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-transparent text-ink-muted hover:bg-surface-sunken disabled:opacity-40"
          >
            <X className="h-4 w-4" aria-hidden />
          </button>
        </div>
      ))}
      {steps.length < 12 && (
        <button
          type="button"
          onClick={() => onChange([...steps, { kind: 'cam', label: t`Ảnh`, optional: false }])}
          className="inline-flex h-8 w-fit cursor-pointer items-center gap-1 rounded-lg border-0 bg-transparent px-1 text-[14px] font-bold text-brand-ink hover:bg-surface-sunken"
        >
          <Plus className="h-4 w-4" aria-hidden />
          <Trans>Thêm bước</Trans>
        </button>
      )}
    </div>
  );
};

/**
 * Nhập bò in Việc hôm nay's type menu (first of Bò): a new lot comes in with its cows, so it opens only while a barn
 * stands empty (no lot, no cow); otherwise it is shown closed.
 */
export const IntakeMenuItem: React.FC<{
  freeBarns: number;
  checked: boolean;
  onPick: () => void;
}> = ({ freeBarns, checked, onPick }) => {
  const { t } = useLingui();
  const catalog = useTaskTypes().data;
  const Icon = TYPE_ICON.intake ?? TYPE_ICON.other;
  const open = freeBarns > 0;
  return (
    <button
      type="button"
      role="menuitemradio"
      aria-checked={checked}
      disabled={!open}
      title={open ? undefined : t`Nhập bò cần một chuồng trống`}
      onClick={onPick}
      className={`${menuItemClass} disabled:cursor-not-allowed ${checked ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)] text-brand-ink' : 'bg-transparent text-ink'}`}
    >
      <Icon
        className={`h-4 w-4 shrink-0 ${open ? '' : 'opacity-40'}`}
        style={{ color: typeLook(catalog, 'intake').color }}
        aria-hidden
      />
      <span className={`flex-1 truncate ${open ? '' : 'text-ink-placeholder'}`}>
        {typeLook(catalog, 'intake').name}
      </span>
      <span className="shrink-0 text-[12.5px] text-ink-muted tabular-nums">
        {open ? t`${freeBarns} chuồng trống` : t`Hết chuồng trống`}
      </span>
      {checked && <Check className="h-4 w-4" aria-hidden />}
    </button>
  );
};

interface PlanTaskSheetProps {
  /** The lot's name, or the method's on the method's own calendar. */
  lotName: string;
  /**
   * A lot's plan: its cows (a feeding's bags), day 1's date and today's day (the first that may change). Without them
   * the sheet writes a method: its days 1…N, none past its last.
   */
  heads?: number;
  startDate?: string;
  today?: number;
  /** The plan's days; on a lot, cow work may reach past them (the lot then runs longer on its own method). */
  lengthDays: number;
  from: number;
  to: number;
  /** A row of the plan being changed over these days; none adds new work. */
  editing?: DraftTask;
  /** The type new work starts as (Cho ăn unless given). */
  initialType?: string;
  /**
   * Việc hôm nay: the calendar's sheet for a lot, from today on (Từ = Đến = today unless stretched). The lot and the
   * person are picked in the sheet; the same menu as the calendar's, where a type that is not a lot's daily care opens the day's other
   * sheet (given straight to a person).
   */
  day?: {
    label: string;
    lot: React.ReactNode;
    who: React.ReactNode;
    /** Today: the first time of day still ahead ("HH:MM"). */
    earliest?: string;
    onOther: (type: string) => void;
    /** Empty barns a new lot may go into (1 chuồng = 1 lô): Nhập bò opens only while there is one. */
    freeBarns: number;
  };
  busy?: boolean;
  error?: string | null;
  /** One task per time of day, over the days picked. */
  onSave: (tasks: DraftTask[]) => void;
  onRemove?: () => void;
  onClose: () => void;
}

/**
 * Tấm giao việc on a lot's calendar (design: giao việc có lặp lại, SheetFeed): the work's type (Bò or Cơ sở vật chất),
 * what it takes (a ration in whole bags, a dose, the steps of a site chore), its times, the days from today on and every
 * how many, then what that adds up to — days, times, meals, bags — on a strip of the lot's days.
 */
export const PlanTaskSheet: React.FC<PlanTaskSheetProps> = ({
  lotName,
  heads,
  startDate,
  lengthDays,
  today = 1,
  from: from0,
  to: to0,
  editing,
  initialType,
  day,
  busy,
  error,
  onSave,
  onRemove,
  onClose,
}) => {
  const { t } = useLingui();
  const catalog = useTaskTypes().data;
  const stock = useInventory().data ?? [];
  // A drug's withdrawal days next to its name (`days` is this sheet's span of days).
  const medDays = useMedicationDays();
  const draft = useDialogDraft(`plan-task:${lotName}:${editing?.key ?? initialType ?? 'new'}`);
  const feeds = stock.filter((i) => i.kind === 'FEED' && i.unit.trim().toLowerCase() === 'bao');
  const medicines = stock.filter((i) => i.kind === 'MEDICATION');
  const { ref: typeRef, close: closeType, onToggle: toggleType } = useDetailsDismiss();

  const type0 = editing
    ? planTypeOf(editing)
    : initialType && PLAN_TYPE[initialType]
      ? initialType
      : 'feed';
  const [type, setType] = draft.useField<string>('type', type0);
  const [title, setTitle] = draft.useField('title', editing?.title ?? PLAN_TYPE[type0].title);
  const [meals, setMeals] = draft.useField<{ time: string; minutes: number }[]>(
    'meals',
    editing
      ? [{ time: hhmm(editing.time), minutes: editing.durationMinutes }]
      : day
        ? [{ time: day.earliest ?? '06:00', minutes: 30 }]
        : [
            { time: '06:00', minutes: 30 },
            { time: '16:00', minutes: 30 },
          ],
  );
  const [amount, setAmount] = draft.useField('amount', editing?.quantity ?? 1);
  const [feedId, setFeedId] = draft.useField('feedId', editing?.feedTypeId ?? '');
  const [medicineId, setMedicineId] = draft.useField('medicineId', editing?.medicationId ?? '');
  const [steps, setSteps] = draft.useField<Evidence[] | null>('steps', editing?.evidence ?? null);
  const [from, setFrom] = useState(from0);
  const [to, setTo] = useState(to0);
  const [reach, setReach] = useState(to0);
  // Việc hôm nay: the lot (and so its "today") may arrive or change after the sheet opens; the days follow it.
  const [startedAt, setStartedAt] = useState(from0);
  if (day && startedAt !== from0) {
    setStartedAt(from0);
    setFrom(from0);
    setTo(to0);
    setReach(to0);
  }
  const [step, setStep] = useState(editing ? stepOf(editing) : 1);
  const [hover, setHover] = useState<number | null>(null);

  const typeDef = catalog?.types.find((x) => x.key === type);
  const look = typeLook(catalog, type);
  const TypeIcon = TYPE_ICON[type] ?? TYPE_ICON.other;
  const site = typeDef?.subject === 'site';
  const isFeed = type === 'feed';
  const isMedicine = MEDICINE_TYPES.has(type);
  // New feeding: the first feed counted in bags, until another is picked.
  const feedChoice = feedId || (editing ? '' : (feeds[0]?.itemId ?? ''));
  const feed = feeds.find((f) => f.itemId === feedChoice);
  const medicine = medicines.find((m) => m.itemId === medicineId);
  const stepList = steps ?? typeDef?.evidence ?? [];
  // A barn chore keeps within the plan's days; work on a lot's cows may run past them; a method keeps within its own.
  const lot = startDate != null;
  const lastDay = site || !lot ? lengthDays : Number.POSITIVE_INFINITY;

  const snap = (a: number, b: number, n: number) => a + Math.floor(Math.max(0, b - a) / n) * n;
  const setRange = (a: number, b: number, n = step) => {
    setFrom(a);
    setReach(b);
    setTo(snap(a, b, n));
  };
  const pickType = (next: string) => {
    if (title.trim() === '' || title === PLAN_TYPE[type]?.title) setTitle(PLAN_TYPE[next].title);
    setType(next);
    setSteps(null);
    setAmount(next === 'feed' ? 1 : 0);
    if (next !== 'feed' && meals.length > 1) setMeals(meals.slice(0, 1));
    if (to > lengthDays && catalog?.types.find((x) => x.key === next)?.subject === 'site')
      setRange(from, lengthDays);
    closeType();
  };

  const days = to - from + 1;
  const runs = Math.floor((to - from) / step) + 1;
  const times = isFeed ? meals.length : 1;
  const bags = isFeed ? runs * times * amount * (heads ?? 1) : 0;
  const dateOf = (d: number) => (startDate ? dayMonth(addDays(startDate, d - 1)) : t`Ngày ${d}`);
  const span = Math.max(lengthDays, to);
  const at = (d: number) => (span <= 1 ? 0 : ((d - 1) / (span - 1)) * 100);
  const hits: number[] = [];
  for (let d = from; d <= to; d += step) hits.push(d);
  const edge = (p: number) =>
    p < 12 ? 'translateX(0)' : p > 88 ? 'translateX(-100%)' : 'translateX(-50%)';

  // Today's work starts from now on, never at an hour already gone (later days start whenever).
  const gone = (time: string) => day?.earliest != null && from === today && time < day.earliest;
  const ready =
    title.trim() !== '' &&
    from <= to &&
    meals.length > 0 &&
    !meals.some((m) => gone(m.time)) &&
    !busy;
  const save = () => {
    if (!ready) return;
    const kind = PLAN_TYPE[type]?.kind ?? 'CARE';
    const dose = isFeed || isMedicine ? amount : 0;
    draft.clear();
    onSave(
      (isFeed ? meals : meals.slice(0, 1)).map((m) => ({
        key: editing?.key ?? newKey(),
        kind,
        type,
        title: title.trim(),
        time: m.time,
        durationMinutes: m.minutes,
        fromDay: from,
        toDay: to,
        everyDays: step > 1 ? step : null,
        quantity: dose > 0 ? dose : null,
        unit: dose > 0 ? (isFeed ? 'bao/con' : `${medicine?.unit ?? 'ml'}/con`) : null,
        feedTypeId: isFeed && feedChoice ? feedChoice : null,
        medicationId: isMedicine && medicineId ? medicineId : null,
        reviewLevel: null,
        evidence: site ? (steps ?? null) : null,
      })),
    );
  };

  // Việc hôm nay also hands out goods received (Kho · Nhập kho), on the day's other sheet.
  const subjects = [
    { key: 'cow', name: t`Bò` },
    { key: 'site', name: t`Cơ sở vật chất` },
    ...(day ? [{ key: 'stock', name: t`Kho` }] : []),
  ];

  return (
    <Dialog
      title={look.name}
      tone="plain"
      width="640px"
      height="min(860px, calc(100dvh - 32px))"
      onClose={onClose}
      header={
        <span className="inline-flex h-7 max-w-full items-center gap-1.5 truncate rounded-full bg-white/15 px-2.5 text-[13px] font-semibold text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,.22)]">
          {lot ? (
            <CalendarDays className="h-3.5 w-3.5 shrink-0" aria-hidden />
          ) : (
            <Layers className="h-3.5 w-3.5 shrink-0" aria-hidden />
          )}
          <span className="truncate">{day ? day.label : lotName}</span>
        </span>
      }
      footer={
        <div className="flex w-full items-center gap-2.5">
          <span className="min-w-0 flex-1 truncate text-[15px] tabular-nums">
            {isFeed ? (
              <>
                <strong>{runs * times}</strong>{' '}
                <span className="text-ink-muted">
                  {lot ? t`bữa · ${bags} bao` : t`bữa · ${bags} bao/con`}
                </span>
              </>
            ) : (
              <>
                <strong>{runs}</strong> <span className="text-ink-muted">{t`lần`}</span>
              </>
            )}
          </span>
          {onRemove && (
            <Button type="button" variant="secondary" onClick={onRemove} className="text-[#d70015]">
              <Trans>Bỏ việc</Trans>
            </Button>
          )}
          <Button type="button" variant="secondary" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="button" variant="brand" disabled={!ready} onClick={save}>
            {lot
              ? editing
                ? t`Lưu vào lịch lô`
                : t`Thêm vào lịch lô`
              : editing
                ? t`Lưu vào phương pháp`
                : t`Thêm vào phương pháp`}
          </Button>
        </div>
      }
    >
      <div className="flex flex-col gap-3.5">
        <Row label={t`Loại việc`}>
          <details ref={typeRef} onToggle={toggleType} className="relative w-full">
            <summary className={`${summaryReset} ${field} flex items-center gap-2.5 px-3`}>
              <TypeIcon className="h-4 w-4 shrink-0" style={{ color: look.color }} aria-hidden />
              <strong className="min-w-0 flex-1 truncate text-[15px]">{look.name}</strong>
              <span className="text-[13px] text-ink-muted">{site ? t`Cơ sở vật chất` : t`Bò`}</span>
              <ChevronDown className="h-4 w-4 text-ink-muted" aria-hidden />
            </summary>
            <div
              role="menu"
              aria-label={t`Loại việc`}
              className={`${menuPanelClass} left-0 right-0 max-h-[340px] overflow-y-auto`}
            >
              {subjects.map((g) => (
                <React.Fragment key={g.key}>
                  <span className="px-3 pb-1 pt-2 text-[11.5px] font-bold uppercase tracking-[.07em] text-ink-muted">
                    {g.name}
                  </span>
                  {day && g.key === 'cow' && (
                    <IntakeMenuItem
                      freeBarns={day.freeBarns}
                      checked={false}
                      onPick={() => {
                        closeType();
                        day.onOther('intake');
                      }}
                    />
                  )}
                  {day && g.key === 'cow' && (
                    <SaleMenuItem
                      onPick={() => {
                        closeType();
                        day.onOther('sell');
                      }}
                    />
                  )}
                  {(g.key === 'stock' ? ['stockin'] : PLAN_TYPES)
                    .filter((k) => catalog?.types.find((x) => x.key === k)?.subject === g.key)
                    .map((k) => {
                      const Icon = TYPE_ICON[k] ?? TYPE_ICON.other;
                      return (
                        <button
                          key={k}
                          type="button"
                          role="menuitemradio"
                          aria-checked={k === type}
                          onClick={() => {
                            // Việc hôm nay: work that is not a lot's daily care goes to a person (the day's other sheet).
                            if (day && !DAY_PLAN_TYPES.has(k)) {
                              closeType();
                              day.onOther(k);
                            } else pickType(k);
                          }}
                          className={`${menuItemClass} ${k === type ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)] text-brand-ink' : 'bg-transparent text-ink'}`}
                        >
                          <Icon
                            className="h-4 w-4 shrink-0"
                            style={{ color: typeLook(catalog, k).color }}
                            aria-hidden
                          />
                          <span className="flex-1 truncate">{typeLook(catalog, k).name}</span>
                          {k === type && <Check className="h-4 w-4" aria-hidden />}
                        </button>
                      );
                    })}
                </React.Fragment>
              ))}
            </div>
          </details>
        </Row>

        <span className="h-px bg-line" />

        {day && (
          <Row label={t`Lô`} side={t`${{ heads: heads ?? 0 }} con`}>
            {day.lot}
          </Row>
        )}

        {!isFeed && (
          <Row label={t`Tên việc`}>
            <input
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              maxLength={120}
              aria-label={t`Tên việc`}
              placeholder={t`Nhập tên việc`}
              className={`${field} w-full px-3`}
            />
          </Row>
        )}

        {isFeed && (
          <>
            {lot && !day && (
              <Row label={t`Lô`} side={t`${{ heads: heads ?? 0 }} con`}>
                <span
                  className={`${field} flex w-full items-center bg-surface-sunken px-3 text-ink-muted`}
                >
                  {lotName}
                </span>
              </Row>
            )}
            <Row
              label={t`Cám`}
              side={feed?.onHand != null ? t`kho ${{ feedStock: feed.onHand }}` : undefined}
            >
              <Select
                value={feedChoice}
                onChange={setFeedId}
                aria-label={t`Cám`}
                className="w-full"
                placeholder={t`Chọn cám`}
                options={feeds.map((f) => ({ value: f.itemId, label: f.name }))}
              />
            </Row>
            <Row
              label={t`Khẩu phần`}
              side={lot ? t`${{ totalAmount: amount * (heads ?? 0) }} bao` : undefined}
            >
              <Stepper
                value={amount}
                label={t`khẩu phần`}
                onLess={() => setAmount(Math.max(1, amount - 1))}
                onMore={() => setAmount(amount + 1)}
                lessOff={amount <= 1}
              />
              <span className="text-[15px] text-ink">{t`bao / con / bữa`}</span>
            </Row>
            <span className="h-px bg-line" />
            <Row
              label={t`Giờ ăn`}
              top
              side={
                meals.some((m) => gone(m.time)) ? (
                  <span className="text-danger">{t`Giờ đã qua`}</span>
                ) : undefined
              }
            >
              <div className="flex w-full flex-col gap-2">
                {meals.map((m, i) => (
                  <div key={i} className="flex items-center gap-2.5">
                    <TimeAndMinutes
                      time={m.time}
                      minutes={m.minutes}
                      label={t`Bữa ${{ number: i + 1 }}`}
                      onTime={(time) =>
                        setMeals(meals.map((x, j) => (j === i ? { ...x, time } : x)))
                      }
                      onMinutes={(minutes) =>
                        setMeals(meals.map((x, j) => (j === i ? { ...x, minutes } : x)))
                      }
                    />
                    <span className="flex-1" />
                    {meals.length > 1 && !editing && (
                      <button
                        type="button"
                        onClick={() => setMeals(meals.filter((_, j) => j !== i))}
                        aria-label={t`Bỏ bữa ${{ number: i + 1 }}`}
                        className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink"
                      >
                        <X className="h-4 w-4" aria-hidden />
                      </button>
                    )}
                  </div>
                ))}
                {!editing && meals.length < 6 && (
                  <button
                    type="button"
                    onClick={() => setMeals([...meals, { time: '11:00', minutes: 30 }])}
                    className="inline-flex h-8 w-fit cursor-pointer items-center gap-1 rounded-lg border-0 bg-transparent px-1 text-[14px] font-bold text-brand-ink hover:bg-surface-sunken"
                  >
                    <Plus className="h-4 w-4" aria-hidden />
                    <Trans>Thêm bữa</Trans>
                  </button>
                )}
              </div>
            </Row>
          </>
        )}

        {isMedicine && (
          <>
            <Row
              label={t`Thuốc`}
              side={
                medicine?.onHand != null ? t`kho ${{ medicineStock: medicine.onHand }}` : undefined
              }
            >
              <Select
                value={medicineId}
                onChange={setMedicineId}
                aria-label={t`Thuốc`}
                className="w-full"
                placeholder={t`Chọn thuốc trong kho`}
                options={medicines.map((m) => {
                  const d = medDays.get(m.itemId);
                  const name = m.name;
                  return {
                    value: m.itemId,
                    label: d != null ? t`${name} · phân rã ${d} ngày` : name,
                  };
                })}
              />
            </Row>
            <Row
              label={t`Liều`}
              side={
                lot && amount > 0 ? `${amount * (heads ?? 0)} ${medicine?.unit ?? 'ml'}` : undefined
              }
            >
              <Stepper
                value={amount}
                label={t`liều`}
                onLess={() => setAmount(Math.max(0, amount - 1))}
                onMore={() => setAmount(amount + 1)}
                lessOff={amount <= 0}
              />
              <span className="text-[15px] text-ink">{`${medicine?.unit ?? 'ml'} / ${t`con`}`}</span>
            </Row>
          </>
        )}

        {!isFeed && (
          <Row
            label={t`Giờ`}
            side={
              gone(meals[0].time) ? <span className="text-danger">{t`Giờ đã qua`}</span> : undefined
            }
          >
            <TimeAndMinutes
              time={meals[0].time}
              minutes={meals[0].minutes}
              label={t`Giờ bắt đầu`}
              onTime={(time) => setMeals([{ ...meals[0], time }])}
              onMinutes={(minutes) => setMeals([{ ...meals[0], minutes }])}
            />
          </Row>
        )}

        {/* Cow work turns in its type's own steps (a feeding: the trough, Còn/Hết, the bags), shown, not changed here. */}
        {!site && stepList.length > 0 && (
          <Row label={t`Cần nộp khi xong`} top>
            <EvidenceList items={stepList} />
          </Row>
        )}

        {site && (
          <Row label={t`Các bước`} top>
            <StepsEditor steps={stepList} onChange={setSteps} />
          </Row>
        )}

        <span className="h-px bg-line" />

        {day && <Row label={t`Người làm`}>{day.who}</Row>}
        <>
          <Row
            label={t`Từ`}
            side={
              lot ? (
                <span className={from === today ? 'font-semibold text-brand-ink' : ''}>
                  {from === today ? t`Hôm nay · ${{ startDate: dateOf(from) }}` : dateOf(from)}
                </span>
              ) : undefined
            }
          >
            <Stepper
              wide
              value={t`Ngày ${from}`}
              label={t`ngày bắt đầu`}
              onLess={() => setRange(from - 1, reach)}
              onMore={() => setRange(from + 1, Math.max(reach, from + 1))}
              lessOff={from <= today}
              moreOff={from + 1 > lastDay}
            />
          </Row>
          <Row
            label={t`Đến`}
            side={
              lot ? (
                <span className={to > lengthDays ? 'font-semibold text-brand-ink' : ''}>
                  {to > lengthDays
                    ? t`${{ endDate: dateOf(to) }} · quá ${lengthDays} ngày`
                    : dateOf(to)}
                </span>
              ) : undefined
            }
          >
            <Stepper
              wide
              value={t`Ngày ${to}`}
              label={t`ngày cuối`}
              onLess={() => {
                const next = Math.max(from, to - step);
                setReach(next);
                setTo(next);
              }}
              onMore={() => {
                setReach(to + step);
                setTo(to + step);
              }}
              lessOff={to <= from}
              moreOff={to + step > lastDay}
            />
          </Row>
          {reach > from && (
            <Row label={t`Lặp`}>
              <span className="text-[15px] text-ink">{t`mỗi`}</span>
              <Stepper
                value={step}
                label={t`số ngày lặp`}
                onLess={() => {
                  const n = Math.max(1, step - 1);
                  setStep(n);
                  setTo(snap(from, reach, n));
                }}
                onMore={() => {
                  const n = Math.min(Math.max(1, reach - from), step + 1);
                  setStep(n);
                  setTo(snap(from, reach, n));
                }}
                lessOff={step <= 1}
                moreOff={step >= reach - from}
              />
              <span className="text-[15px] text-ink">{t`ngày`}</span>
            </Row>
          )}

          <div className="grid grid-cols-[112px_1fr] gap-4">
            <span />
            <div className="flex flex-col gap-3 rounded-xl bg-[color-mix(in_srgb,var(--color-brand)_4%,var(--color-surface))] px-4 pb-2.5 pt-3.5 shadow-[inset_0_0_0_1px_color-mix(in_srgb,var(--color-brand)_14%,var(--color-line))]">
              <div className="flex items-baseline" aria-label={t`Tổng`}>
                {[
                  [days, t`ngày`],
                  [runs, t`lần`],
                  ...(isFeed
                    ? [
                        [runs * times, t`bữa`],
                        [bags, lot ? t`bao` : t`bao/con`],
                      ]
                    : []),
                ].map(([n, unit], i) => (
                  <span
                    key={String(unit)}
                    className={`inline-flex items-baseline gap-1 px-3.5 ${i ? 'border-l border-line' : 'pl-0'}`}
                  >
                    <strong
                      className={`text-[22px] font-semibold tracking-[-0.3px] tabular-nums ${i === 3 ? 'text-brand-ink' : 'text-ink'}`}
                    >
                      {n}
                    </strong>
                    <span className="text-[13px] text-ink-muted">{unit}</span>
                  </span>
                ))}
              </div>
              <div className="relative mx-1.5 h-[50px]">
                {hover == null && lot && (
                  <span
                    className="absolute top-0 whitespace-nowrap text-[12px] font-semibold text-ink"
                    style={{ left: `${at(today)}%`, transform: edge(at(today)) }}
                  >
                    <Trans>Hôm nay</Trans>
                  </span>
                )}
                {lot && (
                  <span
                    aria-hidden
                    className="absolute top-[17px] h-[18px] w-0.5 -translate-x-px rounded-sm bg-ink"
                    style={{ left: `${at(today)}%` }}
                  />
                )}
                <span
                  aria-hidden
                  className="absolute inset-x-0 top-[25px] h-0.5 rounded-sm bg-line"
                />
                {lot && (
                  <span
                    aria-hidden
                    className="absolute top-[25px] h-0.5 bg-ink-placeholder"
                    style={{ left: 0, width: `${at(today)}%` }}
                  />
                )}
                <span
                  aria-hidden
                  className="absolute top-6 h-1 rounded-sm bg-[color-mix(in_srgb,var(--color-brand)_35%,var(--color-surface))]"
                  style={{
                    left: `${at(from)}%`,
                    width: `${Math.max(0, Math.min(at(to), at(lengthDays)) - at(from))}%`,
                  }}
                />
                {to > lengthDays && (
                  <span
                    aria-hidden
                    className="absolute top-6 h-0 border-t-4 border-dotted border-brand opacity-60"
                    style={{ left: `${at(lengthDays)}%`, width: `${at(to) - at(lengthDays)}%` }}
                  />
                )}
                {hits.map((d, k) => {
                  const big = d === from || d === to || hover === k;
                  return (
                    <button
                      key={d}
                      type="button"
                      aria-label={t`Lần ${{ number: k + 1 }}, ${{ date: dateOf(d) }}`}
                      onPointerEnter={() => setHover(k)}
                      onPointerLeave={() => setHover(null)}
                      onFocus={() => setHover(k)}
                      onBlur={() => setHover(null)}
                      className="absolute top-[17px] flex h-[18px] w-[18px] -translate-x-1/2 cursor-default items-center justify-center border-0 bg-transparent p-0"
                      style={{ left: `${at(d)}%` }}
                    >
                      <span
                        className={`block rounded-full bg-brand shadow-[0_0_0_2px_var(--color-surface)] ${big ? 'h-2.5 w-2.5' : 'h-[7px] w-[7px]'}`}
                      />
                    </button>
                  );
                })}
                {hover != null && hits[hover] != null && (
                  <span
                    role="tooltip"
                    className="pointer-events-none absolute -top-1 z-[1] inline-flex h-[22px] items-center whitespace-nowrap rounded-md bg-ink px-2 text-[12px] font-semibold text-surface tabular-nums"
                    style={{ left: `${at(hits[hover])}%`, transform: edge(at(hits[hover])) }}
                  >
                    {t`Lần ${{ position: hover + 1 }} · ${{ selectedDate: dateOf(hits[hover]) }}`}
                  </span>
                )}
                <span className="absolute left-0 top-[34px] text-[12px] text-ink-muted tabular-nums">
                  <Trans>Ngày 1</Trans>
                </span>
                <span
                  className={`absolute right-0 top-[34px] text-[12px] tabular-nums ${to > lengthDays ? 'font-semibold text-brand-ink' : 'text-ink-muted'}`}
                >
                  {t`Ngày ${span}`}
                </span>
              </div>
            </div>
          </div>
        </>

        {error && (
          <p
            role="alert"
            className="m-0 rounded-xl bg-[#fff1f0] px-4 py-2 text-sm font-semibold text-[#d70015] dark:bg-[#3a1210] dark:text-[#ff6961]"
          >
            {error}
          </p>
        )}
      </div>
    </Dialog>
  );
};
