/**
 * Pure submission routing, failure classification, cattle-code extraction, and suggestion rules
 * for the farm assistant. Kept free of UI/i18n macro imports so Node's test runner verifies every rule directly.
 */

type AgentSendMode = 'ask' | 'act';

const WORK_ASSIGNMENT_REQUEST =
  /^(?:(?:hãy|nhờ bạn|giúp tôi|vui lòng|làm ơn|please)\s+)?(?:giao\s+(?:(?:việc|cho|anh|chị|cô|chú|bác|bạn)(?=[\s:]|$)|@)|assign(?=[\s:]|$))/iu;
const ASSIGNMENT_QUESTION =
  /[?？]|(?<![\p{L}\p{N}_])(?:(?:việc|cho)\s+(?:gì|nào|ai)|(?:lúc|khi)\s+nào|bao\s+nhiêu|mấy|what|which|who|whether)(?![\p{L}\p{N}_])|(?:^|\s)(?:chưa|không)[.!]*$/iu;
const TIMED_MENTION_START = /[,;]\s*bắt\s+đầu\s*:?\s*(?=\d)/iu;
const TIMED_MENTION_END =
  /[,;]\s*(?:hạn(?:\s+hoàn\s+thành)?|bận\s+đến|kết\s+thúc(?:\s+dự\s+kiến)?)\s*:?\s*(?=\d)/iu;
const MENTION_LOOKUP_OR_NEGATION =
  /(?<![\p{L}\p{N}_])(?:xem|tra\s+cứu|cho\s+biết|kiểm\s+tra\s+lịch|hỏi|đừng|không)(?![\p{L}\p{N}_])/iu;
const WORK_FINISH_CORRECTION =
  /^(?:(?:à|không|no|actually),\s*)?(?:(?:đổi|sửa)\s+(?:giờ\s+)?kết\s+thúc(?:\s+dự\s+kiến)?\s+(?:sang|thành)|change\s+(?:the\s+)?(?:planned\s+)?(?:end|finish)(?:\s+time)?\s+to)\s+(?:[01]?\d|2[0-3])[:h][0-5]\d\s*[.!]?$/iu;

/** Conservative web shortcut: only redirect an obvious assignment to draft, not a lookup. */
export const resolveAgentSendMode = (
  content: string,
  asked: AgentSendMode,
  awaitingDraftFinish = false,
): AgentSendMode => {
  if (asked === 'act') return asked;
  const text = content.trim().normalize('NFC');
  if (ASSIGNMENT_QUESTION.test(text)) return 'ask';
  if (awaitingDraftFinish && WORK_FINISH_CORRECTION.test(text)) return 'act';
  if (WORK_ASSIGNMENT_REQUEST.test(text)) return 'act';

  // “Nhờ @tên …” can also be a lookup. Only auto-route this form when it has
  // a scheduled start and a deadline/finish; the server still validates their values.
  if (!/^nhờ\s+@[\p{L}\p{N}]/iu.test(text)) return 'ask';
  const start = TIMED_MENTION_START.exec(text);
  return start &&
    TIMED_MENTION_END.test(text.slice(start.index + start[0].length)) &&
    !MENTION_LOOKUP_OR_NEGATION.test(text.slice(0, start.index))
    ? 'act'
    : 'ask';
};

const HERD_COUNTS = ['activeCattleCount', 'soldCattleCount', 'exitedCattleCount', 'totalCattleCount'] as const;

export const herdReadFacts = (data: Record<string, unknown>) => ({
  counts: HERD_COUNTS.flatMap((key) => {
    const value = data[key];
    return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0 ? [{ key, value }] : [];
  }),
  truncated: data.byBarnTruncated === true || data.byProductionBatchTruncated === true,
});

export type AgentFailureKind =
  | 'not_found_resource'
  | 'not_found_empty_herd'
  | 'not_found_conversation'
  | 'forbidden'
  | 'unauthorized'
  | 'invalid_input'
  | 'request_too_large'
  | 'ambiguous_cattle'
  | 'conflict'
  | 'feature_not_included'
  | 'usage_limit_exceeded'
  | 'request_in_progress'
  | 'request_expired'
  | 'rate_limited'
  | 'provider_unavailable'
  | 'server_error'
  | 'network';

