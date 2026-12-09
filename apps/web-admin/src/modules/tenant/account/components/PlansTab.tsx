import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { Layers } from 'lucide-react';
import type { AccountOverview } from '@/api/tenant/account';
import type { ServicePlan } from '@/api/tenant/subscription';
import { PriceShelf } from '@/components/domain/PriceShelf';
import { panelClass } from '@/components/ui/classes';
import { usePlanQuotes } from '@/hooks/queries/tenant/useAccount';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { formatNumber } from '@/utils/format';
import { HerdStepper } from './HerdStepper';
import { itemOf } from './planItems';

/** Các gói: the same coverflow of plan cards the Super Admin keeps, priced for the herd size picked in the band. */
export const PlansTab: React.FC<{
  farmId: string | null;
  data: AccountOverview;
  plans: ServicePlan[];
  keptCows: number;
  minCows: number;
  cows: number;
  onCows: (cows: number) => void;
  onChoose: (planId: string, cows: number) => void;
}> = ({ farmId, data, plans, keptCows, minCows, cows, onCows, onChoose }) => {
  const { t } = useLingui();
  const ordered = useMemo(() => [...plans].sort((a, z) => a.price - z.price), [plans]);
  const quotes = usePlanQuotes(
    farmId,
    ordered.map((p) => p.id),
    cows,
  );
  const items = ordered.map((p, i) => itemOf(p, quotes[i]?.data, data.plan.id, !!quotes[i]?.isError));
  const [picked, setPicked] = useState<string | undefined>(
    () => ordered.find((p) => p.id === data.plan.id)?.id ?? ordered[0]?.id,
  );
  const kept = formatNumber(keptCows);
  const herd = formatNumber(cows);

  return (
    <div className="flex min-h-0 flex-1 px-4 pb-4 md:pl-[calc(1rem+var(--platform-pill-inset,0px))]">
      <section
        aria-label={t`Các gói`}
        className={`${panelClass} flex min-h-0 min-w-0 flex-1 flex-col bg-surface`}
      >
        <CarePanelHeader
          tile={<Layers className="h-[22px] w-[22px]" aria-hidden />}
          title={t`Các gói`}
          sub={t`Giá cho ${herd} con · kỳ 12 tháng · dùng chung mọi trại · đang nuôi ${kept} con`}
          actions={<HerdStepper cows={cows} min={minCows} onChange={onCows} />}
        />
        <PriceShelf
          items={items}
          selectedId={picked}
          onPick={(item) => setPicked(item.id)}
          actionOf={(item) => {
            const q = quotes[items.findIndex((i) => i.id === item.id)];
            const same = item.id === data.plan.id && cows === data.plan.cows;
            return {
              label: same ? t`Đang dùng` : q?.isError ? t`Chưa chọn được` : t`Chọn gói này`,
              disabled: same || !q?.data,
              onClick: () => onChoose(item.id, cows),
            };
          }}
          label={t`Các gói`}
        />
      </section>
    </div>
  );
};
