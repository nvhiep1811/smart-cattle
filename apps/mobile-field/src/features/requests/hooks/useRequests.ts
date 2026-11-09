import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useProfile } from '@/hooks/useAuth';
import { listBarns } from '@/api/farm.api';
import {
  cancelFieldRequest,
  createFieldRequest,
  listMyRequests,
  type NewFieldRequest,
} from '@/api/requests.api';

const keys = {
  mine: (farmId: string) => ['field-requests', farmId, 'mine'] as const,
  barns: (farmId: string) => ['cattle-barns', farmId] as const,
};

export function useMyRequests() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.mine(farmId),
    queryFn: async () => (await listMyRequests(farmId)).items,
    refetchInterval: 60_000,
  });
}

/** Active barns to ask a move into. */
export function useTargetBarns() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.barns(farmId),
    queryFn: () => listBarns(farmId),
    select: (rows) => rows.filter((b) => b.status === 'ACTIVE'),
  });
}

export function useAsk() {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: NewFieldRequest) => createFieldRequest(farmId, body, Crypto.randomUUID()),
    onSuccess: () => void client.invalidateQueries({ queryKey: keys.mine(farmId) }),
  });
}

export function useCancelRequest() {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) =>
      cancelFieldRequest(farmId, id, version),
    onSuccess: () => void client.invalidateQueries({ queryKey: keys.mine(farmId) }),
  });
}
