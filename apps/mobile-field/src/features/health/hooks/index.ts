import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useProfile } from '@/features/auth';
import { listBarns } from '@/api/farm.api';
import { addWeighIn, type WeighIn } from '@/api/cattle.api';
import { getCowStates, getHealthSigns, reportHealth, type HealthReport } from '@/api/health.api';
import { statesByCow } from '../utils/states';

const keys = {
  signs: (farmId: string) => ['health-signs', farmId] as const,
  states: (farmId: string) => ['cow-health-states', farmId] as const,
  barns: (farmId: string) => ['barns', farmId] as const,
};

/** The signs to pick from; they only change with a server release. */
export function useHealthSigns() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.signs(farmId),
    queryFn: () => getHealthSigns(farmId),
    staleTime: Infinity,
  });
}

/** Each cow's health state, by cattle id; refreshed every minute so the owner's decisions show up. */
export function useCowStates() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.states(farmId),
    queryFn: async () => statesByCow(await getCowStates(farmId)),
    refetchInterval: 60_000,
  });
}

/** Isolation barns with room, to separate a cow into. */
export function useIsolationBarns() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.barns(farmId),
    queryFn: async () =>
      (await listBarns(farmId)).filter(
        (b) => b.layout?.purpose === 'ISOLATION' && b.status === 'ACTIVE',
      ),
  });
}

/** Sends a report; the herd's states and list refresh after it. */
export function useReportHealth() {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: HealthReport) => reportHealth(farmId, body, Crypto.randomUUID()),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: keys.states(farmId) });
      void client.invalidateQueries({ queryKey: keys.barns(farmId) });
      void client.invalidateQueries({ queryKey: ['cattle-list', farmId] });
      void client.invalidateQueries({ queryKey: ['barn-slots', farmId] });
      void client.invalidateQueries({ queryKey: ['cattle-twin', farmId] });
    },
  });
}

/** Records a weigh-in; the barn's average and the cow's sheet refresh after it. */
export function useWeighIn() {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ cattleId, body }: { cattleId: string; body: WeighIn }) =>
      addWeighIn(farmId, cattleId, body, Crypto.randomUUID()),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['barn-slots', farmId] });
      void client.invalidateQueries({ queryKey: ['cattle-twin', farmId] });
    },
  });
}
