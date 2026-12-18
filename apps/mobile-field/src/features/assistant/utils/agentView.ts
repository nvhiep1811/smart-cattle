import { shortDate } from '../../../i18n/fieldDate.ts';
import { minutesUntilReset } from '../../../utils/aiQuota.ts';
import type { AgentMessage, Proposal } from '../../../api/agent.api.ts';

/**
 * Plain logic for the worker's assistant: where a proposal stands, what it would write, and what a read answer found.
 * No text here: fields come back as keys and raw values, and the components put them in the worker's language.
 */

export type ProposalState = 'pending' | 'confirmed' | 'done' | 'rejected' | 'expired';

export const isCancelledDraft = ({ role, kind, toolName, data }: AgentMessage): boolean =>
  role === 'ASSISTANT' &&
  kind == null &&
  toolName == null &&
  !!data &&
  typeof data === 'object' &&
  'draftOutcome' in data &&
  data.draftOutcome === 'CANCELLED';

export const proposalState = (p: Proposal, now: number): ProposalState => {
  if (p.executionStatus === 'SUCCEEDED') return 'done';
  if (p.confirmationStatus === 'REJECTED') return 'rejected';
  if (p.confirmationStatus === 'EXPIRED' || p.executionStatus === 'EXPIRED') return 'expired';
  if (new Date(p.expiresAt).getTime() <= now) return 'expired';
  return p.confirmationStatus === 'CONFIRMED_PENDING_EXECUTION' ? 'confirmed' : 'pending';
};

const pad = (n: number) => String(n).padStart(2, '0');

/** "08:42" left to decide; null once passed. */
export const countdown = (until: string, now: number) => {
  const left = Math.floor((new Date(until).getTime() - now) / 1000);
  return left > 0 ? `${pad(Math.floor(left / 60))}:${pad(left % 60)}` : null;
};

