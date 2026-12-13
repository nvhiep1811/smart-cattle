import { useLingui } from '@lingui/react/macro';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback, useMemo, useState } from 'react';
import {
  askAgent,
  createConversation,
  getConversation,
  listConversations,
  newAiKey,
  type ScreenContext,
} from '@/api/agent.api';
import { useProfile } from '@/hooks/useAuth';
import { classifyAgentFailure } from '../utils/agentView';
import {
  planFieldHandoff,
  toApiScreenContext,
  type AssistantScreenContext,
  type FieldHandoff,
  type TodayTaskHint,
} from '../utils/fieldHandoff';

const keys = {
  all: (farmId: string) => ['agent', farmId] as const,
  latest: (farmId: string) => ['agent', farmId, 'latest'] as const,
  conversation: (farmId: string, id: string) => ['agent', farmId, 'conversation', id] as const,
};

/** A turn on its way: kept with its key until the server answers, so "Gửi lại" never asks twice. */
export type Pending = {
  content: string;
  key: string;
  screenContext?: ScreenContext;
  error: unknown;
};

/** Local audited handoff turn: guides worker into the approved workflow without direct AI DB writes. */
export type HandoffTurn = {
  id: string;
  userText: string;
  handoff: FieldHandoff;
  createdAt: string;
};

const sameDay = (iso: string, now = new Date()) => {
  const d = new Date(iso);
  return (
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate()
  );
};

/**
 * The worker's assistant: today's conversation (read lookups + grounded advice with BOLA-verified screenContext)
 * plus audited handoff cards that pre-fill and open the real review-gated mobile workflows.
 */
export function useAssistant(enabled: boolean) {
  const { i18n } = useLingui();
  const locale = i18n.locale;
  const { farmId } = useProfile();
  const client = useQueryClient();
  const [started, setStarted] = useState<string | null>(null);
  const [fresh, setFresh] = useState(false);
  const [pending, setPending] = useState<Pending | null>(null);
  const [handoffs, setHandoffs] = useState<HandoffTurn[]>([]);

  const latest = useQuery({
    queryKey: keys.latest(farmId),
    queryFn: () => listConversations(farmId),
    enabled,
  });
  const last = latest.data?.items[0];
  const id = fresh ? null : (started ?? (last && sameDay(last.updatedAt) ? last.id : null));

  const conversation = useQuery({
    queryKey: keys.conversation(farmId, id ?? ''),
    queryFn: () => getConversation(farmId, id!),
    enabled: enabled && !!id,
  });

  const messages = useMemo(() => conversation.data?.messages ?? [], [conversation.data]);

  const refresh = useCallback(
    (conversationId: string) =>
      Promise.all([
        client.invalidateQueries({ queryKey: keys.conversation(farmId, conversationId) }),
        client.invalidateQueries({ queryKey: keys.latest(farmId) }),
      ]),
    [client, farmId],
  );

  const send = useMutation({
    mutationFn: async (turn: Pending) => {
      let target = id;
      if (!target) {
        target = (await createConversation(farmId)).id;
        setFresh(false);
        setStarted(target);
      }
      await askAgent(farmId, target, turn.content, turn.key, turn.screenContext);
      return target;
    },
    onMutate: (turn) => setPending({ ...turn, error: null }),
    onSuccess: async (target) => {
      await refresh(target);
      setPending(null);
    },
    onError: (error, turn) => setPending({ ...turn, error }),
  });

  const { mutate: sendMutate, isPending: sending } = send;
  const ask = useCallback(
    (
      content: string,
      screenContext?: AssistantScreenContext | null,
      openTasks: readonly TodayTaskHint[] = [],
    ) => {
      const trimmed = content.trim();
      if (!trimmed || sending) return;
      const handoff = planFieldHandoff(trimmed, screenContext, openTasks, locale);
      if (handoff) {
        setHandoffs((prev) => [
          ...prev,
          {
            id: `handoff-${Date.now()}-${prev.length}`,
            userText: trimmed,
            handoff,
            createdAt: new Date().toISOString(),
          },
        ]);
        return;
      }
      sendMutate({
        content: trimmed,
        key: newAiKey(),
        screenContext: toApiScreenContext(screenContext),
        error: null,
      });
    },
    [sendMutate, sending, locale],
  );

  /** Retry only retryable failures; terminal server failures mint a new key so replay does not loop. */
  const retry = useCallback(() => {
    if (!pending || sending) return;
    const failure = classifyAgentFailure(pending.error);
    if (!failure.retryable) return;
    const key = failure.freshKeyOnRetry ? newAiKey() : pending.key;
    sendMutate({ ...pending, key, error: null });
  }, [pending, sending, sendMutate]);

  const dismiss = useCallback(() => setPending(null), []);
  const resetConversation = useCallback(() => {
    setFresh(true);
    setStarted(null);
    setPending(null);
    setHandoffs([]);
  }, []);

  return {
    messages,
    handoffs,
    loading: (latest.isLoading || conversation.isLoading) && messages.length === 0,
    pending,
    sending,
    ask,
    retry,
    dismiss,
    resetConversation,
  };
}
