import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  changeFarmStatus,
  listFarms,
  listFarmStatusHistory,
  type FarmStatusChange,
  type PlatformFarmStatus,
} from '@/api/admin/farms';
import {
  changeAccountStatus,
  getAccount,
  listAccountFarms,
  listAccounts,
  type AccountStatusChange,
} from '@/api/admin/users';
import { activityKeys } from './useActivity';
import { farmKeys } from './useFarms';

export const accountKeys = {
  all: ['admin', 'accounts'] as const,
  list: (query: string, enabled: boolean | undefined, idleDays?: number) =>
    [...accountKeys.all, 'list', query, enabled ?? 'all', idleDays ?? 0] as const,
  detail: (id: string) => [...accountKeys.all, 'detail', id] as const,
  farms: (id: string) => [...accountKeys.all, 'farms', id] as const,
};

const directoryKeys = {
  farms: (query: string, status: PlatformFarmStatus | undefined) =>
    [...farmKeys.all, 'directory', query, status ?? 'all'] as const,
  history: (id: string) => [...farmKeys.all, 'history', id] as const,
};

/**
 * Accounts whose name, username or email contains the query (marks and case ignored), newest first (the first 50);
 * `idleDays` keeps only those never active or not active in that many days.
 */
export const useAccounts = (query: string, enabled: boolean | undefined, idleDays?: number) =>
  useQuery({
    queryKey: accountKeys.list(query, enabled, idleDays),
    queryFn: () => listAccounts({ query, enabled, idleDays, size: 50 }),
  });

export const useAccount = (id: string | undefined) =>
  useQuery({
    queryKey: accountKeys.detail(id ?? ''),
    queryFn: () => getAccount(id!),
    enabled: !!id,
  });

/** The farms one account belongs to, owners first. */
export const useAccountFarms = (id: string | undefined) =>
  useQuery({
    queryKey: accountKeys.farms(id ?? ''),
    queryFn: () => listAccountFarms(id!),
    enabled: !!id,
  });

/** Lock or unlock an account; the lists, the account, its farms, the network and the log read again. */
export const useChangeAccountStatus = (id: string) => {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: AccountStatusChange) => changeAccountStatus(id, body),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: accountKeys.all });
      void queryClient.invalidateQueries({ queryKey: activityKeys.all });
      void queryClient.invalidateQueries({ queryKey: farmKeys.all });
    },
  });
};

/** Farms matching a name, newest first (the first 50), with owner, members and plan. */
export const useFarmDirectory = (query: string, status: PlatformFarmStatus | undefined) =>
  useQuery({
    queryKey: directoryKeys.farms(query, status),
    queryFn: () => listFarms({ query, status, size: 50 }),
  });

/** A farm's status changes, newest first, with who made them and why. */
export const useFarmStatusHistory = (id: string | undefined) =>
  useQuery({
    queryKey: directoryKeys.history(id ?? ''),
    queryFn: () => listFarmStatusHistory(id!),
    enabled: !!id,
  });

/** Suspend or reactivate a farm; farm lists, its history, account farm lists, the network and the log read again. */
export const useChangeFarmStatus = (id: string) => {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: FarmStatusChange) => changeFarmStatus(id, body),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: farmKeys.all });
      void queryClient.invalidateQueries({ queryKey: accountKeys.all });
      void queryClient.invalidateQueries({ queryKey: activityKeys.all });
    },
  });
};
