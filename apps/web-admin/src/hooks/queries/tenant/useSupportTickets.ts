import type { SupportReply } from '@smartcattle/support-core';
import { useEffect, useMemo, useRef } from 'react';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { newIdempotencyKey } from '@/api/http';
import {
  acceptResolution,
  createTicket,
  getMyTicket,
  getTicketQuota,
  listMyTicketMessages,
  listMyTickets,
  reopenTicket,
  replyToMyTicket,
  type NewTicket,
} from '@/api/tenant/supportTickets';
import { TICKET_MESSAGE_PAGE_SIZE, type TicketDetail, type TicketStatus } from '@/api/tickets';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const myTicketKeys = {
  all: (farmId: string) => ['tenant', 'support-tickets', farmId] as const,
  lists: (farmId: string) => [...myTicketKeys.all(farmId), 'list'] as const,
  list: (farmId: string, status?: TicketStatus) =>
    [...myTicketKeys.lists(farmId), status ?? 'all'] as const,
  detail: (farmId: string, id: string) => [...myTicketKeys.all(farmId), 'detail', id] as const,
  messages: (farmId: string, id: string) => [...myTicketKeys.all(farmId), 'messages', id] as const,
  quota: (farmId: string) => [...myTicketKeys.all(farmId), 'quota'] as const,
};

const LIST_POLL_MS = 30_000;
const THREAD_POLL_MS = 15_000;

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** My tickets in the selected farm, newest activity first. */
export const useMyTickets = (status?: TicketStatus) => {
  const farmId = useFarmId();
  const query = useInfiniteQuery({
    queryKey: myTicketKeys.list(farmId, status),
    queryFn: ({ pageParam }) => listMyTickets(farmId, { page: pageParam, status }),
    initialPageParam: 0,
    getNextPageParam: (last) =>
      last.page.page + 1 < last.page.totalPages ? last.page.page + 1 : undefined,
    enabled: !!farmId,
    refetchInterval: LIST_POLL_MS,
  });
  const tickets = useMemo(
    () =>
      (query.data?.pages.flatMap((p) => p.items) ?? []).sort((a, b) =>
        b.updatedAt.localeCompare(a.updatedAt),
      ),
    [query.data],
  );
  return { ...query, tickets, total: query.data?.pages[0]?.page.totalElements ?? 0 };
};

export const useMyTicket = (id: string | undefined) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: myTicketKeys.detail(farmId, id ?? ''),
    queryFn: () => getMyTicket(farmId, id!),
    enabled: !!farmId && !!id,
    refetchInterval: THREAD_POLL_MS,
  });
};

/** All replies, oldest first (the timeline reads top to bottom). */
export const useMyTicketMessages = (id: string | undefined) => {
  const farmId = useFarmId();
  const query = useInfiniteQuery({
    queryKey: myTicketKeys.messages(farmId, id ?? ''),
    queryFn: ({ pageParam }) => listMyTicketMessages(farmId, id!, pageParam),
    initialPageParam: 0,
    getNextPageParam: (last) =>
      last.page.page + 1 < last.page.totalPages ? last.page.page + 1 : undefined,
    enabled: !!farmId && !!id,
    refetchInterval: THREAD_POLL_MS,
  });
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = query;
  useEffect(() => {
    if (hasNextPage && !isFetchingNextPage) void fetchNextPage();
  }, [hasNextPage, isFetchingNextPage, fetchNextPage]);
  const messages = useMemo(() => query.data?.pages.flatMap((p) => p.items) ?? [], [query.data]);
  return { ...query, messages, pageSize: TICKET_MESSAGE_PAGE_SIZE };
};

export const useTicketQuota = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: myTicketKeys.quota(farmId),
    queryFn: () => getTicketQuota(farmId),
    enabled: !!farmId,
    staleTime: 30_000,
  });
};

/** Keeps one Idempotency-Key while the same payload is retried, a new one when it changes. */
const useRetryKey = () => {
  const attempt = useRef<{ fingerprint: string; key: string } | null>(null);
  return {
    keyFor: (payload: unknown) => {
      const fingerprint = JSON.stringify(payload);
      if (attempt.current?.fingerprint !== fingerprint)
        attempt.current = { fingerprint, key: newIdempotencyKey() };
      return attempt.current.key;
    },
    reset: () => {
      attempt.current = null;
    },
  };
};

export const useCreateTicket = () => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const retry = useRetryKey();
  return useMutation({
    mutationFn: (ticket: NewTicket) => createTicket(farmId, ticket, retry.keyFor(ticket)),
    onSuccess: (detail) => {
      retry.reset();
      queryClient.setQueryData(myTicketKeys.detail(farmId, detail.id), detail);
      void queryClient.invalidateQueries({ queryKey: myTicketKeys.lists(farmId) });
      void queryClient.invalidateQueries({ queryKey: myTicketKeys.quota(farmId) });
    },
    onSettled: () => void queryClient.invalidateQueries({ queryKey: myTicketKeys.quota(farmId) }),
  });
};

/**
 * Member commands on one ticket. Accept/reopen send the version on screen; a 409 means support changed
 * the ticket first (or it auto-closed), so the detail is refetched.
 */
export const useMyTicketActions = (id: string) => {
  const farmId = useFarmId();
  const queryClient = useQueryClient();
  const retry = useRetryKey();

  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: myTicketKeys.detail(farmId, id) });
    void queryClient.invalidateQueries({ queryKey: myTicketKeys.messages(farmId, id) });
    void queryClient.invalidateQueries({ queryKey: myTicketKeys.lists(farmId) });
    void queryClient.invalidateQueries({ queryKey: myTicketKeys.quota(farmId) });
  };
  const apply = (detail: TicketDetail) => {
    queryClient.setQueryData(myTicketKeys.detail(farmId, id), detail);
    refresh();
  };

  const reply = useMutation({
    mutationFn: (payload: SupportReply) =>
      replyToMyTicket(farmId, id, payload, retry.keyFor(payload)),
    onSuccess: () => {
      retry.reset();
      refresh();
    },
  });
  const accept = useMutation({
    mutationFn: (v: { version: number; rating?: number; comment?: string }) =>
      acceptResolution(farmId, id, {
        expectedVersion: v.version,
        rating: v.rating,
        comment: v.comment,
      }),
    onSuccess: apply,
    onError: refresh,
  });
  const reopen = useMutation({
    mutationFn: (v: { version: number; reason: string }) =>
      reopenTicket(farmId, id, { expectedVersion: v.version, reason: v.reason }),
    onSuccess: apply,
    onError: refresh,
  });
  return { reply, accept, reopen };
};