export interface AgentFailure {
  kind: AgentFailureKind;
  /** True only when repeating the exact same request can reasonably succeed. */
  retryable: boolean;
  /**
   * Server-recorded terminal errors (503, AI_PROVIDER_RATE_LIMITED, AI_PROVIDER_CIRCUIT_OPEN,
   * AI_REQUEST_EXPIRED, 500) lock the old Idempotency-Key in farm_ai_operations, so retrying must mint a new key.
   * Network drops, AI_REQUEST_IN_PROGRESS, and Redis TOO_MANY_REQUESTS keep the same key to prevent double-charging.
   */
  freshKeyOnRetry: boolean;
  /** Offer opening a brand-new conversation (dead/deleted conversation or full conversation conflict). */
  suggestNewConversation: boolean;
  /** Explicit ear-tag code(s) blocked before hitting POST /messages or /action-drafts. */
  missingCodes?: string[];
  /** Sample of real active ear-tag codes in the current farm to guide edits. */
  knownCodes?: string[];
}

interface ApiErrorLike {
  status: number;
  code?: string;
  serverMessage?: string;
}

const isApiErrorLike = (error: unknown): error is ApiErrorLike =>
  typeof error === 'object' &&
  error !== null &&
  typeof (error as { status?: unknown }).status === 'number';

