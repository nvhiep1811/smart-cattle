import type { SubscriptionOrder } from '@/api/tenant/subscription';

// Pure reads of a subscription order, shared by the checkout dialog and the PayOS return page. Plans are sold per
// owner account (Tài khoản › Đổi gói); orders are still addressed through one of the owner's farms.

/** "Nguyễn Minh An" → "MA"; farm tiles and avatars. */
export const initialsOf = (name: string) =>
  name
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .map((w) => w[0])
    .join('')
    .toUpperCase();

/** Payment settlement has been applied to the owner's plan. */
export const isOrderSettled = (
  o: Pick<SubscriptionOrder, 'settlementAppliedAt' | 'settlementStatus'> | null | undefined,
) => Boolean(o?.settlementAppliedAt || o?.settlementStatus === 'APPLIED');

/** Still waiting: not expired locally, not ended unpaid by PayOS, and not settled/applied. */
export const isOpenOrder = (o: SubscriptionOrder) =>
  o.status !== 'EXPIRED' &&
  o.status !== 'PAYMENT_RESOLVED' &&
  !o.checkoutResolvedAt &&
  !isOrderSettled(o);
