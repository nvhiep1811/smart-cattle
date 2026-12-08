import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { newIdempotencyKey } from '@/api/http';
import {
  assignFieldRequest,
  listFieldRequests,
  orderFieldRequest,
  recordFieldRequest,
  rejectFieldRequest,
  type FieldRequest,
} from '@/api/tenant/fieldRequests';
import { useFarmSession } from '@/hooks/useFarmSession';

const useFarmId = () => useFarmSession().currentFarmId ?? '';

export const fieldRequestKeys = {
  all: (farmId: string) => ['tenant', 'field-requests', farmId] as const,
};

/** Owner: the farm's requests from the field, newest first. */
export const useFieldRequests = (enabled: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: fieldRequestKeys.all(farmId),
    queryFn: () => listFieldRequests(farmId).then((p) => p.items),
    enabled: enabled && !!farmId,
  });
};

type Decision =
  | { kind: 'assign'; membershipId: string; scheduledAt: string; busyUntil: string; note?: string }
  | { kind: 'record' }
  | { kind: 'order'; note?: string }
  | { kind: 'reject'; reason: string };

/** One owner decision on a request; the list, the day's work and where cows stand refresh after it. */
export const useDecideFieldRequest = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ request, decision }: { request: FieldRequest; decision: Decision }) => {
      const key = newIdempotencyKey();
      const expectedVersion = request.version;
      switch (decision.kind) {
        case 'assign':
          return assignFieldRequest(
            farmId,
            request.id,
            {
              expectedVersion,
              assignedMembershipId: decision.membershipId,
              scheduledAt: decision.scheduledAt,
              busyUntil: decision.busyUntil,
              note: decision.note,
            },
            key,
          );
        case 'record':
          return recordFieldRequest(farmId, request.id, { expectedVersion }, key);
        case 'order':
          return orderFieldRequest(
            farmId,
            request.id,
            { expectedVersion, note: decision.note },
            key,
          );
        default:
          return rejectFieldRequest(
            farmId,
            request.id,
            { expectedVersion, reason: decision.reason },
            key,
          );
      }
    },
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: fieldRequestKeys.all(farmId) }),
        client.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'barns'] }),
        client.invalidateQueries({ queryKey: ['tenant', 'lots'] }),
        client.invalidateQueries({ queryKey: ['tenant', 'running-lots', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'notifications', farmId] }),
      ]),
  });
};
