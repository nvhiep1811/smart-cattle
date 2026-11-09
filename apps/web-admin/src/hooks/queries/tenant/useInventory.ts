import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  bookMovement,
  getInventory,
  listMovements,
  type ItemKind,
  type MovementRequest,
} from '@/api/tenant/inventory';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useCommandKey } from './useBarns';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const inventoryKeys = {
  all: (farmId: string) => ['tenant', 'inventory', farmId] as const,
  movements: (farmId: string, itemId: string) =>
    [...inventoryKeys.all(farmId), 'movements', itemId] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** Every active feed and medicine with its stock, daily use and run-out date; owner only. */
export const useInventory = (enabled = true) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: inventoryKeys.all(farmId),
    queryFn: () => getInventory(farmId),
    enabled: !!farmId && enabled,
    refetchInterval: 60_000,
  });
};

/** The latest movements of one item, newest first. */
export const useMovements = (kind: ItemKind | undefined, itemId: string | undefined) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: inventoryKeys.movements(farmId, itemId ?? ''),
    queryFn: () => listMovements(farmId, kind ?? 'FEED', itemId ?? ''),
    enabled: !!farmId && !!kind && !!itemId,
  });
};

/** Owner only: book a receipt, issue or loss, then refresh the stock. */
export const useBookMovement = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: (body: MovementRequest) => bookMovement(farmId, body, keyFor(body)),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: inventoryKeys.all(farmId) }),
  });
};
