import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { newIdempotencyKey } from '@/api/http';
import {
  createSalePlan,
  getSalePlan,
  getTaskTargets,
  getWeighTask,
  giveWeighTask,
  listSalePlans,
  sellAtWeights,
} from '@/api/tenant/sales';
import { useFarmSession } from '@/hooks/useFarmSession';
import { lotKeys } from './useLots';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const saleKeys = {
  all: (farmId: string) => ['tenant', 'sales', farmId] as const,
  plans: (farmId: string) => [...saleKeys.all(farmId), 'plans'] as const,
  plan: (farmId: string, id: string) => [...saleKeys.all(farmId), 'plan', id] as const,
  weigh: (farmId: string, id: string) => [...saleKeys.all(farmId), 'weigh', id] as const,
  targets: (farmId: string, task: string) => [...saleKeys.all(farmId), 'targets', task] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

export const useSalePlans = (owner: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: saleKeys.plans(farmId),
    queryFn: () => listSalePlans(farmId),
    enabled: !!farmId && owner,
  });
};

/** A plan, its weighing task (null before it is handed out) and the cows weighed so far, refreshed while weighing. */
export const useSaleTicket = (planId: string | null) => {
  const farmId = useFarmId();
  const plan = useQuery({
    queryKey: saleKeys.plan(farmId, planId ?? ''),
    queryFn: () => getSalePlan(farmId, planId!),
    enabled: !!farmId && !!planId,
  });
  const weigh = useQuery({
    queryKey: saleKeys.weigh(farmId, planId ?? ''),
    queryFn: () => getWeighTask(farmId, planId!),
    enabled: !!farmId && !!planId,
    refetchInterval: 20_000,
  });
  const task = weigh.data && weigh.data.status !== 'CANCELLED' ? weigh.data.workTaskId : null;
  const targets = useQuery({
    queryKey: saleKeys.targets(farmId, task ?? ''),
    queryFn: () => getTaskTargets(farmId, task!),
    enabled: !!farmId && !!task,
    refetchInterval: 20_000,
  });
  return { plan, weigh, targets };
};

export const useSaleActions = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const refresh = () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: saleKeys.all(farmId) }),
      queryClient.invalidateQueries({ queryKey: lotKeys.all(farmId) }),
    ]);
  return {
    create: useMutation({
      mutationFn: (body: Parameters<typeof createSalePlan>[1]) =>
        createSalePlan(farmId, body, newIdempotencyKey()),
      onSettled: refresh,
    }),
    give: useMutation({
      mutationFn: ({ planId, ...body }: { planId: string; membershipId: string; at: string }) =>
        giveWeighTask(farmId, planId, body, newIdempotencyKey()),
      onSettled: refresh,
    }),
    sell: useMutation({
      mutationFn: (body: Parameters<typeof sellAtWeights>[1]) =>
        sellAtWeights(farmId, body, newIdempotencyKey()),
      onSettled: refresh,
    }),
  };
};
