import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useRef } from 'react';
import { newIdempotencyKey } from '@/api/http';
import {
  changeCattleSlot,
  createBarn,
  getBarnOverview,
  getBarnSlots,
  listAreaNorms,
  moveCattle,
  updateBarn,
  type BarnInput,
  type MovementInput,
} from '@/api/tenant/barns';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const barnKeys = {
  all: (farmId: string) => ['tenant', 'barns', farmId] as const,
  overview: (farmId: string) => [...barnKeys.all(farmId), 'overview'] as const,
  areaNorms: (farmId: string) => [...barnKeys.all(farmId), 'area-norms'] as const,
  slots: (farmId: string, barnId: string) => [...barnKeys.all(farmId), 'slots', barnId] as const,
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
const useCommandKey = () => {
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
