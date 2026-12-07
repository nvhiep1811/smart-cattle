import { t } from '@lingui/core/macro';
import type {
  ActiveSubscription,
  OrderOperation,
  ServicePlan,
  SubscriptionOrder,
} from '@/api/tenant/subscription';
import type { PriceItem } from '@/components/domain/PriceCard';
import type { FarmBilling } from '@/hooks/queries/tenant/useFarmsBilling';
import { formatDate, formatNumber } from '@/utils/format';

// Pure reads of one farm's billing for the board (Gói các trại): what its row says, whether it needs the owner,
// and what its plan allows. Text is built at render time, after a locale is active.

export type Tone = 'ink' | 'muted' | 'warn' | 'danger';

export const TONE_CLASS: Record<Tone, string> = {
  ink: 'text-ink',
  muted: 'text-ink-muted',
  warn: 'font-bold text-[#b45309] dark:text-[#fbbf24]',
  danger: 'font-bold text-danger',
};

/** Used against the plan's limit. `limit` null with a policy is unlimited; `known` false means no policy applies. */
export interface Meter {
  used: number;
  limit: number | null;
  known: boolean;
}

export interface PlanLimits {
  activeCattle: number | null;
  workerSeats: number | null;
  aiAgentMonthly: number | null;
  aiVisionMonthly: number | null;
}

const DAY_MS = 86_400_000;
/** "Nguyễn Minh An" → "MA"; farm tiles and avatars. */
export const initialsOf = (name: string) =>
  name
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .map((w) => w[0])
    .join('')
    .toUpperCase();

/** Paid terms closer than this are flagged. */
export const SOON_DAYS = 14;

/** A plan's limits from its policy; null when the plan has none configured. */
export const planLimits = (plan: Pick<ServicePlan, 'policy'> | undefined): PlanLimits | null => {
  const policy = plan?.policy;
  if (!policy) return null;
  const l = policy.limits;
  return {
    activeCattle: l.activeCattle,
    workerSeats: l.workerSeats,
    aiAgentMonthly: 'aiAgentMonthly' in l ? l.aiAgentMonthly : null,
    aiVisionMonthly: 'aiVisionMonthly' in l ? l.aiVisionMonthly : null,
  };
};

export const isPaid = (plan: Pick<ServicePlan, 'price'> | undefined) => (plan?.price ?? 0) > 0;

/** "500.000 ₫ / tháng", "1.200.000 ₫ / 3 tháng", or "Miễn phí". */
export const priceText = (
  plan: Pick<ServicePlan, 'price' | 'billingPeriodMonths'>,
  vnd: string,
) => {
  const months = plan.billingPeriodMonths ?? 1;
  return plan.price <= 0
    ? t`Miễn phí`
    : months === 1
      ? t`${vnd} / tháng`
      : t`${vnd} / ${months} tháng`;
};

export const daysLeft = (iso: string | null | undefined, now: number) =>
  iso ? Math.ceil((new Date(iso).getTime() - now) / DAY_MS) : null;

/** Payment settlement has been applied to the farm subscription and entitlements. */
export const isOrderSettled = (
  o: Pick<SubscriptionOrder, 'settlementAppliedAt' | 'settlementStatus'> | null | undefined,
) => Boolean(o?.settlementAppliedAt || o?.settlementStatus === 'APPLIED');

/** Verified payment evidence exists in the local ledger (either applying or already applied). */
export const isOrderPaymentReceived = (
  o: Pick<SubscriptionOrder, 'settlementAppliedAt' | 'settlementStatus'> | null | undefined,
) =>
  isOrderSettled(o) ||
  o?.settlementStatus === 'VERIFIED_PENDING_APPLY' ||
  o?.settlementStatus === 'RETRYABLE';

/** Still waiting: not expired locally, not ended unpaid by PayOS, and not settled/applied. */
export const isOpenOrder = (o: SubscriptionOrder) =>
  o.status !== 'EXPIRED' &&
  o.status !== 'CREDIT_APPLIED' &&
  o.status !== 'PAYMENT_RESOLVED' &&
  !o.checkoutResolvedAt &&
  !isOrderSettled(o);

/** Cattle, workers, agent and vision against the plan in force. */
export const metersOf = (b: FarmBilling | undefined, plan?: Pick<ServicePlan, 'policy'>) => {
  const e = b?.entitlements;
  // The paid snapshot is authoritative; a farm without one (legacy Free) reads its plan's current limits.
  const limits = e?.effective?.snapshot?.policy?.limits ?? plan?.policy?.limits;
  const known = !!limits;
  const meter = (meter: 'AGENT' | 'VISION'): Meter | null => {
    const m = e?.aiUsage?.meters.find((x) => x.meter === meter);
    return m ? { used: m.used, limit: m.limit, known: m.state === 'EXPLICIT' } : null;
  };
  return {
    cattle: e ? { used: e.usage.activeCattle, limit: limits?.activeCattle ?? null, known } : null,
    workers: e ? { used: e.usage.workerSeats, limit: limits?.workerSeats ?? null, known } : null,
    agent: meter('AGENT'),
    vision: meter('VISION'),
  };
};

