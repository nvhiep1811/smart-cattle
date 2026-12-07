import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  createFeedType,
  patchFeedType,
  repriceFeedLogs,
  setMedicationPrice,
  voidFeedLog,
  type FeedTypePatch,
  type FeedTypeRequest,
  type RepriceFeedLogsRequest,
} from '@/api/tenant/feedTypes';
import type { ItemKind } from '@/api/tenant/inventory';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useCommandKey } from './useBarns';
import { inventoryKeys } from './useInventory';
import { lotKeys } from './useLots';
import { medicationKeys } from './useMedications';
import { reportKeys } from './useReports';

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** A price changes the stock page, the drug list and the cost reports. */
const useRefreshPrices = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: inventoryKeys.all(farmId) });
    void queryClient.invalidateQueries({ queryKey: medicationKeys.all(farmId) });
    void queryClient.invalidateQueries({ queryKey: reportKeys.all(farmId) });
    void queryClient.invalidateQueries({ queryKey: lotKeys.all(farmId) });
  };
};

/** Owner: add a feed (with its unit, kg per unit and price per unit), or change one (id). */
export const useSaveFeedType = () => {
  const farmId = useFarmId();
  const keyFor = useCommandKey();
  const refresh = useRefreshPrices();
  return useMutation({
    mutationFn: (v: { id: string; patch: FeedTypePatch } | { create: FeedTypeRequest }) =>
      'create' in v
        ? createFeedType(farmId, v.create, keyFor(v))
        : patchFeedType(farmId, v.id, v.patch, keyFor(v)),
    onSuccess: refresh,
  });
};

/** Owner: the price one unit of a feed or a drug is costed at from now on. */
export const useSetPrice = () => {
  const farmId = useFarmId();
  const keyFor = useCommandKey();
  const refresh = useRefreshPrices();
  return useMutation({
    mutationFn: (v: { kind: ItemKind; id: string; price: number; confirmPriceJump?: boolean }) =>
      v.kind === 'FEED'
        ? patchFeedType(
            farmId,
            v.id,
            { referencePrice: v.price, ...(v.confirmPriceJump ? { confirmPriceJump: true } : {}) },
            keyFor(v),
          )
        : setMedicationPrice(farmId, v.id, v.price, keyFor(v), v.confirmPriceJump),
    onSuccess: refresh,
  });
};

/** Owner: audited batch price correction for active feed logs of a feed type in [from, to). */
export const useRepriceFeedLogs = () => {
  const farmId = useFarmId();
  const keyFor = useCommandKey();
  const refresh = useRefreshPrices();
  return useMutation({
    mutationFn: (v: { feedTypeId: string; body: RepriceFeedLogsRequest }) =>
      repriceFeedLogs(farmId, v.feedTypeId, v.body, keyFor(v)),
    onSuccess: refresh,
  });
};

/** Owner: void one feed log with an explicit reason. */
export const useVoidFeedLog = () => {
  const farmId = useFarmId();
  const keyFor = useCommandKey();
  const refresh = useRefreshPrices();
  return useMutation({
    mutationFn: (v: { logId: string; reason: string }) =>
      voidFeedLog(farmId, v.logId, v.reason, keyFor(v)),
    onSuccess: refresh,
  });
};
