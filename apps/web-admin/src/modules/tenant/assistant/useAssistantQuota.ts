import { useLingui } from '@lingui/react/macro';
import { useEffect, useState } from 'react';
import { useEntitlements } from '@/hooks/queries/tenant/useWorkers';
import { nextMeterTick, windowCountdown } from '../account/accountModel';
import { agentResetAt } from './assistantQuota';

export function useAssistantQuota() {
  const { t } = useLingui();
  const { data, isLoading, isError, refetch } = useEntitlements();
  const usage = data?.aiUsage;
  const agent = usage?.meters.find((m) => m.meter === 'AGENT');
  const resetsAt = agentResetAt(agent, usage?.period.end);
  const hours = agent?.windowHours;
  const [now, setNow] = useState(() => Date.now());

  useEffect(() => {
    if (!resetsAt) return;
    const delay = nextMeterTick([resetsAt], now);
    if (delay == null) return;
    const timer = window.setTimeout(
      () => {
        const tick = Date.now();
        setNow(tick);
        if (tick >= Date.parse(resetsAt)) void refetch();
      },
      Math.max(0, now + delay - Date.now()),
    );
    return () => window.clearTimeout(timer);
  }, [now, resetsAt, refetch]);

  const countdown = windowCountdown(resetsAt, now);
  const h = countdown?.hours ?? 0;
  const min = countdown?.minutes ?? 0;
  const resetLabel = !countdown
    ? null
    : h
      ? t`Làm mới sau ${h}g ${min}p`
      : t`Làm mới sau ${min} phút`;
  const unit = hours ? t`câu / ${hours} giờ` : null;
  return {
    agent,
    resetLabel,
    unit,
    isLoading,
    on: !!data && !isError,
    planId: data?.effective?.planId,
  };
}

export type AssistantQuota = ReturnType<typeof useAssistantQuota>;
