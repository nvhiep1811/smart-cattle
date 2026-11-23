import { useQueries, useQuery } from '@tanstack/react-query';
import { getFarm, listFarms, type PlatformFarm } from '@/api/admin/farms';

export const farmKeys = {
  all: ['admin', 'farms'] as const,
  detail: (id: string) => [...farmKeys.all, 'detail', id] as const,
  options: () => [...farmKeys.all, 'options'] as const,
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

/**
 * Farms for filter dropdowns, sorted by name. Loads the first 50 (the contract's page limit);
 * switch to a searchable picker when the platform grows past that.
 */
export const useFarmOptions = () =>
  useQuery({
    queryKey: farmKeys.options(),
    queryFn: () => listFarms({ size: 50 }),
    select: (page) => [...page.items].sort((a, b) => a.name.localeCompare(b.name, 'vi')),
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
