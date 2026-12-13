import { awaitingMember, type SupportReply, type TicketDetail } from '@smartcattle/support-core';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useRef } from 'react';
import { useProfile } from '@/features/auth';
import {
  accept,
  createTicket,
  getQuota,
  getTicket,
  listMessages,
  listTickets,
  reopen,
  reply,
  type NewTicket,
} from '@/api/support.api';

const keys = {
  all: (farmId: string) => ['support', farmId] as const,
  list: (farmId: string) => ['support', farmId, 'list'] as const,
  history: (farmId: string) => ['support', farmId, 'history'] as const,
  ticket: (farmId: string, id: string) => ['support', farmId, 'ticket', id] as const,
  messages: (farmId: string, id: string) => ['support', farmId, 'messages', id] as const,
  quota: (farmId: string) => ['support', farmId, 'quota'] as const,
};

/** Every ticket the member still follows (newest first), refreshed when the screen comes back. */
export function useTickets() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.list(farmId),
    queryFn: async () => (await listTickets(farmId, { size: 50 })).items,
    refetchInterval: 60_000,
  });
}

/** Tab badge: tickets waiting for this member to say "Đã ổn" or "Chưa ổn". */
export function useAwaitingCount() {
  const tickets = useTickets();
  return (tickets.data ?? []).filter((t) => awaitingMember(t.status)).length;
}

export function useHistory() {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.history(farmId),
    queryFn: async () => (await listTickets(farmId, { size: 50, status: 'CLOSED' })).items,
  });
}

export function useTicket(id: string) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.ticket(farmId, id),
    queryFn: () => getTicket(farmId, id),
    refetchInterval: 30_000,
  });
}

export function useMessages(id: string) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: keys.messages(farmId, id),
    queryFn: async () => (await listMessages(farmId, id)).items,
    refetchInterval: 30_000,
  });
}

export function useQuota() {
  const { farmId } = useProfile();
  return useQuery({ queryKey: keys.quota(farmId), queryFn: () => getQuota(farmId) });
}

function useRefresh() {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return () => client.invalidateQueries({ queryKey: keys.all(farmId) });
}

/**
 * Create keeps one Idempotency-Key per filled-in form: a lost response is retried with the same
 * key and payload, so the server returns the first ticket instead of opening a second one.
 */
function useSendKey() {
  const attempt = useRef<{ body: string; key: string } | null>(null);
  const keyFor = (payload: unknown) => {
    const body = JSON.stringify(payload);
    if (attempt.current?.body !== body) attempt.current = { body, key: Crypto.randomUUID() };
    return attempt.current.key;
  };
  return {
    keyFor,
    reset: () => {
      attempt.current = null;
    },
  };
}
export function useCreateTicket() {
  const { farmId } = useProfile();
  const refresh = useRefresh();
  const key = useSendKey();
  return useMutation({
    mutationFn: (ticket: NewTicket) => createTicket(farmId, ticket, key.keyFor(ticket)),
    onSuccess: () => {
      key.reset();
      void refresh();
    },
  });
}

export function useReply(id: string) {
  const { farmId } = useProfile();
  const refresh = useRefresh();
  const key = useSendKey();
  return useMutation({
    mutationFn: (payload: SupportReply) => reply(farmId, id, payload, key.keyFor(payload)),
    onSuccess: () => {
      key.reset();
      void refresh();
    },
  });
}

export function useAccept() {
  const { farmId } = useProfile();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: (v: {
      ticket: Pick<TicketDetail, 'id' | 'version'>;
      rating?: number;
      comment?: string;
    }) =>
      accept(farmId, v.ticket.id, {
        expectedVersion: v.ticket.version,
        rating: v.rating,
        comment: v.comment,
      }),
    // 409 = the ticket moved (auto-closed or reopened): reload either way so the screen shows the truth.
    onSettled: () => void refresh(),
  });
}

export function useReopen() {
  const { farmId } = useProfile();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: (v: { ticket: Pick<TicketDetail, 'id' | 'version'>; reason: string }) =>
      reopen(farmId, v.ticket.id, { expectedVersion: v.ticket.version, reason: v.reason }),
    onSettled: () => void refresh(),
  });
}
