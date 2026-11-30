import { useLingui, Trans } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Check, Warehouse } from 'lucide-react';
import { ApiError } from '@/api/http';
import { lotBarnIds, type ProductionBatch } from '@/api/tenant/herd';
import { Dialog } from '@/components/ui/Dialog';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useLotBoard, useSetLotBarns } from '@/hooks/queries/tenant/useLots';

/**
 * The barns a running lot stands in: a small barn cannot hold the whole lot, so a lot may take several barns, while a
 * barn holds one lot only. On the lot card under its keepers: each barn with its head count, and (owner) "Đổi".
 */
export const LotBarns: React.FC<{ lot: ProductionBatch; owner: boolean }> = ({ lot, owner }) => {
  const { t } = useLingui();
  const overview = useBarnOverview();
  const [editing, setEditing] = useState(false);
  const ids = lotBarnIds(lot);
  const barns = overview.data?.barns ?? [];
  const mine = ids.flatMap((id) => barns.filter((b) => b.id === id));

  return (
    <div className="flex min-h-12 items-center gap-3 border-b border-line py-2 pl-6 pr-5">
      <span className="text-[13px] font-semibold text-ink-muted">
        <Trans>Chuồng</Trans>
      </span>
      <span className="flex min-w-0 flex-1 items-center gap-4 overflow-hidden">
        {mine.length === 0 ? (
          <span className="text-[13.5px] font-semibold text-[#b45309] dark:text-[#fbbf24]">
            {t`Chưa có chuồng`}
          </span>
        ) : (
          mine.map((b) => (
            <span key={b.id} className="flex min-w-0 items-baseline gap-1.5">
              <span className="truncate text-[14px] font-semibold text-ink">{b.name}</span>
              <span className="shrink-0 text-[12.5px] tabular-nums text-ink-muted">
                {b.occupancy}/{b.capacity}
              </span>
            </span>
          ))
        )}
      </span>
      {owner && (
        <button
          type="button"
          onClick={() => setEditing(true)}
          className="shrink-0 cursor-pointer rounded-lg border-0 bg-surface-sunken px-3 py-1.5 text-[13px] font-bold text-brand-ink hover:bg-line"
        >
          {t`Đổi`}
        </button>
      )}
      {editing && lot.id && (
        <BarnsDialog lot={lot} current={ids} onClose={() => setEditing(false)} />
      )}
    </div>
  );
};

/** Tick the lot's barns: barns of another lot are locked, and a barn the lot's cows still stand in stays. */
const BarnsDialog: React.FC<{ lot: ProductionBatch; current: string[]; onClose: () => void }> = ({
  lot,
  current,
  onClose,
}) => {
  const { t } = useLingui();
  const overview = useBarnOverview();
  const board = useLotBoard();
  const save = useSetLotBarns(lot.id ?? '');
  const [picked, setPicked] = useState<string[]>(current);

  const rows = (() => {
    const holder = new Map<string, string>();
    for (const l of board.data?.lots ?? [])
      if (l.status === 'ACTIVE' && l.id !== lot.id)
        for (const id of lotBarnIds(l)) holder.set(id, l.name ?? '');
    const cows = (id: string) =>
      (board.data?.cattle ?? []).filter(
        (c) => c.status === 'ACTIVE' && c.productionBatchId === lot.id && c.barnId === id,
      ).length;
    return (overview.data?.barns ?? [])
      .filter(
        (b) =>
          b.layout?.purpose !== 'ISOLATION' && (b.status === 'ACTIVE' || current.includes(b.id)),
      )
      .map((b) => ({ barn: b, other: holder.get(b.id) ?? null, cows: cows(b.id) }));
  })();

  const add = picked.filter((id) => !current.includes(id));
  const remove = current.filter((id) => !picked.includes(id));
  const toggle = (id: string) =>
    setPicked((list) => (list.includes(id) ? list.filter((x) => x !== id) : [...list, id]));
  const error =
    save.error instanceof ApiError && save.error.status === 409
      ? t`Chuồng vừa có lô khác hoặc còn bò của lô. Tải lại rồi chọn lại.`
      : save.error
        ? t`Chưa lưu được. Thử lại.`
        : null;

  return (
    <Dialog
      title={t`Chuồng · ${lot.name}`}
      onClose={onClose}
      width="480px"
      tone="plain"
      bodyFlush
      footer={
        <div className="flex w-full flex-col gap-2">
          {error && (
            <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
              {error}
            </p>
          )}
          <button
            type="button"
            disabled={picked.length === 0 || (add.length === 0 && remove.length === 0) || save.isPending}
            onClick={() =>
              save.mutate(
                { add, remove },
                {
                  onSuccess: () =>
                    document.querySelector<HTMLDialogElement>('dialog[open]')?.close(),
                },
              )
            }
            className="inline-flex h-12 w-full cursor-pointer items-center justify-center rounded-xl border-0 bg-brand px-4 text-[15px] font-bold text-on-brand hover:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-50"
          >
            {save.isPending ? t`Đang lưu…` : t`Lưu`}
          </button>
        </div>
      }
    >
      <div className="flex flex-col gap-4 overflow-y-auto bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))] px-5 pb-5 pt-4">
        <div className="flex flex-col divide-y divide-line rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]">
          {rows.map(({ barn, other, cows }) => {
            const on = picked.includes(barn.id);
            // A barn holds one lot; the lot keeps a barn its cows stand in, and at least one barn.
            const locked =
              other != null || (on && (cows > 0 || (picked.length === 1 && current.includes(barn.id))));
            const free = Math.max(0, barn.capacity - barn.occupancy);
            return (
              <button
                key={barn.id}
                type="button"
                role="checkbox"
                aria-checked={on}
                disabled={locked}
                onClick={() => toggle(barn.id)}
                className="flex min-h-14 w-full cursor-pointer items-center gap-3 border-0 bg-transparent px-4 py-2 text-left hover:bg-surface-sunken disabled:cursor-not-allowed"
              >
                <span
                  aria-hidden
                  className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] ${other ? 'bg-surface-sunken text-ink-subtle' : 'bg-brand/10 text-brand-ink'}`}
                >
                  <Warehouse className="h-[18px] w-[18px]" />
                </span>
                <span className={`flex min-w-0 flex-1 flex-col ${other ? 'opacity-55' : ''}`}>
                  <span className="truncate text-[15px] font-semibold text-ink">{barn.name}</span>
                  <span className="truncate text-[12.5px] text-ink-muted">
                    {other
                      ? other
                      : on && cows > 0
                        ? t`${cows} con của lô`
                        : t`Còn ${free}/${barn.capacity} chỗ`}
                  </span>
                </span>
                <span
                  aria-hidden
                  className={`inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full ${on ? 'bg-brand text-on-brand' : 'shadow-[inset_0_0_0_1.5px_var(--color-line-strong)]'} ${locked ? 'opacity-45' : ''}`}
                >
                  {on && <Check className="h-4 w-4" />}
                </span>
              </button>
            );
          })}
          {rows.length === 0 && (
            <span className="px-4 py-4 text-[14px] text-ink-muted">
              {t`Trại chưa có chuồng nuôi.`}
            </span>
          )}
        </div>
      </div>
    </Dialog>
  );
};
