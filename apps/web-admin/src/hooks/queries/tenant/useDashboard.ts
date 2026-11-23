import { useQuery } from '@tanstack/react-query';
import {
  getFinancialSummary,
  getSale,
  getWorkSchedule,
  listDiagnoses,
  listExpenses,
  listSales,
  listWorkBetween,
} from '@/api/tenant/dashboard';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const dashboardKeys = {
  all: (farmId: string) => ['tenant', 'dashboard', farmId] as const,
  summary: (farmId: string, from: string, to: string) =>
    [...dashboardKeys.all(farmId), 'summary', from, to] as const,
  expenses: (farmId: string) => [...dashboardKeys.all(farmId), 'expenses'] as const,
  sales: (farmId: string) => [...dashboardKeys.all(farmId), 'sales'] as const,
  scans: (farmId: string) => [...dashboardKeys.all(farmId), 'scans'] as const,
  work: (farmId: string, from: string, to: string) =>
    [...dashboardKeys.all(farmId), 'work', from, to] as const,
  schedule: (farmId: string) => [...dashboardKeys.all(farmId), 'schedule'] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** Owner: the farm's revenue, expenses and difference over [from, to). */
export const useFinancialSummary = (from: string, to: string, enabled: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: dashboardKeys.summary(farmId, from, to),
    queryFn: () => getFinancialSummary(farmId, from, to),
    enabled: !!farmId && enabled,
    refetchInterval: 60_000,
  });
};

/** Owner: every active expense record. */
export const useExpenses = (enabled: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: dashboardKeys.expenses(farmId),
    queryFn: async () => (await listExpenses(farmId)).filter((e) => e.status === 'ACTIVE'),
    enabled: !!farmId && enabled,
    refetchInterval: 60_000,
  });
};

/** Owner: every sale with its lines, so each sold cow has its day and price. The details load together. */
export const useSalesWithLines = (enabled: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: dashboardKeys.sales(farmId),
    queryFn: async () => {
      const sales = await listSales(farmId);
      return Promise.all(sales.map((s) => (s.items ? s : getSale(farmId, s.id))));
    },
    enabled: !!farmId && enabled,
    refetchInterval: 60_000,
  });
};

/** Every saved skin scan. */
export const useDiagnoses = (enabled: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: dashboardKeys.scans(farmId),
    queryFn: () => listDiagnoses(farmId),
    enabled: !!farmId && enabled,
    refetchInterval: 60_000,
  });
};

/** Every task scheduled in [from, to), cancelled ones included; refreshed every 30 s. */
export const useWorkBetween = (from: string, to: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: dashboardKeys.work(farmId, from, to),
    queryFn: () => listWorkBetween(farmId, from, to),
    enabled: !!farmId,
    refetchInterval: 30_000,
  });
};

/** The farm's working hours; changes rarely. */
export const useWorkSchedule = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: dashboardKeys.schedule(farmId),
    queryFn: () => getWorkSchedule(farmId),
    enabled: !!farmId,
    staleTime: 10 * 60_000,
  });
};
