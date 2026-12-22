import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { newIdempotencyKey } from '@/api/http';
import {
  createSalePlan,
  deliver,
  endSalePlan,
  getDelivery,
  getDeliveryOfTask,
  getLastCheck,
  listSaleCandidates,
  updateSalePlan,
  giveWeighTask,
  listSalePlans,
} from '@/api/tenant/sales';
import { useFarmSession } from '@/hooks/useFarmSession';
import { lotKeys } from './useLots';
import { reviewKeys } from './useTaskReviews';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const saleKeys = {
  all: (farmId: string) => ['tenant', 'sales', farmId] as const,
  plans: (farmId: string) => [...saleKeys.all(farmId), 'plans'] as const,
  delivery: (farmId: string, id: string) => [...saleKeys.all(farmId), 'delivery', id] as const,
  candidates: (farmId: string, lot: string, at: string) =>
    [...saleKeys.all(farmId), 'candidates', lot, at] as const,
  lastCheck: (farmId: string, cattle: string) => ['tenant', 'last-check', farmId, cattle] as const,
  deliveryOfTask: (farmId: string, task: string) =>
    [...saleKeys.all(farmId), 'delivery-of-task', task] as const,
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
      mutationFn: ({
        planId,
        ...body
      }: {
        planId: string;
        membershipId?: string | null;
        at?: string | null;
      }) => giveWeighTask(farmId, planId, body, newIdempotencyKey()),
      onSettled: refresh,
    }),
    move: useMutation({
      mutationFn: ({
        planId,
        ...body
      }: { planId: string } & Parameters<typeof updateSalePlan>[2]) =>
        updateSalePlan(farmId, planId, body, newIdempotencyKey()),
      onSettled: refresh,
    }),
    end: useMutation({
      mutationFn: ({
        planId,
        how,
        ...body
      }: {
        planId: string;
        how: 'cancel' | 'close';
        expectedVersion: number;
        reason: string;
      }) => endSalePlan(farmId, planId, how, body, newIdempotencyKey()),
      onSettled: refresh,
    }),
  };
};

/** A ticket's delivery (its run's cows with their full readings and tạm tính), refreshed while the run is done. */
export const useDelivery = (planId: string | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: saleKeys.delivery(farmId, planId ?? ''),
    queryFn: () => getDelivery(farmId, planId!),
    enabled: !!farmId && !!planId,
    refetchInterval: 20_000,
  });
};

/** The delivery a handed-in run belongs to (Duyệt kết quả). */
export const useDeliveryOfTask = (taskId: string | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: saleKeys.deliveryOfTask(farmId, taskId ?? ''),
    queryFn: () => getDeliveryOfTask(farmId, taskId!),
    enabled: !!farmId && !!taskId,
  });
};

/**
 * Xác nhận đã giao. It changes the reviews, the herd (cows sold, a lot ended), the lots' work and the readings in the
 * cows' records.
 */
export const useDeliver = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      planId,
      idempotencyKey,
      ...body
    }: { planId: string; idempotencyKey: string } & Parameters<typeof deliver>[2]) =>
      deliver(farmId, planId, body, idempotencyKey),
    retry: false,
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: saleKeys.all(farmId) }),
        client.invalidateQueries({ queryKey: lotKeys.all(farmId) }),
        client.invalidateQueries({ queryKey: reviewKeys.all(farmId) }),
        client.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'cattle'] }),
        client.invalidateQueries({ queryKey: ['tenant', 'cattle-twin', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'barns'] }),
        client.invalidateQueries({ queryKey: ['tenant', 'running-lots', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'lots'] }),
        client.invalidateQueries({ queryKey: ['tenant', 'worker-points', farmId] }),
      ]),
  });
};

/** A lot's cows with their clearance at the buyer's time (the ticket sheet). */
export const useSaleCandidates = (lotId: string | null, at: string | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: saleKeys.candidates(farmId, lotId ?? '', at ?? ''),
    queryFn: () => listSaleCandidates(farmId, lotId!, at!),
    enabled: !!farmId && !!lotId && !!at,
  });
};

/** Each cow's last full check, by cow (the ticket sheet lists every cow with its readings). */
export const useLastChecks = (cattleIds: string[]) => {
  const farmId = useFarmId();
  const results = useQueries({
    queries: cattleIds.map((id) => ({
      queryKey: saleKeys.lastCheck(farmId, id),
      queryFn: () => getLastCheck(farmId, id),
      enabled: !!farmId,
      staleTime: 60_000,
    })),
  });
  return new Map(cattleIds.map((id, i) => [id, results[i]?.data ?? null] as const));
};
