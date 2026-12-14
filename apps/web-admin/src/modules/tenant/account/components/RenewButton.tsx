import { useLingui } from '@lingui/react/macro';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import React, { useRef, useState } from 'react';
import { ApiError, newIdempotencyKey } from '@/api/http';
import type { AccountOverview } from '@/api/tenant/account';
import {
  prepareSubscriptionOrder,
  type ServicePlan,
  type SubscriptionOrder,
} from '@/api/tenant/subscription';
import { Button } from '@/components/ui/Button';
import { Tooltip } from '@/components/ui/Tooltip';
import { accountKeys, usePlanQuote } from '@/hooks/queries/tenant/useAccount';
import { useRefreshBilling } from '@/hooks/queries/tenant/useFarmsBilling';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CheckoutDialog } from '@/modules/tenant/billing/components/CheckoutDialog';
import { formatDate, formatVnd } from '@/utils/format';
import { periodPriceOf, renewalInput, type BillingPeriodMonths } from '../accountModel';

/**
 * Gia hạn gói: supports both legacy annual per-cow renewals and fixed-period 1-month / 12-month renewals.
 * The new period starts where the current one ends; the button stays shut before the renewal window opens
 * and once the next period is already paid.
 */
export const RenewButton: React.FC<{
  farmId: string | null;
  data: AccountOverview;
  plans: ServicePlan[];
  onNote: (note: string, done?: boolean) => void;
}> = ({ farmId, data, plans, onNote }) => {
  const { t } = useLingui();
  const { plan } = data;
  const currentOffer = plans.find((offer) => offer.id === plan.id);
  const selection = renewalInput(plan, data.scheduledChange ?? null, currentOffer);
  const initialPeriod = selection.billingPeriodMonths ?? null;
  const fixed = initialPeriod != null;
  const quote = usePlanQuote(farmId, selection.planId, selection.cows ?? null, initialPeriod);
  const q =
    !quote.isPlaceholderData &&
    quote.data?.operation === 'RENEW' &&
    quote.data.plan.id === selection.planId &&
    (quote.data.billingPeriodMonths ?? null) === initialPeriod
      ? quote.data
      : null;
  const renewPlanId = selection.planId;
  const renewCows = q?.quote.cows ?? selection.cows;
  const renewPeriod: BillingPeriodMonths | null = fixed
    ? ((q?.billingPeriodMonths ?? initialPeriod ?? 1) as BillingPeriodMonths)
    : null;
  const targetCatalog = plans.find((p) => p.id === renewPlanId);
  const planVersion = targetCatalog?.version ?? null;
  const priceRevision =
    fixed && renewPeriod != null
      ? (q?.priceRevision ?? periodPriceOf(targetCatalog, renewPeriod)?.priceRevision ?? null)
      : null;
  const [openedAt] = useState(() => Date.now());
  const opensAt =
    q?.renewalOpensAt && Date.parse(q.renewalOpensAt) > openedAt ? q.renewalOpensAt : null;
  const { currentFarm } = useFarmSession();
  const client = useQueryClient();
  const refresh = useRefreshBilling();
  const [order, setOrder] = useState<SubscriptionOrder | null>(null);
  const keys = useRef(new Map<string, string>());

  const prepare = useMutation({
    mutationFn: () => {
      const intent = fixed
        ? `${renewPlanId}:${planVersion}:P${renewPeriod}:${priceRevision}`
        : `${renewPlanId}:${planVersion}:${renewCows}`;
      if (!keys.current.has(intent)) keys.current.set(intent, newIdempotencyKey());
      return prepareSubscriptionOrder(
        farmId!,
        fixed
          ? {
              planId: renewPlanId,
              expectedPlanVersion: planVersion!,
              operation: 'RENEW',
              billingPeriodMonths: renewPeriod!,
              expectedPriceRevision: priceRevision,
            }
          : {
              planId: renewPlanId,
              expectedPlanVersion: planVersion!,
              operation: 'RENEW',
              herdSize: renewCows!,
            },
        keys.current.get(intent)!,
      );
    },
    onMutate: () => onNote(''),
    onSuccess: setOrder,
    onError: (err) => {
      if (!(err instanceof ApiError)) return onNote(t`Chưa tạo được đơn gia hạn, thử lại sau`);
      if (err.status === 409) keys.current.clear();
      onNote(err.message);
    },
  });

  const price = q ? formatVnd(q.payableVnd) : '—';
  const label = prepare.isPending
    ? t`Đang tạo đơn…`
    : renewPeriod === 1
      ? t`Gia hạn 1 tháng · ${price}`
      : t`Gia hạn 1 năm · ${price}`;
  const opensText = formatDate(opensAt);
  const reason = data.nextTerm
    ? renewPeriod === 1
      ? t`Kỳ tiếp theo đã được thanh toán`
      : t`Năm sau đã được thanh toán`
    : planVersion == null
      ? t`Gói này không còn bán, chọn gói khác`
      : quote.isError
        ? t`Chưa tính được giá gia hạn`
        : opensAt
          ? t`Gia hạn mở từ ${opensText}`
          : '';

  return (
    <>
      {reason ? (
        <Tooltip label={reason} side="top" align="end">
          <span>
            <Button variant="brand" size="compact" disabled>
              {label}
            </Button>
          </span>
        </Tooltip>
      ) : (
        <Button
          variant="brand"
          size="compact"
          disabled={!farmId || !q || prepare.isPending}
          onClick={() => prepare.mutate()}
        >
          {label}
        </Button>
      )}
      {order && (
        <CheckoutDialog
          farmName={currentFarm?.name ?? ''}
          order={order}
          onClose={() => setOrder(null)}
          onCancelled={() => {
            setOrder(null);
            void refresh(farmId ?? undefined);
          }}
          onPaid={() => {
            const until = formatDate(q?.endsAt);
            setOrder(null);
            void refresh(farmId ?? undefined);
            void client.invalidateQueries({ queryKey: accountKeys.all });
            onNote(t`Đã gia hạn đến ${until}`, true);
          }}
        />
      )}
    </>
  );
};
