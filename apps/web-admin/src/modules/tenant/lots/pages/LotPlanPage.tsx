import { t } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import {
  BookOpen,
  CalendarDays,
  CalendarSync,
  Check,
  ChevronDown,
  ClipboardList,
  Layers,
  Pencil,
  Trash2,
} from 'lucide-react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import type {
  CarePhase,
  CarePlan,
  CarePlanEdit,
  CareTaskKind,
  CareTemplate,
} from '@/api/tenant/careTemplates';
import { ApiError } from '@/api/http';
import {
  glassBackdropClass,
  glassCardClass,
  glassControlClass,
  menuItemClass,
  menuPanelClass,
  panelClass,
} from '@/components/ui/classes';
import { useConfirm } from '@/components/ui/useConfirm';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { glassRoundClass } from '@/components/ui/GlassToolbar';
import { IosSection } from '@/components/ui/IosPanel';
import { QueryState } from '@/components/ui/QueryState';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import {
  useCarePlanMutations,
  useCarePlans,
  useCareTemplates,
  useSupplyCheck,
  useSaveCareTemplate,
} from '@/hooks/queries/tenant/useCareTemplates';
import { useLotBoard } from '@/hooks/queries/tenant/useLots';
import { useFarmSession } from '@/hooks/useFarmSession';
import {
  KIND,
  KIND_ORDER,
  newKey,
  resize,
  slotOf,
  stepOf,
  toCareTask,
  toInput,
  totals,
  type Draft,
  type DraftTask,
} from '../careCalendar';
import { PlanTaskSheet } from '../components/PlanTaskSheet';
import { ForkNameDialog } from '../components/ForkNameDialog';
import { qty } from '@/modules/tenant/inventory/inventoryLabels';
import { CareCalendar } from '../components/CareCalendar';
import { PlanShortageMenu } from '@/modules/tenant/inventory/components/PlanShortageCard';
import { CareDayPanel, CarePanelHeader } from '../components/CareDayPanel';
import { LotTabs } from '../components/LotTabs';
import { PhaseDialog } from '../components/PhaseBar';
import { addDays, dayMonth, daysBetween, lotRows, type LotRow } from '../lotLabels';

// Design: "SmartCattle Cổng trang trại" · Quy trình chăm sóc (Protocol / ProtocolPreview). One lot's care calendar
// on its real dates: a lot without one picks a method and its day 1 and sees it on the calendar before applying;
// a lot with one shows which day it is at, each day's work, and lets the owner change its days and phases for
// this lot only or for the method too. Tasks are handed out day by day from "Giao việc hôm nay".

const pad = (n: number) => String(n).padStart(2, '0');
/** Days from..to, both ends in. */
const span = (from: number, to: number) =>
  Array.from({ length: Math.max(0, to - from + 1) }, (_, i) => from + i);

const localToday = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};
const weekday = (day: number) => [t`CN`, t`T2`, t`T3`, t`T4`, t`T5`, t`T6`, t`T7`][day];
/** "2026-10-30" → "T6, 30/10". */
const dateLabel = (date: string) =>
  `${weekday(new Date(`${date}T00:00:00Z`).getUTCDay())}, ${dayMonth(date)}`;

const asDraft = (src: Pick<CarePlan, 'lengthDays' | 'phases' | 'tasks'>, name: string): Draft => ({
  name,
  lengthDays: src.lengthDays,
  phases: src.phases,
  tasks: src.tasks.map((t) => ({ ...t, key: newKey() })),
});

