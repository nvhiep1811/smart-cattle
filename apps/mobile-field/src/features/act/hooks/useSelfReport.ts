import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useProfile } from '@/hooks/useAuth';
import { getTaskTypes, handInTask, selfReport, type SelfReport } from '@/api/acceptance.api';
import { getBarnSlots } from '@/api/farm.api';

/** The shared task taxonomy (same cache as the task screens). */
export function useTaskCatalog() {
  const { farmId } = useProfile();
  return useQuery({ queryKey: ['task-types', farmId], queryFn: () => getTaskTypes(farmId), staleTime: Infinity });
}

/** The barn's cows, for work done over the whole barn. */
export function useBarnCows(barnId: string | undefined) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: ['barn-slots', farmId, barnId ?? ''],
    queryFn: () => getBarnSlots(farmId, barnId!),
    enabled: !!barnId,
  });
}

/** Sends the report; hands it in at once when nothing is left to add (no photo step, no cow to go through). */
export function useSelfReport() {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({ body, handIn }: { body: SelfReport; handIn: boolean }) => {
      const spec = await selfReport(farmId, body, Crypto.randomUUID());
      return handIn ? handInTask(farmId, spec.workTaskId, Crypto.randomUUID(), null) : spec;
    },
    onSuccess: () => void client.invalidateQueries({ queryKey: ['work-tasks', farmId] }),
  });
}
