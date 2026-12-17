import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { useCommandKey } from './useBarns';
import { putStockReceipt, type StockReceiptRequest } from '@/api/tenant/taskAcceptance';
import {
  assignCatchUps,
  assignPlanItem,
  getCatchUps,
  getPlanDay,
  getTaskTypes,
  handOutPlans,
  listLotKeepers,
  listRunningLotKeepers,
  previewLotKeepers,
  setLotKeepers,
  getTaskPhases,
  type KeepersRequest,
  listDayWork,
  listTaskSpecs,
  listWorkLinks,
  putTaskSpec,
  putTaskTargets,
  type Evidence,
  type ReviewLevel,
} from '@/api/tenant/taskAcceptance';
import {
  cancelWorkTask,
  createWorkTask,
  listCarryOver,
  patchWorkTask,
  type NewWorkTask,
  type WorkTaskPatch,
} from '@/api/tenant/workTasks';
import { giveIntake, type NewIntake } from '@/api/tenant/intake';
import { useFarmSession } from '@/hooks/useFarmSession';
import { newIdempotencyKey } from '@/api/http';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const taskPlanKeys = {
  types: (farmId: string) => ['tenant', 'task-types', farmId] as const,
  day: (farmId: string, date: string) => ['tenant', 'plan-day', farmId, date] as const,
  catchUp: (farmId: string, date: string) =>
    ['tenant', 'plan-day', farmId, 'catch-up', date] as const,
  work: (farmId: string, date: string) => ['tenant', 'day-work', farmId, date] as const,
  // Under 'day-work' so every hand-out and change of the day refreshes them too.
  carry: (farmId: string, date: string) => ['tenant', 'day-work', farmId, 'carry', date] as const,
  specs: (farmId: string, ids: string[]) => ['tenant', 'day-work', farmId, 'specs', ids] as const,
  keepers: (farmId: string, lotId: string) => ['tenant', 'lot-keepers', farmId, lotId] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** The shared taxonomy (it only changes with a release). */
export const useTaskTypes = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: taskPlanKeys.types(farmId),
    queryFn: () => getTaskTypes(farmId),
    enabled: !!farmId,
    staleTime: Infinity,
  });
};

/** The lots' plan items of a date and the day's work tasks, loaded together. */
export const usePlanDay = (date: string) => {
  const farmId = useFarmId();
  const day = useQuery({
    queryKey: taskPlanKeys.day(farmId, date),
    queryFn: () => getPlanDay(farmId, date),
    enabled: !!farmId,
    refetchInterval: 60_000,
  });
  const work = useQuery({
    queryKey: taskPlanKeys.work(farmId, date),
    queryFn: () => listDayWork(farmId, date),
    enabled: !!farmId,
    refetchInterval: 60_000,
  });
  return { day, work };
};

/** Owner only: hand a plan item out; the day and the people's load refresh. */
export const useAssignPlanItem = (date: string) => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationKey: [...taskPlanKeys.day(farmId, date), 'assign'],
    // A fresh key per press: reusing one would replay a refused attempt (e.g. a time conflict) forever.
    mutationFn: (body: { productionBatchId: string; slot: string; membershipId: string }) =>
      assignPlanItem(farmId, { ...body, date }, newIdempotencyKey()),
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: taskPlanKeys.day(farmId, date) }),
        queryClient.invalidateQueries({ queryKey: taskPlanKeys.work(farmId, date) }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'barns', farmId] }),
      ]),
  });
};

/** Owner only: the vaccine doses sick cows missed, due by the date (tiêm bù). */
export const useCatchUps = (date: string, owner: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: taskPlanKeys.catchUp(farmId, date),
    queryFn: () => getCatchUps(farmId, date),
    enabled: !!farmId && owner,
    refetchInterval: 60_000,
  });
};

