import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '@/api/http';
import {
  askAgent,
  confirmProposal,
  createConversation,
  draftAction,
  executeProposal,
  getAiSettings,
  putAiMode,
  putProviderKey,
  revokeProviderKey,
  type AiMode,
  type AiProvider,
  getConversation,
  listConversations,
  listProposals,
  rejectProposal,
} from '@/api/tenant/agent';
import { workerKeys } from './useWorkers';
import { accountKeys } from './useAccount';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const agentKeys = {
  all: (farmId: string) => ['tenant', 'agent', farmId] as const,
  conversations: (farmId: string) => [...agentKeys.all(farmId), 'conversations'] as const,
  conversation: (farmId: string, id: string) =>
    [...agentKeys.all(farmId), 'conversation', id] as const,
  proposals: (farmId: string) => [...agentKeys.all(farmId), 'proposals'] as const,
  settings: (farmId: string) => [...agentKeys.all(farmId), 'settings'] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

export const useConversations = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: agentKeys.conversations(farmId),
    queryFn: () => listConversations(farmId),
    enabled: !!farmId,
  });
};

export const useConversation = (id: string | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: agentKeys.conversation(farmId, id ?? ''),
    queryFn: () => getConversation(farmId, id ?? ''),
    enabled: !!farmId && !!id,
  });
};

/** Every own proposal (newest first): the activity list and the cards inside conversations. */
export const useProposals = () => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: agentKeys.proposals(farmId),
    queryFn: () => listProposals(farmId),
    enabled: !!farmId,
    refetchInterval: 60_000,
  });
};

export const useCreateConversation = () => {
  const farmId = useFarmId();
  return useMutation({ mutationFn: () => createConversation(farmId) });
};

export type SendMode = 'ask' | 'act';

/** One turn: "Hỏi" asks, "Nhờ làm" drafts a proposal. The key is kept by the caller for retries. */
export const useSendToAgent = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({
      conversationId,
      content,
      mode,
      key,
    }: {
      conversationId: string;
      content: string;
      mode: SendMode;
      key: string;
    }) => {
      // The stored turn comes back with the conversation; the reply itself is not needed here.
      if (mode === 'ask') await askAgent(farmId, conversationId, content, key);
      else await draftAction(farmId, conversationId, content, key);
    },
    onSettled: (_data, _error, { conversationId }) =>
      Promise.all([
        client.invalidateQueries({ queryKey: workerKeys.entitlements(farmId) }),
        client.invalidateQueries({ queryKey: accountKeys.overview(farmId) }),
        client.invalidateQueries({ queryKey: agentKeys.conversation(farmId, conversationId) }),
        client.invalidateQueries({ queryKey: agentKeys.conversations(farmId) }),
        client.invalidateQueries({ queryKey: agentKeys.proposals(farmId) }),
      ]),
  });
};

/** One deliberate click per transition. Confirmation alone never creates a business record. */
export const useDecideProposal = (onUnverified: (id: string) => void) => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({
      id,
      accept,
      confirmed,
    }: {
      id: string;
      accept: boolean;
      confirmed?: boolean;
    }) => {
      if (!accept) return rejectProposal(farmId, id);
      // A confirmed proposal whose creation failed goes straight to "Tạo lịch" again.
      if (!confirmed) return confirmProposal(farmId, id);
      return executeProposal(farmId, id);
    },
    onSuccess: (proposal) => {
      // A successful command remains authoritative even if refreshing the activity list fails.
      client.setQueryData<Awaited<ReturnType<typeof listProposals>>>(
        agentKeys.proposals(farmId),
        (page) =>
          page && {
            ...page,
            items: page.items.map((item) =>
              item.proposal.proposalId === proposal.proposalId ? { ...item, proposal } : item,
            ),
          },
      );
    },
    onError: (error, { id, confirmed }) => {
      if (confirmed && (!(error instanceof ApiError) || error.status >= 500 || !error.status))
        onUnverified(id);
    },
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: agentKeys.proposals(farmId) }),
        client.invalidateQueries({
          queryKey: ['tenant'],
          predicate: (q) => q.queryKey[1] !== 'agent',
        }),
      ]),
  });
};

/** Owner only: which AI answers and the farm's stored keys (metadata, never the key). */
export const useAiSettings = (enabled: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: agentKeys.settings(farmId),
    queryFn: () => getAiSettings(farmId),
    enabled: !!farmId && enabled,
  });
};

/** Mode, key save and key removal; each re-reads the settings, since every change bumps the revision. */
export const useChangeAi = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  const refresh = () => client.invalidateQueries({ queryKey: agentKeys.settings(farmId) });
  return {
    mode: useMutation({
      mutationFn: (body: {
        mode: AiMode;
        expectedRevision: number;
        platformFallbackConsent?: boolean;
      }) => putAiMode(farmId, body),
      onSettled: refresh,
    }),
    saveKey: useMutation({
      mutationFn: ({
        provider,
        key,
        revision,
      }: {
        provider: AiProvider;
        key: string;
        revision: number;
      }) => putProviderKey(farmId, provider, key, revision),
      onSettled: refresh,
    }),
    revokeKey: useMutation({
      mutationFn: ({ provider, revision }: { provider: AiProvider; revision: number }) =>
        revokeProviderKey(farmId, provider, revision),
      onSettled: refresh,
    }),
  };
};
