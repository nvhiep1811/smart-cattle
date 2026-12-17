import { useLingui, Trans } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Check, ChevronsUpDown, Minus, Plus, X } from 'lucide-react';
import type { Evidence, EvidenceKind, ReviewLevel } from '@/api/tenant/taskAcceptance';
import { menuItemClass, menuPanelClass } from '@/components/ui/classes';
import { SegmentedTabs } from '@/components/ui/SegmentedTabs';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { useInventory } from '@/hooks/queries/tenant/useInventory';
import { useMedicationDays } from '@/hooks/queries/tenant/useMedications';
import { useTaskTypes } from '@/hooks/queries/tenant/useTaskPlan';
import {
  EVIDENCE_ICON,
  EVIDENCE_LABEL,
  REVIEW_LABEL,
  reviewChoices,
  TYPE_ICON,
  typeLook,
} from '@/modules/tenant/tasks/taskLabels';
import {
  PLAN_TYPE,
  PLAN_TYPES,
  hhmm,
  newKey,
  planTypeOf,
  runs,
  stepOf,
  type DraftTask,
} from '../careCalendar';

/** The steps a method may ask for; the app takes photos only, so no video. */
const KINDS: EvidenceKind[] = ['cam', 'doc', 'kg', 'temp', 'num', 'tag', 'ok'];
/** Types that use a medicine from the stock book, dosed per head. */
const MEDICINE_TYPES = new Set(['vacc', 'deworm', 'treat']);
const LEVEL_TONE: Record<ReviewLevel, string> = {
  auto: 'var(--color-ink-muted)',
  light: '#0f766e',
  verify: '#2563eb',
  strict: '#dc2626',
};

const group =
  'flex flex-col divide-y divide-line rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]';
const summaryReset = 'cursor-pointer list-none [&::-webkit-details-marker]:hidden';

const Stepper: React.FC<{
  label: string;
  value: string;
  /** A muted line under the label, e.g. when the work ends. */
  hint?: string;
  onMinus: () => void;
  onPlus: () => void;
}> = ({ label, value, hint, onMinus, onPlus }) => {
  const { t } = useLingui();
  return (
    <div className="flex items-center justify-between gap-3 px-4 py-2.5">
      <span className="flex min-w-0 flex-col">
        <span className="text-sm text-ink">{label}</span>
        {hint && <span className="truncate text-xs text-ink-muted tabular-nums">{hint}</span>}
      </span>
      <span className="flex shrink-0 items-center gap-2">
        <button
          type="button"
          onClick={onMinus}
          aria-label={t`Giảm ${{ label: label.toLowerCase() }}`}
          className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-line"
        >
          <Minus className="h-4 w-4" aria-hidden />
        </button>
        <span className="min-w-[72px] text-center text-sm font-bold text-ink tabular-nums">
          {value}
        </span>
        <button
          type="button"
          onClick={onPlus}
          aria-label={t`Tăng ${{ label: label.toLowerCase() }}`}
          className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-line"
        >
          <Plus className="h-4 w-4" aria-hidden />
        </button>
      </span>
    </div>
  );
};

/** "06:00" + 30 minutes → "06:30", wrapping past midnight. */
const endOf = (time: string, minutes: number) => {
  const [h, m] = time.split(':').map(Number);
  const end = (((h * 60 + m + minutes) % 1440) + 1440) % 1440;
  return `${String(Math.floor(end / 60)).padStart(2, '0')}:${String(end % 60).padStart(2, '0')}`;
};

interface CareTaskFormProps {
  /** Picked days for new tasks; one task is made per run of consecutive days and per time. */
  days?: number[];
  /** A task being edited instead. */
  editing?: DraftTask;
  lengthDays: number;
  onSubmit: (tasks: DraftTask[]) => void;
  onDelete?: () => void;
  onCancel: () => void;
  /** The task types offered (a treatment protocol offers only veterinary work); all plan types by default. */
  types?: readonly string[];
  /** A medicine may be dosed by the cow's weight (per 10 kg) as well as per head: treatment protocols. */
  byWeight?: boolean;
}

