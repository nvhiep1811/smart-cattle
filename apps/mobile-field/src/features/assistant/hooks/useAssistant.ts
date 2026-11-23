import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback, useMemo, useState } from 'react';
import {
  askAgent,
  confirmProposal,
  createConversation,
  draftAction,
  executeProposal,
  getConversation,
  listConversations,
  listProposals,
  newAiKey,
  rejectProposal,
} from '@/api/agent.api';
import { useProfile } from '@/hooks/useAuth';
import { pairProposals, toServerText, type SendMode } from '../utils/agentView';

const keys = {
  all: (farmId: string) => ['agent', farmId] as const,
  latest: (farmId: string) => ['agent', farmId, 'latest'] as const,
  conversation: (farmId: string, id: string) => ['agent', farmId, 'conversation', id] as const,
  proposals: (farmId: string, id: string) => ['agent', farmId, 'proposals', id] as const,
};

/** A turn on its way: kept with its key until the server answers, so "Gửi lại" never asks twice. */
export type Pending = { content: string; mode: SendMode; key: string; error: unknown };

const sameDay = (iso: string, now = new Date()) => {
  const d = new Date(iso);
  return (
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate()
  );
};

/**
 * The worker's assistant: today's conversation (a new one starts with the first question of a day), its turns with
 * the proposals paired in, sending a question ("Hỏi") or a record to write ("Ghi"), and deciding on a proposal.
 */
export function useAssistant(enabled: boolean) {
  const { farmId } = useProfile();
  const client = useQueryClient();
  const [started, setStarted] = useState<string | null>(null);
  const [pending, setPending] = useState<Pending | null>(null);

  const latest = useQuery({
    queryKey: keys.latest(farmId),
    queryFn: () => listConversations(farmId),
    enabled,
  });
  const last = latest.data?.items[0];
  const id = started ?? (last && sameDay(last.updatedAt) ? last.id : null);

  const conversation = useQuery({
    queryKey: keys.conversation(farmId, id ?? ''),
    queryFn: () => getConversation(farmId, id!),
    enabled: enabled && !!id,
  });
  const proposals = useQuery({
    queryKey: keys.proposals(farmId, id ?? ''),
    queryFn: () => listProposals(farmId, id!),
    enabled: enabled && !!id,
  });

  const messages = useMemo(() => conversation.data?.messages ?? [], [conversation.data]);
  const paired = useMemo(
    () => pairProposals(messages, proposals.data?.items ?? []),
    [messages, proposals.data],
  );

  const refresh = useCallback(
    (conversationId: string) =>
      Promise.all([
        client.invalidateQueries({ queryKey: keys.conversation(farmId, conversationId) }),
        client.invalidateQueries({ queryKey: keys.proposals(farmId, conversationId) }),
        client.invalidateQueries({ queryKey: keys.latest(farmId) }),
      ]),
    [client, farmId],
  );

  const send = useMutation({
    mutationFn: async (turn: Pending) => {
      let target = id;
      if (!target) {
        target = (await createConversation(farmId)).id;
        setStarted(target);
      }
      if (turn.mode === 'ask') await askAgent(farmId, target, turn.content, turn.key);
      else await draftAction(farmId, target, turn.content, turn.key);
      return target;
    },
    onMutate: (turn) => setPending({ ...turn, error: null }),
    onSuccess: async (target) => {
      await refresh(target);
      setPending(null);
    },
    onError: (error, turn) => setPending({ ...turn, error }),
  });

  // Stable while nothing is sending (mutate is stable), so the input bar does not re-render with the conversation.
  const { mutate: sendMutate, isPending: sending } = send;
  const ask = useCallback(
    (content: string, mode: SendMode) => {
      if (!content.trim() || sending) return;
      // A record needs its absolute moment; the bubble shows exactly what was sent.
      const text = mode === 'act' ? toServerText(content) : content.trim();
      sendMutate({ content: text, mode, key: newAiKey(), error: null });
    },
    [sendMutate, sending],
  );
  /** The same turn again, under its first key. */
  const retry = useCallback(() => {
    if (pending && !sending) sendMutate({ ...pending, error: null });
  }, [pending, sending, sendMutate]);
  const dismiss = useCallback(() => setPending(null), []);

  const decide = useMutation({
    mutationFn: async ({
      proposalId,
      accept,
      confirmed,
    }: {
      proposalId: string;
      accept: boolean;
      confirmed: boolean;
    }) => {
      if (!accept) return rejectProposal(farmId, proposalId);
      // Confirmed earlier but not written (the write failed): straight to the write.
      if (!confirmed) await confirmProposal(farmId, proposalId);
      return executeProposal(farmId, proposalId);
    },
    onSettled: async () => {
      if (id) await refresh(id);
      // A written record changes the farm's screens (the cow's weight, its shots).
      void client.invalidateQueries({ queryKey: ['cattle-twin', farmId] });
      void client.invalidateQueries({ queryKey: ['barn-slots', farmId] });
    },
  });

  // Stable across renders (mutate is), so the conversation list re-renders only when a turn or a decision changes.
  const { mutate: decideMutate } = decide;
  const onDecide = useCallback(
    (proposalId: string, accept: boolean, confirmed: boolean) =>
      decideMutate({ proposalId, accept, confirmed }),
    [decideMutate],
  );

  const failedId = decide.variables?.proposalId ?? null;
  const decideError = useMemo(
    () => (decide.error ? { id: failedId, error: decide.error as unknown } : null),
    [decide.error, failedId],
  );

  return {
    messages,
    paired,
    onDecide,
    decidingId: decide.isPending ? (decide.variables?.proposalId ?? null) : null,
    decideError,
    loading: (latest.isLoading || conversation.isLoading) && messages.length === 0,
    pending,
    sending,
    ask,
    retry,
    dismiss,
  };
}
