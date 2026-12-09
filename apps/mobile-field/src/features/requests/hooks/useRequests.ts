import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useProfile } from '@/hooks/useAuth';
import { listBarns } from '@/api/farm.api';
import { outbox, sendOrQueue } from '@/sync';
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

export function useMyRequests(enabled: boolean) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.mine(farmId),
    queryFn: async () => (await listMyRequests(farmId)).items,
    enabled,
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
    // With no signal the request is kept and sent later under the same key (sync/outbox); My requests shows it waiting.
    mutationFn: async (body: NewFieldRequest) => {
      const key = Crypto.randomUUID();
      const sent = await sendOrQueue(
        outbox,
        {
          id: key,
          farmId,
          kind: 'field-request',
          // As the list names it once sent ("Xin 3 bao Cám hỗn hợp"); a move or isolation by its reason.
          label:
            body.type === 'SUPPLY' && body.supplyName
              ? ['Xin', body.supplyQuantity, body.supplyUnit, body.supplyName]
                  .filter(Boolean)
                  .join(' ')
              : body.reason,
          request: { method: 'POST', path: '/field-requests', body },
        },
        () => createFieldRequest(farmId, body, key),
      );
      return sent.queued ? null : sent.value;
    },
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
