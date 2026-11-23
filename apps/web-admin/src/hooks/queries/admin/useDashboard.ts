import { useQuery } from '@tanstack/react-query';
import { getOverview, getRegions, type RegionScope } from '@/api/admin/stats';

export const dashboardKeys = {
  all: ['admin', 'dashboard'] as const,
  overview: (from: string, to: string) => [...dashboardKeys.all, 'overview', from, to] as const,
  regions: (scope: RegionScope, from: string, to: string) =>
    [...dashboardKeys.all, 'regions', scope, from, to] as const,
};

/** Counts, monthly revenue, MRR, farms by plan and order backlog over [from, to). */
export const useOverview = (from: string, to: string) =>
  useQuery({ queryKey: dashboardKeys.overview(from, to), queryFn: () => getOverview(from, to) });

/** Farms and applied revenue by country (world) or Vietnamese province (vn) over [from, to). */
export const useRegions = (scope: RegionScope, from: string, to: string) =>
  useQuery({
    queryKey: dashboardKeys.regions(scope, from, to),
    queryFn: () => getRegions(scope, from, to),
  });
