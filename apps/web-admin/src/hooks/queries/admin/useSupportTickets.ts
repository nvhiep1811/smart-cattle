import { useEffect, useMemo, useRef } from 'react';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { newIdempotencyKey } from '@/api/http';
import {
  assignTicket,
  changeTicketStatus,
  classifyTicket,
  getTicket,
  listTicketMessages,
  listTickets,
  replyToTicket,
  TICKET_MESSAGE_PAGE_SIZE,
  type TicketCategory,
  type TicketDetail,
  type TicketPriority,
  type TicketStatus,
} from '@/api/admin/tickets';

export const ticketKeys = {
  all: ['admin', 'support-tickets'] as const,
  lists: () => [...ticketKeys.all, 'list'] as const,
  list: (status?: TicketStatus) => [...ticketKeys.lists(), status ?? 'all'] as const,
  detail: (id: string) => [...ticketKeys.all, 'detail', id] as const,
  messages: (id: string) => [...ticketKeys.all, 'messages', id] as const,
};

const LIST_POLL_MS = 30_000;
const THREAD_POLL_MS = 10_000;

/** Tickets, newest activity first; `status` filters on the server. */
export const useTickets = (status?: TicketStatus) => {
  const query = useInfiniteQuery({
    queryKey: ticketKeys.list(status),
    queryFn: ({ pageParam }) => listTickets({ page: pageParam, status }),
    initialPageParam: 0,
    getNextPageParam: (last) =>
      last.page.page + 1 < last.page.totalPages ? last.page.page + 1 : undefined,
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

export const useTicket = (id: string | undefined) =>
  useQuery({
    queryKey: ticketKeys.detail(id ?? ''),
    queryFn: () => getTicket(id!),
    enabled: !!id,
    refetchInterval: THREAD_POLL_MS,
  });

/** Replies, opened at the newest page (the ticket body itself is `TicketDetail.content`). */
export const useTicketMessages = (id: string | undefined) => {
  const query = useInfiniteQuery({
    queryKey: ticketKeys.messages(id ?? ''),
    queryFn: async ({ pageParam }) => {
      // The ticket carries no reply count, so find the last page from the first response.
      const page = await listTicketMessages(id!, pageParam ?? 0);
      const last = Math.max(0, page.page.totalPages - 1);
      return pageParam == null && last > 0 ? listTicketMessages(id!, last) : page;
    },
    initialPageParam: null as number | null,
    getPreviousPageParam: (first) => (first.page.page > 0 ? first.page.page - 1 : undefined),
    getNextPageParam: (last) =>
      last.page.page + 1 < last.page.totalPages ? last.page.page + 1 : undefined,
    enabled: !!id,
    refetchInterval: THREAD_POLL_MS,
  });

  const { hasNextPage, isFetchingNextPage, fetchNextPage } = query;
  useEffect(() => {
    if (hasNextPage && !isFetchingNextPage) void fetchNextPage();
  }, [hasNextPage, isFetchingNextPage, fetchNextPage]);

  const messages = useMemo(() => query.data?.pages.flatMap((p) => p.items) ?? [], [query.data]);
  return { ...query, messages, pageSize: TICKET_MESSAGE_PAGE_SIZE };
};

/**
 * Commands on one ticket. Each PATCH sends the version the admin is looking at; a 409 means
 * someone else changed the ticket first, so the detail is refetched.
 */
export const useTicketActions = (id: string) => {
  const queryClient = useQueryClient();
  const replyAttempt = useRef<{ content: string; key: string } | null>(null);

  const applyDetail = (detail: TicketDetail) => {
    queryClient.setQueryData(ticketKeys.detail(id), detail);
    void queryClient.invalidateQueries({ queryKey: ticketKeys.lists() });
  };
  const onError = () => void queryClient.invalidateQueries({ queryKey: ticketKeys.detail(id) });

  const reply = useMutation({
    mutationFn: (content: string) => {
      if (replyAttempt.current?.content !== content) {
        replyAttempt.current = { content, key: newIdempotencyKey() };
      }
      return replyToTicket(id, content, replyAttempt.current.key);
    },
    onSuccess: () => {
      replyAttempt.current = null;
      void queryClient.invalidateQueries({ queryKey: ticketKeys.messages(id) });
      void queryClient.invalidateQueries({ queryKey: ticketKeys.detail(id) });
      void queryClient.invalidateQueries({ queryKey: ticketKeys.lists() });
    },
  });

  const status = useMutation({
    mutationFn: ({ to, version }: { to: TicketStatus; version: number }) =>
      changeTicketStatus(id, to, version),
    onSuccess: applyDetail,
    onError,
  });

  const assign = useMutation({
    mutationFn: ({ adminId, version }: { adminId: string; version: number }) =>
      assignTicket(id, adminId, version),
    onSuccess: applyDetail,
    onError,
  });

  const classify = useMutation({
    mutationFn: (v: { category: TicketCategory; priority: TicketPriority; version: number }) =>
      classifyTicket(id, v.category, v.priority, v.version),
    onSuccess: applyDetail,
    onError,
  });

  /**
   * Replies, then walks the allowed transitions (OPEN → IN_PROGRESS → RESOLVED). A reply bumps the
   * ticket version, so the transitions start from a fresh read.
   */
  const replyAndResolve = async (content: string) => {
    await reply.mutateAsync(content);
    let current = await getTicket(id);
    if (current.status === 'OPEN') {
      current = await status.mutateAsync({ to: 'IN_PROGRESS', version: current.version });
    }
    if (current.status === 'IN_PROGRESS') {
      await status.mutateAsync({ to: 'RESOLVED', version: current.version });
    }
  };

  return { reply, status, assign, classify, replyAndResolve };
};
