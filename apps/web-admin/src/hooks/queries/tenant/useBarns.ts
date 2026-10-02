import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  createBarn,
  getBarnOverview,
  listAreaNorms,
  updateBarn,
  type BarnInput,
} from '@/api/tenant/barns';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const barnKeys = {
  all: (farmId: string) => ['tenant', 'barns', farmId] as const,
  overview: (farmId: string) => [...barnKeys.all(farmId), 'overview'] as const,
  areaNorms: (farmId: string) => [...barnKeys.all(farmId), 'area-norms'] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** Barns, health attention, weights, today's care and farm totals; refreshed every minute. */
export const useBarnOverview = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: barnKeys.overview(farmId),
    queryFn: () => getBarnOverview(farmId),
    enabled: !!farmId,
    refetchInterval: 60_000,
  });
};

/** Suggested m² per head by purpose; configuration, so it is cached for the session. */
export const useAreaNorms = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: barnKeys.areaNorms(farmId),
    queryFn: () => listAreaNorms(farmId),
    enabled: !!farmId,
    staleTime: Infinity,
  });
};

/** Create (no id) or update a barn, then refresh the overview. */
export const useSaveBarn = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ id, body }: { id?: string; body: BarnInput }) =>
      id ? updateBarn(farmId, id, body) : createBarn(farmId, { ...body, name: body.name ?? '' }),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: barnKeys.all(farmId) }),
  });
};
