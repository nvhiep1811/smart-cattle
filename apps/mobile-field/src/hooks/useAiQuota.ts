import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { AppState } from 'react-native';
import { getAiMeters } from '@/api/aiQuota.api';
import { quotaState, type AiMeter } from '@/utils/aiQuota';
import { useProfile } from './useAuth';

// Mounted only after Core rejects an AI request. Never replay a photo or prompt on a timer.
export function useAiQuota(meter: AiMeter) {
  const { farmId } = useProfile();
  const { data, refetch, isFetching, isError } = useQuery({
    queryKey: ['ai-quota', farmId, meter],
    queryFn: () => getAiMeters(farmId),
    enabled: !!farmId,
    retry: false,
    gcTime: 0,
    refetchOnMount: 'always',
  });
  const [now, setNow] = useState(Date.now);
  const state = quotaState(isError ? undefined : data, meter, now);
  const { reset } = state;
  useEffect(() => {
    if (!farmId) return;
    const subscription = AppState.addEventListener('change', (next) => {
      if (next === 'active') {
        setNow(Date.now());
        void refetch();
      }
    });
    return () => subscription.remove();
  }, [farmId, refetch]);

  useEffect(() => {
    if (!reset) return;
    const end = Date.parse(reset);
    if (!Number.isFinite(end) || end <= now) return;
    // Wake at the next displayed minute boundary, including the final partial minute.
    const delay = ((end - now - 1) % 60_000) + 1;
    const timer = setTimeout(
      () => {
        const time = Date.now();
        setNow(time);
        if (time >= end) void refetch();
      },
      Math.max(0, now + delay - Date.now()),
    );
    return () => clearTimeout(timer);
  }, [now, reset, refetch]);

  return { ...state, isFetching, refresh: () => void refetch() };
}