/** Owner only: hand the doses due of one vaccine out at once; the day and the people's load refresh. */
export const useAssignCatchUps = (date: string) => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationKey: [...taskPlanKeys.catchUp(farmId, date), 'assign'],
    mutationFn: (body: { ids: string[]; membershipId: string; at: string }) =>
      assignCatchUps(farmId, body, newIdempotencyKey()),
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: taskPlanKeys.catchUp(farmId, date) }),
        queryClient.invalidateQueries({ queryKey: taskPlanKeys.work(farmId, date) }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'barns', farmId] }),
      ]),
  });
};

/**
 * Owner only: one task of the day for one worker ("Việc mới"), made with its type, review level and evidence; the
 * day's work, the plan and the team refresh.
 */
export const useCreateDayTask = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({
      task,
      spec,
      cattleIds,
      stockReceipt,
    }: {
      task: NewWorkTask;
      spec: {
        taskType: string;
        reviewLevel: ReviewLevel | null;
        evidence: Evidence[] | null;
        toBarnId?: string | null;
        /** Tiêm phòng / Tẩy giun only: the drug given. */
        medicationId?: string | null;
      };
      /** The cows it is done to, in order (a move takes them to spec.toBarnId once the owner accepts). */
      cattleIds?: string[];
      /** Nhập kho only: what is bought; booked into the store once the owner accepts the worker's count. */
      stockReceipt?: StockReceiptRequest;
    }) => {
      const made = await createWorkTask(farmId, task, newIdempotencyKey());
      await putTaskSpec(farmId, made.id, spec);
      if (cattleIds?.length) await putTaskTargets(farmId, made.id, cattleIds);
      if (stockReceipt) await putStockReceipt(farmId, made.id, stockReceipt);
      return made;
    },
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'plan-day', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'workers', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'barns', farmId] }),
      ]),
  });
};

/** Work of the days before still not done nor called off (Việc tồn), for the owner on today's board. */
export const useCarryOver = (date: string, enabled: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: taskPlanKeys.carry(farmId, date),
    queryFn: () => listCarryOver(farmId, date),
    enabled: !!farmId && enabled,
    refetchInterval: 60_000,
  });
};

/** The day's tasks' links: a cow's ticket of a run, a task's lot and type (the day's lists place them by these). */
export const useWorkLinks = (ids: string[]) => {
  const farmId = useFarmId();
  const sorted = [...ids].sort();
  return useQuery({
    queryKey: ['tenant', 'day-work', farmId, 'links', sorted] as const,
    queryFn: () => listWorkLinks(farmId, sorted),
    enabled: !!farmId && sorted.length > 0,
    refetchInterval: 60_000,
  });
};

/** The specs of the day's handed-out tasks: who said they cannot do it, and why. */
export const useTaskSpecs = (ids: string[], enabled: boolean) => {
  const farmId = useFarmId();
  const sorted = [...ids].sort();
  return useQuery({
    queryKey: taskPlanKeys.specs(farmId, sorted),
    queryFn: () => listTaskSpecs(farmId, sorted),
    enabled: !!farmId && enabled && sorted.length > 0,
    refetchInterval: 60_000,
  });
};

/**
 * Owner only: answer handed-out work: give it to someone else, move its time, or call it off (a plan's task goes back
 * to "Chưa giao"). The day, the plans, the treated cows' work and the bell refresh.
 */
export const useWorkTaskActions = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const refresh = () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
      queryClient.invalidateQueries({ queryKey: ['tenant', 'plan-day', farmId] }),
      queryClient.invalidateQueries({ queryKey: ['tenant', 'health-cases', farmId] }),
      queryClient.invalidateQueries({ queryKey: ['tenant', 'workers', farmId] }),
      queryClient.invalidateQueries({ queryKey: ['tenant', 'barns', farmId] }),
    ]);
  const change = useMutation({
    mutationFn: ({ id, body }: { id: string; body: WorkTaskPatch }) =>
      patchWorkTask(farmId, id, body, newIdempotencyKey()),
    onSettled: refresh,
  });
  const cancel = useMutation({
    mutationFn: ({ id, version, reason }: { id: string; version: number; reason: string }) =>
      cancelWorkTask(farmId, id, { expectedVersion: version, reason }, newIdempotencyKey()),
    onSettled: refresh,
  });
  return { change, cancel };
};

