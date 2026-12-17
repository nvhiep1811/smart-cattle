import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { newIdempotencyKey } from '@/api/http';
import {
  decideHealthCase,
  getHealthCase,
  getSimilarCases,
  applyTreatmentPlan,
  assignTreatmentTask,
  getTreatmentDay,
  giveCaseCull,
  giveCaseReturn,
  listHealthSigns,
  addHealthSign,
  listHealthCases,
  listTreatmentWork,
  listReportPhotos,
  type CaseSummary,
  type CaseView,
  type DecisionRequest,
} from '@/api/tenant/healthCases';
import { useFarmSession } from '@/hooks/useFarmSession';
import { reviewKeys } from './useTaskReviews';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const healthCaseKeys = {
  all: (farmId: string) => ['tenant', 'health-cases', farmId] as const,
  list: (farmId: string, view: CaseView) => [...healthCaseKeys.all(farmId), 'list', view] as const,
  one: (farmId: string, id: string) => [...healthCaseKeys.all(farmId), 'one', id] as const,
  similar: (farmId: string, id: string) => [...healthCaseKeys.all(farmId), 'similar', id] as const,
  day: (farmId: string, id: string, date: string) =>
    [...healthCaseKeys.all(farmId), 'day', id, date] as const,
  work: (farmId: string, date: string) => [...healthCaseKeys.all(farmId), 'work', date] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** The book; open cases are checked every minute so a new report shows up. */
export const useHealthCases = (view: CaseView, enabled = true, live = view === 'OPEN') => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: healthCaseKeys.list(farmId, view),
    queryFn: () => listHealthCases(farmId, view),
    enabled: !!farmId && enabled,
    refetchInterval: live ? 15_000 : false,
  });
};

/**
 * One case with its log: the panel's source of truth for the status, the decisions and the version a decision is
 * made on. Checked every 30 s so a report or treatment sent from the field app shows up while the owner looks.
 */
export const useHealthCase = (id: string | undefined) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: healthCaseKeys.one(farmId, id ?? ''),
    queryFn: () => getHealthCase(farmId, id ?? ''),
    enabled: !!farmId && !!id,
    refetchInterval: 30_000,
  });
};

/** Older cases that looked like this one; the book changes slowly, so they are kept for a few minutes. */
export const useSimilarCases = (id: string | undefined) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: healthCaseKeys.similar(farmId, id ?? ''),
    queryFn: () => getSimilarCases(farmId, id ?? ''),
    enabled: !!farmId && !!id,
    staleTime: 5 * 60_000,
  });
};

/** The case's plan tasks on a date, refreshed every minute while the worker does them. */
export const useTreatmentDay = (id: string | undefined, date: string, enabled = true) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: healthCaseKeys.day(farmId, id ?? '', date),
    queryFn: () => getTreatmentDay(farmId, id ?? '', date),
    enabled: !!farmId && !!id && enabled,
    refetchInterval: 60_000,
  });
};

/** Apply a protocol; the book and the case refresh. */
export const useApplyTreatmentPlan = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      id,
      body,
    }: {
      id: string;
      body: { templateId: string; startDate: string; expectedVersion: number };
    }) => applyTreatmentPlan(farmId, id, body, newIdempotencyKey()),
    onSuccess: (detail, { id }) => client.setQueryData(healthCaseKeys.one(farmId, id), detail),
    onSettled: () => client.invalidateQueries({ queryKey: healthCaseKeys.all(farmId) }),
  });
};

/** Hand a plan task out; the case's day and the day's work refresh. */
export const useAssignTreatmentTask = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationKey: [...healthCaseKeys.all(farmId), 'assign'],
    mutationFn: ({
      id,
      body,
    }: {
      id: string;
      body: { date: string; slot: string; membershipId: string };
    }) => assignTreatmentTask(farmId, id, body, newIdempotencyKey()),
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: healthCaseKeys.all(farmId) }),
        client.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
      ]),
  });
};

/** Every treated cow's tasks of a date for Việc hôm nay, checked every minute like the lots' plan. */
export const useTreatmentWork = (date: string, enabled = true) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: healthCaseKeys.work(farmId, date),
    queryFn: () => listTreatmentWork(farmId, date),
    enabled: !!farmId && enabled,
    refetchInterval: 60_000,
  });
};

/** Owner: hand out walking a recovered cow back from isolation; the case, the day's work and the barns refresh. */
export const useGiveCaseReturn = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      id,
      body,
    }: {
      id: string;
      body: { toBarnId: string; at: string; membershipId: string };
    }) => giveCaseReturn(farmId, id, body, newIdempotencyKey()),
    onSuccess: (detail, { id }) => client.setQueryData(healthCaseKeys.one(farmId, id), detail),
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: healthCaseKeys.all(farmId) }),
        client.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
      ]),
  });
};

/** The report signs: the built-in list and the farm's own. */
export const useHealthSigns = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: [...healthCaseKeys.all(farmId), 'signs'] as const,
    queryFn: () => listHealthSigns(farmId),
    enabled: !!farmId,
    staleTime: 5 * 60_000,
  });
};

/** Owner: a sign a worker typed at an intake put on the farm's list (that intake's cows take it). */
export const useAddHealthSign = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: { label: string; contagious: boolean; intakeTaskId?: string | null }) =>
      addHealthSign(farmId, body),
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: [...healthCaseKeys.all(farmId), 'signs'] }),
        client.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
      ]),
  });
};

/** A decision refreshes the book, the bell and the day's work (closing cancels the plan's work not started). */
export const useDecideHealthCase = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, body }: { id: string; body: DecisionRequest }) =>
      decideHealthCase(farmId, id, body, newIdempotencyKey()),
    // The answer is the case as it is now: show it at once, so a next decision is made on its new version.
    onSuccess: (detail, { id }) => {
      client.setQueryData(healthCaseKeys.one(farmId, id), detail);
      client.setQueriesData<CaseSummary[]>(
        { queryKey: [...healthCaseKeys.all(farmId), 'list'] },
        (list) => list?.map((c) => (c.id === id ? detail.summary : c)),
      );
    },
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: healthCaseKeys.all(farmId) }),
        client.invalidateQueries({ queryKey: ['tenant', 'notifications', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
        // Taking up a case that waits on readings accepts them: they leave the review queue, enter the cow's record.
        client.invalidateQueries({ queryKey: reviewKeys.all(farmId) }),
        client.invalidateQueries({ queryKey: ['tenant', 'barns'] }),
        client.invalidateQueries({ queryKey: ['tenant', 'cattle-twin', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'worker-points', farmId] }),
      ]),
  });
};

/** Photos of one report, read when its line shows them. */
export const useReportPhotos = (recordId: string | null | undefined) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: [...healthCaseKeys.all(farmId), 'report-photos', recordId ?? ''],
    queryFn: () => listReportPhotos(farmId, recordId ?? ''),
    enabled: !!farmId && !!recordId,
    staleTime: 60_000,
  });
};

/** Owner: hand out culling a culled case's cow; the case refreshes with its task. */
export const useGiveCaseCull = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, body }: { id: string; body: { at: string; membershipId: string } }) =>
      giveCaseCull(farmId, id, body, newIdempotencyKey()),
    onSuccess: (detail, { id }) => client.setQueryData(healthCaseKeys.one(farmId, id), detail),
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: healthCaseKeys.all(farmId) }),
        client.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
      ]),
  });
};
