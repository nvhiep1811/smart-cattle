import * as Crypto from 'expo-crypto';
import { api } from './client';

// Contract: docs/api/openapi-agent-v1.yaml, docs/api/uc11-agent-completion.md. A field worker asks about the farm and
// drafts four records of what they did (care, feeding, vaccination, weight); nothing is written until they confirm.

export type MessageKind = 'READ' | 'ADVICE' | 'CLARIFICATION' | 'UNSUPPORTED' | 'FAILURE';

export interface AgentMessage {
  id: string;
  role: 'USER' | 'ASSISTANT';
  content: string;
  toolName?: string | null;
  data?: unknown;
  kind?: MessageKind | null;
  /** A READ answer in the user's words, its values placed by the server from data. */
  answered?: boolean;
  createdAt: string;
}

export interface Conversation {
  id: string;
  farmId: string;
  title: string;
  createdAt: string;
  updatedAt: string;
  messages: AgentMessage[];
}

export interface ConversationSummary {
  id: string;
  farmId: string;
  title: string;
  createdAt: string;
  updatedAt: string;
}

export type ToolName =
  | 'care_schedule.create'
  | 'work_task.create'
  | 'feeding_schedule.create'
  | 'vaccination_schedule.create'
  | 'sale_plan.create'
  | 'care_record.create'
  | 'feeding_log.create'
  | 'vaccination_record.create'
  | 'growth_record.create'
  | 'cattle_movement.create';

export interface Proposal {
  proposalId: string;
  conversationId: string;
  farmId: string;
  toolName: ToolName;
  targetResource: { kind: 'BARN' | 'CATTLE' | 'FARM' | 'PRODUCTION_BATCH'; id: string };
  proposedChanges: Record<string, unknown>;
  confirmationStatus: 'PENDING' | 'CONFIRMED_PENDING_EXECUTION' | 'REJECTED' | 'EXPIRED';
  executionStatus: 'NOT_EXECUTED' | 'SUCCEEDED' | 'EXPIRED';
  expiresAt: string;
  executionResult?: { resourceId?: string } | null;
}

export interface ActionDraft {
  kind: 'PROPOSAL' | 'CLARIFICATION' | 'UNSUPPORTED';
  message: string;
  proposal: Proposal | null;
}

export interface ProposalSummary {
  proposal: Proposal;
  createdAt: string;
  decidedAt: string | null;
}

type Page<T> = { items: T[] };

/**
 * AI commands take "YYYY-MM:uuid" in the server's current UTC month. A retry keeps the key it was first sent with, so
 * the server replays the stored answer instead of asking the model (and counting the month's quota) again.
 */
export const newAiKey = () => `${new Date().toISOString().slice(0, 7)}:${Crypto.randomUUID()}`;

/** The worker's own conversations in the farm, newest first. */
export const listConversations = (farmId: string) =>
  api<Page<ConversationSummary>>('/agent/conversations', {
    farmId,
    query: { page: 0, size: 1 },
  });

export const createConversation = (farmId: string) =>
  api<Conversation>('/agent/conversations', { method: 'POST', farmId });

export const getConversation = (farmId: string, id: string) =>
  api<Conversation>(`/agent/conversations/${id}`, { farmId });

export interface ScreenContext {
  cattleId?: string;
  barnId?: string;
  taskId?: string;
}

// Planning and composing a reply can take multiple model calls. Reads and confirmations keep the normal timeout.
const GENERATION_TIMEOUT_MS = 45_000;

/** "Hỏi": answered from the farm's records (READ) or as advice; never changes anything. */
export const askAgent = (
  farmId: string,
  id: string,
  content: string,
  key: string,
  screenContext?: ScreenContext,
) =>
  api<AgentMessage>(`/agent/conversations/${id}/messages`, {
    method: 'POST',
    timeoutMs: GENERATION_TIMEOUT_MS,
    farmId,
    body: screenContext ? { content, screenContext } : { content },
    headers: { 'Idempotency-Key': key },
  });

/** "Ghi": a proposal to check, a question back, or "not supported". Nothing is written yet. */
export const draftAction = (farmId: string, id: string, content: string, key: string) =>
  api<ActionDraft>(`/agent/conversations/${id}/action-drafts`, {
    method: 'POST',
    timeoutMs: GENERATION_TIMEOUT_MS,
    farmId,
    body: { content },
    headers: { 'Idempotency-Key': key },
  });

/** The worker's own proposals in one conversation, newest first. */
export const listProposals = (farmId: string, conversationId: string) =>
  api<Page<ProposalSummary>>('/agent/action-proposals', {
    farmId,
    query: { conversationId, page: 0, size: 50 },
  });

export const confirmProposal = (farmId: string, id: string) =>
  api<Proposal>(`/agent/action-proposals/${id}/confirm`, { method: 'POST', farmId });

export const rejectProposal = (farmId: string, id: string) =>
  api<Proposal>(`/agent/action-proposals/${id}/reject`, { method: 'POST', farmId });

/** Writes the record once; the server keys it by the proposal, so a repeat returns the same record. */
export const executeProposal = (farmId: string, id: string) =>
  api<Proposal>(`/agent/action-proposals/${id}/execute`, { method: 'POST', farmId });
