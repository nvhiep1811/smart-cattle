import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useRef, useState } from 'react';
import { CreditCard } from 'lucide-react';
import { newIdempotencyKey } from '@/api/http';
import {
  prepareSubscriptionOrder,
  type OrderOperation,
  type ServicePlan,
  type SubscriptionOrder,
} from '@/api/tenant/subscription';
import type { CardAction } from '@/components/domain/PriceCard';
import { PriceShelf } from '@/components/domain/PriceShelf';
import { EmptyState } from '@/components/ui/EmptyState';
import type { FarmBilling } from '@/hooks/queries/tenant/useFarmsBilling';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { isPaid, planChoice, priceItemOf, suggestedPlan } from '../billingModel';

// Design: "SmartCattle Super Admin" · A1 Bảng giá công khai — the same coverflow of plan cards the Super Admin keeps,
// for one farm: its plan marked "Đang dùng", the one that fits it picked first, and the centre card's button doing
// what that plan means for the farm (choose, renew, upgrade, switch, or stop renewal for Free).

export const PriceListPanel: React.FC<{
  farmId: string;
  farmName: string;
  billing: FarmBilling | undefined;
  plans: ServicePlan[];
  /** An order was prepared; the page opens its checkout. */
  onOrder: (order: SubscriptionOrder) => void;
  /** The Free card on a paid farm: stop renewal at the end of the term. */
  onEndOfTerm: () => void;
}> = ({ farmId, farmName, billing, plans, onOrder, onEndOfTerm }) => {
  const { t } = useLingui();
  const activeId = billing?.active?.planId;
  const current = plans.find((p) => p.id === activeId);
  const shown = plans
    .filter((p) => p.purchasable || p.defaultPlan || p.id === activeId)
    .sort((a, z) => a.price - z.price);
  const [picked, setPicked] = useState(
    () => (suggestedPlan(plans, current, billing) ?? current ?? shown[0])?.id,
  );

  // One key per intent, so a retry after a network error cannot prepare a second order.
  const keys = useRef(new Map<string, string>());
  const prepare = useMutation({
    mutationFn: ({ plan, operation }: { plan: ServicePlan; operation: OrderOperation }) => {
      const intent = `${plan.id}:${plan.version}:${operation}`;
      if (!keys.current.has(intent)) keys.current.set(intent, newIdempotencyKey());
      return prepareSubscriptionOrder(
        farmId,
        { planId: plan.id, expectedPlanVersion: plan.version, operation },
        keys.current.get(intent)!,
      );
    },
    onSuccess: onOrder,
  });

  const actionOf = (id: string): CardAction => {
    const plan = shown.find((p) => p.id === id)!;
    const choice = planChoice(plan, billing, plans);
    if (choice.kind === 'none') return { label: choice.label, disabled: true, onClick: () => {} };
    const busy = prepare.isPending && prepare.variables?.plan.id === id;
    return {
      label: busy ? t`Đang tạo đơn…` : choice.label,
      disabled: prepare.isPending,
      onClick: () =>
        choice.kind === 'order'
          ? prepare.mutate({ plan, operation: choice.operation })
          : onEndOfTerm(),
    };
  };

  const offers = shown.filter((p) => p.purchasable && isPaid(p)).length;
  return (
    <>
      <CarePanelHeader
        tile={<CreditCard className="h-[22px] w-[22px]" aria-hidden />}
        title={t`Bảng giá`}
        sub={t`Chọn gói cho ${farmName}`}
      />
      {shown.length ? (
        <PriceShelf
          items={shown.map((p) => priceItemOf(p, activeId))}
          selectedId={picked}
          onPick={(item) => {
            prepare.reset();
            setPicked(item.id);
          }}
          actionOf={(item) => actionOf(item.id)}
          label={t`Các gói`}
        />
      ) : (
        <div className="flex flex-1 items-center justify-center p-8">
          <EmptyState
            icon={<CreditCard className="h-6 w-6" />}
            title={t`Chưa có gói nào`}
            description={t`Bảng giá sẽ hiện khi có gói được mở bán.`}
          />
        </div>
      )}
      {(prepare.error || (shown.length > 0 && offers === 0)) && (
        <p
          role={prepare.error ? 'alert' : undefined}
          className={`m-0 shrink-0 px-4 pb-3 text-center text-[13px] ${prepare.error ? 'font-semibold text-danger' : 'text-ink-muted'}`}
        >
          {prepare.error ? prepare.error.message : t`Chưa có gói trả phí nào đang mở bán.`}
        </p>
      )}
    </>
  );
};
