import { useQueries, useQuery } from '@tanstack/react-query';
import { getFarm, type PlatformFarm } from '@/api/admin/farms';

export const farmKeys = {
  all: ['admin', 'farms'] as const,
  detail: (id: string) => [...farmKeys.all, 'detail', id] as const,
};

// Farm names change rarely; keep them for a few minutes across tabs.
const FARM_STALE_MS = 5 * 60_000;

export const useFarm = (id: string | undefined) =>
  useQuery({
    queryKey: farmKeys.detail(id ?? ''),
    queryFn: () => getFarm(id!),
    enabled: !!id,
    staleTime: FARM_STALE_MS,
  });

/** Looks up several farms at once (one cached request per id) and returns them by id. */
export const useFarmsById = (ids: string[]) =>
  useQueries({
    queries: [...new Set(ids)].map((id) => ({
      queryKey: farmKeys.detail(id),
      queryFn: () => getFarm(id),
      staleTime: FARM_STALE_MS,
    })),
    combine: (results) => {
      const byId = new Map<string, PlatformFarm>();
      results.forEach((r) => r.data && byId.set(r.data.id, r.data));
      return byId;
    },
  });
