import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo } from 'react';
import { Package, Pencil, Plus, Syringe } from 'lucide-react';
import type { MovementRecord, StockItem } from '@/api/tenant/inventory';
import { IosSection } from '@/components/ui/IosPanel';
import { useBarnHerd, useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useMovements } from '@/hooks/queries/tenant/useInventory';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import {
  COVER_DAYS,
  addDays,
  amount,
  dayLabel,
  daysBetween,
  doseText,
  hasProjection,
  projection,
  qty,
  runOutText,
  suggestion,
  urgency,
} from '../inventoryLabels';
import { lotBarnIds } from '@/api/tenant/herd';

const MOVE_LABEL: Record<MovementRecord['movement'], string> = {
  get RECEIPT() {
    return t`Nhập`;
  },
  get ISSUE() {
    return t`Xuất dùng`;
  },
  get LOSS() {
    return t`Hao hụt`;
  },
};

const dm = (date: string) => `${date.slice(8, 10)}/${date.slice(5, 7)}`;
const red = 'text-[#d70015] dark:text-[#ff6961]';

/** The next days of stock as bars, a dashed line once it is used up; dates as HTML under the bars. */
const Forecast: React.FC<{ item: StockItem; today: string }> = ({ item, today }) => {
  const days = projection(item, today);
  const top = Math.max(...days, 1);
  return (
    <div className="flex flex-col gap-1.5 px-4 py-3">
      <div aria-hidden className="flex h-14 items-end gap-[3px]">
        {days.map((v, i) => (
          <span
            key={i}
            title={`${dm(addDays(today, i))}: ${qty(v)} ${item.unit}`}
            className={
              v > 0
                ? 'flex-1 rounded-t-[3px] bg-[color-mix(in_srgb,var(--color-brand)_40%,transparent)] hover:bg-brand'
                : 'h-0 flex-1 border-t-2 border-dashed border-[#ff3b30]/60'
            }
            style={v > 0 ? { height: `${Math.max(6, (v / top) * 100)}%` } : undefined}
          />
        ))}
      </div>
      <div className="flex justify-between text-[11px] text-ink-muted tabular-nums">
        {[0, 7, 14, COVER_DAYS - 1].map((i) => (
          <span key={i}>{dm(addDays(today, i))}</span>
        ))}
      </div>
    </div>
  );
};

/** A unit price in full: "312.500 đ". */
const price = (n: number) => {
  const v = Math.round(n).toLocaleString('vi-VN');
  return t`${v} đ`;
};

/**
 * One "label … value" line of a grouped section. With `slot`, every line keeps the same room at its right end, so the
 * values stand in one column whether or not the line has an edit pencil.
 */
const Line: React.FC<{
  label: string;
  children: React.ReactNode;
  sub?: React.ReactNode;
  slot?: boolean;
  onEdit?: () => void;
  editLabel?: string;
}> = ({ label, children, sub, slot, onEdit, editLabel }) => (
  <div className="flex items-center justify-between gap-3 py-2.5 pl-4 pr-4 has-[[data-slot]]:pr-2">
    <span className="shrink-0 whitespace-nowrap text-[14px] text-ink-muted">{label}</span>
    <span className="flex items-center gap-1">
      <span className="flex flex-col items-end">
        <strong className="whitespace-nowrap text-[15px] text-ink tabular-nums">{children}</strong>
        {sub && <span className="text-[12px] text-ink-muted tabular-nums">{sub}</span>}
      </span>
      {slot && (
        <span data-slot className="flex h-8 w-8 shrink-0 items-center justify-center">
          {onEdit && (
            <button
              type="button"
              onClick={onEdit}
              aria-label={editLabel}
              title={editLabel}
              className="flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border-0 bg-transparent p-0 text-brand-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
            >
              <Pencil className="h-4 w-4" strokeWidth={2} aria-hidden />
            </button>
          )}
        </span>
      )}
    </span>
  </div>
);

/**
 * The selected item (Kho right panel): a head as low as the stock band's, then what is left and whether it is
 * enough, each lot that uses it with its barn, how its use is made up and whether the stock reaches its plan's end,
 * the next weeks of stock, the stock book and a filled-in receipt.
 */
