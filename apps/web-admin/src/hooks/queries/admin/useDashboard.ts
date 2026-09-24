import { useQuery } from '@tanstack/react-query';
import { features } from '@/config/features';
import {
  getRegionStats,
  getRevenueStats,
  listRecentPayments,
  type RegionScope,
} from '@/api/admin/stats';
import { sampleRegions, samplePayments, sampleRevenue } from '@/api/admin/fixtures/dashboard';

export const dashboardKeys = {
  all: ['admin', 'dashboard'] as const,
  revenue: (from: string, to: string) => [...dashboardKeys.all, 'revenue', from, to] as const,
  regions: (scope: RegionScope, from: string, to: string) =>
    [...dashboardKeys.all, 'regions', scope, from, to] as const,
  payments: () => [...dashboardKeys.all, 'payments'] as const,
};

/** Every hook reports `isSample` so the UI can label sample numbers until the API is enabled. */
export const useRevenueStats = (from: string, to: string) => {
  const live = features.adminRevenueStats;
  const query = useQuery({
    queryKey: dashboardKeys.revenue(from, to),
    queryFn: () => (live ? getRevenueStats(from, to) : Promise.resolve(sampleRevenue)),
  });
  return { ...query, isSample: !live };
};

export const useRegionStats = (scope: RegionScope, from: string, to: string) => {
  const live = features.adminRegionStats;
  const query = useQuery({
    queryKey: dashboardKeys.regions(scope, from, to),
    queryFn: () => (live ? getRegionStats(scope, from, to) : Promise.resolve(sampleRegions[scope])),
  });
  return { ...query, isSample: !live };
};

export const useRecentPayments = () => {
  const live = features.adminRevenueStats;
  const query = useQuery({
    queryKey: dashboardKeys.payments(),
    queryFn: () =>
      live ? listRecentPayments(5).then((page) => page.items) : Promise.resolve(samplePayments),
  });
  return { ...query, isSample: !live };
};
