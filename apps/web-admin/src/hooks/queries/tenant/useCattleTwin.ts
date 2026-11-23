import { usePhoto } from '@/hooks/usePhoto';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  fetchScanImage,
  getCattleTwin,
  recordHealth,
  recordWeight,
  type HealthInput,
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
