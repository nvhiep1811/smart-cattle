import { useQueries, useQuery } from '@tanstack/react-query';
import { ApiError } from '@/api/http';
import { getFarm, getFarmSetup, listProvinces, type Farm } from '@/api/tenant/farms';

export const tenantFarmKeys = {
  all: ['tenant', 'farms'] as const,
  detail: (id: string) => [...tenantFarmKeys.all, 'detail', id] as const,
  provinces: ['provinces'] as const,
};

const FARM_STALE_MS = 5 * 60_000;

/** Farm records for the signed-in member's memberships, in membership order. */
export const useMyFarms = (farmIds: string[]) =>
  useQueries({
    queries: farmIds.map((id) => ({
      queryKey: tenantFarmKeys.detail(id),
      // A farm waiting for its first payment refuses the full read; its setup still names and places it.
      queryFn: () =>
        getFarm(id).catch((e: unknown) => {
          if (e instanceof ApiError && e.status === 403) return getFarmSetup(id);
          throw e;
        }),
      staleTime: FARM_STALE_MS,
    })),
    combine: (results) => ({
      farms: results.map((r) => r.data).filter((f): f is Farm => !!f),
      isLoading: results.some((r) => r.isLoading),
    }),
  });

/** Province code → name, for farm subtitles. */
export const useProvinceNames = () =>
  useQuery({
    queryKey: tenantFarmKeys.provinces,
    queryFn: listProvinces,
    staleTime: 24 * 60 * 60_000,
    select: (provinces) => new Map(provinces.map((p) => [p.code, p.name])),
  });