/** "23/11 · 07:30" from a farm-local "2026-11-23T07:30:00" (or "23/11" for a date). */
export const whenText = (local: string) => {
  const d = new Date(local.length === 10 ? `${local}T00:00:00` : local);
  if (Number.isNaN(d.getTime())) return local;
  const day = shortDate(pad(d.getDate()), pad(d.getMonth() + 1));
  return local.length === 10 ? day : `${day} · ${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

/** Ask or write: a request that starts by saying what was done is a record to write ("Ghi…", "Đã cho ăn…"). */
export type SendMode = 'ask' | 'act';
export const pickMode = (text: string, chosen: SendMode): SendMode =>
  chosen === 'ask' && /^\s*(ghi\b|đã\s+(cho ăn|tiêm|cân|tắm|chăm))/iu.test(text) ? 'act' : chosen;

/**
 * A record the server can write needs an absolute moment ("ngày 23/11/2026 lúc 09:40"): "hôm nay"/"hôm qua" become
 * the date, and what was just done gets today's date and the current time when the worker gave none. The server's
 * request phrasing is Vietnamese whatever the app's language.
 */
export const toServerText = (text: string, now = new Date()) => {
  const dateOf = (d: Date) =>
    `ngày ${pad(d.getDate())}/${pad(d.getMonth() + 1)}/${d.getFullYear()}`;
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1);
  let out = text
    .trim()
    .replace(/(ngày\s+)?\bhôm nay\b|\btoday\b/giu, dateOf(now))
    .replace(/(ngày\s+)?\bhôm qua\b|\byesterday\b/giu, dateOf(yesterday));
  if (!/\d{1,2}\/\d{1,2}(\/\d{4})?/.test(out)) out = `${out} ${dateOf(now)}`;
  if (!/\d{1,2}[:h]\d{2}|\d{1,2}\s*giờ/iu.test(out))
    out = `${out} lúc ${pad(now.getHours())}:${pad(now.getMinutes())}`;
  return out;
};

/**
 * Proposals have no message id: each is the draft turn written within 3 s of it (the server stores both in one
 * request). Returns proposal by message id.
 */
export const pairProposals = (
  messages: AgentMessage[],
  proposals: { proposal: Proposal; createdAt: string }[],
) => {
  const byMessage = new Map<string, Proposal>();
  const turns = messages.filter((m) => m.role === 'ASSISTANT' && !m.kind && !isCancelledDraft(m));
  for (const { proposal, createdAt } of proposals) {
    const at = new Date(createdAt).getTime();
    let best: AgentMessage | null = null;
    let gap = 3000;
    for (const m of turns) {
      const d = Math.abs(new Date(m.createdAt).getTime() - at);
      if (d < gap && !byMessage.has(m.id)) {
        best = m;
        gap = d;
      }
    }
    if (best) byMessage.set(best.id, proposal);
  }
  return byMessage;
};

/** One line of a proposal: what it is, and its value (ids are resolved to names by the card). */
export type ProposalField =
  | { field: 'cow'; id: string | null; code: string | null }
  | { field: 'barn'; id: string }
  | { field: 'lot'; id: string }
  | { field: 'feed'; id: string }
  | { field: 'work' | 'result' | 'vaccine' | 'dose' | 'lotNo' | 'reaction' | 'note'; text: string }
  | { field: 'fed' | 'weight'; kg: number }
  | { field: 'when'; at: string };

const str = (v: unknown) => (typeof v === 'string' && v.trim() ? v : null);

/** The fields a worker checks before a record is written, in the order they read them. */
export const proposalFields = (p: Proposal): ProposalField[] => {
  const c = p.proposedChanges;
  const out: ProposalField[] = [];
  const code = str(c.cattleCode);
  const cattleId = str(c.cattleId);
  if (code || cattleId) out.push({ field: 'cow', id: cattleId, code });
  if (str(c.barnId)) out.push({ field: 'barn', id: c.barnId as string });
  if (str(c.productionBatchId)) out.push({ field: 'lot', id: c.productionBatchId as string });
  const work = str(c.content) ?? str(c.taskContent);
  if (work) out.push({ field: 'work', text: work });
  if (str(c.vaccineName)) out.push({ field: 'vaccine', text: c.vaccineName as string });
  if (str(c.dosage)) out.push({ field: 'dose', text: c.dosage as string });
  if (str(c.vaccineLot)) out.push({ field: 'lotNo', text: c.vaccineLot as string });
  if (str(c.feedTypeId)) out.push({ field: 'feed', id: c.feedTypeId as string });
  if (typeof c.actualQuantity === 'number') out.push({ field: 'fed', kg: c.actualQuantity });
  if (typeof c.weightKg === 'number') out.push({ field: 'weight', kg: c.weightKg });
  if (str(c.result)) out.push({ field: 'result', text: c.result as string });
  if (str(c.reaction)) out.push({ field: 'reaction', text: c.reaction as string });
  const at = str(c.performedAt) ?? str(c.fedAt) ?? str(c.vaccinatedAt) ?? str(c.measuredAt);
  if (at) out.push({ field: 'when', at });
  if (str(c.note)) out.push({ field: 'note', text: c.note as string });
  return out;
};

/** Money and internal fields never shown to a worker, whatever a tool returns. */
const HIDDEN =
  /(^id$|Id$|^farmId$|At$|^version$|^createdBy|^updatedBy|^sourceType$|[Pp]rice|[Aa]mount|[Cc]ost|^internalNote)/;
const SHOWN_DESPITE_SUFFIX = new Set(['scheduledAt', 'dueAt', 'handedInAt', 'openedAt']);
const PRIMARY = ['code', 'cattleCode', 'name', 'itemName', 'title', 'taskContent', 'vaccineName'];
const HERD_COUNTS = [
  'activeCattleCount',
  'soldCattleCount',
  'exitedCattleCount',
  'totalCattleCount',
] as const;
const FCR_METRICS = ['fcr', 'totalFeedKg', 'totalGainKg'] as const;
const FCR_REASONS = [
  'NO_FEED_DATA',
  'FEED_NOT_CONFIRMED',
  'FEED_TASKS_OPEN',
  'INCOMPLETE_SCHEDULE_OCCURRENCES',
  'INCOMPATIBLE_FEED_UNIT',
  'MISSING_BOUNDARY_WEIGHT',
  'MEMBERSHIP_CHANGED',
  'UNKNOWN_MEMBERSHIP_HISTORY',
  'NO_CATTLE',
  'NON_POSITIVE_GAIN',
] as const;

export type FcrReason = (typeof FCR_REASONS)[number];

export type Fact = { key: string; value: string | number | boolean };

const factsOf = (item: Record<string, unknown>, skip: string[] = []): Fact[] =>
  Object.entries(item)
    .filter(([k, v]) => {
      if (skip.includes(k) || v == null || v === '') return false;
      if (HIDDEN.test(k) && !SHOWN_DESPITE_SUFFIX.has(k)) return false;
      return typeof v === 'string' || typeof v === 'number' || typeof v === 'boolean';
    })
    .map(([key, value]) => ({ key, value: value as Fact['value'] }));

export type ReadView = {
  /** Records found in all, when the answer is a list. */
  total: number | null;
  /** A list answer: one line per record (first 8). */
  items: { key: string; title: string | null; facts: Fact[] }[];
  /** A one-record answer. */
  facts: Fact[];
  truncated?: boolean;
  fcrUnavailable?: boolean;
  fcrReasons?: FcrReason[];
};

/** A read tool's stored result as lines a worker reads. */
export const readView = (m: AgentMessage): ReadView => {
  const data = (m.data ?? null) as Record<string, unknown> | null;
  if (!data || typeof data !== 'object') return { total: null, items: [], facts: [] };
  if (m.toolName === 'fcr.summary') {
    const facts = FCR_METRICS.flatMap((key) => {
      const value = data[key];
      return typeof value === 'number' && Number.isFinite(value) && (key !== 'fcr' || value >= 0)
        ? [{ key, value }]
        : [];
    });
    const fcrUnavailable = facts[0]?.key !== 'fcr';
    const reasons: unknown[] = Array.isArray(data.reasons) ? data.reasons : [];
    return {
      total: null,
      items: [],
      facts,
      fcrUnavailable,
      fcrReasons: fcrUnavailable ? FCR_REASONS.filter((code) => reasons.includes(code)) : [],
    };
  }
  if (m.toolName === 'herd.report') {
    const facts = HERD_COUNTS.flatMap((key) => {
      const value = data[key];
      return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
        ? [{ key, value }]
        : [];
    });
    return {
      total: null,
      items: [],
      facts,
      truncated: data.byBarnTruncated === true || data.byProductionBatchTruncated === true,
    };
  }
  if (Array.isArray(data.items)) {
    const list = data.items as Record<string, unknown>[];
    const total =
      (data.page as { totalElements?: number } | undefined)?.totalElements ?? list.length;
    return {
      total,
      items: list.slice(0, 8).map((item, i) => {
        const key = PRIMARY.find((k) => typeof item[k] === 'string' && item[k]);
        return {
          key: String(item.id ?? i),
          title: key ? String(item[key]) : null,
          facts: factsOf(item, key ? [key, 'note'] : ['note']).slice(0, 3),
        };
      }),
      facts: [],
    };
  }
  return { total: null, items: [], facts: factsOf(data).slice(0, 10) };
};

/** Older responses without Core's safety footer still need the local reminder. */
export function needsAdviceReminder(content: string): boolean {
  return !/không thay thế chẩn đoán|\bnot a (?:veterinary )?diagnosis\b/iu.test(content);
}

/** The recorded facts an advice was grounded on. */
export const adviceFacts = (m: AgentMessage) => {
  const data = m.data as {
    facts?: { label: string; value: unknown; unit: string | null }[];
  } | null;
  return (data?.facts ?? []).map((f) => ({
    label: f.label,
    value: `${String(f.value ?? '—')}${f.unit ? ` ${f.unit}` : ''}`,
  }));
};

export type AgentFailureKind =
  | 'not_found_resource'
  | 'not_found_conversation'
  | 'forbidden'
  | 'unauthorized'
  | 'invalid_input'
  | 'sensitive_input'
  | 'request_too_large'
  | 'ambiguous_cattle'
  | 'conflict'
  | 'conversation_full'
  | 'feature_not_included'
  | 'usage_limit_exceeded'
  | 'request_in_progress'
  | 'request_expired'
  | 'rate_limited'
  | 'provider_unavailable'
  | 'server_error'
  | 'network';

export type AgentFailure = {
  kind: AgentFailureKind;
  retryable: boolean;
  freshKeyOnRetry: boolean;
  suggestNewConversation: boolean;
};

type ApiErrorLike = { status: number; code?: string; serverMessage?: string; data?: unknown };

const isApiErrorLike = (error: unknown): error is ApiErrorLike =>
  typeof error === 'object' &&
  error !== null &&
  typeof (error as { status?: unknown }).status === 'number';

/** Classifies an assistant call failure without blaming the network on deterministic 4xx answers. */
export const classifyAgentFailure = (error: unknown): AgentFailure => {
  if (!isApiErrorLike(error) || error.status === 0) {
    return {
      kind: 'network',
      retryable: true,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    };
  }
  const code = error.code ?? '';
  const status = error.status;
  const serverMessage = error.serverMessage ?? '';
  const freshKeyOnReplay =
    status >= 500 &&
    !!error.data &&
    typeof error.data === 'object' &&
    'retryKeyPolicy' in error.data &&
    error.data.retryKeyPolicy === 'NEW_KEY';

  if (code === 'AGENT_CONVERSATION_NOT_FOUND') {
    return {
      kind: 'not_found_conversation',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: true,
    };
  }
  if (code === 'RESOURCE_NOT_FOUND' || status === 404) {
    return {
      kind: 'not_found_resource',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    };
  }
  if (code === 'FEATURE_NOT_INCLUDED') {
    return {
      kind: 'feature_not_included',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    };
  }
  if (code === 'AI_USAGE_LIMIT_EXCEEDED') {
    return {
      kind: 'usage_limit_exceeded',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    };
  }
  if (code === 'FORBIDDEN' || status === 403) {
    return {
      kind: 'forbidden',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    };
  }
  if (code === 'UNAUTHORIZED' || status === 401) {
    return {
      kind: 'unauthorized',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    };
  }
  if (code === 'REQUEST_TOO_LARGE' || status === 413) {
    return {
      kind: 'request_too_large',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    };
  }
  if (code === 'INVALID_INPUT' || status === 400) {
    return {
      kind:
        code === 'INVALID_INPUT' &&
        serverMessage === 'Do not include credentials or payment details in agent messages'
          ? 'sensitive_input'
          : 'invalid_input',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    };
  }
  if (code === 'AI_REQUEST_IN_PROGRESS') {
    return {
      kind: 'request_in_progress',
      retryable: true,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    };
  }
  if (code === 'AI_REQUEST_EXPIRED') {
    return {
      kind: 'request_expired',
      retryable: true,
      freshKeyOnRetry: true,
      suggestNewConversation: false,
    };
  }
  if (code === 'CONFLICT' || status === 409) {
    if (/ambiguous\s+cattle/i.test(serverMessage)) {
      return {
        kind: 'ambiguous_cattle',
        retryable: false,
        freshKeyOnRetry: false,
        suggestNewConversation: false,
      };
    }
    // Core shares this code with other conflicts; only the known capacity error starts over.
    const conversationFull = code === 'CONFLICT' && serverMessage === 'Agent conversation is full';
    return {
      kind: conversationFull ? 'conversation_full' : 'conflict',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: conversationFull,
    };
  }
  if (code === 'AI_PROVIDER_RATE_LIMITED') {
    return {
      kind: 'rate_limited',
      retryable: true,
      freshKeyOnRetry: freshKeyOnReplay,
      suggestNewConversation: false,
    };
  }
  if (code === 'TOO_MANY_REQUESTS' || status === 429) {
    return {
      kind: 'rate_limited',
      retryable: true,
      freshKeyOnRetry: false,
      suggestNewConversation: false,
    };
  }
  if (code === 'AI_PROVIDER_CIRCUIT_OPEN' || code === 'SERVICE_UNAVAILABLE' || status === 503) {
    return {
      kind: 'provider_unavailable',
      retryable: true,
      freshKeyOnRetry: freshKeyOnReplay,
      suggestNewConversation: false,
    };
  }
  if (status >= 500) {
    return {
      kind: 'server_error',
      retryable: true,
      freshKeyOnRetry: freshKeyOnReplay,
      suggestNewConversation: false,
    };
  }
  return {
    kind: 'invalid_input',
    retryable: false,
    freshKeyOnRetry: false,
    suggestNewConversation: false,
  };
};

/**
 * Formats the remaining time until a 5-hour AI quota window resets for field workers.
 * Returns null when inactive or already expired; never shows owner billing/checkout prompts.
 */
export function formatAiWindowReset(
  resetsAt: string | null | undefined,
  nowMs: number,
): string | null {
  const totalMinutes = minutesUntilReset(resetsAt, nowMs);
  if (totalMinutes === null) return null;
  const hours = Math.floor(totalMinutes / 60);
  const minutes = totalMinutes % 60;
  return hours > 0 ? `${hours}g ${minutes}p` : `${minutes} phút`;
}
