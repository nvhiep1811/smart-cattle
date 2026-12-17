import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Package, Syringe } from 'lucide-react';
import type { StockItem } from '@/api/tenant/inventory';
import {
  URGENCY_BAR,
  URGENCY_TEXT,
  amount,
  coverShare,
  dayLabel,
  qty,
  runOutText,
  suggestion,
  unitLine,
  urgency,
  usageText,
} from '../inventoryLabels';

const COLS =
  'grid grid-cols-[minmax(0,1.6fr)_minmax(0,0.9fr)_minmax(0,1fr)_minmax(0,1fr)_minmax(0,1fr)] items-center gap-3 px-4 xl:grid-cols-[minmax(0,1.6fr)_minmax(0,0.9fr)_minmax(0,0.6fr)_minmax(0,1fr)_minmax(0,1fr)_minmax(0,1fr)] xl:gap-4 xl:px-5';

/**
 * Design: Kho · Tồn kho. One row per item: stock, a drug's withdrawal days (phân rã thuốc), daily use, when it runs
 * out, what to buy.
 */
export const InventoryTable: React.FC<{
  items: StockItem[];
  /** Drug id → withdrawal days; feed rows show "—". */
  withdrawal: ReadonlyMap<string, number>;
  today: string;
  selectedId: string | null;
  onSelect: (id: string) => void;
}> = ({ items, withdrawal, today, selectedId, onSelect }) => {
  const { t } = useLingui();
  return (
    <div role="table" aria-label={t`Tồn kho`} className="min-w-0">
      <div
        role="row"
        className={`${COLS} sticky top-0 z-[1] h-11 bg-surface text-[11.5px] font-bold uppercase tracking-[.07em] text-ink-muted shadow-[inset_0_-1px_0_var(--color-line)]`}
      >
        <span role="columnheader" className="truncate">
          <Trans>Mặt hàng</Trans>
        </span>
        <span role="columnheader" className="truncate">
          <Trans>Tồn kho</Trans>
        </span>
        <span role="columnheader" className="hidden truncate xl:block">
          <Trans>Phân rã</Trans>
        </span>
        <span role="columnheader" className="truncate">
          <Trans>Đang dùng</Trans>
        </span>
        <span role="columnheader" className="truncate">
          <Trans>Dự kiến hết</Trans>
        </span>
        <span role="columnheader" className="truncate">
          <Trans>Gợi ý</Trans>
        </span>
      </div>
      {items.map((item) => {
        const u = urgency(item, today);
        const tip = suggestion(item, today);
        const on = item.itemId === selectedId;
        const Icon = item.kind === 'FEED' ? Package : Syringe;
        const days = item.kind === 'MEDICATION' ? withdrawal.get(item.itemId) : undefined;
        return (
          <button
            key={item.itemId}
            type="button"
            role="row"
            aria-pressed={on}
            onClick={() => onSelect(item.itemId)}
            className={`${COLS} relative h-[62px] w-full cursor-pointer border-0 text-left text-ink shadow-[inset_0_-1px_0_var(--color-line)] focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus ${
              on
                ? 'bg-[color-mix(in_srgb,var(--color-brand)_7%,var(--color-surface))]'
                : 'bg-surface hover:bg-surface-sunken'
            }`}
          >
            <span role="cell" className="flex min-w-0 items-center gap-3.5">
              <span
                aria-hidden
                className="flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] bg-surface-sunken text-ink-muted"
              >
                <Icon className="h-[18px] w-[18px]" />
              </span>
              <span className="flex min-w-0 flex-col">
                <strong className="truncate text-[14.5px] font-bold">{item.name}</strong>
                <span className="truncate text-[12.5px] text-ink-muted">{unitLine(item)}</span>
              </span>
            </span>
            <span role="cell" className="flex min-w-0 flex-col">
              <strong className="text-[14.5px] font-bold tabular-nums">
                {item.onHand != null ? `${qty(item.onHand)} ${item.unit}` : '—'}
              </strong>
              {item.onHand != null &&
                item.kgPerUnit != null &&
                item.unit.toLowerCase() !== 'kg' && (
                  <span className="text-[12.5px] text-ink-muted tabular-nums">
                    {qty(item.onHand * item.kgPerUnit, 0)} kg
                  </span>
                )}
            </span>
            <span role="cell" className="hidden text-[14px] tabular-nums xl:block">
              {days != null ? t`${days} ngày` : '—'}
            </span>
            <span role="cell" className="flex min-w-0 flex-col">
              <span className="text-[14px] tabular-nums">{usageText(item, today)}</span>
              <span className="truncate text-[12.5px] text-ink-muted">
                {item.consumers.length > 0
                  ? item.consumers.every((c) => c.scope === 'LOT')
                    ? t`${{ consumerCount: item.consumers.length }} lô đang dùng`
                    : item.consumers.every((c) => c.scope === 'BARN')
                      ? t`${{ consumerCount: item.consumers.length }} chuồng đang dùng`
                      : t`${{ consumerCount: item.consumers.length }} nơi đang dùng`
                  : t`chưa có lịch dùng`}
              </span>
            </span>
            <span role="cell" className="flex min-w-0 flex-col gap-1.5">
              <strong
                className={`text-[14px] font-bold ${item.runsOutOn == null && item.planNeed != null && item.onHand != null && u !== 'out' ? 'text-brand-ink' : URGENCY_TEXT[u]}`}
              >
                {runOutText(item, today)}
              </strong>
              <span
                aria-hidden
                className="block h-1 max-w-[150px] overflow-hidden rounded-full bg-surface-sunken"
              >
                <span
                  className={`block h-full rounded-full ${URGENCY_BAR[u]}`}
                  style={{ width: `${(u === 'ok' ? 1 : coverShare(item, today)) * 100}%` }}
                />
              </span>
            </span>
            <span role="cell" className="flex min-w-0 flex-col">
              {tip ? (
                <>
                  <strong className="text-[14px] font-bold tabular-nums">
                    <Trans>Nhập</Trans> {amount(item, tip.quantity, 0)}
                  </strong>
                  <span className="text-[12.5px] text-ink-muted">
                    <Trans>trước</Trans> {dayLabel(tip.by)}
                    {tip.plan && t` · theo lịch lô`}
                  </span>
                </>
              ) : (
                <span className="text-[14px] text-ink-muted">
                  {item.onHand == null
                    ? t`Nhập số tồn đầu`
                    : item.planNeed != null
                      ? t`Đủ cho lịch lô`
                      : t`Đủ dùng`}
                </span>
              )}
            </span>
          </button>
        );
      })}
    </div>
  );
};
