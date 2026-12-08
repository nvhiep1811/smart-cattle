import { usePhoto } from '@/hooks/usePhoto';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '@/api/http';
import {
  enterIntake,
  fetchIntakeScanImage,
  getCattleIntake,
  getTaskIntake,
  type SelfIntakeRequest,
} from '@/api/tenant/intake';
import { lotBarnIds, listProductionBatches } from '@/api/tenant/herd';
import { useFarmSession } from '@/hooks/useFarmSession';
import { barnKeys } from './useBarns';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm). The task's intake sits under
// 'day-work' so a review decision refreshes it with the day.
export const intakeKeys = {
  task: (farmId: string, taskId: string) =>
    ['tenant', 'day-work', farmId, 'intake', taskId] as const,
  cattle: (farmId: string, cattleId: string) =>
    ['tenant', 'cattle-intake', farmId, cattleId] as const,
  lots: (farmId: string) => ['tenant', 'running-lots', farmId] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** The intake of a task, with each cow's record and scans. */
export const useTaskIntake = (taskId: string | null | undefined) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: intakeKeys.task(farmId, taskId ?? ''),
    queryFn: () => getTaskIntake(farmId, taskId!),
    enabled: !!farmId && !!taskId,
  });
};

/** How a cow came in: null when it came in another way (typed in, or before intakes). */
export const useCattleIntake = (cattleId: string | null | undefined) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: intakeKeys.cattle(farmId, cattleId ?? ''),
    queryFn: async () => {
      try {
        return await getCattleIntake(farmId, cattleId!);
      } catch (e) {
        if (e instanceof ApiError && e.status === 404) return null;
        throw e;
      }
    },
    enabled: !!farmId && !!cattleId,
    staleTime: 60_000,
  });
};

/** The running lot of each barn, by barn id (an intake into a barn joins its lot). */
export const useRunningLots = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: intakeKeys.lots(farmId),
    queryFn: async () =>
      new Map(
        (await listProductionBatches(farmId))
          .filter((l) => l.status === 'ACTIVE')
          .flatMap((l) => lotBarnIds(l).map((id) => [id, l] as const)),
      ),
    enabled: !!farmId,
  });
};

/** An intake scan's photo (whole, or a thumbnail of a long edge), kept for the session (hooks/usePhoto). */
export const useIntakeScanImage = (scanId: string | null, edge?: 160 | 480) => {
  const farmId = useFarmId();
  const key = scanId && farmId ? `${farmId}|intake|${scanId}|${edge ?? 'full'}` : null;
  return usePhoto(key, () => fetchIntakeScanImage(farmId!, scanId!, edge));
};

/** Owner only: self-enter cows directly into a new lot; refreshes barns, herd, lots, ear tags, and day work. */
export const useEnterIntake = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    networkMode: 'always',
    mutationFn: ({ body, idempotencyKey }: { body: SelfIntakeRequest; idempotencyKey: string }) =>
      enterIntake(farmId, body, idempotencyKey),
    onSuccess: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: barnKeys.overview(farmId) }),
        queryClient.invalidateQueries({ queryKey: barnKeys.herd(farmId) }),
        queryClient.invalidateQueries({ queryKey: barnKeys.all(farmId) }),
        queryClient.invalidateQueries({ queryKey: intakeKeys.lots(farmId) }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'ear-tags', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'lots', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'running-lot-keepers', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'workers', farmId] }),
      ]),
  });
};