export const classifyAgentFailure = (
  error: unknown,
  context?: { activeCattleCount?: number | null },
): AgentFailure => {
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
      kind: context?.activeCattleCount === 0 ? 'not_found_empty_herd' : 'not_found_resource',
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
      kind: 'invalid_input',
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
    return {
      kind: 'conflict',
      retryable: false,
      freshKeyOnRetry: false,
      suggestNewConversation: true,
    };
  }
  if (code === 'AI_PROVIDER_RATE_LIMITED') {
    return {
      kind: 'rate_limited',
      retryable: true,
      freshKeyOnRetry: true,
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
  if (
    code === 'AI_PROVIDER_CIRCUIT_OPEN' ||
    code === 'SERVICE_UNAVAILABLE' ||
    status === 503
  ) {
    return {
      kind: 'provider_unavailable',
      retryable: true,
      freshKeyOnRetry: true,
      suggestNewConversation: false,
    };
  }
  if (status >= 500) {
    return {
      kind: 'server_error',
      retryable: true,
      freshKeyOnRetry: true,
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

const UUID_PATTERN =
  /\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi;
const HYPHENATED_TAG_PATTERN =
  /(?<![A-Za-z0-9_-])([A-Za-z]{2,6}-\d{2,8})(?![A-Za-z0-9_-])/g;
const PREFIXED_TAG_PATTERN =
  /(?:mã\s+bò|con\s+bò|bò|cattle|cow)\s+#?([A-Za-z][A-Za-z0-9_-]*\d[A-Za-z0-9_-]*|\d+[A-Za-z][A-Za-z0-9_-]*)(?![A-Za-z0-9_-])/giu;

/**
 * Extracts explicit ear-tag codes from user prompts (e.g. "SC-26001", "bò B001", "mã bò VN012")
 * while ignoring UUIDs, ISO/VN dates, clock times, weights, and breed names.
 */
export const extractExplicitCattleCodes = (text: string): string[] => {
  const sanitized = text.normalize('NFC').replace(UUID_PATTERN, ' ');
  const found: string[] = [];
  const seen = new Set<string>();
  const add = (raw: string) => {
    const code = raw.trim();
    const key = code.toLowerCase();
    if (!code || code.length > 64 || seen.has(key)) return;
    seen.add(key);
    found.push(code);
  };

  for (const match of sanitized.matchAll(HYPHENATED_TAG_PATTERN)) {
    if (match[1]) add(match[1]);
  }
  for (const match of sanitized.matchAll(PREFIXED_TAG_PATTERN)) {
    if (match[1]) add(match[1]);
  }
  return found;
};

export type CattleCodeMatch = 'found' | 'missing' | 'ambiguous';

/**
 * Mirrors CattleCodeLookupRepository.exactReadCandidates: exact case-sensitive match wins,
 * else case-insensitive trimmed match must be unique (2+ matches is ambiguous).
 */
export const matchCattleCodeInList = (
  requested: string,
  candidates: readonly string[],
): CattleCodeMatch => {
  const trimmed = requested.trim();
  if (!trimmed) return 'missing';
  const exact = candidates.filter((c) => c === trimmed);
  if (exact.length === 1) return 'found';
  if (exact.length > 1) return 'ambiguous';
  const lower = trimmed.toLowerCase();
  const ci = candidates.filter((c) => c.trim().toLowerCase() === lower);
  if (ci.length === 1) return 'found';
  if (ci.length > 1) return 'ambiguous';
  return 'missing';
};

export interface SuggestionPerson {
  id: string;
  name: string;
}

export type SuggestionSpec =
  | { kind: 'ask_cow'; mode: 'ask'; cow: string }
  | { kind: 'ask_herd_count'; mode: 'ask' }
  | { kind: 'ask_barn'; mode: 'ask'; barn: string }
  | { kind: 'ask_barns_overview'; mode: 'ask' }
  | { kind: 'ask_health_month'; mode: 'ask' }
  | { kind: 'ask_today_work'; mode: 'ask' }
  | { kind: 'ask_stock'; mode: 'ask' }
  | { kind: 'ask_vaccination'; mode: 'ask' }
  | { kind: 'plan_clean'; mode: 'act'; cow: string }
  | { kind: 'plan_assign'; mode: 'act'; person: SuggestionPerson }
  | { kind: 'plan_feed'; mode: 'act'; barn: string; feed: string }
  | { kind: 'act_weigh'; mode: 'act'; cow: string }
  | { kind: 'act_care'; mode: 'act'; cow: string };

/**
 * Produces suggestion card specs grounded strictly in entities that actually exist in the current farm.
 * Never fabricates fake cattle codes (like SC-26001) or placeholder barn names on an empty farm.
 */
export const buildSuggestionSpecs = ({
  cattleCode,
  barnName,
  person,
  owner,
  feedName = null,
}: {
  cattleCode: string | null;
  barnName: string | null;
  person: SuggestionPerson | null;
  owner: boolean;
  /** A kg-based feed type the farm really has; the feeding suggestion needs it together with a barn. */
  feedName?: string | null;
}): SuggestionSpec[] => {
  const ask: SuggestionSpec[] = [
    cattleCode
      ? { kind: 'ask_cow', mode: 'ask', cow: cattleCode }
      : { kind: 'ask_herd_count', mode: 'ask' },
    barnName
      ? { kind: 'ask_barn', mode: 'ask', barn: barnName }
      : { kind: 'ask_barns_overview', mode: 'ask' },
    { kind: 'ask_health_month', mode: 'ask' },
  ];

  const followUp: SuggestionSpec[] = [];
  if (owner) {
    if (cattleCode) followUp.push({ kind: 'plan_clean', mode: 'act', cow: cattleCode });
    if (person) followUp.push({ kind: 'plan_assign', mode: 'act', person });
    if (cattleCode) followUp.push({ kind: 'act_weigh', mode: 'act', cow: cattleCode });
    if (barnName && feedName) {
      followUp.push({ kind: 'plan_feed', mode: 'act', barn: barnName, feed: feedName });
    }
    if (followUp.length === 0) {
      followUp.push({ kind: 'ask_today_work', mode: 'ask' }, { kind: 'ask_stock', mode: 'ask' });
    }
  } else if (cattleCode) {
    followUp.push(
      { kind: 'act_weigh', mode: 'act', cow: cattleCode },
      { kind: 'act_care', mode: 'act', cow: cattleCode },
    );
  } else {
    followUp.push(
      { kind: 'ask_today_work', mode: 'ask' },
      { kind: 'ask_vaccination', mode: 'ask' },
    );
  }

  return [...ask, ...followUp];
};
