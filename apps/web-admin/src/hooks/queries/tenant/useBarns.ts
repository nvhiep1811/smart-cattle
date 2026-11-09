import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useRef } from 'react';
import { newIdempotencyKey } from '@/api/http';
import {
  changeCattleSlot,
  createBarn,
  deleteBarn,
  getBarnOverview,
  getBarnSlots,
  listAreaNorms,
  moveCattle,
  updateBarn,
  type BarnInput,
  type MovementInput,
} from '@/api/tenant/barns';
import {
  createCattle,
  getCattleHistory,
  listActiveCattle,
  listProductionBatches,
  type NewCattle,
} from '@/api/tenant/herd';
import { createWorkTask, type NewWorkTask } from '@/api/tenant/workTasks';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const barnKeys = {
  all: (farmId: string) => ['tenant', 'barns', farmId] as const,
  overview: (farmId: string) => [...barnKeys.all(farmId), 'overview'] as const,
  areaNorms: (farmId: string) => [...barnKeys.all(farmId), 'area-norms'] as const,
  slots: (farmId: string, barnId: string) => [...barnKeys.all(farmId), 'slots', barnId] as const,
  herd: (farmId: string) => [...barnKeys.all(farmId), 'herd'] as const,
  history: (farmId: string, cattleId: string) =>
    [...barnKeys.all(farmId), 'history', cattleId] as const,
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

/**
 * Every active animal with its barn and lot, and the farm's lots, so the overview plans can colour cattle by
 * lot. Under the barn keys, so a move refreshes it with the rest.
 */
export const useBarnHerd = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: barnKeys.herd(farmId),
    queryFn: async () => {
      const [cattle, lots] = await Promise.all([
        listActiveCattle(farmId),
        listProductionBatches(farmId),
      ]);
      return { cattle, lots };
    },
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

export type BarnBulkAction = 'pause' | 'delete';

/**
 * Owner only: pause (INACTIVE) or delete several barns, one request after another, then refresh every barn and
 * lot read. Resolves with how many went through and the ones the server refused, with its error.
 */
export const useBarnBulk = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ action, ids }: { action: BarnBulkAction; ids: string[] }) => {
      const refused: { id: string; error: unknown }[] = [];
      for (const id of ids) {
        try {
          if (action === 'delete') await deleteBarn(farmId, id);
          else await updateBarn(farmId, id, { status: 'INACTIVE' });
        } catch (error) {
          refused.push({ id, error });
        }
      }
      return { done: ids.length - refused.length, refused };
    },
    onSettled: () => {
      void queryClient.invalidateQueries({ queryKey: barnKeys.all(farmId) });
      void queryClient.invalidateQueries({ queryKey: ['tenant', 'lots', farmId] });
    },
  });
};

/** Where each animal of the barn stands, with its latest weight and health record. */
export const useBarnSlots = (barnId: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: barnKeys.slots(farmId, barnId),
    queryFn: () => getBarnSlots(farmId, barnId),
    enabled: !!farmId && !!barnId,
    refetchInterval: 60_000,
  });
};

/**
 * One key per request body: a retry of the same command reuses it, while a changed form (after a refusal,
 * which stores nothing) gets a fresh one.
 */
export const useCommandKey = () => {
  const last = useRef<{ body: string; key: string } | null>(null);
  return (body: unknown) => {
    const text = JSON.stringify(body);
    if (last.current?.body !== text) last.current = { body: text, key: newIdempotencyKey() };
    return last.current.key;
  };
};

/** Owner only: move one animal to another barn; refreshes every barn read. */
export const useMoveCattle = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: ({ cattleId, body }: { cattleId: string; body: MovementInput }) =>
      moveCattle(farmId, cattleId, body, keyFor({ cattleId, body })),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: barnKeys.all(farmId) }),
  });
};

/** Owner only: move an animal to another free slot of its barn. */
export const useChangeSlot = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: ({ cattleId, slotNo }: { cattleId: string; slotNo: number }) =>
      changeCattleSlot(farmId, cattleId, slotNo, keyFor({ cattleId, slotNo })),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: barnKeys.all(farmId) }),
  });
};

/** Owner only: register an animal straight into a barn; refreshes every barn read. */
export const useAddCattle = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: (body: NewCattle) => createCattle(farmId, body, keyFor(body)),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: barnKeys.all(farmId) }),
  });
};

/** Intake, moves and weigh-ins of one animal, newest first. */
export const useCattleHistory = (cattleId: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: barnKeys.history(farmId, cattleId),
    queryFn: () => getCattleHistory(farmId, cattleId),
    enabled: !!farmId && !!cattleId,
  });
};

/** Owner only: a one-off task for one worker, e.g. about one animal of the barn. */
export const useCreateWorkTask = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: (body: NewWorkTask) => createWorkTask(farmId, body, keyFor(body)),
    // The day's work and its people refresh with the new task.
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['tenant', 'workers', farmId] });
      void queryClient.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] });
      void queryClient.invalidateQueries({ queryKey: ['tenant', 'plan-day', farmId] });
    },
  });
};
