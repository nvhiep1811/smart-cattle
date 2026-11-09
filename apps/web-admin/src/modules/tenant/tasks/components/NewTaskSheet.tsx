import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { Check, ChevronLeft, ChevronRight, ChevronsUpDown, MoveRight, X } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { Evidence, EvidenceKind, ReviewLevel } from '@/api/tenant/taskAcceptance';
import { menuItemClass, menuPanelClass } from '@/components/ui/classes';
import { Dialog } from '@/components/ui/Dialog';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useCreateDayTask, useTaskTypes } from '@/hooks/queries/tenant/useTaskPlan';
import { DAY_END, clashOf, clock, freeOf, hm, linePct, windowOf, type Person } from '../dayModel';
import {
  EVIDENCE_ICON,
  EVIDENCE_LABEL,
  REVIEW_LABEL,
  TYPE_ICON,
  duration,
  typeLook,
} from '../taskLabels';
import { PersonMark } from './TeamFreePanel';

const KINDS: EvidenceKind[] = ['cam', 'vid', 'doc', 'kg', 'temp', 'num', 'tag', 'ok'];
const LEVELS: ReviewLevel[] = ['auto', 'light', 'verify', 'strict'];
const LEVEL_TONE: Record<ReviewLevel, string> = {
  auto: '#8e8e93',
  light: '#0f766e',
  verify: '#b45309',
  strict: '#be123c',
};
const group =
  'flex flex-col divide-y divide-line rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]';
const summaryReset = 'cursor-pointer list-none [&::-webkit-details-marker]:hidden';
const STEP = 15;
const local = (date: string, minute: number) => `${date}T${clock(minute)}:00`;

/** A big "14:00" with ‹ › in 15-minute steps. */
const TimeStep: React.FC<{
  label: string;
  value: number;
  min: number;
  max: number;
  onChange: (v: number) => void;
  align?: 'start' | 'end';
}> = ({ label, value, min, max, onChange, align = 'start' }) => {
  const { t } = useLingui();
  return (
    <span className={`flex flex-col gap-1.5 ${align === 'end' ? 'items-end' : ''}`}>
      <span className="text-[13px] font-semibold text-ink-muted">{label}</span>
      <span className="flex items-center gap-2">
        <button
          type="button"
          aria-label={t`${label} sớm hơn`}
          disabled={value - STEP < min}
          onClick={() => onChange(value - STEP)}
          className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-line disabled:cursor-not-allowed disabled:opacity-40"
        >
          <ChevronLeft className="h-4 w-4" aria-hidden />
        </button>
        <strong className="w-[92px] text-center text-[30px] font-bold leading-9 tracking-[-0.02em] text-ink tabular-nums">
          {clock(value)}
        </strong>
        <button
          type="button"
          aria-label={t`${label} muộn hơn`}
          disabled={value + STEP > max}
          onClick={() => onChange(value + STEP)}
          className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-line disabled:cursor-not-allowed disabled:opacity-40"
        >
          <ChevronRight className="h-4 w-4" aria-hidden />
        </button>
      </span>
    </span>
  );
};

const errorText = (e: unknown) => {
  if (!(e instanceof ApiError)) return t`Không giao được. Kiểm tra kết nối rồi thử lại.`;
  if (e.code === 'WORK_TASK_TIME_CONFLICT')
    return t`Người này đã có việc trùng giờ. Đổi giờ hoặc người.`;
  if (e.code === 'WORK_TASK_TIME_UNVERIFIED')
    return t`Lịch của người này chưa rõ giờ. Chọn người khác.`;
  if (e.status === 403) return t`Chỉ chủ trại được giao việc.`;
  if (e.status === 400) return t`Kiểm tra lại giờ: không bắt đầu trong quá khứ, không quá 24 giờ.`;
  return t`Không giao được. Thử lại sau.`;
};

