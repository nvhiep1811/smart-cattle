import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { getBarnOverview, getBarnSlots } from '@/api/tenant/barns';
import {
  addLotBarn,
  listAllCattle,
  listProductionBatches,
  removeLotBarn,
} from '@/api/tenant/herd';
import { getCowLog, getLotLog } from '@/api/tenant/history';
import { getLotEconomics, getLotHerd } from '@/api/tenant/lotEconomics';
import {
  completeProductionBatch,
  deleteProductionBatch,
  getBatchFcr,
  getBatchFinancial,
  type BatchFinancial,
  type FcrAssessment,
} from '@/api/tenant/lots';
import { useFarmSession } from '@/hooks/useFarmSession';
import { barnKeys } from './useBarns';
import { intakeKeys } from './useIntake';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const lotKeys = {
  all: (farmId: string) => ['tenant', 'lots', farmId] as const,
  board: (farmId: string) => [...lotKeys.all(farmId), 'board'] as const,
  money: (farmId: string, lotId: string, from: string, to: string, owner: boolean) =>
    [...lotKeys.all(farmId), 'money', lotId, from, to, owner] as const,
  economics: (farmId: string, lotId: string) =>
    [...lotKeys.all(farmId), 'economics', lotId] as const,
  herd: (farmId: string, lotId: string) => [...lotKeys.all(farmId), 'herd', lotId] as const,
  lotLog: (farmId: string, lotId: string) => [...lotKeys.all(farmId), 'log', lotId] as const,
  cowLog: (farmId: string, cattleId: string) =>
    [...lotKeys.all(farmId), 'cow-log', cattleId] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/**
 * The lots with every animal they took in, the latest weights from the barns' slot lists and the overview's
 * health attention. The lots, cattle and overview load together; the slot lists follow the overview.
 */
export const useLotBoard = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: lotKeys.board(farmId),
    queryFn: async () => {
      const [lots, cattle, overview] = await Promise.all([
        listProductionBatches(farmId),
        listAllCattle(farmId),
        getBarnOverview(farmId),
      ]);
      const slots = await Promise.all(overview.barns.map((b) => getBarnSlots(farmId, b.id)));
      return {
        lots,
        cattle,
        weighed: new Map(slots.flatMap((s) => s.cattle.map((c) => [c.id, c] as const))),
        barnNames: new Map(overview.barns.map((b) => [b.id, b.name] as const)),
        attention: overview.barns.flatMap((b) => b.attention),
      };
    },
    enabled: !!farmId,
    refetchInterval: 60_000,
  });
};

export interface LotMoney {
  /** Owner only; null for workers. */
  financial: BatchFinancial | null;
  /** Null when the report could not be read. */
  fcr: FcrAssessment | null;
}

/**
 * Each lot's FCR (owners and workers) and, for the owner, its identified money over [from, to). One request
 * per lot, together; the map holds the lots that have answered, so rows fill in as they come.
 */
export const useLotMoney = (
  windows: { id: string; from: string; to: string; fcrTo: string }[],
  owner: boolean,
) => {
  const farmId = useFarmId();
  return useQueries({
    queries: windows.map(({ id, from, to, fcrTo }) => ({
      queryKey: lotKeys.money(farmId, id, from, to, owner),
      queryFn: async (): Promise<LotMoney> => {
        const [financial, fcr] = await Promise.all([
          owner ? getBatchFinancial(farmId, id, from, to) : null,
          from < fcrTo ? getBatchFcr(farmId, id, from, fcrTo).catch(() => null) : null,
        ]);
        return { financial, fcr };
      },
      enabled: !!farmId,
      staleTime: 5 * 60_000,
    })),
    combine: (results) =>
      new Map(results.flatMap((r, i) => (r.data ? [[windows[i].id, r.data] as const] : []))),
  });
};

/** Owner only: delete an unused lot created by mistake, releasing its barns immediately. */
export const useDeleteLot = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (batchId: string) => deleteProductionBatch(farmId, batchId),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: lotKeys.all(farmId) });
      void queryClient.invalidateQueries({ queryKey: barnKeys.all(farmId) });
      void queryClient.invalidateQueries({ queryKey: intakeKeys.lots(farmId) });
    },
  });
};

/** Owner only: end a running lot with no active cattle, keeping its history and releasing its barns. */
export const useCompleteLot = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (batchId: string) => completeProductionBatch(farmId, batchId),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: lotKeys.all(farmId) });
      void queryClient.invalidateQueries({ queryKey: barnKeys.all(farmId) });
      void queryClient.invalidateQueries({ queryKey: intakeKeys.lots(farmId) });
    },
  });
};

/** Owner only: a lot's numbers cow by cow for its profit, and the farm's sale prices by lot. */
export const useLotEconomics = (lotId: string | null, owner: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: lotKeys.economics(farmId, lotId ?? ''),
    queryFn: () => getLotEconomics(farmId, lotId!),
    enabled: !!farmId && !!lotId && owner,
  });
};

/** A lot's cows without money, for every plan; money comes from `useLotEconomics` when the plan includes it. */
export const useLotHerd = (lotId: string | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: lotKeys.herd(farmId, lotId ?? ''),
    queryFn: () => getLotHerd(farmId, lotId!),
    enabled: !!farmId && !!lotId,
  });
};

/** Owner only: a lot's history, newest first. */
export const useLotLog = (lotId: string | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: lotKeys.lotLog(farmId, lotId ?? ''),
    queryFn: () => getLotLog(farmId, lotId!),
    enabled: !!farmId && !!lotId,
  });
};

/** Owner only: everything recorded on one cow, newest first. */
export const useCowLog = (cattleId: string | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: lotKeys.cowLog(farmId, cattleId ?? ''),
    queryFn: () => getCowLog(farmId, cattleId!),
    enabled: !!farmId && !!cattleId,
  });
};

/**
 * Owner only: set a running lot's barns. Adds go first (a barn holds one lot, so a lot always keeps one), then the
 * barns it no longer uses; the lots, barns and intake choices refresh.
 */
export const useSetLotBarns = (lotId: string) => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ add, remove }: { add: string[]; remove: string[] }) => {
      for (const barn of add) await addLotBarn(farmId, lotId, barn);
      for (const barn of remove) await removeLotBarn(farmId, lotId, barn);
    },
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: lotKeys.all(farmId) }),
        queryClient.invalidateQueries({ queryKey: barnKeys.all(farmId) }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'running-lots', farmId] }),
      ]),
  });
};
