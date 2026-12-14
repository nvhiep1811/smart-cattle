import { useLingui } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { Layers } from 'lucide-react';
import type { AccountOverview } from '@/api/tenant/account';
import type { ServicePlan } from '@/api/tenant/subscription';
import { BillingPeriodToggle } from '@/components/domain/BillingPeriodToggle';
import { PriceShelf } from '@/components/domain/PriceShelf';
import { panelClass } from '@/components/ui/classes';
import { usePlanQuotes } from '@/hooks/queries/tenant/useAccount';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { formatNumber } from '@/utils/format';
import {
  canChangeToPlan,
  formatSavingsPercent,
  isFixedCatalog,
  isFixedPlan,
  periodPriceOf,
  planQuoteInput,
  type BillingPeriodMonths,
} from '../accountModel';
import { HerdStepper } from './HerdStepper';
import { itemOf } from './planItems';

/** Các gói: coverflow of plan cards priced either by fixed 1m/12m period (v4) or legacy herd size (v3). */
export const PlansTab: React.FC<{
  farmId: string | null;
  data: AccountOverview;
  plans: ServicePlan[];
  keptCows: number;
  minCows: number;
  cows: number;
  onCows: (cows: number) => void;
  onSeeCurrent: () => void;
  onChoose: (planId: string, cows: number, periodMonths?: BillingPeriodMonths) => void;
}> = ({ farmId, data, plans, keptCows, minCows, cows, onCows, onSeeCurrent, onChoose }) => {
  const { t } = useLingui();
  const fixedMode = useMemo(() => isFixedCatalog(plans), [plans]);
  const [periodMonths, setPeriodMonths] = useState<BillingPeriodMonths>(1);
  const ordered = useMemo(
    () =>
      [...plans].sort((a, z) => {
        if (fixedMode) {
          const rankDiff = (a.tierRank ?? 99) - (z.tierRank ?? 99);
          if (rankDiff !== 0) return rankDiff;
          const pa = periodPriceOf(a, periodMonths)?.priceVnd ?? a.price;
          const pz = periodPriceOf(z, periodMonths)?.priceVnd ?? z.price;
          return pa - pz;
        }
        return a.price - z.price;
      }),
    [fixedMode, periodMonths, plans],
  );
  const offers = ordered.filter(canChangeToPlan);
  const quotes = usePlanQuotes(
    farmId,
    offers.map((p) => planQuoteInput(p, cows, periodMonths)),
  );
  const byPlan = new Map(offers.map((p, i) => [p.id, quotes[i]]));
  const items = ordered.map((p) => {
    const result = byPlan.get(p.id);
    const quote = result?.data;
    const matchesCard =
      quote?.plan.id === p.id &&
      (isFixedPlan(p) ? quote.billingPeriodMonths === periodMonths : quote.quote.cows === cows);
    return itemOf(
      p,
      matchesCard ? quote : undefined,
      isFixedPlan(p) && !data.isFree && periodMonths !== data.plan.billingPeriodMonths
        ? undefined
        : data.plan.id,
      !!result?.isError,
      periodMonths,
      data.meters,
    );
  });
  const [picked, setPicked] = useState<string | undefined>(
    () => ordered.find((p) => p.id === data.plan.id)?.id ?? ordered[0]?.id,
  );
  const activePlan = ordered.find((plan) => plan.id === picked) ?? ordered[0];
  const showPeriod = isFixedPlan(activePlan);
  const kept = formatNumber(keptCows);
  const herd = formatNumber(cows);
  const bestSavingsPct = useMemo(() => {
    const pct = ordered.reduce<number | null>((acc, p) => {
      const v = p.savings?.hasSavings ? (p.savings.savingsPercentRounded ?? null) : null;
      return v != null && (acc == null || v > acc) ? v : acc;
    }, null);
    return formatSavingsPercent(pct);
  }, [ordered]);
  const fixedSub =
    periodMonths === 12
      ? bestSavingsPct
        ? t`Chu kỳ 12 tháng · Tiết kiệm ${bestSavingsPct} · dùng chung mọi trại`
        : t`Chu kỳ 12 tháng · dùng chung mọi trại`
      : t`Chu kỳ 1 tháng · dùng chung mọi trại`;

  const periodToggle = (
    <BillingPeriodToggle
      months={periodMonths}
      onChange={setPeriodMonths}
      savings={bestSavingsPct}
    />
  );

  return (
    <div className="flex min-h-0 flex-1 px-4 pb-4 md:pl-[calc(1rem+var(--platform-pill-inset,0px))]">
      <section
        aria-label={t`Các gói`}
        className={`${panelClass} flex min-h-0 min-w-0 flex-1 flex-col bg-surface`}
      >
        <CarePanelHeader
          tile={<Layers className="h-[22px] w-[22px]" aria-hidden />}
          title={t`Các gói`}
          sub={
            showPeriod
              ? fixedSub
              : t`Giá cho ${herd} con · kỳ 12 tháng · dùng chung mọi trại · đang nuôi ${kept} con`
          }
          actions={
            showPeriod ? periodToggle : <HerdStepper cows={cows} min={minCows} onChange={onCows} />
          }
        />
        <PriceShelf
          items={items}
          selectedId={picked}
          onPick={(item) => setPicked(item.id)}
          actionOf={(item) => {
            const idx = items.findIndex((i) => i.id === item.id);
            const plan = ordered[idx];
            if (plan.defaultPlan) {
              return { label: data.isFree ? t`Đang dùng` : t`Gói mặc định`, informational: true };
            }
            const q = byPlan.get(item.id);
            const fixed = isFixedPlan(plan);
            const same =
              item.id === data.plan.id &&
              (fixed ? data.plan.billingPeriodMonths === periodMonths : data.plan.cows === cows);
            if (same) return { label: t`Gia hạn`, onClick: onSeeCurrent };
            const unavailable =
              !canChangeToPlan(plan) || q?.isError || (fixed && !periodPriceOf(plan, periodMonths));
            return {
              label: unavailable
                ? t`Chưa chọn được`
                : q?.data?.operation === 'UPGRADE' || data.isFree
                  ? t`Nâng gói`
                  : t`Chọn gói này`,
              disabled: unavailable || !q?.data || item.price <= 0,
              onClick: () => onChoose(item.id, cows, fixed ? periodMonths : undefined),
            };
          }}
          label={t`Các gói`}
        />
      </section>
    </div>
  );
};