/** Share of a finite limit used, or null when there is none to measure against. */
export const meterRatio = (m: Meter | null) =>
  !m || !m.known || m.limit === null
    ? null
    : m.limit === 0
      ? m.used > 0
        ? 1
        : 0
      : m.used / m.limit;

/** The energy bar's colour: green under 80 %, amber from 80 %, red from 90 %. */
export type MeterLevel = 'ok' | 'warn' | 'full';
export const meterLevel = (m: Meter | null): MeterLevel | null => {
  const r = meterRatio(m);
  return r === null ? null : r >= 0.9 ? 'full' : r >= 0.8 ? 'warn' : 'ok';
};

export const METER_BAR: Record<MeterLevel, string> = {
  ok: 'bg-brand',
  warn: 'bg-[#d97706]',
  full: 'bg-danger',
};

export const METER_TEXT: Record<MeterLevel, string> = {
  ok: 'text-ink',
  warn: 'font-bold text-[#b45309] dark:text-[#fbbf24]',
  full: 'font-bold text-danger',
};

/** At or past 80 % of a finite limit. */
export const nearLimit = (m: Meter | null) => meterLevel(m) === 'warn' || meterLevel(m) === 'full';

export const meterText = (m: Meter | null) =>
  !m ? '—' : !m.known ? String(m.used) : m.limit === null ? `${m.used}/∞` : `${m.used}/${m.limit}`;

export interface DueState {
  text: string;
  tone: Tone;
}

/** The HẠN cell: what is next for the farm's plan, most urgent first. */
export const dueOf = (b: FarmBilling | undefined, now: number): DueState => {
  if (!b) return { text: '—', tone: 'muted' };
  const access = b.entitlements.accessState;
  if (access === 'PENDING_PAYMENT') return { text: t`Chờ kích hoạt`, tone: 'warn' };
  if (b.openOrders.some(isOpenOrder)) return { text: t`Chờ thanh toán`, tone: 'warn' };
  if (access === 'READ_ONLY') return { text: t`Chỉ đọc`, tone: 'danger' };
  const cancel = b.lifecycle?.cancellation;
  if (cancel?.status === 'SCHEDULED') {
    const day = formatDate(cancel.effectiveAt);
    return { text: t`Dừng từ ${day}`, tone: 'muted' };
  }
  const change = b.lifecycle?.scheduledChanges[0];
  if (change) {
    const day = formatDate(change.effectiveAt);
    const next = change.planName;
    return { text: t`${next} từ ${day}`, tone: 'muted' };
  }
  const expires = b.active?.expiresAt;
  if (!expires) return { text: t`Không thời hạn`, tone: 'muted' };
  const days = Math.max(daysLeft(expires, now) ?? 0, 0);
  if (days <= SOON_DAYS) return { text: t`Còn ${days} ngày`, tone: 'warn' };
  return { text: formatDate(expires), tone: 'ink' };
};

/** Needs the owner: not active yet, waiting for a payment, read-only, ending soon or close to a limit. */
export const needsAttention = (b: FarmBilling | undefined, now: number) => {
  if (!b) return false;
  const due = dueOf(b, now);
  if (due.tone === 'warn' || due.tone === 'danger') return true;
  const m = metersOf(b);
  return [m.cattle, m.workers, m.agent, m.vision].some(nearLimit);
};

/** The plan to suggest: the cheapest one above the current price whose limits fit today's usage. */
export const suggestedPlan = (
  plans: ServicePlan[],
  current: ServicePlan | undefined,
  b: FarmBilling | undefined,
) => {
  const above = plans
    .filter((p) => p.purchasable && p.price > (current?.price ?? 0))
    .sort((a, z) => a.price - z.price);
  const usage = b?.entitlements.usage;
  const fits = (p: ServicePlan) => {
    const l = planLimits(p);
    if (!l || !usage) return true;
    return (
      (l.activeCattle === null || l.activeCattle >= usage.activeCattle) &&
      (l.workerSeats === null || l.workerSeats >= usage.workerSeats)
    );
  };
  return above.find(fits) ?? above[0];
};

