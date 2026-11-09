import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  assignCatchUps,
  assignPlanItem,
  getCatchUps,
  getPlanDay,
  getTaskTypes,
  listDayWork,
  listTaskSpecs,
  putTaskSpec,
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
    // A fresh key per press: reusing one would replay a refused attempt (e.g. a time conflict) forever.
    mutationFn: (body: { productionBatchId: string; slot: string; membershipId: string }) =>
      assignPlanItem(farmId, { ...body, date }, newIdempotencyKey()),
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: taskPlanKeys.day(farmId, date) }),
        queryClient.invalidateQueries({ queryKey: taskPlanKeys.work(farmId, date) }),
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
    mutationFn: (body: { ids: string[]; membershipId: string; at: string }) =>
      assignCatchUps(farmId, body, newIdempotencyKey()),
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: taskPlanKeys.catchUp(farmId, date) }),
        queryClient.invalidateQueries({ queryKey: taskPlanKeys.work(farmId, date) }),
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
    }: {
      task: NewWorkTask;
      spec: { taskType: string; reviewLevel: ReviewLevel | null; evidence: Evidence[] | null };
    }) => {
      const made = await createWorkTask(farmId, task, newIdempotencyKey());
      await putTaskSpec(farmId, made.id, spec);
      return made;
    },
    onSettled: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'plan-day', farmId] }),
        queryClient.invalidateQueries({ queryKey: ['tenant', 'workers', farmId] }),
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