/**
 * "Việc mới" (design TaskNew): one task of the day for one worker. Its type from the shared taxonomy (with its group),
 * the review level, the place, what to turn in when done, its name and note, start and end in 15-minute steps with
 * the length between, the deadline, and the person's day as a line with the new task on it; the button says who,
 * when and by when. The task is made with its evidence list, so the field app asks for exactly that.
 */
export const NewTaskSheet: React.FC<{
  date: string;
  nowMin: number | null;
  people: Person[];
  workerId?: string;
  /** Start minute, e.g. the free time it was opened from. */
  start?: number;
  onClose: () => void;
  onDone?: (text: string) => void;
}> = ({ date, nowMin, people, workerId, start: startAt, onClose, onDone }) => {
  const { t } = useLingui();
  const catalog = useTaskTypes().data;
  const barns = useBarnOverview().data?.barns ?? [];
  const create = useCreateDayTask();
  const { ref: refType, close: closeType, onToggle: toggleType } = useDetailsDismiss();
  const { ref: refLevel, close: closeLevel, onToggle: toggleLevel } = useDetailsDismiss();
  const { ref: refArea, close: closeArea, onToggle: toggleArea } = useDetailsDismiss();
  const { ref: refWho, close: closeWho, onToggle: toggleWho } = useDetailsDismiss();

  const first =
    startAt != null
      ? Math.ceil(startAt / STEP) * STEP
      : Math.ceil(Math.max(nowMin ?? 7 * 60, 6 * 60) / STEP) * STEP;
  const [type, setType] = useState('repair');
  const [level, setLevel] = useState<ReviewLevel | null>(null);
  const [evidence, setEvidence] = useState<Evidence[] | null>(null);
  const [title, setTitle] = useState('');
  const [note, setNote] = useState('');
  const [barnId, setBarnId] = useState('');
  const [who, setWho] = useState(workerId ?? '');
  const [start, setStart] = useState(Math.min(first, 23 * 60));
  const [end, setEnd] = useState(Math.min(first + 60, 23 * 60 + 45));
  const [due, setDue] = useState<number | null>(null);
  const [newLabel, setNewLabel] = useState('');
  const [newKind, setNewKind] = useState<EvidenceKind>('cam');

  const look = typeLook(catalog, type);
  const TypeIcon = TYPE_ICON[type] ?? TYPE_ICON.other;
  const def = catalog?.types.find((t) => t.key === type);
  const review = level ?? def?.reviewLevel ?? 'auto';
  const items = evidence ?? def?.evidence ?? [];
  const person = people.find((p) => p.id === who);
  const deadline = Math.max(due ?? DAY_END, end);
  const clash = person ? clashOf(person, start, end) : undefined;
  const win = windowOf(nowMin);
  const barn = barns.find((b) => b.id === barnId);
  const name = title.trim() || look.name;

  const groups = useMemo(
    () =>
      (catalog?.groups ?? []).map((g) => ({
        ...g,
        types: (catalog?.types ?? []).filter((t) => t.group === g.key),
      })),
    [catalog],
  );

  const pickType = (k: string) => {
    setType(k);
    setLevel(null);
    setEvidence(null);
  };
  const editItems = (fn: (list: Evidence[]) => Evidence[]) => setEvidence(fn(items));
  const addItem = () => {
    const label = newLabel.trim();
    if (!label || items.length >= 12) return;
    editItems((list) => [...list, { kind: newKind, label, optional: false }]);
    setNewLabel('');
  };

  const canSave = !!who && end > start && !create.isPending;
  const submit = async () => {
    if (!canSave) return;
    try {
      await create.mutateAsync({
        task: {
          title: name,
          description: [barn?.name, note.trim()].filter(Boolean).join(' · ') || null,
          scheduledAt: local(date, start),
          busyUntil: local(date, end),
          dueAt: local(date, deadline),
          priority: 'NORMAL',
          assignedMembershipId: who,
        },
        spec: { taskType: type, reviewLevel: level, evidence },
      });
      onDone?.(t`Đã giao “${name}” cho ${person?.short ?? ''} lúc ${clock(start)}.`);
      document.querySelector<HTMLDialogElement>('dialog[open]')?.close();
    } catch {
      // Shown above the button from create.error.
    }
  };

  return (
    <Dialog
      title={t`Việc mới`}
      onClose={onClose}
      width="580px"
      height="min(860px, calc(100dvh - 32px))"
      bodyFlush
      footer={
        <div className="flex w-full flex-col gap-2">
          {create.error != null && (
            <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
              {errorText(create.error)}
            </p>
          )}
          <button
            type="button"
            disabled={!canSave}
            onClick={() => void submit()}
            className="inline-flex h-12 w-full cursor-pointer items-center justify-center gap-2 rounded-xl border-0 bg-brand px-4 text-[15px] font-bold text-on-brand hover:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-50"
          >
            {create.isPending ? (
              t`Đang giao…`
            ) : person ? (
              <>
                Giao cho {person.short}
                <span className="font-semibold text-on-brand/80 tabular-nums">
                  · {clock(start)} – {clock(end)} <Trans>· hạn</Trans> {clock(deadline)}
                </span>
              </>
            ) : (
              t`Chọn người làm`
            )}
          </button>
        </div>
      }
    >
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))] px-5 pb-5 pt-4">
        <div className={group}>
          <details ref={refType} onToggle={toggleType} className="relative">
            <summary
              className={`${summaryReset} flex items-center gap-3 px-4 py-3 hover:bg-surface-sunken`}
            >
              <span
                aria-hidden
                style={{
                  color: look.color,
                  background: `color-mix(in srgb, ${look.color} 12%, var(--color-surface))`,
                }}
                className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-[12px]"
              >
                <TypeIcon className="h-5 w-5" />
              </span>
              <span className="flex min-w-0 flex-1 flex-col">
                <strong className="truncate text-[17px] text-ink">{look.name}</strong>
                <span className="truncate text-[13.5px] text-ink-muted">{look.group}</span>
              </span>
              <ChevronsUpDown className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
            </summary>
            <div
              role="menu"
              aria-label={t`Loại việc`}
              className={`${menuPanelClass} left-0 right-0 max-h-[380px] overflow-y-auto`}
            >
              {groups.map((g) => (
                <React.Fragment key={g.key}>
                  <span className="px-3 pb-1 pt-2 text-[11.5px] font-bold uppercase tracking-[.07em] text-ink-muted">
                    {g.name}
                  </span>
                  {g.types.map((t) => {
                    const Icon = TYPE_ICON[t.key] ?? TYPE_ICON.other;
                    return (
                      <button
                        key={t.key}
                        type="button"
                        role="menuitemradio"
                        aria-checked={t.key === type}
                        onClick={() => {
                          closeType();
                          pickType(t.key);
                        }}
                        className={`${menuItemClass} ${t.key === type ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)] text-brand-ink' : 'bg-transparent text-ink'}`}
                      >
                        <Icon className="h-4 w-4 shrink-0" style={{ color: g.color }} aria-hidden />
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

          <details ref={refLevel} onToggle={toggleLevel} className="relative">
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
              {LEVELS.map((l) => (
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

          <details ref={refArea} onToggle={toggleArea} className="relative">
            <summary
              className={`${summaryReset} flex items-center justify-between gap-3 px-4 py-3 hover:bg-surface-sunken`}
            >
              <span className="text-[15px] text-ink">
                <Trans>Khu vực</Trans>
              </span>
              <span className="inline-flex min-w-0 items-center gap-1.5 text-[15px] text-ink-muted">
                <span className="truncate">{barn?.name ?? t`Cả trại`}</span>
                <ChevronRight className="h-4 w-4 shrink-0" aria-hidden />
              </span>
            </summary>
            <div
              role="menu"
              aria-label={t`Khu vực`}
              className={`${menuPanelClass} right-0 w-[280px]`}
            >
              {[{ id: '', name: t`Cả trại`, occupancy: null as number | null }, ...barns].map(
                (b) => (
                  <button
                    key={b.id || 'farm'}
                    type="button"
                    role="menuitemradio"
                    aria-checked={b.id === barnId}
                    onClick={() => {
                      closeArea();
                      setBarnId(b.id);
                    }}
                    className={`${menuItemClass} bg-transparent text-ink`}
                  >
                    <span className="flex-1 truncate">{b.name}</span>
                    {b.occupancy != null && (
                      <span className="text-xs text-ink-muted tabular-nums">{t`${b.occupancy} con`}</span>
                    )}
                    {b.id === barnId && <Check className="h-4 w-4 text-brand-ink" aria-hidden />}
                  </button>
                ),
              )}
            </div>
          </details>

          {!workerId && (
            <details ref={refWho} onToggle={toggleWho} className="relative">
              <summary
                className={`${summaryReset} flex items-center justify-between gap-3 px-4 py-3 hover:bg-surface-sunken`}
              >
                <span className="text-[15px] text-ink">
                  <Trans>Người làm</Trans>
                </span>
                <span className="inline-flex min-w-0 items-center gap-2 text-[15px] text-ink-muted">
                  {person && <PersonMark person={person} size={24} />}
                  <span className={`truncate ${person ? 'text-ink' : ''}`}>
                    {person?.name ?? t`Chọn người`}
                  </span>
                  <ChevronRight className="h-4 w-4 shrink-0" aria-hidden />
                </span>
              </summary>
              <div
                role="menu"
                aria-label={t`Người làm`}
                className={`${menuPanelClass} right-0 max-h-[320px] w-[300px] overflow-y-auto`}
              >
                {people.map((p) => (
                  <button
                    key={p.id}
                    type="button"
                    role="menuitemradio"
                    aria-checked={p.id === who}
                    onClick={() => {
                      closeWho();
                      setWho(p.id);
                    }}
                    className={`${menuItemClass} h-auto bg-transparent py-2 text-ink`}
                  >
                    <PersonMark person={p} />
                    <span className="flex min-w-0 flex-1 flex-col">
                      <span className="truncate">{p.name}</span>
                      <span className="text-xs font-medium text-ink-muted">
                        {clashOf(p, start, end)
                          ? t`Trùng giờ đang chọn`
                          : t`${p.tasks.length} việc trong ngày`}
                      </span>
                    </span>
                    <strong className="text-[13px] tabular-nums">
                      {win.from >= win.to ? '—' : hm(freeOf(p, win))}
                    </strong>
                  </button>
                ))}
              </div>
            </details>
          )}
        </div>

        <section className="flex flex-col gap-1.5">
          <div className="flex items-baseline justify-between px-4 text-[13px] font-semibold text-ink-muted">
            <span>
              <Trans>Cần nộp khi xong</Trans>
            </span>
            <span>
              {items.filter((e) => !e.optional).length} <Trans>bắt buộc</Trans>
            </span>
          </div>
          <div className={group}>
            {items.map((e, i) => {
              const Icon = EVIDENCE_ICON[e.kind];
              return (
                <div key={`${e.label}-${i}`} className="flex items-center gap-3 px-4 py-2.5">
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
                    aria-label={t`Bỏ ${e.label}`}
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
                  placeholder={t`Thêm mục, ví dụ: Ảnh thùng nước`}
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
                className="grid grid-cols-8 gap-0.5 rounded-[10px] bg-surface-sunken p-0.5"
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
                      className={`inline-flex h-8 min-w-0 cursor-pointer items-center justify-center rounded-lg border-0 ${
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

        <div className={group}>
          <input
            value={title}
            maxLength={200}
            onChange={(e) => setTitle(e.target.value)}
            placeholder={look.name}
            aria-label={t`Tên việc`}
            className="h-14 border-0 bg-transparent px-4 text-[20px] font-bold text-ink outline-none placeholder:text-ink-placeholder"
          />
          <textarea
            value={note}
            maxLength={1500}
            rows={3}
            onChange={(e) => setNote(e.target.value)}
            placeholder={t`Ghi chú cho người làm: làm gì, ở đâu, cần mang gì…`}
            aria-label={t`Ghi chú`}
            className="resize-none border-0 bg-transparent px-4 py-3 text-[15px] text-ink outline-none placeholder:text-ink-placeholder"
          />
        </div>

        <div className={`${group} gap-0`}>
          <div className="flex items-end justify-between gap-2 px-4 pb-3 pt-3.5">
            <TimeStep
              label={t`Bắt đầu`}
              value={start}
              min={0}
              max={23 * 60 + 30}
              onChange={(v) => {
                setEnd(Math.max(v + STEP, end + (v - start)));
                setStart(v);
              }}
            />
            <span className="mb-1.5 flex flex-col items-center text-ink-muted">
              <span className="text-[13px] font-bold">{duration(end - start)}</span>
              <MoveRight className="h-5 w-5" aria-hidden />
            </span>
            <TimeStep
              label={t`Kết thúc`}
              value={end}
              min={start + STEP}
              max={23 * 60 + 45}
              onChange={setEnd}
              align="end"
            />
          </div>
          <div className="flex items-center justify-between gap-3 px-4 py-2.5">
            <span className="text-[15px] text-ink">
              <Trans>Hạn</Trans>
            </span>
            <span className="flex items-center gap-2">
              <button
                type="button"
                aria-label={t`Hạn sớm hơn`}
                disabled={deadline - STEP < end}
                onClick={() => setDue(deadline - STEP)}
                className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-line disabled:cursor-not-allowed disabled:opacity-40"
              >
                <ChevronLeft className="h-4 w-4" aria-hidden />
              </button>
              <strong className="w-14 text-center text-[16px] text-ink tabular-nums">
                {clock(deadline)}
              </strong>
              <button
                type="button"
                aria-label={t`Hạn muộn hơn`}
                disabled={deadline + STEP > 23 * 60 + 45}
                onClick={() => setDue(deadline + STEP)}
                className="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-line disabled:cursor-not-allowed disabled:opacity-40"
              >
                <ChevronRight className="h-4 w-4" aria-hidden />
              </button>
            </span>
          </div>
          {person && (
            <div className="flex flex-col gap-1.5 px-4 py-3">
              <span className="flex items-center justify-between text-[13px]">
                <span className="font-semibold text-ink">
                  <Trans>Ngày của</Trans> {person.short}
                </span>
                <span
                  className={
                    clash ? 'font-semibold text-[#d70015] dark:text-[#ff6961]' : 'text-ink-muted'
                  }
                >
                  {clash
                    ? t`Trùng: ${clash.task.title ?? t`việc khác`} ${clock(clash.from)}–${clock(clash.to)}`
                    : t`Còn trống ${win.from >= win.to ? '—' : hm(freeOf(person, win))}`}
                </span>
              </span>
              <span aria-hidden className="relative block h-3 rounded-full bg-surface-sunken">
                {person.spans.map((s) => (
                  <span
                    key={s.task.id}
                    className="absolute inset-y-0 rounded-full bg-[color-mix(in_srgb,var(--color-ink)_30%,transparent)]"
                    style={{
                      left: linePct(s.from),
                      width: `max(4px, calc(${linePct(s.to)} - ${linePct(s.from)}))`,
                    }}
                  />
                ))}
                <span
                  className={`absolute -inset-y-0.5 rounded-full ring-2 ring-surface ${clash ? 'bg-[#ff3b30]' : 'bg-brand'}`}
                  style={{
                    left: linePct(start),
                    width: `max(6px, calc(${linePct(end)} - ${linePct(start)}))`,
                  }}
                />
              </span>
              <span className="flex justify-between text-[11px] text-ink-muted tabular-nums">
                {['05:00', '09:00', '13:00', '17:00', '19:00'].map((t) => (
                  <span key={t}>{t}</span>
                ))}
              </span>
            </div>
          )}
        </div>
      </div>
    </Dialog>
  );
};