/** Whether RENEW is currently open for this active paid term (server-authoritative renewalOpensAt, 7-day fallback). */
export const canRenewNow = (
  active: Pick<ActiveSubscription, 'expiresAt' | 'renewalOpensAt'> | null | undefined,
  now: number,
  hasScheduledChange = false,
): boolean => {
  if (!active?.expiresAt || hasScheduledChange) return false;
  const opensAt = active.renewalOpensAt
    ? new Date(active.renewalOpensAt).getTime()
    : new Date(active.expiresAt).getTime() - 7 * DAY_MS;
  return now >= opensAt;
};

/** Monthly cost of the paid plans in force across the farms, using each farm's contracted price. */
export const monthlyTotal = (
  rows: { billing?: FarmBilling | undefined; plan: ServicePlan | undefined }[],
) =>
  rows.reduce((sum, r) => {
    const active = r.billing?.active;
    const price = active?.contractedPriceVnd ?? r.plan?.price ?? 0;
    const months = active?.contractedBillingPeriodMonths ?? r.plan?.billingPeriodMonths ?? 0;
    return price > 0 && months > 0 ? sum + price / months : sum;
  }, 0);

/** What the button on a plan's card does for this farm. */
export type PlanChoice =
  | { kind: 'order'; operation: OrderOperation; label: string }
  | { kind: 'free'; label: string }
  | { kind: 'none'; label: string };

export const planChoice = (
  p: ServicePlan,
  b: FarmBilling | undefined,
  plans: ServicePlan[],
  now = Date.now(),
): PlanChoice => {
  const active = b?.active;
  const activeId = active?.planId;
  const current = plans.find((x) => x.id === activeId);
  const pending = b?.entitlements.accessState === 'PENDING_PAYMENT';
  const stopping = b?.lifecycle?.cancellation?.status === 'SCHEDULED';
  const hasChange = (b?.lifecycle?.scheduledChanges.length ?? 0) > 0;
  const isCurrent = p.id === activeId;
  const name = p.name;
  if (!isPaid(p)) {
    if (pending) return { kind: 'none', label: t`Chỉ trại dùng suất miễn phí` };
    if (isCurrent) return { kind: 'none', label: t`Gói hiện tại` };
    if (stopping) return { kind: 'none', label: t`Đã hẹn ngừng cuối kỳ` };
    if (hasChange) return { kind: 'none', label: t`Đã hẹn đổi gói cuối kỳ` };
    return { kind: 'free', label: t`Hẹn ngừng gói cuối kỳ` };
  }
  if (!p.purchasable) return { kind: 'none', label: t`Chưa mở bán` };
  if (b?.openOrders.some(isOpenOrder)) {
    return { kind: 'none', label: t`Đang có đơn chờ thanh toán` };
  }
  if (isCurrent) {
    if (hasChange) return { kind: 'none', label: t`Đã hẹn đổi gói cuối kỳ` };
    if (!canRenewNow(active, now, hasChange)) {
      const openDay = formatDate(active?.renewalOpensAt ?? active?.expiresAt);
      return {
        kind: 'none',
        label: openDay !== '—' ? t`Mở gia hạn từ ${openDay}` : t`Gói hiện tại`,
      };
    }
    return { kind: 'order', operation: 'RENEW', label: t`Gia hạn ${name}` };
  }
  if (!isPaid(current) || pending)
    return { kind: 'order', operation: 'PURCHASE', label: t`Chọn ${name}` };
  if (hasChange) return { kind: 'none', label: t`Đã hẹn đổi gói cuối kỳ` };
  return {
    kind: 'order',
    operation: 'CHANGE',
    label: p.price > (current?.price ?? 0) ? t`Nâng lên ${name}` : t`Đổi sang ${name}`,
  };
};

/** A plan as its price card for owners: who it is for under the name, "Đang dùng" on the farm's own. */
export const priceItemOf = (p: ServicePlan, activeId: string | undefined): PriceItem => {
  const l = planLimits(p);
  const cap = l?.activeCattle == null ? '' : formatNumber(l.activeCattle);
  return {
    id: p.id,
    name: p.name,
    sub: !l
      ? t`Chưa cấu hình hạn mức`
      : l.activeCattle === null
        ? t`Không giới hạn số bò`
        : t`Trại đến ${cap} con`,
    price: p.price,
    billingPeriodMonths: p.billingPeriodMonths ?? null,
    limits: l && {
      activeCattle: l.activeCattle,
      workerSeats: l.workerSeats,
      aiAgentMonthly: l.aiAgentMonthly ?? 0,
      aiVisionMonthly: l.aiVisionMonthly ?? 0,
    },
    chip: p.id === activeId ? t`Đang dùng` : undefined,
  };
};
