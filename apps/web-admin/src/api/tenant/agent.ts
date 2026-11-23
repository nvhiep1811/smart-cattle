import type { components } from '@/api/generated/agent';
import type { components as AiCredentialSchemas } from '@/api/generated/ai-credentials';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-agent-v1.yaml (the farm assistant: questions, action drafts, proposals).
export type ConversationSummary = components['schemas']['ConversationSummary'];
export type Conversation = components['schemas']['Conversation'];
export type AgentMessage = components['schemas']['Message'];
export type ActionDraft = components['schemas']['ActionDraft'];
export type Proposal = components['schemas']['Proposal'];
export type ProposalSummary = components['schemas']['ProposalSummary'];

/**
 * AI commands take "YYYY-MM:uuid" with the server's current UTC month. Keep the key of a send while retrying it,
 * so a repeat replays the stored answer instead of asking the model again.
 */
export const newAiKey = () => `${new Date().toISOString().slice(0, 7)}:${crypto.randomUUID()}`;

/** The member's own conversations in the farm, newest first; title is the first question. */
export const listConversations = (farmId: string) =>
  apiRequest<PageResponse<ConversationSummary>>('/agent/conversations', {
    farmId,
    query: { page: 0, size: 50 },
  });

export const createConversation = (farmId: string) =>
  apiRequest<Conversation>('/agent/conversations', { method: 'POST', farmId });

export const getConversation = (farmId: string, id: string) =>
  apiRequest<Conversation>(`/agent/conversations/${id}`, { farmId });

/** "Hỏi": a read-only question answered from the farm's records or as general advice. */
export const askAgent = (farmId: string, id: string, content: string, key: string) =>
  apiRequest<AgentMessage>(`/agent/conversations/${id}/messages`, {
    method: 'POST',
    farmId,
    body: { content },
    idempotencyKey: key,
  });

/** "Nhờ làm": a proposal to confirm, a question back, or "not supported". Nothing is created yet. */
export const draftAction = (farmId: string, id: string, content: string, key: string) =>
  apiRequest<ActionDraft>(`/agent/conversations/${id}/action-drafts`, {
    method: 'POST',
    farmId,
    body: { content },
    idempotencyKey: key,
  });

/** The member's own proposals, newest first (the assistant's activity). */
export const listProposals = (farmId: string, conversationId?: string) =>
  apiRequest<PageResponse<ProposalSummary>>('/agent/action-proposals', {
    farmId,
    query: { conversationId, page: 0, size: 50 },
  });

export const confirmProposal = (farmId: string, id: string) =>
  apiRequest<Proposal>(`/agent/action-proposals/${id}/confirm`, { method: 'POST', farmId });

export const rejectProposal = (farmId: string, id: string) =>
  apiRequest<Proposal>(`/agent/action-proposals/${id}/reject`, { method: 'POST', farmId });

/** Creates the business record once; the server derives its own idempotency from the proposal. */
export const executeProposal = (farmId: string, id: string) =>
  apiRequest<Proposal>(`/agent/action-proposals/${id}/execute`, { method: 'POST', farmId });

/* ----- Which AI answers (Owner only): SmartCattle's own, the farm's key, or both. ----- */
// Contract: docs/api/openapi-ai-credentials-v1.yaml. Changes need HTTPS end to end; plain HTTP gets 400.
export type AiSettings = AiCredentialSchemas['schemas']['Settings'];
export type AiProvider = AiCredentialSchemas['schemas']['Provider'];
export type AiMode = AiSettings['mode'];

export const getAiSettings = (farmId: string) =>
  apiRequest<AiSettings>(`/farms/${farmId}/ai-settings`, { farmId });

export const putAiMode = (
  farmId: string,
  body: { mode: AiMode; expectedRevision: number; platformFallbackConsent?: boolean },
) => apiRequest<AiSettings>(`/farms/${farmId}/ai-settings`, { method: 'PUT', farmId, body });

/** The key is write-only: it is sent once and never read back or kept in the page. */
export const putProviderKey = (
  farmId: string,
  provider: AiProvider,
  key: string,
  expectedRevision: number,
) =>
  apiRequest(`/farms/${farmId}/ai-provider-keys/${provider}`, {
    method: 'PUT',
    farmId,
    body: { key, expectedRevision },
  });

export const revokeProviderKey = (farmId: string, provider: AiProvider, expectedRevision: number) =>
  apiRequest(`/farms/${farmId}/ai-provider-keys/${provider}`, {
    method: 'DELETE',
    farmId,
    query: { expectedRevision },
  });
