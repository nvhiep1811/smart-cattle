import type { SupportReply } from '@smartcattle/support-core';
import { useEffect, useMemo, useRef } from 'react';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { newIdempotencyKey } from '@/api/http';
import {
  getConversation,
  listConversationMessages,
  listConversations,
  MESSAGE_PAGE_SIZE,
  sendConversationMessage,
  type Conversation,
} from '@/api/admin/support';

export const supportKeys = {
  all: ['admin', 'support-conversations'] as const,
  list: (farmId?: string) => [...supportKeys.all, 'list', farmId ?? 'all'] as const,
  detail: (id: string) => [...supportKeys.all, 'detail', id] as const,
  messages: (id: string) => [...supportKeys.all, 'messages', id] as const,
};

// No push channel yet, so the inbox polls while the tab is visible.
const LIST_POLL_MS = 30_000;
const THREAD_POLL_MS = 10_000;

/** Inbox, newest activity first. The API orders by creation time, so re-sort loaded pages. */
export const useConversations = (farmId?: string) => {
  const query = useInfiniteQuery({
    queryKey: supportKeys.list(farmId),
    queryFn: ({ pageParam }) => listConversations(pageParam, farmId),
    initialPageParam: 0,
    getNextPageParam: (last) =>
      last.page.page + 1 < last.page.totalPages ? last.page.page + 1 : undefined,
    refetchInterval: LIST_POLL_MS,
  });
  const conversations = useMemo(
    () =>
      (query.data?.pages.flatMap((p) => p.items) ?? []).sort((a, b) =>
        b.updatedAt.localeCompare(a.updatedAt),
      ),
    [query.data],
  );
  return { ...query, conversations, total: query.data?.pages[0]?.page.totalElements ?? 0 };
};

export const useConversation = (id: string | undefined) =>
  useQuery({
    queryKey: supportKeys.detail(id ?? ''),
    queryFn: () => getConversation(id!),
    enabled: !!id,
    refetchInterval: THREAD_POLL_MS,
  });

const lastPageOf = (messageCount: number) =>
  Math.max(0, Math.ceil(messageCount / MESSAGE_PAGE_SIZE) - 1);

/**
 * Opens a thread at its newest page; older pages load on demand. Page boundaries are stable
 * because messages are ordered by ascending sequence, so polling only ever adds pages at the end.
 */
export const useConversationMessages = (conversation: Conversation | undefined) => {
  const id = conversation?.id ?? '';
  const query = useInfiniteQuery({
    queryKey: supportKeys.messages(id),
    queryFn: ({ pageParam }) => listConversationMessages(id, pageParam),
    initialPageParam: lastPageOf(conversation?.messageCount ?? 0),
    getPreviousPageParam: (first) => (first.page.page > 0 ? first.page.page - 1 : undefined),
    getNextPageParam: (last) =>
      last.page.page + 1 < last.page.totalPages ? last.page.page + 1 : undefined,
    enabled: !!conversation,
    refetchInterval: THREAD_POLL_MS,
  });

  // A refetch that finds a new page past the loaded ones pulls it in, so new replies show up.
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = query;
  useEffect(() => {
    if (hasNextPage && !isFetchingNextPage) void fetchNextPage();
  }, [hasNextPage, isFetchingNextPage, fetchNextPage]);

  const messages = useMemo(() => query.data?.pages.flatMap((p) => p.items) ?? [], [query.data]);
  return { ...query, messages };
};

/**
 * Sends an admin reply. The idempotency key stays the same while the same text is retried after
 * a failure, and is renewed once a message is recorded.
 */
export const useSendConversationMessage = (id: string) => {
  const queryClient = useQueryClient();
  const attempt = useRef<{ content: string; key: string } | null>(null);
  return useMutation({
    mutationFn: (payload: SupportReply) => {
      const content = JSON.stringify(payload);
      if (attempt.current?.content !== content) {
        attempt.current = { content, key: newIdempotencyKey() };
      }
      return sendConversationMessage(id, payload, attempt.current.key);
    },
    onSuccess: () => {
      attempt.current = null;
      void queryClient.invalidateQueries({ queryKey: supportKeys.messages(id) });
      void queryClient.invalidateQueries({ queryKey: supportKeys.detail(id) });
      void queryClient.invalidateQueries({ queryKey: [...supportKeys.all, 'list'] });
    },
  });
};
