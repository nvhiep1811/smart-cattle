import { useEffect, useState } from 'react';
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
    refetchInterval: 60_000,
  });
};

/** Object URL of a scan photo; revoked when the scan changes or the view unmounts. */
export const useScanImage = (scanId: string | null) => {
  const farmId = useFarmId();
  const [state, setState] = useState<{ id: string; url: string | null; failed: boolean } | null>(
    null,
  );
  useEffect(() => {
    if (!scanId || !farmId) return;
    let live = true;
    let url: string | null = null;
    fetchScanImage(farmId, scanId).then(
      (u) => {
        url = u;
        if (live) setState({ id: scanId, url: u, failed: false });
        else URL.revokeObjectURL(u);
      },
      () => {
        if (live) setState({ id: scanId, url: null, failed: true });
      },
    );
    return () => {
      live = false;
      if (url) URL.revokeObjectURL(url);
    };
  }, [farmId, scanId]);
  const current = state?.id === scanId ? state : null;
  return {
    url: current?.url ?? null,
    failed: current?.failed ?? false,
    loading: !!scanId && !current,
  };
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
