import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Check, Minus, Plus, Trash2 } from 'lucide-react';
import type { CarePhase } from '@/api/tenant/careTemplates';
import { Button } from '@/components/ui/Button';
import { groupedListClass, menuPanelClass } from '@/components/ui/classes';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import { MAX_DAYS, PHASE_COLORS, chainPhases, phaseColor } from '../careCalendar';
import { useDialogDraft } from '@/hooks/useDialogDraft';

/** The method's phases as coloured bars over its days, each with its name and days under it. */
export const PhaseStrip: React.FC<{ phases: CarePhase[] }> = ({ phases }) => {
  const { t } = useLingui();
  return (
    <div className="flex min-w-0 gap-1.5">
      {phases.map((p, i) => (
        <span
          key={`${p.name}-${p.fromDay}`}
          title={t`${{ name: p.name }} · ngày ${{ fromDay: p.fromDay }}–${{ toDay: p.toDay }}`}
          className="flex min-w-0 flex-col gap-1.5"
          style={{ flex: `${p.toDay - p.fromDay + 1} 1 0` }}
        >
          <span
            aria-hidden
            className="block h-2 rounded-full"
            style={{ background: phaseColor(p, i) }}
          />
          <span className="truncate text-[13.5px] font-bold text-ink">{p.name}</span>
          <span className="-mt-1 text-xs text-ink-muted tabular-nums">
            {p.fromDay}–{p.toDay}
          </span>
        </span>
      ))}
    </div>
  );
};

const stepClass =
  'inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-lg border-0 bg-surface-sunken text-ink hover:bg-line disabled:cursor-not-allowed disabled:opacity-40';

const fieldClass =
  'h-10 min-w-0 rounded-[10px] border-0 bg-surface-sunken px-3 text-[15px] text-ink outline-none placeholder:text-ink-placeholder focus-visible:outline-2 focus-visible:outline-focus';

/** The phase's colour: a swatch that opens the palette. */
const Swatch: React.FC<{ color: string; label: string; onPick: (color: string) => void }> = ({
  color,
  label,
  onPick,
}) => {
  const { t } = useLingui();
  const { ref, close, onToggle } = useDetailsDismiss();
  return (
    <details ref={ref} onToggle={onToggle} className="relative shrink-0">
      <summary
        aria-label={t`Màu ${label}`}
        title={t`Đổi màu`}
        style={{ background: color }}
        className="block h-10 w-10 cursor-pointer list-none rounded-[11px] shadow-[inset_0_0_0_2px_rgba(255,255,255,.35),0_0_0_1px_rgba(0,0,0,.08)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus [&::-webkit-details-marker]:hidden"
      />
      <div
        role="radiogroup"
        aria-label={t`Màu ${label}`}
        className={`${menuPanelClass} left-0 grid! w-[180px] min-w-0! grid-cols-4 gap-2 p-3`}
      >
        {PHASE_COLORS.map((c) => (
          <button
            key={c}
            type="button"
            role="radio"
            aria-checked={c === color}
            aria-label={c}
            onClick={() => {
              onPick(c);
              close();
            }}
            style={{ background: c }}
            className="inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 text-white focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
          >
            {c === color && <Check className="h-4 w-4" strokeWidth={3} aria-hidden />}
          </button>
        ))}
      </div>
    </details>
  );
};

/**
 * "Giai đoạn nuôi" (design: the phases modal of a lot's plan): the method's length, then each phase with its
 * colour, name, last day and a note. Each phase starts the day after the previous one ends and the last runs to
 * the end, so the phases always cover the days without a gap.
 */
