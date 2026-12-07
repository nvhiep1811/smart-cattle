import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useRef, useState } from 'react';
import { CreditCard, QrCode } from 'lucide-react';
import { ApiError, newIdempotencyKey } from '@/api/http';
import {
  prepareSubscriptionOrder,
  type OrderOperation,
  type ServicePlan,
  type SubscriptionOrder,
} from '@/api/tenant/subscription';
import type { CardAction } from '@/components/domain/PriceCard';
import { PriceShelf } from '@/components/domain/PriceShelf';
import { Button } from '@/components/ui/Button';
import { EmptyState } from '@/components/ui/EmptyState';
import { useRefreshBilling, type FarmBilling } from '@/hooks/queries/tenant/useFarmsBilling';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { formatTime } from '@/utils/format';
import { isOpenOrder, isPaid, planChoice, priceItemOf, suggestedPlan } from '../billingModel';

// Design: "SmartCattle Super Admin" · A1 Bảng giá công khai — the same coverflow of plan cards the Super Admin keeps,
// for one farm: its plan marked "Đang dùng", the one that fits it picked first, and the centre card's button doing
// what that plan means for the farm (choose, renew, upgrade, switch, or stop renewal for Free).

export const PriceListPanel: React.FC<{
  farmId: string;
  farmName: string;
  billing: FarmBilling | undefined;
  plans: ServicePlan[];
  now: number;
  /** An order was prepared (or an existing open order was resumed); the page opens its checkout. */
  onOrder: (order: SubscriptionOrder) => void;
  /** The Free card on a paid farm: stop renewal at the end of the term. */
  onEndOfTerm: () => void;
}> = ({ farmId, farmName, billing, plans, now, onOrder, onEndOfTerm }) => {
  const { t } = useLingui();
  const refresh = useRefreshBilling();
  const activeId = billing?.active?.planId;
  const current = plans.find((p) => p.id === activeId);
  const openOrder = billing?.openOrders.find(isOpenOrder) ?? null;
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
    onError: (err, { plan, operation }) => {
      if (err instanceof ApiError && err.status === 409) {
        // Drop the stale intent key and reload both billing state and plan versions immediately.
        keys.current.delete(`${plan.id}:${plan.version}:${operation}`);
        void refresh(farmId);
      }
    },
  });

  const actionOf = (id: string): CardAction => {
    const plan = shown.find((p) => p.id === id)!;
    const choice = planChoice(plan, billing, plans, now);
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
  const openOrderPlan = openOrder?.offer.name ?? '';
  const openOrderEnds = formatTime(openOrder?.expiresAt);
  const showPrepareError =
    prepare.error &&
    !(
      openOrder &&
      prepare.error instanceof ApiError &&
      prepare.error.code === 'SUBSCRIPTION_ORDER_ALREADY_OPEN'
    );

  return (
    <>
      <CarePanelHeader
        tile={<CreditCard className="h-[22px] w-[22px]" aria-hidden />}
        title={t`Bảng giá`}
        sub={t`Chọn gói cho ${farmName}`}
      />
      {openOrder && (
        <div
          role="status"
          className="flex min-h-14 shrink-0 items-center justify-between gap-3 border-b border-line px-4 py-2.5 text-[14px]"
        >
          <span className="flex min-w-0 items-center gap-3">
            <QrCode className="h-[18px] w-[18px] shrink-0 text-warning" aria-hidden />
            <span className="min-w-0 truncate text-ink">
              {t`Đơn ${openOrderPlan} chờ thanh toán · hết hạn ${openOrderEnds}`}
            </span>
          </span>
          <Button
            variant="brand"
            size="compact"
            onClick={() => {
              prepare.reset();
              onOrder(openOrder);
            }}
          >
            {t`Mở đơn`}
          </Button>
        </div>
      )}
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
      {(showPrepareError || (shown.length > 0 && offers === 0)) && (
        <p
          role={showPrepareError ? 'alert' : undefined}
          className={`m-0 shrink-0 px-4 pb-3 text-center text-[13px] ${showPrepareError ? 'font-semibold text-danger' : 'text-ink-muted'}`}
        >
          {showPrepareError ? prepare.error!.message : t`Chưa có gói trả phí nào đang mở bán.`}
        </p>
      )}
    </>
  );
};
