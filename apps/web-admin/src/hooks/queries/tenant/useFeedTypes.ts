import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  createFeedType,
  patchFeedType,
  setMedicationPrice,
  type FeedTypePatch,
  type FeedTypeRequest,
} from '@/api/tenant/feedTypes';
import type { ItemKind } from '@/api/tenant/inventory';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useCommandKey } from './useBarns';
import { inventoryKeys } from './useInventory';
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
    mutationFn: (v: { kind: ItemKind; id: string; price: number }) =>
      v.kind === 'FEED'
        ? patchFeedType(farmId, v.id, { referencePrice: v.price }, keyFor(v))
        : setMedicationPrice(farmId, v.id, v.price, keyFor(v)),
    onSuccess: refresh,
  });
};