/** The lot drop-down of the toolbar: each lot with its day on its plan, or that it has none. */
const LotPicker: React.FC<{
  rows: LotRow[];
  plans: Map<string, CarePlan>;
  current: LotRow;
  today: string;
  onOpen: (id: string) => void;
}> = ({ rows, plans, current, today, onOpen }) => {
  const { t } = useLingui();
  const { ref, close, onToggle } = useDetailsDismiss();
  const status = (r: LotRow) => {
    const p = plans.get(r.lot.id ?? '');
    if (!p) return t`Chưa có lịch`;
    const day = daysBetween(p.startDate, today) + 1;
    return day < 1
      ? t`${{ templateName: p.templateName }} · bắt đầu ${{ startDate: dayMonth(p.startDate) }}`
      : day > p.lengthDays
        ? // Past its last day with cows left: the daily care goes on (Quá hạn phương pháp); ended, it is done.
          r.done || r.heads === 0
          ? t`${{ templateName: p.templateName }} · đã xong`
          : t`${{ templateName: p.templateName }} · quá hạn phương pháp`
        : t`${{ templateName: p.templateName }} · ngày ${day}/${{ lengthDays: p.lengthDays }}`;
  };
  return (
    <details ref={ref} onToggle={onToggle} className="relative shrink-0">
      <summary
        className={`${glassControlClass} max-w-[320px] cursor-pointer list-none font-bold text-ink hover:bg-white/80 focus-visible:outline-2 focus-visible:outline-focus dark:hover:bg-white/10 [&::-webkit-details-marker]:hidden`}
      >
        <span className="inline-flex h-6 min-w-6 shrink-0 items-center justify-center rounded-md bg-brand px-1 text-[11px] font-extrabold text-on-brand">
          {current.code}
        </span>
        <span className="truncate">{current.lot.name}</span>
        <ChevronDown className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
      </summary>
      <div role="menu" aria-label={t`Lô nuôi`} className={`${menuPanelClass} left-0 w-[340px]`}>
        <span className="px-3 pb-1 pt-1.5 text-[11.5px] font-bold uppercase tracking-[.07em] text-ink-muted">
          <Trans>Lô đang nuôi ·</Trans> {rows.length}
        </span>
        {rows.map((r) => {
          const on = r.lot.id === current.lot.id;
          const none = !plans.has(r.lot.id ?? '');
          return (
            <button
              key={r.lot.id}
              type="button"
              role="menuitem"
              onClick={() => {
                close();
                if (r.lot.id) onOpen(r.lot.id);
              }}
              className={`${menuItemClass} h-auto py-2 ${on ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)] text-brand-ink' : 'bg-transparent text-ink'}`}
            >
              <span className="flex min-w-0 flex-1 flex-col">
                <span className="truncate">{r.lot.name}</span>
                <span
                  className={`text-xs font-medium ${none ? 'text-[#c93400] dark:text-[#ffb340]' : 'text-ink-muted'}`}
                >
                  {r.heads} {t`con`} · {status(r)}
                </span>
              </span>
              {on && <Check className="h-4 w-4 shrink-0" aria-hidden />}
            </button>
          );
        })}
      </div>
    </details>
  );
};

