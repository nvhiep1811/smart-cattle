import { useLingui } from '@lingui/react/macro';
import React from 'react';
import type { TaskSpec } from '@/api/tenant/taskAcceptance';
import { IosSection } from '@/components/ui/IosPanel';
import { useStockReceipt } from '@/hooks/queries/tenant/useTaskReviews';
import { formatVnd } from '@/utils/format';

const qty = (n: number) => n.toLocaleString('vi-VN', { maximumFractionDigits: 2 });

/**
 * Nhập kho as the owner reviews it: each ordered line with its unit price and what it costs at the count the worker
 * handed in (that count is what goes into the store on acceptance, at this price), and the receipt's total.
 * Line n is counted on the task's n-th number step.
 */
export const StockReceiptReview: React.FC<{ taskId: string; spec: TaskSpec }> = ({
  taskId,
  spec,
}) => {
  const { t } = useLingui();
  const lines = useStockReceipt(taskId, true).data ?? [];
  if (lines.length === 0) return null;

  const counts: (number | null)[] = [];
  spec.evidence.forEach((e, i) => {
    if (e.kind !== 'num') return;
    const v = spec.submitted.find((s) => s.index === i)?.value;
    counts.push(typeof v === 'number' ? v : null);
  });

  const rows = lines.map((l) => {
    const counted = counts[l.line] ?? null;
    const basis = counted ?? l.quantity;
    return { ...l, counted, amount: basis * l.unitPrice };
  });
  const total = rows.reduce((sum, r) => sum + r.amount, 0);
  const booked = rows.every((r) => r.movementId);
  const anyCount = rows.some((r) => r.counted !== null);

  return (
    <IosSection
      title={t`Giá nhập`}
      aside={
        booked ? (
          <span className="font-bold text-brand-ink">{t`Đã vào kho`}</span>
        ) : anyCount ? (
          <span>{t`Tính theo số đếm`}</span>
        ) : (
          <span>{t`Tính theo số đặt`}</span>
        )
      }
    >
      {rows.map((r) => {
        const unit = r.unit ?? '';
        const shown = qty(r.counted ?? r.quantity);
        const price = formatVnd(r.unitPrice);
        const ordered = qty(r.quantity);
        const differs = r.counted !== null && r.counted !== r.quantity;
        return (
          <div key={r.line} className="flex min-h-14 items-center gap-3 px-4 py-2.5">
            <span className="flex min-w-0 flex-1 flex-col gap-0.5">
              <span className="truncate text-[14.5px] font-semibold text-ink">
                {r.itemName ?? t`Mặt hàng`}
              </span>
              <span className="text-[12.5px] tabular-nums text-ink-muted">
                {t`${shown} ${unit} × ${price}`}
                {differs && <span className="text-warning">{t` · đặt ${ordered}`}</span>}
              </span>
            </span>
            <span className="shrink-0 text-[14.5px] font-semibold tabular-nums text-ink">
              {formatVnd(r.amount)}
            </span>
          </div>
        );
      })}
      <div className="flex min-h-12 items-center gap-3 px-4 py-2.5">
        <span className="flex-1 text-[14.5px] font-bold text-ink">{t`Tổng tiền`}</span>
        <span className="shrink-0 text-[16px] font-extrabold tabular-nums text-brand-ink">
          {formatVnd(total)}
        </span>
      </div>
    </IosSection>
  );
};
