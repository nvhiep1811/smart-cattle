import { useQueryClient } from '@tanstack/react-query';
import { useCallback } from 'react';
import { photo } from '@/api/imageLine';
import { getCattleTwin } from '@/api/tenant/cattleTwin';
import { getCowLog } from '@/api/tenant/history';
import { fetchIntakeScanImage, getCattleIntake, getTaskIntake } from '@/api/tenant/intake';
import { ApiError } from '@/api/http';
import { useFarmSession } from '@/hooks/useFarmSession';
import { twinKeys } from './useCattleTwin';
import { intakeKeys } from './useIntake';
import { lotKeys } from './useLots';

const FRESH = 30_000;

/**
 * Reads ahead what a cow's log opens with — its log, its intake, its twin, the intake's photos as thumbnails — while
 * the pointer rests on its row, so picking it shows them at once. Each is read once in FRESH; a failure is left for
 * the log to show.
 */
export function usePeekCow() {
  const client = useQueryClient();
  const farmId = useFarmSession().currentFarmId ?? '';
  return useCallback(
    (cattleId: string) => {
      if (!farmId) return;
      void client.prefetchQuery({
        queryKey: lotKeys.cowLog(farmId, cattleId),
        queryFn: () => getCowLog(farmId, cattleId),
        staleTime: FRESH,
      });
      void client.prefetchQuery({
        queryKey: twinKeys.one(farmId, cattleId),
        queryFn: () => getCattleTwin(farmId, cattleId),
        staleTime: FRESH,
      });
      void client
        .fetchQuery({
          queryKey: intakeKeys.cattle(farmId, cattleId),
          queryFn: async () => {
            try {
              return await getCattleIntake(farmId, cattleId);
            } catch (e) {
              if (e instanceof ApiError && e.status === 404) return null;
              throw e;
            }
          },
          staleTime: FRESH,
        })
        .then((intake) => {
          if (!intake) return;
          void client.prefetchQuery({
            queryKey: intakeKeys.task(farmId, intake.workTaskId),
            queryFn: () => getTaskIntake(farmId, intake.workTaskId),
            staleTime: FRESH,
          });
          for (const scan of intake.scans)
            void photo(`${farmId}|intake|${scan.id}|160`, () =>
              fetchIntakeScanImage(farmId, scan.id, 160),
            ).catch(() => undefined);
        })
        .catch(() => undefined);
    },
    [client, farmId],
  );
}
