import { useQuery } from '@tanstack/react-query';
import { getBarnOverview } from '@/api/tenant/barns';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const barnKeys = {
  all: (farmId: string) => ['tenant', 'barns', farmId] as const,
  overview: (farmId: string) => [...barnKeys.all(farmId), 'overview'] as const,
};

/** Barns, health attention, weights, today's care and farm totals; refreshed every minute. */
export const useBarnOverview = () => {
  const farmId = useFarmSession().currentFarmId ?? '';
  return useQuery({
    queryKey: barnKeys.overview(farmId),
    queryFn: () => getBarnOverview(farmId),
    enabled: !!farmId,
    refetchInterval: 60_000,
  });
};
