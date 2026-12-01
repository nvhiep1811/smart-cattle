import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { newIdempotencyKey } from '@/api/http';
import {
  closeFcrPeriod,
  confirmFeed,
  getFattening,
  getLotFeedLogs,
  getLotWeighRounds,
  listGrowth,
} from '@/api/tenant/reports';
import { useFarmSession } from '@/hooks/useFarmSession';
import { lotKeys } from './useLots';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const reportKeys = {
  all: (farmId: string) => ['tenant', 'reports', farmId] as const,
  fattening: (farmId: string, lotId: string, from: string, to: string) =>
    [...reportKeys.all(farmId), 'fattening', lotId, from, to] as const,
  feedLogs: (farmId: string, lotId: string, from: string, to: string) =>
    [...reportKeys.all(farmId), 'feed-logs', lotId, from, to] as const,
  weighRounds: (farmId: string, lotId: string) =>
    [...reportKeys.all(farmId), 'weigh-rounds', lotId] as const,
  growth: (farmId: string, from: string, to: string) =>
    [...reportKeys.all(farmId), 'growth', from, to] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/**
 * Lots' fattening summaries over their windows. Only `fetchId` is fetched (the server allows 30 reads a minute); the
 * other lots answer from what is already cached, so the map holds the lots seen in the last minutes.
 */
export const useFattening = (
  windows: { id: string; from: string; to: string }[],
  fetchId: string | null,
) => {
  const farmId = useFarmId();
  return useQueries({
    queries: windows.map(({ id, from, to }) => ({
      queryKey: reportKeys.fattening(farmId, id, from, to),
      queryFn: () => getFattening(farmId, id, from, to),
      enabled: !!farmId && from < to && id === fetchId,
      staleTime: 5 * 60_000,
    })),
    combine: (results) => ({
      byLot: new Map(results.flatMap((r, i) => (r.data ? [[windows[i].id, r.data] as const] : []))),
      isLoading: results.some((r) => r.isLoading),
      error: results[windows.findIndex((w) => w.id === fetchId)]?.error ?? null,
    }),
  });
};

/** Every feed log of the selected lot (with provenance, meal, trough, photos, and inFcrWindow flag). */
export const useLotFeedLogs = (lotId: string | null, from: string, to: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: reportKeys.feedLogs(farmId, lotId ?? '', from, to),
    queryFn: () => getLotFeedLogs(farmId, lotId!, from, to),
    enabled: !!farmId && !!lotId && !!from && !!to && from < to,
    staleTime: 60_000,
  });
};

/** Server-computed weigh rounds (>= 80% present animals weighed, newest first) for a lot. */
export const useLotWeighRounds = (lotId: string | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: reportKeys.weighRounds(farmId, lotId ?? ''),
    queryFn: () => getLotWeighRounds(farmId, lotId!),
    enabled: !!farmId && !!lotId,
    staleTime: 60_000,
  });
};

/** The farm's weigh-ins over [from, to). */
export const useGrowth = (from: string, to: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: reportKeys.growth(farmId, from, to),
    queryFn: () => listGrowth(farmId, from, to),
    enabled: !!farmId && !!from && from < to,
    staleTime: 60_000,
  });
};

/** Owner closes a lot's FCR period; the reports read again (the panel shows the close). */
export const useCloseFcr = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (v: { lotId: string; from: string; to: string }) =>
      closeFcrPeriod(farmId, v.lotId, v.from, v.to, newIdempotencyKey()),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: reportKeys.all(farmId) }),
  });
};

/** Owner confirms a lot's feeding is complete for a window; the reports and the lot board read again. */
export const useConfirmFeed = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (v: { lotId: string; from: string; to: string }) =>
      confirmFeed(farmId, v.lotId, v.from, v.to, newIdempotencyKey()),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: reportKeys.all(farmId) });
      void queryClient.invalidateQueries({ queryKey: lotKeys.all(farmId) });
    },
  });
};
