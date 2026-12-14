import type { components } from '../../../api/generated/core.ts';

type ServicePlan = components['schemas']['ServicePlan'];

type WindowFields = { windowHours?: number; windowResetsAt?: string };

export const agentResetAt = (meter: WindowFields | undefined, monthEnd?: string) => {
  if (!meter) return null;
  // The monthly ledger also exists for fixed windows. An idle window has no deadline.
  if (meter.windowResetsAt) return meter.windowResetsAt;
  return meter.windowHours ? null : (monthEnd ?? null);
};

type Offer = Pick<ServicePlan, 'id' | 'tierRank' | 'purchasable'> & {
  fixedPolicy?: Pick<
    NonNullable<ServicePlan['fixedPolicy']>,
    'botOn' | 'aiAgentWindowLimit'
  > | null;
};

export const hasAgentUpgrade = (plans: Offer[], planId: string, limit: number) => {
  const rank = plans.find((p) => p.id === planId)?.tierRank;
  return (
    rank != null &&
    plans.some(
      (p) =>
        p.purchasable &&
        p.tierRank != null &&
        p.tierRank > rank &&
        p.fixedPolicy?.botOn &&
        p.fixedPolicy.aiAgentWindowLimit > limit,
    )
  );
};
