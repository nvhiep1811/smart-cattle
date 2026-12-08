import { usePhoto } from '@/hooks/usePhoto';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  fetchScanImage,
  getCattleTwin,
  recordHealth,
  recordOwnerReading,
  recordWeight,
  type HealthInput,
  type OwnerReadingRequest,
} from '@/api/tenant/cattleTwin';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const twinKeys = {
  one: (farmId: string, id: string) => ['tenant', 'cattle-twin', farmId, id] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

export const useCattleTwin = (id: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: twinKeys.one(farmId, id),
    queryFn: () => getCattleTwin(farmId, id),
    enabled: !!farmId && !!id,
    refetchInterval: 15_000,
  });
};

/** A scan photo (whole, or a thumbnail of a long edge), kept for the session (hooks/usePhoto). */
export const useScanImage = (scanId: string | null, edge?: 160 | 480) => {
  const farmId = useFarmId();
  const key = scanId && farmId ? `${farmId}|diagnosis|${scanId}|${edge ?? 'full'}` : null;
  return usePhoto(key, () => fetchScanImage(farmId!, scanId!, edge));
};

const useRefresh = (id: string) => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: twinKeys.one(farmId, id) });
    void queryClient.invalidateQueries({ queryKey: ['tenant', 'barns'] });
    // A move or an exit can add a barn to the cow's lot or hand an emptied one back (#22).
    void queryClient.invalidateQueries({ queryKey: ['tenant', 'lots'] });
    void queryClient.invalidateQueries({ queryKey: ['tenant', 'running-lots', farmId] });
  };
};

export const useRecordWeight = (id: string) => {
  const farmId = useFarmId();
  const refresh = useRefresh(id);
  return useMutation({
    mutationFn: (v: { measuredAt: string; weightKg: number; key: string }) =>
      recordWeight(farmId, id, v.measuredAt, v.weightKg, v.key),
    onSuccess: refresh,
  });
};

export const useRecordHealth = (id: string) => {
  const farmId = useFarmId();
  const refresh = useRefresh(id);
  return useMutation({
    mutationFn: (v: { body: HealthInput; key: string }) => recordHealth(farmId, id, v.body, v.key),
    onSuccess: refresh,
  });
};

/** Owner only: record weight, temperature, and condition directly (no photos); refreshes twin, barns, and cases. */
export const useRecordOwnerReading = (id: string) => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const refresh = useRefresh(id);
  return useMutation({
    networkMode: 'always',
    mutationFn: (v: { body: OwnerReadingRequest; key: string }) =>
      recordOwnerReading(farmId, id, v.body, v.key),
    onSuccess: () => {
      refresh();
      void queryClient.invalidateQueries({ queryKey: ['tenant', 'health-cases', farmId] });
    },
  });
};
