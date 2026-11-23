import { useLingui } from '@lingui/react/macro';
import React, { useMemo } from 'react';
import { Truck } from 'lucide-react';
import { menuItemClass } from '@/components/ui/classes';
import { useBarnHerd } from '@/hooks/queries/tenant/useBarns';
import { useSalePlans } from '@/hooks/queries/tenant/useSales';

const OPEN = ['PLANNED', 'PARTIALLY_SOLD'];

/**
 * Xuất bán in Việc hôm nay's type menu (Bò, beside Nhập bò): open while a lot has cows and no open ticket (one open
 * ticket a lot); otherwise shown closed.
 */
export const SaleMenuItem: React.FC<{ onPick: () => void }> = ({ onPick }) => {
  const { t } = useLingui();
  const herd = useBarnHerd().data;
  const plans = useSalePlans(true).data?.items;
  const free = useMemo(() => {
    const taken = new Set(
      (plans ?? []).filter((p) => OPEN.includes(p.status)).map((p) => p.productionBatchId),
    );
    const withCows = new Set((herd?.cattle ?? []).map((c) => c.productionBatchId));
    return (herd?.lots ?? []).filter(
      (l) => l.status === 'ACTIVE' && withCows.has(l.id) && !taken.has(l.id),
    ).length;
  }, [herd, plans]);
  const open = free > 0;
  return (
    <button
      type="button"
      role="menuitem"
      disabled={!open}
      title={open ? undefined : t`Mỗi lô một phiếu đang mở; lô cần còn bò`}
      onClick={onPick}
      className={`${menuItemClass} bg-transparent text-ink disabled:cursor-not-allowed`}
    >
      <Truck
        className={`h-4 w-4 shrink-0 text-brand-ink ${open ? '' : 'opacity-40'}`}
        aria-hidden
      />
      <span className={`flex-1 truncate ${open ? '' : 'text-ink-placeholder'}`}>{t`Xuất bán`}</span>
      <span className="shrink-0 text-[12.5px] text-ink-muted tabular-nums">
        {open ? t`${free} lô` : ''}
      </span>
    </button>
  );
};