export const PhaseDialog: React.FC<{
  methodName: string;
  lengthDays: number;
  phases: CarePhase[];
  /** The last day any task reaches; a shorter length drops what lies after it. */
  lastTaskDay: number;
  /**
   * On a lot's plan: where the change goes, this lot only or also the template it came from (null when that
   * template is gone). onSave then says whether to save into the template too.
   */
  scope?: { lot: string; template: string | null };
  onSave: (lengthDays: number, phases: CarePhase[], toTemplate: boolean) => void;
  onClose: () => void;
}> = ({ methodName, lengthDays, phases: initial, lastTaskDay, scope, onSave, onClose }) => {
  const draft = useDialogDraft(`phases:${methodName}`);
  const { t } = useLingui();
  const [length, setLength] = draft.useField('length', lengthDays);
  const [toTemplate, setToTemplate] = draft.useField('toTemplate', false);
  const [phases, setPhases] = draft.useField('phases', () => chainPhases(initial, lengthDays));
  const resize = (n: number) => {
    const days = Math.max(1, Math.min(MAX_DAYS, Math.round(n) || 1));
    setLength(days);
    setPhases(chainPhases(phases, days));
  };
  const set = (next: CarePhase[]) => setPhases(chainPhases(next, length));
  const edit = (i: number, patch: Partial<CarePhase>) =>
    set(phases.map((p, j) => (j === i ? { ...p, ...patch } : p)));

  // A new phase takes the second half of the last one, which needs two days or more.
  const last = phases.at(-1);
  const canAdd = phases.length < 12 && (!last || last.fromDay < length);
  const add = () => {
    const used = new Set(phases.map((p, i) => phaseColor(p, i)));
    const color = PHASE_COLORS.find((c) => !used.has(c)) ?? PHASE_COLORS[0];
    set(
      last
        ? [
            ...phases.slice(0, -1),
            { ...last, toDay: Math.floor((last.fromDay + length) / 2) },
            { name: '', fromDay: 0, toDay: length, color, note: null },
          ]
        : [{ name: t`Giai đoạn 1`, fromDay: 1, toDay: length, color, note: null }],
    );
  };

  return (
    <Dialog
      title={t`Giai đoạn nuôi`}
      description={t`${methodName} · ${length} ngày`}
      onClose={onClose}
      width="620px"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        draft.clear();
        onSave(length, chainPhases(phases, length), toTemplate);
      }}
      bodyClassName="flex flex-col gap-5 bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]"
      footer={
        <div className="flex w-full items-center gap-3">
          <span className="min-w-0 flex-1 truncate text-sm text-ink-muted">
            {length < lastTaskDay
              ? t`Việc sau ngày ${length} sẽ bị bỏ`
              : t`${{ phaseCount: phases.length }} giai đoạn · liền mạch ngày 1 → ${length}`}
          </span>
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact">
            <Trans>Lưu giai đoạn</Trans>
          </Button>
        </div>
      }
    >
      <div className={groupedListClass}>
        <div className="flex items-center justify-between gap-3 px-4 py-3">
          <span className="text-[15px] font-semibold text-ink">
            <Trans>Số ngày nuôi</Trans>
          </span>
          <span className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => resize(length - 1)}
              disabled={length <= 1}
              aria-label={t`Bớt một ngày`}
              className={stepClass}
            >
              <Minus className="h-4 w-4" aria-hidden />
            </button>
            <input
              type="number"
              min={1}
              max={MAX_DAYS}
              value={length}
              onChange={(e) => resize(Number(e.target.value))}
              aria-label={t`Số ngày nuôi`}
              className="h-8 w-14 rounded-lg border-0 bg-transparent text-center text-[17px] font-extrabold text-ink outline-none tabular-nums [appearance:textfield] focus-visible:bg-surface-sunken [&::-webkit-inner-spin-button]:appearance-none"
            />
            <button
              type="button"
              onClick={() => resize(length + 1)}
              disabled={length >= MAX_DAYS}
              aria-label={t`Thêm một ngày`}
              className={stepClass}
            >
              <Plus className="h-4 w-4" aria-hidden />
            </button>
          </span>
        </div>
        {phases.length > 0 && (
          <div className="px-4 py-4">
            <PhaseStrip phases={phases} />
          </div>
        )}
      </div>

      <div className={groupedListClass}>
        {phases.map((p, i) => {
          const end = i === phases.length - 1;
          // Leave at least a day for each phase after this one.
          const maxEnd = length - (phases.length - 1 - i);
          const label = p.name || t`giai đoạn ${{ number: i + 1 }}`;
          return (
            <div key={i} className="flex gap-4 px-4 py-4">
              <Swatch
                color={phaseColor(p, i)}
                label={label}
                onPick={(color) => edit(i, { color })}
              />
              <div className="flex min-w-0 flex-1 flex-col gap-2.5">
                <span className="text-[12px] font-bold uppercase tracking-[.07em] text-ink-muted">
                  <Trans>Giai đoạn</Trans> {i + 1} · {p.toDay - p.fromDay + 1} <Trans>ngày</Trans>
                </span>
                <span className="flex items-center gap-2">
                  <input
                    value={p.name}
                    maxLength={60}
                    placeholder={t`Giai đoạn ${{ number: i + 1 }}`}
                    onChange={(e) =>
                      setPhases(
                        phases.map((q, j) => (j === i ? { ...q, name: e.target.value } : q)),
                      )
                    }
                    aria-label={t`Tên giai đoạn ${{ number: i + 1 }}`}
                    className={`${fieldClass} flex-1 font-bold`}
                  />
                  <button
                    type="button"
                    onClick={() => set(phases.filter((_, j) => j !== i))}
                    disabled={phases.length === 1}
                    aria-label={t`Bỏ ${label}`}
                    title={t`Bỏ giai đoạn`}
                    className="inline-flex h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 bg-transparent text-ink-muted hover:text-[#d70015] disabled:cursor-not-allowed disabled:opacity-30 dark:hover:text-[#ff6961]"
                  >
                    <Trash2 className="h-[18px] w-[18px]" aria-hidden />
                  </button>
                </span>
                <span className="flex items-center gap-3 text-[15px] tabular-nums">
                  <span className="w-[72px] text-ink-muted">
                    <Trans>Ngày</Trans> {p.fromDay}
                  </span>
                  <span aria-hidden className="text-ink-placeholder">
                    →
                  </span>
                  {end ? (
                    <strong className="text-ink">
                      <Trans>Ngày</Trans> {p.toDay} <Trans>· hết kỳ</Trans>
                    </strong>
                  ) : (
                    <span className="flex items-center gap-2">
                      <button
                        type="button"
                        onClick={() => edit(i, { toDay: p.toDay - 1 })}
                        disabled={p.toDay <= p.fromDay}
                        aria-label={t`Kết thúc ${label} sớm một ngày`}
                        className={stepClass}
                      >
                        <Minus className="h-4 w-4" aria-hidden />
                      </button>
                      <strong className="min-w-[72px] text-center text-ink">
                        <Trans>Ngày</Trans> {p.toDay}
                      </strong>
                      <button
                        type="button"
                        onClick={() => edit(i, { toDay: p.toDay + 1 })}
                        disabled={p.toDay >= maxEnd}
                        aria-label={t`Kéo dài ${label} một ngày`}
                        className={stepClass}
                      >
                        <Plus className="h-4 w-4" aria-hidden />
                      </button>
                    </span>
                  )}
                </span>
                <input
                  value={p.note ?? ''}
                  maxLength={200}
                  placeholder={t`Nhập ghi chú`}
                  onChange={(e) =>
                    setPhases(phases.map((q, j) => (j === i ? { ...q, note: e.target.value } : q)))
                  }
                  aria-label={t`Ghi chú ${label}`}
                  className={`${fieldClass} w-full`}
                />
              </div>
            </div>
          );
        })}
        <button
          type="button"
          onClick={add}
          disabled={!canAdd}
          className="inline-flex h-12 cursor-pointer items-center gap-2 border-0 bg-transparent px-4 text-left text-[15px] font-bold text-brand-ink hover:bg-surface-sunken disabled:cursor-not-allowed disabled:opacity-50"
        >
          <Plus className="h-4 w-4" strokeWidth={2.6} aria-hidden />

          <Trans>Thêm giai đoạn</Trans>
        </button>
      </div>

      {scope && (
        <div role="radiogroup" aria-label={t`Áp dụng cho`} className="flex flex-col gap-2">
          <span className="px-1 text-[12px] font-bold uppercase tracking-[.07em] text-ink-muted">
            <Trans>Áp dụng cho</Trans>
          </span>
          <span className="grid grid-cols-2 gap-3">
            {[
              { on: !toTemplate, title: t`Chỉ lô này`, sub: scope.lot, pick: false },
              ...(scope.template
                ? [{ on: toTemplate, title: t`Lưu vào mẫu`, sub: scope.template, pick: true }]
                : []),
            ].map((o) => (
              <button
                key={o.title}
                type="button"
                role="radio"
                aria-checked={o.on}
                onClick={() => setToTemplate(o.pick)}
                className={`flex min-w-0 cursor-pointer flex-col items-start gap-0.5 rounded-xl border-0 bg-surface px-4 py-3 text-left focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus ${
                  o.on
                    ? 'bg-[color-mix(in_srgb,var(--color-brand)_7%,var(--color-surface))] shadow-[0_0_0_2px_var(--color-brand)]'
                    : 'shadow-[0_0_0_1px_var(--color-line)] hover:bg-surface-sunken'
                }`}
              >
                <strong className="text-[15px] text-ink">{o.title}</strong>
                <span className="w-full truncate text-[13px] text-ink-muted">{o.sub}</span>
              </button>
            ))}
          </span>
        </div>
      )}
    </Dialog>
  );
};