/** The right panel of a lot without a plan (or changing it): pick the method and its day 1, then apply. */
const ApplyPanel: React.FC<{
  lot: LotRow;
  methods: CareTemplate[];
  methodId: string | undefined;
  start: string;
  today: string;
  busy: boolean;
  error: string | null;
  onMethod: (id: string) => void;
  onStart: (date: string) => void;
  onApply: () => void;
  onCancel?: () => void;
}> = ({
  lot,
  methods,
  methodId,
  start,
  today,
  busy,
  error,
  onMethod,
  onStart,
  onApply,
  onCancel,
}) => {
  const { t } = useLingui();
  const method = methods.find((m) => m.id === methodId);
  const received = lot.lot.startDate ?? today;
  const day = daysBetween(start, today) + 1;
  const sum = method ? totals(method) : null;
  // The server runs the method for this lot day by day against the stock, next to every other plan.
  const check = useSupplyCheck(lot.lot.id, method?.id, start);
  const lines = check.data?.items ?? [];
  const blocked = !!check.data?.blocked;
  const short = lines.filter((x) => x.toBuy > 0 || x.coveredDays < (check.data?.days ?? 0));
  // The buying list: only what is really to buy.
  const buy = lines.filter((x) => x.toBuy > 0);
  const reach = short.length
    ? Math.min(...short.map((x) => x.coveredDays))
    : (check.data?.days ?? 0);
  const starts = [
    { date: received, label: t`Ngày nhận lô` },
    ...(received === today ? [] : [{ date: today, label: t`Hôm nay` }]),
  ];
  const custom = !starts.some((s) => s.date === start);
  const row =
    'flex min-h-[50px] w-full cursor-pointer items-center gap-3 border-0 bg-transparent px-4 py-2 text-left hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus';

  return (
    <>
      <CarePanelHeader
        tile={<BookOpen className="h-[22px] w-[22px]" aria-hidden />}
        title={t`Áp dụng phương pháp`}
        sub={`${lot.lot.name} · ${t`${{ heads: lot.heads }} con`}`}
      />
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 pb-5 pt-4">
        <IosSection title={t`Phương pháp`}>
          {methods.length === 0 ? (
            <p className="m-0 px-4 py-3.5 text-[14px] text-ink-muted">
              <Trans>
                Chưa có phương pháp nào.{' '}
                <Link to="/app/lots/methods" className="font-bold text-brand-ink">
                  Tạo phương pháp
                </Link>
              </Trans>
            </p>
          ) : (
            methods.map((m) => (
              <button
                key={m.id}
                type="button"
                role="radio"
                aria-checked={m.id === methodId}
                onClick={() => onMethod(m.id)}
                className={row}
              >
                <span className="flex min-w-0 flex-1 flex-col">
                  <span className="truncate text-[15px] text-ink">{m.name}</span>
                  <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                    {m.lengthDays} <Trans>ngày ·</Trans> {m.phases.length}{' '}
                    <Trans>giai đoạn ·</Trans> {m.lotCount} <Trans>lô đang dùng</Trans>
                  </span>
                </span>
                {m.id === methodId && (
                  <Check className="h-[18px] w-[18px] shrink-0 text-brand-ink" aria-hidden />
                )}
              </button>
            ))
          )}
        </IosSection>

        <IosSection title={t`Ngày 1 bắt đầu từ`}>
          {starts.map((s) => (
            <button
              key={s.label}
              type="button"
              role="radio"
              aria-checked={s.date === start}
              onClick={() => onStart(s.date)}
              className={row}
            >
              <span className="flex-1 text-[15px] text-ink">{s.label}</span>
              <span className="text-[14px] text-ink-muted tabular-nums">{dateLabel(s.date)}</span>
              <span className="w-[18px] shrink-0">
                {s.date === start && (
                  <Check className="h-[18px] w-[18px] text-brand-ink" aria-hidden />
                )}
              </span>
            </button>
          ))}
          <label className={row}>
            <span className="flex-1 text-[15px] text-ink">
              <Trans>Ngày khác</Trans>
            </span>
            <input
              type="date"
              value={start}
              onChange={(e) => e.target.value && onStart(e.target.value)}
              className="border-0 bg-transparent text-[14px] text-ink-muted outline-none tabular-nums"
            />
            <span className="w-[18px] shrink-0">
              {custom && <Check className="h-[18px] w-[18px] text-brand-ink" aria-hidden />}
            </span>
          </label>
        </IosSection>

        {method && sum && (
          <p className="m-0 px-4 text-[13px] leading-5 text-ink-muted">
            {dateLabel(start)} → {dateLabel(addDays(start, method.lengthDays - 1))} · {sum.work}{' '}
            <Trans>việc,</Trans> {sum.marks} <Trans>mốc.</Trans>{' '}
            {day > method.lengthDays
              ? t`Lịch này đã qua hết.`
              : day >= 1
                ? t`Hôm nay là ngày ${day}.`
                : t`Bắt đầu sau ${{ offset: 1 - day }} ngày.`}{' '}
            <Trans>Việc được giao từng ngày ở “Giao việc hôm nay”.</Trans>
          </p>
        )}
        {method && lines.length > 0 && check.data && (
          <IosSection
            title={t`Vật tư cho ${{ days: check.data.days }} ngày · ${{ heads: check.data.heads }} con`}
          >
            {lines.map((x) => {
              const full = x.coveredDays >= check.data!.days;
              return (
                <div key={x.itemId} className="flex items-center gap-3 px-4 py-2.5">
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="truncate text-[15px] text-ink">{x.name}</span>
                    <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
                      <Trans>Lô cần</Trans> {qty(x.need)} {x.unit} <Trans>· còn</Trans>{' '}
                      {qty(x.onHand ?? 0)}
                    </span>
                  </span>
                  {x.blocking ? (
                    <strong className="shrink-0 text-right text-[13px] leading-4 text-[#d70015] dark:text-[#ff6961]">
                      <Trans>
                        Thiếu
                        <br />
                        ngay ngày đầu
                      </Trans>
                    </strong>
                  ) : full ? (
                    <span className="inline-flex shrink-0 items-center gap-1 text-[13.5px] font-bold text-brand-ink">
                      <Check className="h-4 w-4" aria-hidden />

                      <Trans>Đủ</Trans>
                    </span>
                  ) : (
                    <span className="flex shrink-0 flex-col items-end">
                      <strong className="text-[13.5px] text-[#c93400] tabular-nums dark:text-[#ffb340]">
                        <Trans>Đủ</Trans> {x.coveredDays}/{check.data!.days} <Trans>ngày</Trans>
                      </strong>
                      {x.runsOutOn && (
                        <span className="text-[12px] text-ink-muted">
                          <Trans>hết</Trans> {dateLabel(x.runsOutOn)}
                        </span>
                      )}
                    </span>
                  )}
                </div>
              );
            })}
          </IosSection>
        )}
        {method && check.data && lines.length > 0 && (
          <div
            role={blocked || short.length ? 'alert' : 'status'}
            className={`flex flex-col gap-2 rounded-xl px-4 py-3 ${
              blocked
                ? 'bg-[#fff1f0] dark:bg-[#3a1210]'
                : short.length
                  ? 'bg-[#fff6e5] dark:bg-[#3a2a10]'
                  : 'bg-[color-mix(in_srgb,var(--color-brand)_10%,var(--color-surface))]'
            }`}
          >
            <strong
              className={`text-[14.5px] ${blocked ? 'text-[#d70015] dark:text-[#ff6961]' : short.length ? 'text-[#c93400] dark:text-[#ffb340]' : 'text-brand-ink'}`}
            >
              {blocked
                ? t`Chưa áp được: kho thiếu ngay ngày đầu`
                : short.length
                  ? t`Kho đủ ${reach}/${{ days: check.data.days }} ngày · phiếu mua gợi ý`
                  : t`Kho đủ cho cả lịch`}
            </strong>
            {buy.length > 0 && (
              <ul className="m-0 flex list-none flex-col gap-1.5 p-0">
                {buy.map((x) => (
                  <li key={x.itemId} className="flex items-center gap-2 text-[13px] text-ink">
                    <span className="min-w-0 flex-1 truncate">{x.name}</span>
                    <strong className="shrink-0 tabular-nums">
                      Mua {qty(Math.ceil(x.toBuy), 0)} {x.unit}
                    </strong>
                    <Link
                      to={`/app/inventory?item=${x.itemId}&receive=${Math.ceil(x.toBuy)}`}
                      className="inline-flex h-7 shrink-0 items-center rounded-lg bg-brand px-2.5 text-[12px] font-bold text-on-brand no-underline hover:bg-brand-hover"
                    >
                      <Trans>Nhập</Trans>
                    </Link>
                  </li>
                ))}
              </ul>
            )}
            {blocked && (
              <span className="text-[12.5px] text-ink-muted">
                <Trans>Nhập đủ cho ngày đầu rồi áp lại; lô cần có cái ăn ngay từ ngày 1.</Trans>
              </span>
            )}
          </div>
        )}
        {error && (
          <p
            role="alert"
            className="m-0 rounded-xl bg-[#fff1f0] px-4 py-2 text-sm font-semibold text-[#d70015] dark:bg-[#3a1210] dark:text-[#ff6961]"
          >
            {error}
          </p>
        )}
        <div className="mt-auto flex flex-col gap-2">
          <button
            type="button"
            onClick={onApply}
            disabled={!method || busy || blocked || check.isLoading}
            className="inline-flex h-12 cursor-pointer items-center justify-center gap-2 rounded-xl border-0 bg-brand text-[15px] font-bold text-on-brand hover:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-50 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
          >
            <Check className="h-[18px] w-[18px]" strokeWidth={2.6} aria-hidden />
            {busy ? t`Đang áp dụng…` : blocked ? t`Cần nhập kho trước` : t`Áp dụng cho lô`}
          </button>
          {onCancel && (
            <button
              type="button"
              onClick={onCancel}
              className="inline-flex h-11 cursor-pointer items-center justify-center rounded-xl border border-line-strong bg-surface text-sm font-semibold text-ink hover:bg-surface-sunken"
            >
              <Trans>Giữ lịch đang dùng</Trans>
            </button>
          )}
        </div>
      </div>
    </>
  );
};