export const InventoryDetail: React.FC<{
  item: StockItem;
  today: string;
  owner: boolean;
  /** A drug's withdrawal days (phân rã thuốc); undefined for feed or while loading. */
  withdrawalDays?: number;
  /** Opens the drug's form; only for a drug. */
  onEditMedication?: () => void;
  /** Opens the item's form at its price (the feed's or the drug's). */
  onEditPrice?: () => void;
  onReceive: (quantity?: number) => void;
}> = ({ item, today, owner, withdrawalDays, onEditMedication, onEditPrice, onReceive }) => {
  const { t } = useLingui();
  const u = urgency(item, today);
  const tip = suggestion(item, today);
  const moves = useMovements(item.kind, item.itemId);
  const herd = useBarnHerd();
  const overview = useBarnOverview();
  const barnOf = useMemo(() => {
    const names = new Map((overview.data?.barns ?? []).map((b) => [b.id, b.name] as const));
    return new Map(
      (herd.data?.lots ?? []).map(
        (l) =>
          [
            l.id,
            lotBarnIds(l)
              .map((id) => names.get(id))
              .filter(Boolean)
              .join(', ') || undefined,
          ] as const,
      ),
    );
  }, [herd.data, overview.data]);
  const left = item.runsOutOn ? daysBetween(today, item.runsOutOn) : null;
  const alarm = u === 'out' || u === 'soon' || (item.toBuy ?? 0) > 0;
  const shortBy = item.toBuy ? amount(item, Math.ceil(item.toBuy), 0) : null;
  const Icon = item.kind === 'FEED' ? Package : Syringe;
  const unit = item.unit;
  // Feed kept in packs: the kg of one pack, said once on Đơn vị tính and under each amount, never squeezed beside it.
  const packKg =
    item.kind === 'FEED' && unit.toLowerCase() !== 'kg' && item.kgPerUnit != null
      ? qty(item.kgPerUnit)
      : null;
  const kgOf = (n: number | null | undefined) =>
    packKg && n != null && item.kgPerUnit != null ? `${qty(n * item.kgPerUnit, 0)} kg` : undefined;
  // Owners get edit pencils on some lines; then every line keeps their room so the values line up.
  const slot = owner && !!(onEditPrice || onEditMedication);
  // The newest receipt with a price (the book is newest first).
  const lastPrice =
    moves.data?.items.find((m) => m.movement === 'RECEIPT' && m.unitPrice != null)?.unitPrice ??
    null;

  return (
    <>
      <CarePanelHeader
        tile={<Icon className="h-[22px] w-[22px]" aria-hidden />}
        title={item.name}
        sub={`${item.kind === 'FEED' ? t`Thức ăn` : t`Thuốc, vắc-xin`} · ${t`tính bằng ${{ unit: item.unit }}`}`}
        actions={
          <span
            className={`inline-flex h-7 shrink-0 items-center rounded-full px-3 text-[12.5px] font-bold ring-1 ring-inset ${
              alarm
                ? 'bg-[#ff3b30] text-white ring-white/30'
                : 'bg-white/16 text-white ring-white/25'
            }`}
          >
            {alarm && item.toBuy ? t`Thiếu` : u === 'out' ? t`Đã hết` : t`Đủ`}
          </span>
        }
      />

      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 pb-4 pt-4">
        <IosSection title="Kho">
          {/* The price one unit is costed at: a feeding or a treatment copies it when recorded (lot costs, FCR page).
              Price and unit are two lines, each one plain value. */}
          <Line
            slot={slot}
            label={t`Giá`}
            onEdit={owner ? onEditPrice : undefined}
            editLabel={t`Sửa giá`}
          >
            {item.referencePrice != null ? price(item.referencePrice) : '—'}
          </Line>
          {lastPrice != null && lastPrice !== item.referencePrice && (
            <Line slot={slot} label={t`Giá lần nhập cuối`}>
              {price(lastPrice)}
            </Line>
          )}
          <Line
            slot={slot}
            label={t`Đơn vị tính`}
            sub={packKg ? t`1 ${unit} = ${packKg} kg` : undefined}
          >
            {unit}
          </Line>
          {item.kind === 'MEDICATION' && withdrawalDays != null && (
            <Line
              slot={slot}
              label={t`Phân rã thuốc`}
              onEdit={owner ? onEditMedication : undefined}
              editLabel={t`Sửa phân rã thuốc`}
            >
              {t`${withdrawalDays} ngày`}
            </Line>
          )}
          <Line slot={slot} label={t`Còn`} sub={kgOf(item.onHand)}>
            {item.onHand != null ? `${qty(item.onHand)} ${unit}` : t`Chưa có số tồn`}
          </Line>
          {item.dailyUse != null && item.dailyUse > 0 && (
            <Line slot={slot} label={t`Dùng mỗi ngày`} sub={kgOf(item.dailyUse)}>
              {qty(item.dailyUse)} {item.unit}
            </Line>
          )}
          {item.planNeed != null && (
            <Line slot={slot} label={t`Tổng cần theo lịch lô`} sub={kgOf(item.planNeed)}>
              {qty(item.planNeed)} {unit}
            </Line>
          )}
          {/* One verdict: short by how much (and when it runs out), or enough. */}
          {(item.planNeed != null || item.onHand != null) && (
            <Line
              slot={slot}
              label={t`Tình trạng`}
              sub={
                item.toBuy && item.onHand != null
                  ? [runOutText(item, today), left != null && left > 0 ? t`còn ${left} ngày` : null]
                      .filter(Boolean)
                      .join(' · ')
                  : left != null && left > 0 && u !== 'ok'
                    ? t`còn ${left} ngày`
                    : undefined
              }
            >
              <span className={alarm ? red : 'text-brand-ink'}>
                {shortBy ? t`Thiếu ${shortBy}` : runOutText(item, today)}
              </span>
            </Line>
          )}
        </IosSection>

        <IosSection title={t`Đang dùng · ${{ consumerCount: item.consumers.length }}`}>
          {item.consumers.length === 0 ? (
            <p className="m-0 px-4 py-3 text-[13px] text-ink-muted">
              <Trans>Chưa lô nào có lịch dùng mặt hàng này.</Trans>
            </p>
          ) : (
            item.consumers.map((c) => {
              const how = doseText(item, c);
              const barn = c.scope === 'LOT' ? barnOf.get(c.id) : undefined;
              // The lot runs short when the stock runs out before its plan's last day of use.
              const shortFrom =
                c.scope === 'LOT' && item.runsOutOn && c.lastUseOn && item.runsOutOn <= c.lastUseOn
                  ? item.runsOutOn
                  : null;
              return (
                <div key={`${c.scope}-${c.id}`} className="flex items-center gap-3 px-4 py-2.5">
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="truncate text-sm font-semibold text-ink">
                      {c.name}
                      {barn && <span className="font-normal text-ink-muted"> · {barn}</span>}
                    </span>
                    <span className="truncate text-xs text-ink-muted tabular-nums">
                      {how ??
                        (c.scope === 'LOT'
                          ? t`Theo lịch lô`
                          : t`Lịch cho ăn của chuồng · ${{ dailyQuantity: qty(c.dailyQuantity) }} ${{ unit: item.unit }}/ngày`)}
                    </span>
                  </span>
                  <span className="flex shrink-0 flex-col items-end">
                    {c.scope === 'LOT' ? (
                      <strong
                        className={`text-[13px] font-bold ${shortFrom ? red : 'text-brand-ink'}`}
                      >
                        {shortFrom
                          ? t`Thiếu từ ${{ shortageDate: dayLabel(shortFrom) }}`
                          : t`Đủ đến hết lịch`}
                      </strong>
                    ) : (
                      <strong className="text-[13px] font-bold text-ink">
                        <Trans>Hằng ngày</Trans>
                      </strong>
                    )}
                    {c.need != null && (
                      <span className="text-xs text-ink-muted tabular-nums">
                        <Trans>cả lịch</Trans> {amount(item, c.need)}
                      </span>
                    )}
                  </span>
                </div>
              );
            })
          )}
        </IosSection>

        {hasProjection(item) && (
          <IosSection title={t`Tồn kho ${COVER_DAYS} ngày tới`}>
            <Forecast item={item} today={today} />
          </IosSection>
        )}

        <IosSection title={t`Sổ kho`}>
          {(moves.data?.items ?? []).length === 0 ? (
            <p className="m-0 px-4 py-3 text-[13px] text-ink-muted">
              {moves.isLoading ? t`Đang tải…` : t`Chưa có lần nhập, xuất nào.`}
            </p>
          ) : (
            (moves.data?.items ?? []).slice(0, 5).map((m) => (
              <div key={m.id} className="flex items-center justify-between gap-3 px-4 py-2.5">
                <span className="flex min-w-0 flex-col">
                  <span className="text-sm font-semibold text-ink">{MOVE_LABEL[m.movement]}</span>
                  <span className="truncate text-xs text-ink-muted">
                    {dm(m.occurredAt)} {m.occurredAt.slice(11, 16)}
                    {m.note ? ` · ${m.note}` : ''}
                  </span>
                </span>
                <strong
                  className={`shrink-0 text-sm font-bold tabular-nums ${m.movement === 'RECEIPT' ? 'text-brand-ink' : 'text-ink'}`}
                >
                  {m.movement === 'RECEIPT' ? '+' : '−'}
                  {qty(m.quantity)} {item.unit}
                </strong>
              </div>
            ))
          )}
        </IosSection>
      </div>

      {owner && (tip || item.onHand == null) && (
        <div className="shrink-0 border-t border-line px-4 py-3">
          <button
            type="button"
            onClick={() => onReceive(tip?.quantity)}
            className="inline-flex h-11 w-full cursor-pointer items-center justify-center gap-2 rounded-xl border-0 bg-brand text-sm font-bold text-on-brand hover:bg-brand-hover focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
          >
            <Plus className="h-4 w-4" strokeWidth={2.4} aria-hidden />
            {tip
              ? t`Nhập kho ${{ suggestedAmount: amount(item, tip.quantity, 0) }}`
              : t`Ghi số tồn đầu kỳ`}
          </button>
        </div>
      )}
    </>
  );
};
