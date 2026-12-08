import { useQuery, useQueryClient } from '@tanstack/react-query';
import React, { useEffect } from 'react';
import { getSubscriptionOrder } from '@/api/tenant/subscription';
import { accountKeys } from '@/hooks/queries/tenant/useAccount';
import { billingKeys, useRefreshBilling } from '@/hooks/queries/tenant/useFarmsBilling';
import { useFarmSession } from '@/hooks/useFarmSession';
import { isOpenOrder } from '@/modules/tenant/billing/billingModel';
import { CheckoutDialog } from '@/modules/tenant/billing/components/CheckoutDialog';

/**
 * Reopens an order still waiting for payment (`/app/account?farm=…&resume=…`, from the sidebar card or the PayOS return
 * page). An order already paid, cancelled or expired opens nothing.
 */
export const ResumeCheckout: React.FC<{ farmId: string; orderId: string; onDone: () => void }> = ({
  farmId,
  orderId,
  onDone,
}) => {
  const { farms } = useFarmSession();
  const client = useQueryClient();
  const refresh = useRefreshBilling();
  const order = useQuery({
    queryKey: billingKeys.order(farmId, orderId),
    queryFn: () => getSubscriptionOrder(farmId, orderId),
    retry: false,
  });
  const open = order.data && isOpenOrder(order.data) ? order.data : null;
  const gone = order.isError || (order.data && !open);

  useEffect(() => {
    if (gone) onDone();
  }, [gone, onDone]);

  if (!open) return null;
  return (
    <CheckoutDialog
      farmName={farms.find((f) => f.id === farmId)?.name ?? ''}
      order={open}
      onClose={onDone}
      onCancelled={() => {
        void refresh(farmId);
        onDone();
      }}
      onPaid={() => {
        void refresh(farmId);
        void client.invalidateQueries({ queryKey: accountKeys.all });
        onDone();
      }}
    />
  );
};
