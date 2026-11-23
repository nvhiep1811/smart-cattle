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
import { farmKeys } from './useFarms';

export const accountKeys = {
  all: ['admin', 'accounts'] as const,
  list: (query: string, enabled: boolean | undefined) =>
    [...accountKeys.all, 'list', query, enabled ?? 'all'] as const,
  detail: (id: string) => [...accountKeys.all, 'detail', id] as const,
  farms: (id: string) => [...accountKeys.all, 'farms', id] as const,
};

const directoryKeys = {
  farms: (query: string, status: PlatformFarmStatus | undefined) =>
    [...farmKeys.all, 'directory', query, status ?? 'all'] as const,
  history: (id: string) => [...farmKeys.all, 'history', id] as const,
};

/** Accounts matching a name, username or email, newest first (the first 50). */
export const useAccounts = (query: string, enabled: boolean | undefined) =>
  useQuery({
    queryKey: accountKeys.list(query, enabled),
    queryFn: () => listAccounts({ query, enabled, size: 50 }),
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

/** Lock or unlock an account; the lists, the account and its farms read again. */
export const useChangeAccountStatus = (id: string) => {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: AccountStatusChange) => changeAccountStatus(id, body),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: accountKeys.all });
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

/** Suspend or reactivate a farm; farm lists, its history and account farm lists read again. */
export const useChangeFarmStatus = (id: string) => {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: FarmStatusChange) => changeFarmStatus(id, body),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: farmKeys.all });
      void queryClient.invalidateQueries({ queryKey: accountKeys.all });
    },
  });
};
