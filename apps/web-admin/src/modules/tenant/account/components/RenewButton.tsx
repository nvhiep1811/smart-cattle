import { useLingui } from '@lingui/react/macro';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import React, { useRef, useState } from 'react';
import { ApiError, newIdempotencyKey } from '@/api/http';
import type { AccountOverview } from '@/api/tenant/account';
import { prepareSubscriptionOrder, type ServicePlan, type SubscriptionOrder } from '@/api/tenant/subscription';
import { Button } from '@/components/ui/Button';
import { Tooltip } from '@/components/ui/Tooltip';
import { accountKeys, usePlanQuote } from '@/hooks/queries/tenant/useAccount';
import { useRefreshBilling } from '@/hooks/queries/tenant/useFarmsBilling';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CheckoutDialog } from '@/modules/tenant/billing/components/CheckoutDialog';
import { formatDate, formatVnd } from '@/utils/format';

/**
 * Gia hạn 1 năm: another year of the current plan and herd (or of the cheaper choice booked for the renewal), priced
 * by today's formula. The new year starts where the current one ends; the owner pays through the usual checkout. The
 * button stays shut before the renewal window opens and once the next year is already paid. Problems are told through
 * `onNote` so the footer can show them in place of the expiry line.
 */
export const RenewButton: React.FC<{
  farmId: string | null;
  data: AccountOverview;
  plans: ServicePlan[];
  onNote: (note: string, done?: boolean) => void;
}> = ({ farmId, data, plans, onNote }) => {
  const { t } = useLingui();
  const { plan } = data;
  const quote = usePlanQuote(farmId, plan.id, plan.cows);
  const q = quote.data?.operation === 'RENEW' ? quote.data : null;
  // A booked downgrade makes the renewal quote answer for the booked plan and herd, so the order follows the quote.
  const renewPlanId = q?.plan.id ?? plan.id;
  const renewCows = q?.quote.cows ?? plan.cows;
  const planVersion = plans.find((p) => p.id === renewPlanId)?.version ?? null;
  // The page is short-lived; reading the clock once when it opens is enough to tell whether the window has opened.
  const [openedAt] = useState(() => Date.now());
  const opensAt = q?.renewalOpensAt && Date.parse(q.renewalOpensAt) > openedAt ? q.renewalOpensAt : null;
  const { currentFarm } = useFarmSession();
  const client = useQueryClient();
  const refresh = useRefreshBilling();
  const [order, setOrder] = useState<SubscriptionOrder | null>(null);
  // One key per intent, so a retry after a network error cannot prepare a second order.
  const keys = useRef(new Map<string, string>());

  const prepare = useMutation({
    mutationFn: () => {
      const intent = `${renewPlanId}:${planVersion}:${renewCows}`;
      if (!keys.current.has(intent)) keys.current.set(intent, newIdempotencyKey());
      return prepareSubscriptionOrder(
        farmId!,
        { planId: renewPlanId, expectedPlanVersion: planVersion!, operation: 'RENEW', herdSize: renewCows },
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

  const price = formatVnd(q?.payableVnd ?? plan.priceVnd);
  const label = prepare.isPending ? t`Đang tạo đơn…` : t`Gia hạn 1 năm · ${price}`;
  const opensText = formatDate(opensAt);
  const reason = data.nextTerm
    ? t`Năm sau đã được thanh toán`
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
