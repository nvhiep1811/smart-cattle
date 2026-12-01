import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import {
  createMedication,
  listMedications,
  patchMedication,
  type MedicationRequest,
} from '@/api/tenant/medications';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useCommandKey } from './useBarns';
import { inventoryKeys } from './useInventory';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const medicationKeys = {
  all: (farmId: string) => ['tenant', 'medications', farmId] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** The farm's drugs and vaccines with their withdrawal days; owner only. */
export const useMedications = (enabled = true) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: medicationKeys.all(farmId),
    queryFn: () => listMedications(farmId),
    enabled: !!farmId && enabled,
  });
};

/** Drug id → withdrawal days, for labels next to a drug's name. */
export const useMedicationDays = (enabled = true) => {
  const { data } = useMedications(enabled);
  // The generated Medication has id?: string, so rows without one are dropped to keep Map<string, number>.
  return useMemo(
    () =>
      new Map<string, number>(
        (data ?? []).flatMap((m) => (m.id ? [[m.id, m.withdrawalPeriodDays] as const] : [])),
      ),
    [data],
  );
};

/** Owner: add a drug, or change one (id); refreshes the drug list and the stock. */
export const useSaveMedication = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: ({
      id,
      body,
    }: {
      id?: string;
      body: MedicationRequest & { confirmPriceJump?: boolean };
    }) =>
      id
        ? patchMedication(farmId, id, body, keyFor({ id, body }))
        : createMedication(farmId, body, keyFor({ body })),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: medicationKeys.all(farmId) });
      void queryClient.invalidateQueries({ queryKey: inventoryKeys.all(farmId) });
    },
  });
};
