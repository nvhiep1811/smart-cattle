import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useProfile } from '@/hooks/useAuth';
import { getBarnSlots, listBarns } from '@/api/farm.api';
import { getCattleTwin } from '@/api/cattle.api';

export const herdKeys = {
  barns: (farmId: string) => ['cattle-barns', farmId] as const,
  slots: (farmId: string, barnId: string) => ['barn-slots', farmId, barnId] as const,
  twin: (farmId: string, id: string) => ['cattle-twin', farmId, id] as const,
};

/** The farm's active barns, the one the worker looks at (first with cattle until they pick) and its cows. */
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
  });
  return {
    barns: active,
    barnId,
    pickBarn: setPicked,
    barn: slots.data ?? null,
    isLoading: barns.isLoading || (barnId != null && slots.isLoading),
    isError: barns.isError || slots.isError,
    isRefetching: slots.isRefetching,
    refetch: () => Promise.all([barns.refetch(), slots.refetch()]),
  };
}

/** Everything the cow sheet shows, in one read. */
export function useCowTwin(id: string) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: herdKeys.twin(farmId, id),
    queryFn: () => getCattleTwin(farmId, id),
  });
}