/**
 * Adds a fixed task to the picked days or edits one (design: Việc mới / TaskNew): the shared task type and how the
 * owner reviews it, its name, times, minutes and amount, then "Cần nộp khi xong": what the worker turns in to have
 * it accepted (the type's list, which the owner can trim, extend or make optional). It all goes with the task to
 * the work task it becomes.
 */
export const CareTaskForm: React.FC<CareTaskFormProps> = ({
  days = [],
  editing,
  lengthDays,
  onSubmit,
  onDelete,
  onCancel,
  types = PLAN_TYPES,
  byWeight = false,
}) => {
  const { t } = useLingui();
  const catalog = useTaskTypes().data;
  const [type, setType] = useState<string>(editing ? planTypeOf(editing) : types[0]);
  const [level, setLevel] = useState<ReviewLevel | null>(editing?.reviewLevel ?? null);
  // null: the type's own list, until the owner changes it.
  const [evidence, setEvidence] = useState<Evidence[] | null>(editing?.evidence ?? null);
  const [title, setTitle] = useState(editing?.title ?? PLAN_TYPE[types[0]].title);
  // A medicine's dose per head, or per 10 kg of the cow (worked out from its last weighing when applied).
  const [per, setPer] = useState<'con' | '10kg'>(editing?.unit?.endsWith('/10kg') ? '10kg' : 'con');
  const [times, setTimes] = useState<string[]>(editing ? [hhmm(editing.time)] : ['06:00']);
  const [minutes, setMinutes] = useState(editing?.durationMinutes ?? 30);
  const [amount, setAmount] = useState(editing?.quantity ?? 0);
  const [feedId, setFeedId] = useState(editing?.feedTypeId ?? '');
  const [medicineId, setMedicineId] = useState(editing?.medicationId ?? '');
  const stock = useInventory().data ?? [];
  const medDays = useMedicationDays();
  // A ration is whole bags a head each meal, so only feed counted in bags is offered (the server holds the same rule).
  const feeds = stock.filter((i) => i.kind === 'FEED' && i.unit.trim().toLowerCase() === 'bao');
  const medicines = stock.filter((i) => i.kind === 'MEDICATION');
  const [from, setFrom] = useState(editing?.fromDay ?? 1);
  const [to, setTo] = useState(editing?.toDay ?? lengthDays);
  // Every N days; the server ends the task on the last time it falls on.
  const [step, setStep] = useState(editing ? stepOf(editing) : 1);
  const [newLabel, setNewLabel] = useState('');
  const [newKind, setNewKind] = useState<EvidenceKind>('cam');
  const { ref: typeRef, close: closeType, onToggle: toggleType } = useDetailsDismiss();
  const { ref: levelRef, close: closeLevel, onToggle: toggleLevel } = useDetailsDismiss();
  const { ref: stockRef, close: closeStock, onToggle: toggleStock } = useDetailsDismiss();

  const typeDef = catalog?.types.find((t) => t.key === type);
  const look = typeLook(catalog, type);
  const TypeIcon = TYPE_ICON[type] ?? TYPE_ICON.other;
  const items = evidence ?? typeDef?.evidence ?? [];
  const review = level ?? typeDef?.reviewLevel ?? 'auto';
  const required = items.filter((e) => !e.optional).length;
  const kind = PLAN_TYPE[type]?.kind ?? editing?.kind ?? 'CARE';
  // What the task draws from the stock book: a feed in whole bags a head, or a medicine in its own unit per head.
  const usesFeed = type === 'feed';
  const usesMedicine = MEDICINE_TYPES.has(type);
  const medicine = medicines.find((m) => m.itemId === medicineId);
  const doseUnit = usesFeed ? 'bao/con' : `${medicine?.unit ?? 'ml'}/${byWeight ? per : 'con'}`;
  // By weight, labels read per 10 kg in tenths (Ivermectin 1 ml/50 kg = 0,2 ml/10kg).
  const doseStep = usesFeed
    ? 1
    : byWeight && per === '10kg'
      ? 0.1
      : medicine?.unit === 'ml'
        ? 0.5
        : 1;
  const choices = usesFeed ? feeds : medicines;
  const pickedId = usesFeed ? feedId : medicineId;
  const picked = choices.find((i) => i.itemId === pickedId);

  const pickType = (next: string) => {
    // Keep a name the owner typed; swap only the default one.
    if (title.trim() === '' || title === PLAN_TYPE[type]?.title) setTitle(PLAN_TYPE[next].title);
    setType(next);
    setEvidence(null);
    setLevel(null);
  };
  const editItems = (fn: (list: Evidence[]) => Evidence[]) => setEvidence(fn(items));
  const addItem = () => {
    const label = newLabel.trim();
    if (!label || items.length >= 12) return;
    editItems((list) => [...list, { kind: newKind, label, optional: false }]);
    setNewLabel('');
  };

  const clampDay = (n: number) => Math.max(1, Math.min(lengthDays, Math.round(n) || 1));
  const count = editing ? to - from + 1 : days.length;
  const canSave = title.trim() !== '' && times.length > 0 && count > 0 && (!editing || from <= to);

  const submit = () => {
    if (!canSave) return;
    const base = {
      kind,
      type,
      reviewLevel: level,
      evidence,
      title: title.trim(),
      durationMinutes: minutes,
      quantity: (usesFeed || usesMedicine) && amount > 0 ? amount : null,
      unit: (usesFeed || usesMedicine) && amount > 0 ? doseUnit : null,
      feedTypeId: usesFeed && feedId ? feedId : null,
      medicationId: usesMedicine && medicineId ? medicineId : null,
    };
    const spans: [number, number][] = editing ? [[from, to]] : runs(days);
    onSubmit(
      spans.flatMap(([a, b]) =>
        times.map((time, i) => ({
          ...base,
          key: editing && i === 0 && spans.length === 1 ? editing.key : newKey(),
          time,
          fromDay: a,
          toDay: b,
          everyDays: editing && step > 1 ? step : null,
        })),
      ),
    );
  };

  // The sheet's two groups, from the server's subject of each type: work on the cows, then site checklists.
  const subjectOf = (k: string) => catalog?.types.find((t) => t.key === k)?.subject;
  const groups = [
    { key: 'cow', name: t`Bò` },
    { key: 'site', name: t`Cơ sở vật chất` },
  ].filter((g) => types.some((k) => subjectOf(k) === g.key));

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      {/* Fields scroll; the add / cancel buttons stay pinned under them. */}
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-4 pb-5 pt-4">
        <div className={group}>
          {/* The task type, as on "Việc mới": tile, name, its group, a chooser. */}
          <details ref={typeRef} onToggle={toggleType} className="relative">
            <summary
              className={`${summaryReset} flex items-center gap-3 px-4 py-3 hover:bg-surface-sunken`}
            >
              <span
                aria-hidden
                style={{
                  color: look.color,
                  background: `color-mix(in srgb, ${look.color} 12%, var(--color-surface))`,
                }}
                className="inline-flex h-10 w-10 shrink-0 items-center justify-center rounded-[11px]"
              >
                <TypeIcon className="h-5 w-5" />
              </span>
              <span className="flex min-w-0 flex-1 flex-col">
                <strong className="truncate text-[16px] text-ink">{look.name}</strong>
                <span className="truncate text-[13px] text-ink-muted">{look.group}</span>
              </span>
              <ChevronsUpDown className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
            </summary>
            <div
              role="menu"
              aria-label={t`Loại việc`}
              className={`${menuPanelClass} left-0 right-0 max-h-[360px] overflow-y-auto`}
            >
              {groups.map((g) => (
                <React.Fragment key={g.key}>
                  <span className="px-3 pb-1 pt-2 text-[11.5px] font-bold uppercase tracking-[.07em] text-ink-muted">
                    {g.name}
                  </span>
                  {types
                    .filter((k) => subjectOf(k) === g.key)
                    .map((k) => {
                      const t = catalog!.types.find((x) => x.key === k)!;
                      const Icon = TYPE_ICON[k] ?? TYPE_ICON.other;
                      return (
                        <button
                          key={k}
                          type="button"
                          role="menuitemradio"
                          aria-checked={k === type}
                          onClick={() => {
                            closeType();
                            pickType(k);
                          }}
                          className={`${menuItemClass} ${k === type ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)] text-brand-ink' : 'bg-transparent text-ink'}`}
                        >
                          <Icon
                            className="h-4 w-4 shrink-0"
                            style={{ color: typeLook(catalog, k).color }}
                            aria-hidden
                          />
                          <span className="flex-1 truncate">{t.name}</span>
                          <span className="flex shrink-0 items-center gap-1 text-ink-muted">
                            {t.evidence.map((e, i) => {
                              const E = EVIDENCE_ICON[e.kind];
                              return <E key={i} className="h-3.5 w-3.5" aria-label={e.label} />;
                            })}
                          </span>
                        </button>
                      );
                    })}
                </React.Fragment>
              ))}
            </div>
          </details>
          <details ref={levelRef} onToggle={toggleLevel} className="relative">
            <summary
              className={`${summaryReset} flex items-center justify-between gap-3 px-4 py-3 hover:bg-surface-sunken`}
            >
              <span className="text-[15px] text-ink">
                <Trans>Duyệt</Trans>
              </span>
              <span
                className="inline-flex items-center gap-2 text-[15px]"
                style={{ color: LEVEL_TONE[review] }}
              >
                <span
                  aria-hidden
                  className="h-2 w-2 rounded-full"
                  style={{ background: LEVEL_TONE[review] }}
                />
                {REVIEW_LABEL[review]}
              </span>
            </summary>
            <div
              role="menu"
              aria-label={t`Mức duyệt`}
              className={`${menuPanelClass} right-0 w-[220px]`}
            >
              {reviewChoices(type, typeDef?.reviewLevel).map((l) => (
                <button
                  key={l}
                  type="button"
                  role="menuitemradio"
                  aria-checked={l === review}
                  onClick={() => {
                    closeLevel();
                    setLevel(l);
                  }}
                  className={`${menuItemClass} bg-transparent text-ink`}
                >
                  <span
                    aria-hidden
                    className="h-2 w-2 rounded-full"
                    style={{ background: LEVEL_TONE[l] }}
                  />
                  <span className="flex-1">{REVIEW_LABEL[l]}</span>
                  {l === review && <Check className="h-4 w-4 text-brand-ink" aria-hidden />}
                </button>
              ))}
            </div>
          </details>
        </div>

        {/* No overflow clip here: the stock menu opens out of this group. */}
        <div className={group}>
          <label className="flex items-center justify-between gap-3 px-4 py-2.5">
            <span className="shrink-0 text-sm text-ink">
              <Trans>Tên việc</Trans>
            </span>
            <input
              value={title}
              placeholder={t`Nhập tên việc`}
              maxLength={120}
              onChange={(e) => setTitle(e.target.value)}
              className="min-w-0 flex-1 border-0 bg-transparent text-right text-sm font-semibold text-ink outline-none"
            />
          </label>
          <div className="flex flex-wrap items-center justify-between gap-2 px-4 py-2.5">
            <span className="text-sm text-ink">
              <Trans>Giờ bắt đầu</Trans>
            </span>
            <span className="flex flex-wrap items-center justify-end gap-1.5">
              {times.map((time, i) => (
                <span
                  key={i}
                  className="inline-flex h-8 items-center gap-1 rounded-lg bg-surface-sunken pl-2 pr-1"
                >
                  <input
                    type="time"
                    value={time}
                    onChange={(e) => setTimes(times.map((x, j) => (j === i ? e.target.value : x)))}
                    aria-label={t`Giờ bắt đầu ${{ number: i + 1 }}`}
                    className="border-0 bg-transparent text-sm font-bold text-ink outline-none tabular-nums"
                  />
                  {times.length > 1 && !editing && (
                    <button
                      type="button"
                      onClick={() => setTimes(times.filter((_, j) => j !== i))}
                      aria-label={t`Bỏ giờ này`}
                      className="inline-flex h-6 w-6 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-ink-muted hover:text-ink"
                    >
                      <X className="h-3.5 w-3.5" aria-hidden />
                    </button>
                  )}
                </span>
              ))}
              {!editing && (
                <button
                  type="button"
                  onClick={() => setTimes([...times, '12:00'])}
                  className="inline-flex h-8 cursor-pointer items-center gap-1 rounded-lg border-0 bg-transparent px-2 text-sm font-bold text-brand-ink hover:bg-surface-sunken"
                >
                  <Plus className="h-3.5 w-3.5" aria-hidden />

                  <Trans>Giờ</Trans>
                </button>
              )}
            </span>
          </div>
          <Stepper
            label={t`Thời lượng`}
            value={t`${minutes} phút`}
            hint={
              times.some(Boolean)
                ? t`xong ${{
                    endTimes: times
                      .filter(Boolean)
                      .map((at) => endOf(at, minutes))
                      .join(', '),
                  }}`
                : undefined
            }
            onMinus={() => setMinutes(Math.max(5, minutes - 5))}
            onPlus={() => setMinutes(Math.min(1440, minutes + 5))}
          />
          {(usesFeed || usesMedicine) && (
            <>
              <details ref={stockRef} onToggle={toggleStock} className="relative">
                <summary
                  className={`${summaryReset} flex items-center justify-between gap-3 px-4 py-2.5 hover:bg-surface-sunken`}
                >
                  <span className="shrink-0 text-sm text-ink">
                    {usesFeed ? t`Thức ăn` : t`Thuốc`}
                  </span>
                  <span className="inline-flex min-w-0 items-center gap-1.5">
                    <span
                      className={`truncate text-sm font-semibold ${picked ? 'text-ink' : 'text-ink-placeholder'}`}
                    >
                      {picked?.name ?? t`Chọn trong kho`}
                    </span>
                    <ChevronsUpDown className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
                  </span>
                </summary>
                <div
                  role="menu"
                  aria-label={usesFeed ? t`Thức ăn trong kho` : t`Thuốc trong kho`}
                  className={`${menuPanelClass} right-2 w-[280px]`}
                >
                  <span className="px-3 pb-1 pt-1.5 text-[11.5px] font-bold uppercase tracking-[.07em] text-ink-muted">
                    {usesFeed ? t`Thức ăn` : t`Thuốc, vắc-xin`} trong kho
                  </span>
                  {choices.length === 0 && (
                    <span className="px-3 py-2 text-[13px] text-ink-placeholder">
                      <Trans>Kho chưa có mặt hàng nào.</Trans>
                    </span>
                  )}
                  {choices.map((i) => {
                    const on = i.itemId === pickedId;
                    const d = usesFeed ? undefined : medDays.get(i.itemId);
                    return (
                      <button
                        key={i.itemId}
                        type="button"
                        role="menuitemradio"
                        aria-checked={on}
                        onClick={() => {
                          closeStock();
                          (usesFeed ? setFeedId : setMedicineId)(i.itemId);
                        }}
                        className={`${menuItemClass} h-auto py-2 ${on ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)] text-brand-ink' : 'bg-transparent text-ink'}`}
                      >
                        <span className="flex min-w-0 flex-1 flex-col">
                          <span className="truncate">{i.name}</span>
                          <span className="text-xs font-medium text-ink-muted tabular-nums">
                            {i.onHand != null
                              ? t`còn ${{ onHand: i.onHand.toLocaleString('vi-VN', { maximumFractionDigits: 1 }) }} ${{ unit: i.unit }}`
                              : t`chưa có số tồn`}
                            {d != null && t` · phân rã ${d} ngày`}
                          </span>
                        </span>
                        {on && <Check className="h-4 w-4 shrink-0" aria-hidden />}
                      </button>
                    );
                  })}
                  {pickedId && (
                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => {
                        closeStock();
                        (usesFeed ? setFeedId : setMedicineId)('');
                      }}
                      className={`${menuItemClass} bg-transparent text-ink-muted`}
                    >
                      <Trans>Bỏ chọn</Trans>
                    </button>
                  )}
                </div>
              </details>
              {byWeight && usesMedicine && (
                <div className="flex items-center justify-between gap-3 px-4 py-2.5">
                  <span className="text-sm text-ink">
                    <Trans>Tính liều</Trans>
                  </span>
                  <SegmentedTabs
                    label={t`Tính liều`}
                    value={per}
                    onChange={setPer}
                    tabs={[
                      { key: 'con', label: t`Mỗi con` },
                      { key: '10kg', label: t`Mỗi 10 kg` },
                    ]}
                  />
                </div>
              )}
              <Stepper
                label={usesFeed ? t`Định lượng` : t`Liều`}
                value={amount > 0 ? `${amount.toLocaleString('vi-VN')} ${doseUnit}` : t`Không ghi`}
                onMinus={() => setAmount(Math.max(0, Math.round((amount - doseStep) * 10) / 10))}
                onPlus={() => setAmount(Math.round((amount + doseStep) * 10) / 10)}
              />
            </>
          )}
          {editing && (
            <div className="flex items-center justify-between gap-3 px-4 py-2.5">
              <span className="text-sm text-ink">
                <Trans>Ngày</Trans>
              </span>
              <span className="flex items-center gap-1.5 text-sm font-bold text-ink tabular-nums">
                <input
                  type="number"
                  min={1}
                  max={lengthDays}
                  value={from}
                  onChange={(e) => setFrom(clampDay(Number(e.target.value)))}
                  aria-label={t`Từ ngày`}
                  className="w-14 rounded-lg border-0 bg-surface-sunken px-2 py-1 text-center outline-none"
                />
                →
                <input
                  type="number"
                  min={1}
                  max={lengthDays}
                  value={to}
                  onChange={(e) => setTo(clampDay(Number(e.target.value)))}
                  aria-label={t`Đến ngày`}
                  className="w-14 rounded-lg border-0 bg-surface-sunken px-2 py-1 text-center outline-none"
                />
              </span>
            </div>
          )}
          {editing && to > from && (
            <Stepper
              label={t`Lặp`}
              value={t`mỗi ${step} ngày`}
              onMinus={() => setStep(Math.max(1, step - 1))}
              onPlus={() => setStep(Math.min(Math.max(1, to - from), step + 1))}
            />
          )}
        </div>

        {/* "Cần nộp khi xong": what the worker turns in for the task to be accepted. */}
        <section className="flex flex-col gap-1.5">
          <div className="flex items-baseline justify-between px-4 text-[13px] font-semibold text-ink-muted">
            <h3 className="m-0 text-[13px] font-semibold">
              <Trans>Cần nộp khi xong</Trans>
            </h3>
            <span className="tabular-nums">
              {required} <Trans>bắt buộc</Trans>
              {items.length > required &&
                t` · ${{ optionalCount: items.length - required }} tuỳ chọn`}
            </span>
          </div>
          <div className={`${group} overflow-hidden`}>
            {items.map((e, i) => {
              const Icon = EVIDENCE_ICON[e.kind];
              return (
                <div key={i} className="flex items-center gap-3 px-4 py-2.5">
                  <span
                    aria-hidden
                    className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] bg-surface-sunken text-ink-muted"
                  >
                    <Icon className="h-[18px] w-[18px]" />
                  </span>
                  <span className="min-w-0 flex-1 truncate text-[15px] text-ink">{e.label}</span>
                  <button
                    type="button"
                    aria-pressed={e.optional}
                    title={t`Bấm để đổi bắt buộc / tuỳ chọn`}
                    onClick={() =>
                      editItems((list) =>
                        list.map((x, j) => (j === i ? { ...x, optional: !x.optional } : x)),
                      )
                    }
                    className="shrink-0 cursor-pointer rounded-md border-0 bg-transparent px-1 text-[14px] text-ink-muted hover:text-ink"
                  >
                    {EVIDENCE_LABEL[e.kind]}
                    {e.optional && t` · tuỳ chọn`}
                  </button>
                  <button
                    type="button"
                    onClick={() => editItems((list) => list.filter((_, j) => j !== i))}
                    aria-label={t`Bỏ ${{ label: e.label }}`}
                    className="inline-flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 bg-transparent text-ink-muted hover:text-[#d70015]"
                  >
                    <X className="h-4 w-4" aria-hidden />
                  </button>
                </div>
              );
            })}
            <div className="flex flex-col gap-2.5 px-4 py-3">
              <span className="flex items-center gap-2">
                <input
                  value={newLabel}
                  maxLength={80}
                  onChange={(e) => setNewLabel(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter') {
                      e.preventDefault();
                      addItem();
                    }
                  }}
                  placeholder={t`Nhập tên mục`}
                  aria-label={t`Tên mục cần nộp`}
                  className="h-9 min-w-0 flex-1 border-0 bg-transparent text-[15px] text-ink outline-none placeholder:text-ink-placeholder"
                />
                <button
                  type="button"
                  onClick={addItem}
                  disabled={!newLabel.trim() || items.length >= 12}
                  className="inline-flex h-9 shrink-0 cursor-pointer items-center rounded-[10px] border-0 bg-brand px-4 text-sm font-bold text-on-brand hover:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-40"
                >
                  <Trans>Thêm</Trans>
                </button>
              </span>
              <span
                role="radiogroup"
                aria-label={t`Loại minh chứng`}
                className="grid grid-cols-7 gap-0.5 rounded-[10px] bg-surface-sunken p-0.5"
              >
                {KINDS.map((k) => {
                  const Icon = EVIDENCE_ICON[k];
                  const on = k === newKind;
                  return (
                    <button
                      key={k}
                      type="button"
                      role="radio"
                      aria-checked={on}
                      aria-label={EVIDENCE_LABEL[k]}
                      title={EVIDENCE_LABEL[k]}
                      onClick={() => setNewKind(k)}
                      className={`inline-flex h-8 min-w-0 cursor-pointer items-center justify-center rounded-lg border-0 disabled:cursor-not-allowed disabled:opacity-35 ${
                        on
                          ? 'bg-surface text-ink shadow-[0_1px_2px_rgba(0,0,0,.08),0_0_0_1px_var(--color-line)]'
                          : 'bg-transparent text-ink-muted hover:text-ink'
                      }`}
                    >
                      <Icon className="h-4 w-4" aria-hidden />
                    </button>
                  );
                })}
              </span>
            </div>
          </div>
        </section>
      </div>

      <div className="flex shrink-0 flex-col gap-2 border-t border-line px-4 pb-4 pt-3">
        <button
          type="button"
          onClick={submit}
          disabled={!canSave}
          className="inline-flex h-11 cursor-pointer items-center justify-center gap-2 rounded-xl border-0 bg-brand text-sm font-bold text-on-brand hover:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-50 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
        >
          {editing ? (
            t`Lưu việc`
          ) : (
            <>
              <Plus className="h-4 w-4" strokeWidth={2.4} aria-hidden />
              <Trans>Thêm</Trans> {title.trim() || t`việc`} <Trans>vào</Trans> {count}{' '}
              <Trans>ngày</Trans>
            </>
          )}
        </button>
        <span className="flex gap-2">
          <button
            type="button"
            onClick={onCancel}
            className="inline-flex h-10 flex-1 cursor-pointer items-center justify-center rounded-xl border border-line-strong bg-surface text-sm font-semibold text-ink hover:bg-surface-sunken"
          >
            <Trans>Huỷ</Trans>
          </button>
          {onDelete && (
            <button
              type="button"
              onClick={onDelete}
              className="inline-flex h-10 flex-1 cursor-pointer items-center justify-center rounded-xl border border-line-strong bg-surface text-sm font-semibold text-[#d70015] hover:bg-surface-sunken dark:text-[#ff6961]"
            >
              <Trans>Xoá việc</Trans>
            </button>
          )}
        </span>
      </div>
    </div>
  );
};
