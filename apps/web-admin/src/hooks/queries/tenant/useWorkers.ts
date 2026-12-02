import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  createWorker,
  getEntitlements,
  getWorker,
  getWorkerSummary,
  getWorkerSyncHistory,
  issueActivationCode,
  issuePasswordResetCode,
  listWorkers,
  offboardWorker,
  rehireWorker,
  resendInvitation,
  setWorkerActive,
  signOutWorker,
  updateWorkerProfile,
  type NewWorker,
  type OffboardInput,
  type WorkerProfileRequest,
} from '@/api/tenant/workers';
import { listAssignedTasks } from '@/api/tenant/workTasks';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const workerKeys = {
  all: (farmId: string) => ['tenant', 'workers', farmId] as const,
  one: (farmId: string, id: string) => ['tenant', 'workers', farmId, id] as const,
  summary: (farmId: string, id: string) => ['tenant', 'workers', farmId, id, 'summary'] as const,
  syncHistory: (farmId: string, id: string) =>
    ['tenant', 'workers', farmId, id, 'sync-history'] as const,
  entitlements: (farmId: string) => ['tenant', 'entitlements', farmId] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

export const useWorkers = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: workerKeys.all(farmId),
    queryFn: () => listWorkers(farmId),
    enabled: !!farmId,
  });
};

export const useWorker = (id: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: workerKeys.one(farmId, id),
    queryFn: () => getWorker(farmId, id),
    enabled: !!farmId && !!id,
  });
};

export const useWorkerSummary = (id: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: workerKeys.summary(farmId, id),
    queryFn: () => getWorkerSummary(farmId, id),
    enabled: !!farmId && !!id,
  });
};

export const useWorkerSyncHistory = (id: string, enabled = true, limit = 30) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: workerKeys.syncHistory(farmId, id),
    queryFn: () => getWorkerSyncHistory(farmId, id, limit),
    enabled: enabled && !!farmId && !!id,
  });
};

/** Worker seats used and allowed by the plan. */
export const useEntitlements = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: workerKeys.entitlements(farmId),
    queryFn: () => getEntitlements(farmId),
    enabled: !!farmId,
  });
};

/** Every worker query (list, profile, summary) plus seat usage. */
const useRefresh = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: workerKeys.all(farmId) });
    void queryClient.invalidateQueries({ queryKey: workerKeys.entitlements(farmId) });
  };
};

export const useCreateWorker = () => {
  const farmId = useFarmId();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: (body: NewWorker) => createWorker(farmId, body),
    onSuccess: refresh,
  });
};

export const useUpdateWorkerProfile = () => {
  const farmId = useFarmId();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: ({ id, body }: { id: string; body: WorkerProfileRequest }) =>
      updateWorkerProfile(farmId, id, body),
    onSuccess: refresh,
  });
};

export const useIssueActivationCode = () => {
  const farmId = useFarmId();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: (id: string) => issueActivationCode(farmId, id),
    onSuccess: refresh,
  });
};

/** Owner: a one-time password reset code for an activated worker. */
export const useIssuePasswordResetCode = () => {
  const farmId = useFarmId();
  return useMutation({ mutationFn: (id: string) => issuePasswordResetCode(farmId, id) });
};

export const useResendInvitation = () => {
  const farmId = useFarmId();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: (id: string) => resendInvitation(farmId, id),
    onSuccess: refresh,
  });
};

export const useSignOutWorker = () => {
  const farmId = useFarmId();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: (id: string) => signOutWorker(farmId, id),
    onSuccess: refresh,
  });
};

export const useOffboardWorker = () => {
  const farmId = useFarmId();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: ({ id, body }: { id: string; body: OffboardInput }) =>
      offboardWorker(farmId, id, body),
    onSuccess: refresh,
    onError: refresh,
  });
};

export const useRehireWorker = () => {
  const farmId = useFarmId();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) =>
      rehireWorker(farmId, id, version),
    onSuccess: refresh,
    onError: refresh,
  });
};

export const useSetWorkerActive = () => {
  const farmId = useFarmId();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: ({ id, active, version }: { id: string; active: boolean; version: number }) =>
      setWorkerActive(farmId, id, active, version),
    onSuccess: refresh,
    onError: refresh,
  });
};

/** The worker's recent and upcoming work tasks (profile "Việc được giao"). */
export const useAssignedTasks = (id: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: [...workerKeys.one(farmId, id), 'tasks'] as const,
    queryFn: () => listAssignedTasks(farmId, id),
    enabled: !!farmId && !!id,
  });
};