const LotPlanPage: React.FC = () => {
  const { t } = useLingui();
  const { lotId } = useParams<{ lotId: string }>();
  const navigate = useNavigate();
  const { currentFarmId, isLoading: farmLoading, role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const board = useLotBoard();
  const plans = useCarePlans();
  const methods = useCareTemplates();
  const { apply, patch, remove, edit } = useCarePlanMutations();
  const saveTemplate = useSaveCareTemplate();
  const today = localToday();

  const rows = useMemo(
    () => (board.data ? lotRows(board.data, today).filter((r) => !r.done) : []),
    [board.data, today],
  );
  const lot = rows.find((r) => r.lot.id === lotId) ?? rows[0];
  const plan = lot?.lot.id ? plans.data?.get(lot.lot.id) : undefined;

  // Per lot: whether the owner is picking a (new) method, which one, from which day; and the picked day.
  const [choice, setChoice] = useState<{
    lot: string;
    open: boolean;
    method?: string;
    start?: string;
  } | null>(null);
  const [picked, setPicked] = useState<{ lot: string; day: number } | null>(null);
  const [confirmDialog, ask] = useConfirm();
  const [kind, setKind] = useState<CareTaskKind | 'all'>('all');
  const [editingPhases, setEditingPhases] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // The lot's plan changed from today on: the days a task is added to or changed over, and the change waiting for
  // the name of the lot's own method (the server asks for it the first time the cows' work changes).
  const [repeating, setRepeating] = useState(false);
  const [form, setForm] = useState<{
    lot: string;
    from: number;
    to: number;
    editing?: DraftTask;
  } | null>(null);
  const [fork, setFork] = useState<CarePlanEdit[] | null>(null);
  const [dragTo, setDragTo] = useState<number | null>(null);

  const mine = choice && choice.lot === lot?.lot.id ? choice : null;
  const choosing = !plan || !!mine?.open;
  // Offered first: a shared method, not one another lot was split off onto.
  const methodId =
    mine?.method ??
    plan?.templateId ??
    methods.data?.find((m) => !m.forkedFrom)?.id ??
    methods.data?.[0]?.id;
  const method = methods.data?.find((m) => m.id === methodId);
  // From the lot's arrival, unless the method would already be over by then: an old lot starts today.
  const received = lot?.lot.startDate;
  const start =
    mine?.start ??
    (received && method && daysBetween(received, today) < method.lengthDays ? received : today);
  const shown = choosing ? method : plan;
  const startDate = choosing ? start : (plan?.startDate ?? start);
  const todayDay = daysBetween(startDate, today) + 1;
  const day =
    picked && picked.lot === lot?.lot.id
      ? picked.day
      : Math.max(1, Math.min(shown?.lengthDays ?? 1, todayDay));
  const tasks = useMemo(
    () =>
      shown ? (kind === 'all' ? shown.tasks : shown.tasks.filter((t) => t.kind === kind)) : [],
    [shown, kind],
  );
  const draft = useMemo(
    () => (shown ? asDraft(shown, choosing ? (method?.name ?? '') : plan!.templateName) : null),
    [shown, choosing, method, plan],
  );

  const setMine = (patchIt: Partial<NonNullable<typeof choice>>) =>
    lot?.lot.id && setChoice({ ...(mine ?? { lot: lot.lot.id, open: false }), ...patchIt });

  const doApply = async () => {
    if (!lot?.lot.id || !methodId) return;
    setError(null);
    try {
      await apply.mutateAsync({ lotId: lot.lot.id, templateId: methodId, startDate: start });
      setChoice(null);
      setPicked(null);
    } catch {
      setError(t`Chưa áp dụng được. Thử lại sau.`);
    }
  };

  const savePhases = async (lengthDays: number, phases: CarePhase[], toTemplate: boolean) => {
    if (!lot?.lot.id || !plan) return;
    setError(null);
    try {
      await patch.mutateAsync({ lotId: lot.lot.id, lengthDays, phases });
      const source = methods.data?.find((m) => m.id === plan.templateId);
      if (toTemplate && source) {
        const next = { ...resize(asDraft(source, source.name), lengthDays), phases };
        await saveTemplate.mutateAsync({ id: source.id, body: toInput(next) });
      }
      setEditingPhases(false);
    } catch {
      setError(t`Chưa lưu được giai đoạn. Thử lại sau.`);
      setEditingPhases(false);
    }
  };

  const mineForm = form && form.lot === lot?.lot.id ? form : null;
  // Changes go one by one (a feeding of two meals is two rows); the first that splits the lot off waits for the name
  // of its own method, then the rest follow with it.
  const sendEdits = async (changes: CarePlanEdit[], newMethodName?: string) => {
    if (!lot?.lot.id) return;
    setError(null);
    for (let i = 0; i < changes.length; i++) {
      try {
        await edit.mutateAsync({
          lotId: lot.lot.id,
          ...changes[i],
          newMethodName: newMethodName ?? null,
        });
      } catch (e) {
        if (e instanceof ApiError && e.code === 'CARE_PLAN_NEW_METHOD_NAME_REQUIRED') {
          setFork(changes.slice(i));
          return;
        }
        setFork(null);
        setError(e instanceof ApiError ? e.message : t`Chưa lưu được. Thử lại sau.`);
        return;
      }
    }
    setForm(null);
    setFork(null);
  };
  // A chore's steps (its checklist) are what the work is, not when: changed from one day, they change on every day of
  // that work still ahead, each stretch keeping its own days and rhythm; the picked days then take the rest.
  const stepsEverywhere = (
    was: DraftTask | undefined,
    now: DraftTask | undefined,
  ): CarePlanEdit[] => {
    if (!was || !now || !draft) return [];
    if (JSON.stringify(was.evidence ?? null) === JSON.stringify(now.evidence ?? null)) return [];
    return draft.tasks.flatMap((r) => {
      if (slotOf(r) !== slotOf(was)) return [];
      const step = stepOf(r);
      const from = r.fromDay + Math.max(0, Math.ceil((todayDay - r.fromDay) / step)) * step;
      // Days the picked edit covers get the steps from it.
      if (from > r.toDay || (from >= now.fromDay && r.toDay <= now.toDay)) return [];
      return [
        {
          slot: slotOf(r),
          fromDay: from,
          toDay: r.toDay,
          task: toCareTask({ ...r, fromDay: from, evidence: now.evidence ?? null }),
        },
      ];
    });
  };
  const openAdd = (from: number, to: number) =>
    lot?.lot.id &&
    setForm({ lot: lot.lot.id, from: Math.max(from, todayDay), to: Math.max(to, todayDay) });
  // A row picked on a day changes from that day on (never before today), to its end.
  const openEdit = (task: DraftTask) =>
    lot?.lot.id &&
    setForm({
      lot: lot.lot.id,
      from: Math.max(todayDay, day, task.fromDay),
      to: task.toDay,
      editing: task,
    });
  const dropTask = async (task: DraftTask) => {
    const from = Math.max(todayDay, mineForm?.editing ? mineForm.from : day, task.fromDay);
    if (from > task.toDay) return;
    const ok = await ask({
      title: t`Bỏ việc khỏi lịch lô?`,
      body: (
        <>
          <strong className="text-ink">{task.title}</strong>{' '}
          <Trans>
            từ Ngày {from} đến Ngày {{ toDay: task.toDay }}. Việc chưa làm trong những ngày đó sẽ
            được huỷ.
          </Trans>
        </>
      ),
      confirm: t`Bỏ việc`,
      icon: Trash2,
      danger: true,
    });
    if (ok) void sendEdits([{ slot: slotOf(task), fromDay: from, toDay: task.toDay }]);
  };

  const dropPlan = async () => {
    if (!lot?.lot.id || !plan) return;
    const ok = await ask({
      title: t`Gỡ lịch khỏi lô?`,
      body: (
        <>
          <Trans>Lịch</Trans> <strong className="text-ink">{plan.templateName}</strong>{' '}
          <Trans>sẽ được gỡ khỏi</Trans> <strong className="text-ink">{lot.lot.name}</strong>
          <Trans>. Việc chưa làm của lịch này sẽ được huỷ.</Trans>
        </>
      ),
      confirm: t`Gỡ lịch`,
      icon: Trash2,
      danger: true,
    });
    if (!ok) return;
    await remove.mutateAsync(lot.lot.id);
    setPicked(null);
  };

  if (!farmLoading && !currentFarmId) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<CalendarDays className="h-6 w-6" />}
          title={t`Tài khoản chưa thuộc trang trại nào`}
          description={t`Lịch chăm sóc theo từng lô của trang trại.`}
        />
      </div>
    );
  }

  const icon = (label: string, onClick: () => void, Icon: typeof Pencil, extra = '') => (
    <button
      type="button"
      onClick={onClick}
      aria-label={label}
      title={label}
      className={`${glassRoundClass} ${extra}`}
    >
      <Icon className="h-[18px] w-[18px]" aria-hidden />
    </button>
  );
  const status = !plan
    ? t`Chưa có lịch`
    : todayDay < 1
      ? t`Bắt đầu ${{ startDate: dateLabel(plan.startDate) }}`
      : todayDay > plan.lengthDays
        ? lot && !lot.done && lot.heads > 0
          ? t`Quá hạn phương pháp`
          : t`Đã hết lịch`
        : t`Ngày ${todayDay}/${{ lengthDays: plan.lengthDays }}`;

  return (
    <section
      aria-label={t`Lịch chăm sóc`}
      className="relative isolate flex h-full min-h-0 flex-col bg-ground"
    >
      <h1 className="sr-only">
        <Trans>Lịch chăm sóc</Trans>
      </h1>
      <div
        aria-hidden
        className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
      />
      <LotTabs />
      <QueryState
        isLoading={board.isLoading || plans.isLoading || methods.isLoading}
        error={board.error ?? plans.error ?? methods.error}
        onRetry={() => void Promise.all([board.refetch(), plans.refetch(), methods.refetch()])}
      >
        {!lot ? (
          <div className="flex flex-1 items-center justify-center p-8">
            <EmptyState
              icon={<CalendarDays className="h-6 w-6" />}
              title={t`Chưa có lô nào đang nuôi`}
              description={t`Mở một lô ở “Danh sách lô” rồi áp phương pháp cho lô.`}
            />
          </div>
        ) : (
          <>
            <div className="shrink-0 px-4 pt-3">
              <div
                role="toolbar"
                aria-label={t`Công cụ lịch lô`}
                className={`${glassCardClass} flex flex-wrap items-center gap-2 bg-white/92! p-2 dark:bg-[#111714]/92!`}
              >
                <LotPicker
                  rows={rows}
                  plans={plans.data ?? new Map()}
                  current={lot}
                  today={today}
                  onOpen={(id) => {
                    setError(null);
                    navigate(`/app/lots/plan/${id}`);
                  }}
                />
                <span className="flex min-w-0 flex-col px-2">
                  <strong
                    className={`truncate text-[14px] ${plan ? 'text-ink' : 'text-[#c93400] dark:text-[#ffb340]'}`}
                  >
                    {plan ? `${plan.templateName} · ${status}` : status}
                  </strong>
                  <span className="truncate text-[12.5px] text-ink-muted">
                    {lot.heads} {t`con`}
                    {lot.barnIds.length > 0 && t` · ${{ barnCount: lot.barnIds.length }} chuồng`}
                    {lot.lot.startDate && t` · nhận ${{ startDate: dayMonth(lot.lot.startDate) }}`}
                  </span>
                </span>
                <span className="ml-auto flex shrink-0 items-center gap-1.5">
                  {icon(t`Giao việc hôm nay`, () => navigate('/app/tasks'), ClipboardList)}
                  {owner && plan && !choosing && (
                    <>
                      {icon(t`Sửa số ngày và giai đoạn`, () => setEditingPhases(true), Pencil)}
                      {icon(t`Đổi phương pháp`, () => setMine({ open: true }), CalendarSync)}
                      {icon(
                        t`Gỡ lịch khỏi lô`,
                        () => void dropPlan(),
                        Trash2,
                        'text-[#d70015]! dark:text-[#ff6961]!',
                      )}
                    </>
                  )}
                </span>
              </div>
            </div>

            <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 pt-4 max-lg:auto-rows-max max-lg:overflow-y-auto lg:grid-cols-[minmax(0,1fr)_clamp(300px,30vw,360px)]">
              <section
                aria-label={t`Lịch của lô`}
                className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface`}
              >
                <CarePanelHeader
                  tile={<CalendarDays className="h-[22px] w-[22px]" aria-hidden />}
                  title={
                    shown
                      ? `${dayMonth(startDate)} → ${dayMonth(addDays(startDate, shown.lengthDays - 1))}`
                      : t`Chưa có lịch`
                  }
                  sub={
                    shown
                      ? (choosing ? t`Xem trước · ` : '') +
                        t`${{ lengthDays: shown.lengthDays }} ngày · ${{ phaseCount: shown.phases.length }} giai đoạn · ${{ workCount: totals(shown).work }} việc`
                      : t`Chọn phương pháp ở bên phải`
                  }
                  actions={
                    shown && (
                      <span className="flex items-center gap-2">
                        {!choosing && plan && lot.lot.id && <PlanShortageMenu lotId={lot.lot.id} />}
                        <FilterMenu
                          variant="band"
                          label={t`Lọc loại việc`}
                          value={kind}
                          allKey="all"
                          onChange={setKind}
                          options={[
                            {
                              key: 'all',
                              label: t`Mọi việc`,
                              icon: Layers,
                              count: shown.tasks.length,
                            },
                            ...KIND_ORDER.map((k) => ({
                              key: k,
                              label: KIND[k].label,
                              swatch: KIND[k].color,
                              count: shown.tasks.filter((t) => t.kind === k).length,
                            })),
                          ]}
                        />
                      </span>
                    )
                  }
                />
                <div className="min-h-0 flex-1 overflow-y-auto">
                  {shown ? (
                    <>
                      <CareCalendar
                        flush
                        startDate={startDate}
                        lengthDays={shown.lengthDays}
                        tasks={tasks}
                        phases={shown.phases}
                        selected={
                          new Set(
                            mineForm
                              ? span(mineForm.from, mineForm.to)
                              : dragTo != null
                                ? span(Math.min(day, dragTo), Math.max(day, dragTo))
                                : [day],
                          )
                        }
                        today={todayDay}
                        preview={choosing}
                        onPick={(d, how) => {
                          if (!lot.lot.id) return;
                          if (how === 'range') {
                            setDragTo(d);
                            return;
                          }
                          setPicked({ lot: lot.lot.id, day: d });
                          setDragTo(null);
                          setForm(null);
                        }}
                        onPickRange={
                          owner && plan && !choosing
                            ? (a, b) => {
                                if (!lot.lot.id) return;
                                setPicked({ lot: lot.lot.id, day: a });
                                setDragTo(null);
                                openAdd(a, b);
                              }
                            : undefined
                        }
                        firstOpenDay={owner && plan && !choosing ? todayDay : undefined}
                      />
                    </>
                  ) : (
                    <div className="flex h-full items-center justify-center p-8">
                      <EmptyState
                        icon={<BookOpen className="h-6 w-6" />}
                        title={t`Lô này chưa có lịch chăm sóc`}
                        description={t`Chọn một phương pháp và ngày bắt đầu để xem lịch trước khi áp dụng.`}
                      />
                    </div>
                  )}
                </div>
                {shown && (
                  <p className="m-0 shrink-0 border-t border-line px-4 py-3 text-xs text-ink-muted">
                    {choosing
                      ? t`Việc in nhạt là bản xem trước, chưa áp cho lô · bấm một ngày để xem việc của ngày đó.`
                      : t`Bấm một ngày để xem việc của ngày đó · ô viền xanh là hôm nay.`}
                  </p>
                )}
              </section>

              <aside
                aria-label={choosing ? t`Áp dụng phương pháp` : t`Ngày đang chọn`}
                className={`${panelClass} flex min-h-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]`}
              >
                {choosing ? (
                  owner ? (
                    <ApplyPanel
                      lot={lot}
                      methods={methods.data ?? []}
                      methodId={methodId}
                      start={start}
                      today={today}
                      busy={apply.isPending}
                      error={error}
                      onMethod={(id) => setMine({ method: id })}
                      onStart={(date) => setMine({ start: date })}
                      onApply={() => void doApply()}
                      onCancel={plan ? () => setChoice(null) : undefined}
                    />
                  ) : (
                    <p className="m-0 p-5 text-sm text-ink-muted">
                      <Trans>Lô này chưa có lịch. Chủ trại áp phương pháp cho lô.</Trans>
                    </p>
                  )
                ) : (
                  draft && (
                    <>
                      <CareDayPanel
                        draft={draft}
                        day={day}
                        editable={owner && !!plan && !choosing && day >= todayDay}
                        repeating={repeating}
                        onToggleRepeating={() => setRepeating((r) => !r)}
                        onAdd={() => openAdd(day, day)}
                        onEdit={(task) => openEdit(task)}
                        onRemove={(task) => void dropTask(task)}
                        dateLabel={dateLabel(addDays(startDate, day - 1))}
                      />
                      {error && (
                        <p
                          role="alert"
                          className="m-4 mt-0 rounded-xl bg-[#fff1f0] px-4 py-2 text-sm font-semibold text-[#d70015] dark:bg-[#3a1210] dark:text-[#ff6961]"
                        >
                          {error}
                        </p>
                      )}
                    </>
                  )
                )}
              </aside>
            </div>
          </>
        )}
      </QueryState>

      {confirmDialog}
      {mineForm && plan && lot && (
        <PlanTaskSheet
          key={`${mineForm.editing?.key ?? 'new'}-${mineForm.from}-${mineForm.to}`}
          lotName={lot.lot.name ?? ''}
          heads={lot.heads}
          startDate={plan.startDate}
          lengthDays={plan.lengthDays}
          today={todayDay}
          from={mineForm.from}
          to={mineForm.to}
          editing={mineForm.editing}
          busy={edit.isPending}
          error={error}
          onSave={(tasks) =>
            void sendEdits([
              ...stepsEverywhere(mineForm.editing, tasks[0]),
              ...tasks.map((task, i) => ({
                // A changed row is replaced over its days by the first time; more times are new rows.
                slot: i === 0 && mineForm.editing ? slotOf(mineForm.editing) : null,
                fromDay: task.fromDay,
                toDay: task.toDay,
                task: toCareTask(task),
              })),
            ])
          }
          onRemove={mineForm.editing ? () => void dropTask(mineForm.editing!) : undefined}
          onClose={() => {
            setForm(null);
            setError(null);
          }}
        />
      )}
      {fork && plan && (
        <ForkNameDialog
          method={plan.templateName}
          suggested={plan.newMethodName}
          busy={edit.isPending}
          onSave={(name) => void sendEdits(fork, name)}
          onClose={() => setFork(null)}
        />
      )}
      {editingPhases && plan && lot && (
        <PhaseDialog
          methodName={lot.lot.name ?? ''}
          lengthDays={plan.lengthDays}
          phases={plan.phases}
          lastTaskDay={Math.max(0, ...plan.tasks.map((t) => t.toDay))}
          scope={{
            lot: lot.lot.name ?? '',
            template: methods.data?.find((m) => m.id === plan.templateId)?.name ?? null,
          }}
          onSave={(lengthDays, phases, toTemplate) =>
            void savePhases(lengthDays, phases, toTemplate)
          }
          onClose={() => setEditingPhases(false)}
        />
      )}
    </section>
  );
};

export default LotPlanPage;
