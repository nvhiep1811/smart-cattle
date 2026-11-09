import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useProfile } from '@/hooks/useAuth';
import { listTargets, recordTarget } from '@/api/acceptance.api';

const targetsKey = (farmId: string, id: string) => ['work-tasks', farmId, 'targets', id] as const;
const specKey = (farmId: string, id: string) => ['work-tasks', farmId, 'spec', id] as const;

/** The task's cows in order; empty for work not done animal by animal. */
export function useTargets(taskId: string) {
  const { farmId } = useProfile();
  return useQuery({ queryKey: targetsKey(farmId, taskId), queryFn: () => listTargets(farmId, taskId) });
}

/** Records one cow; the task's evidence (values in cow order) comes back and the list refreshes. */
export function useRecordTarget(taskId: string) {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      cattleId,
      body,
    }: {
      cattleId: string;
      body: { items?: { index: number; value: number }[]; skipped?: 'NOT_FOUND' | 'SICK' | 'OTHER' };
    }) => recordTarget(farmId, taskId, cattleId, body, Crypto.randomUUID()),
    onSuccess: (spec) => {
      client.setQueryData(specKey(farmId, taskId), spec);
      void client.invalidateQueries({ queryKey: targetsKey(farmId, taskId) });
      void client.invalidateQueries({ queryKey: ['barn-slots', farmId] });
      void client.invalidateQueries({ queryKey: ['cow-health-states', farmId] });
    },
  });
}
