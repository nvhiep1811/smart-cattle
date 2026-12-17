import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Check, Warehouse } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { BarnSummary } from '@/api/tenant/barns';
import type { ProductionBatch } from '@/api/tenant/herd';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { useMoveCattleGroup } from '@/hooks/queries/tenant/useBarns';
import { useRunningLots } from '@/hooks/queries/tenant/useIntake';
import { Segmented } from '@/modules/tenant/barns/components/Segmented';
import { moveTargetsOf } from '@/modules/tenant/tasks/intakeBarns';
import { useDialogDraft } from '@/hooks/useDialogDraft';

const pad = (n: number) => String(n).padStart(2, '0');
/** Now as a datetime-local value, to the minute. */
const localNow = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

const errorText = (error: unknown) => {
  if (!(error instanceof ApiError)) return t`Chưa ghi được. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return t`Chỉ chủ trại được chuyển bò.`;
  if (error.code === 'BARN_HELD_BY_OTHER_LOT')
    return t`Chuồng đến đang có lô khác. Chọn chuồng của lô này hoặc chuồng trống.`;
  if (error.status === 409)
    return t`Chuồng đến vừa hết chỗ hoặc đang chờ nhập bò. Chọn lại chuồng.`;
  if (error.status === 400)
    return t`Giờ chuyển phải sau lần nhập hoặc lần chuyển trước của các con.`;
  return t`Chưa ghi được. Thử lại.`;
};

type Mode = 'assign' | 'self';

const group =
  'flex flex-col divide-y divide-line rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]';
const rowClass =
  'flex min-h-14 w-full cursor-pointer items-center gap-3 border-0 bg-transparent px-4 py-2 text-left hover:bg-surface-sunken disabled:cursor-not-allowed disabled:opacity-45';
const tick = (on: boolean) =>
  `inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full ${on ? 'bg-brand text-on-brand' : 'shadow-[inset_0_0_0_1.5px_var(--color-line-strong)]'}`;

/**
 * "Chuyển bò" for one barn of a lot (the lot card's barn list), two ways like Nhập bò's Giao / Tự nhập: hand the move
 * to a worker (Việc hôm nay's standard task sheet opens with the cows and the barn), or record that the owner moved
 * them himself (all or nothing, POST /cattle/movements). Both pick the same: the barn's cows (all ticked) and a barn
 * of the lot or an empty one (1 chuồng = 1 lô, an empty barn joins the lot).
 */
export const MoveCowsDialog: React.FC<{
  lot: ProductionBatch;
  from: BarnSummary;
  cows: { id: string; code: string }[];
  barns: BarnSummary[];
  onAssign: (cattleIds: string[], toBarnId: string) => void;
  onClose: () => void;
}> = ({ lot, from, cows, barns, onAssign, onClose }) => {
  const { t } = useLingui();
  const lots = useRunningLots().data;
  const save = useMoveCattleGroup();
  const draft = useDialogDraft(`move-cows:${from.id}`);
  const [mode, setMode] = draft.useField<Mode>('mode', 'assign');
  const [picked, setPicked] = useState<string[]>(() => cows.map((c) => c.id));
  const [targetId, setTargetId] = draft.useField<string | null>('targetId', null);
  const [movedAt, setMovedAt] = draft.useField('movedAt', localNow);

  const targets = moveTargetsOf(barns, lots, lot.id, [from.id]);
  const count = picked.length;
  const total = cows.length;
  const target = targets.find((x) => x.barn.id === targetId)?.barn;
  const fits = (b: BarnSummary) => b.capacity - b.occupancy >= Math.max(1, count);
  const ready = count > 0 && !!target && fits(target) && (mode === 'assign' || movedAt !== '');
  const allOn = count === total;
  const toggle = (id: string) =>
    setPicked((list) => (list.includes(id) ? list.filter((x) => x !== id) : [...list, id]));

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!ready || !target) return;
    if (mode === 'assign') {
      draft.clear();
      onAssign(picked, target.id);
      return;
    }
    const form = e.currentTarget;
    save.mutate(
      { cattleIds: picked, toBarnId: target.id, movedAt: `${movedAt}:00` },
      {
        onSuccess: () => {
          draft.clear();
          form.closest('dialog')?.close();
        },
      },
    );
  };

  const fromName = from.name;
  return (
    <Dialog
      title={t`Chuyển bò · ${fromName}`}
      onClose={onClose}
      width="520px"
      height="min(760px, calc(100dvh - 32px))"
      as="form"
      onSubmit={submit}
      bodyFlush
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          {mode === 'self' && save.error != null && (
            <p role="alert" className="m-0 mr-auto text-[13px] font-semibold text-danger">
              {errorText(save.error)}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!ready || save.isPending}>
            {save.isPending
              ? t`Đang ghi…`
              : mode === 'assign'
                ? t`Giao việc chuyển ${count} con`
                : t`Ghi đã chuyển ${count} con`}
          </Button>
        </div>
      }
    >
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))] px-5 pb-5 pt-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        <Segmented
          name="move-cows-mode"
          value={mode}
          onChange={setMode}
          options={[
            { key: 'assign', label: t`Giao nhân viên` },
            { key: 'self', label: t`Tôi tự chuyển` },
          ]}
        />

        <section className="flex flex-col gap-2">
          <h3 className="m-0 px-1 text-[13px] font-semibold text-ink-muted">
            <Trans>Chuyển đến</Trans>
          </h3>
          <div className={group} role="radiogroup" aria-label={t`Chuyển đến`}>
            {targets.length === 0 && (
              <span className="px-4 py-4 text-[14px] text-ink-muted">
                {t`Không còn chuồng của lô hay chuồng trống`}
              </span>
            )}
            {targets.map(({ barn: b, empty }) => {
              const free = b.capacity - b.occupancy;
              const on = b.id === targetId;
              return (
                <button
                  key={b.id}
                  type="button"
                  role="radio"
                  aria-checked={on}
                  disabled={!fits(b)}
                  onClick={() => setTargetId(b.id)}
                  className={rowClass}
                >
                  <span
                    aria-hidden
                    className="flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] bg-brand/10 text-brand-ink"
                  >
                    <Warehouse className="h-[18px] w-[18px]" />
                  </span>
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="truncate text-[15px] font-semibold text-ink">{b.name}</span>
                    <span className="truncate text-[12.5px] tabular-nums text-ink-muted">
                      {!fits(b) ? t`đầy` : empty ? t`trống · ${free} chỗ` : t`còn ${free} chỗ`}
                    </span>
                  </span>
                  <span aria-hidden className={tick(on)}>
                    {on && <Check className="h-4 w-4" />}
                  </span>
                </button>
              );
            })}
          </div>
        </section>

        <section className="flex flex-col gap-2">
          <h3 className="m-0 flex items-baseline justify-between px-1 text-[13px] font-semibold text-ink-muted">
            <Trans>Bò</Trans>
            <span className="tabular-nums">
              {count}/{total}
            </span>
          </h3>
          <div className={group}>
            <button
              type="button"
              role="checkbox"
              aria-checked={allOn}
              onClick={() => setPicked(allOn ? [] : cows.map((c) => c.id))}
              className={rowClass}
            >
              <span className="flex-1 text-[15px] font-semibold text-brand-ink">
                {t`Cả chuồng`}
              </span>
              <span aria-hidden className={tick(allOn)}>
                {allOn && <Check className="h-4 w-4" />}
              </span>
            </button>
            <div className="flex max-h-[264px] flex-col divide-y divide-line overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
              {cows.map((c) => {
                const on = picked.includes(c.id);
                return (
                  <button
                    key={c.id}
                    type="button"
                    role="checkbox"
                    aria-checked={on}
                    onClick={() => toggle(c.id)}
                    className={`${rowClass} min-h-12`}
                  >
                    <span className="flex-1 text-[15px] font-semibold tabular-nums text-ink">
                      {c.code}
                    </span>
                    <span aria-hidden className={tick(on)}>
                      {on && <Check className="h-4 w-4" />}
                    </span>
                  </button>
                );
              })}
            </div>
          </div>
        </section>

        {mode === 'self' && (
          <div className={group}>
            <label className="flex min-h-14 items-center gap-3 px-4">
              <span className="flex-1 text-[15px] font-semibold text-ink">
                <Trans>Đã chuyển lúc</Trans>
              </span>
              <input
                type="datetime-local"
                required
                max={localNow()}
                value={movedAt}
                onChange={(e) => setMovedAt(e.target.value)}
                className="h-10 rounded-[10px] border border-line-strong bg-surface px-3 text-sm font-semibold text-ink tabular-nums focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25"
              />
            </label>
          </div>
        )}
      </div>
    </Dialog>
  );
};