/**
 * Owner only, once per open of a day from today: the lots' plans handed out to their keepers a week ahead. Safe to ask
 * again (nothing is handed out twice); the day's lists refresh when something was handed out.
 */
export const useHandOutPlans = (date: string, enabled: boolean) => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useQuery({
    queryKey: ['tenant', 'plan-hand-out', farmId, date],
    queryFn: async () => {
      const done = await handOutPlans(farmId, date, 7);
      if (done.handedOut > 0)
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: ['tenant', 'plan-day', farmId] }),
          queryClient.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
          queryClient.invalidateQueries({ queryKey: ['tenant', 'barns', farmId] }),
        ]);
      return done;
    },
    enabled: !!farmId && enabled,
    staleTime: 5 * 60_000,
    retry: false,
  });
};

/** A lot's keepers over time. */
export const useLotKeepers = (lotId: string | undefined) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: taskPlanKeys.keepers(farmId, lotId ?? ''),
    queryFn: () => listLotKeepers(farmId, lotId!),
    enabled: !!farmId && !!lotId,
  });
};

/** Owner only: who keeps each running lot (one worker, one lot). */
export const useRunningLotKeepers = (enabled = true) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: ['tenant', 'running-lot-keepers', farmId] as const,
    queryFn: () => listRunningLotKeepers(farmId),
    enabled: !!farmId && enabled,
  });
};

/** Owner only: what handing the lot to these people would do (nothing written); asked again as the choice changes. */
export const useKeepersPreview = (lotId: string, body: KeepersRequest | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: ['tenant', 'keepers-preview', farmId, lotId, body] as const,
    queryFn: () => previewLotKeepers(farmId, lotId, body!),
    enabled: !!farmId && !!body && body.membershipIds.length > 0,
    retry: false,
    staleTime: 0,
    // Changing a choice keeps the last summary on screen until the new one arrives (no jump while it loads).
    placeholderData: keepPreviousData,
  });
};

/**
 * Owner only: the lot handover. One idempotency key per body until it succeeds, so a retry (a double click, the network
 * dropping the answer) is the same handover; then the lot, the day lists and the people's load refresh.
 */
export const useSetLotKeepers = (lotId: string) => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const keyFor = useCommandKey();
  return useMutation({
    mutationFn: (body: KeepersRequest) => setLotKeepers(farmId, lotId, body, keyFor(body)),
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: taskPlanKeys.keepers(farmId, lotId) }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'running-lot-keepers', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'plan-day', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'workers', farmId] }),
      ]),
  });
};

/** Owner only: give an intake (Nhập bò); the day's work and the ear-tag stock refresh. */
export const useGiveIntake = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: NewIntake) => giveIntake(farmId, body, newIdempotencyKey()),
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'workers', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'ear-tags', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'barns', farmId] }),
      ]),
  });
};

/**
 * The server's phase and lateness of these tasks (one meaning for the whole portal and the field app), asked again
 * every 30 seconds; a task the server does not answer for is left out of the map.
 */
export const useTaskPhases = (ids: string[]) => {
  const farmId = useFarmId();
  const key = useMemo(() => [...new Set(ids)].sort().slice(0, 200), [ids]);
  return useQuery({
    queryKey: ['tenant', 'task-phases', farmId, key.join(',')] as const,
    queryFn: () => getTaskPhases(farmId, key),
    enabled: !!farmId && key.length > 0,
    refetchInterval: 30_000,
    select: (r) => new Map(r.items.map((i) => [i.taskId, i] as const)),
  });
};
