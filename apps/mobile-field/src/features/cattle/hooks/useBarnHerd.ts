import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useProfile } from '@/hooks/useAuth';
import { getBarnSlots, listBarns } from '@/api/farm.api';
import type { CowPending } from '@/api/cattle.api';
import { getCattleTwin } from '@/api/cattle.api';
import { getCattleIntake } from '@/api/intake.api';
import { listPendingMoves } from '@/api/acceptance.api';

export const herdKeys = {
  barns: (farmId: string) => ['cattle-barns', farmId] as const,
  slots: (farmId: string, barnId: string) => ['barn-slots', farmId, barnId] as const,
  twin: (farmId: string, id: string) => ['cattle-twin', farmId, id] as const,
  pending: (farmId: string) => ['pending-moves', farmId] as const,
};

/**
 * The farm's active barns, the one the worker looks at (first with cattle until they pick) and its cows. A cow walked
 * in by work waiting for the owner already shows here (arriving), and no longer in the barn it left; a refusal shows
 * it back where it was.
 */
export function useBarnHerd() {
  const { farmId } = useProfile();
  const [picked, setPicked] = useState<string | null>(null);
  const barns = useQuery({
    queryKey: herdKeys.barns(farmId),
    queryFn: () => listBarns(farmId),
  });
  const active = useMemo(
    () => (barns.data ?? []).filter((b) => b.status === 'ACTIVE'),
    [barns.data],
  );
  const barnId = picked ?? active.find((b) => b.occupancy > 0)?.id ?? active[0]?.id ?? null;
  const slots = useQuery({
    queryKey: herdKeys.slots(farmId, barnId ?? ''),
    queryFn: () => getBarnSlots(farmId, barnId!),
    enabled: barnId != null,
    // Readings sent from the field show within seconds, and stop blinking soon after the owner decides.
    refetchInterval: 15_000,
  });
  const pending = useQuery({
    queryKey: herdKeys.pending(farmId),
    queryFn: () => listPendingMoves(farmId),
  });
  const { barn, arriving } = useMemo(() => {
    const here = slots.data;
    const moves = pending.data ?? [];
    if (!here) return { barn: null, arriving: new Set<string>() };
    const coming = moves.filter(
      (m) => m.toBarnId === here.id && !here.cattle.some((c) => c.id === m.cattleId),
    );
    return {
      barn: {
        ...here,
        cattle: [
          ...here.cattle.filter(
            (c) => !moves.some((m) => m.cattleId === c.id && m.toBarnId !== here.id),
          ),
          ...coming.map((m) => ({
            id: m.cattleId,
            code: m.cattleCode,
            breed: null,
            sex: null,
            slotNo: null,
            latestWeightKg: null,
            lastWeighedAt: null,
            latestHealth: null,
            healthIndex: null,
            isolation: null,
            pending: [] as CowPending[],
            waiting: null,
          })),
        ],
      },
      arriving: new Set(moves.filter((m) => m.toBarnId === here.id).map((m) => m.cattleId)),
    };
  }, [slots.data, pending.data]);
  return {
    barns: active,
    barnId,
    pickBarn: setPicked,
    barn,
    /** Cows walked into this barn, waiting for the owner's acceptance. */
    arriving,
    isLoading: barns.isLoading || (barnId != null && slots.isLoading),
    isError: barns.isError || slots.isError,
    isRefetching: slots.isRefetching || pending.isRefetching,
    refetch: () => Promise.all([barns.refetch(), slots.refetch(), pending.refetch()]),
  };
}

/** How the cow came in, with its intake's skin photos; it never changes, so it is read once. */
export function useCowIntake(id: string) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: [...herdKeys.twin(farmId, id), 'intake'],
    queryFn: () => getCattleIntake(farmId, id),
    staleTime: Infinity,
  });
}

/** Everything the cow sheet shows, in one read. */
export function useCowTwin(id: string) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: herdKeys.twin(farmId, id),
    queryFn: () => getCattleTwin(farmId, id),
    refetchInterval: 15_000,
  });
}
