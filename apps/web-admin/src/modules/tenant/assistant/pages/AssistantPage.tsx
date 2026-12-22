import { useLingui, Trans } from '@lingui/react/macro';
import { t as tr } from '@lingui/core/macro';
import React, { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import {
  CalendarClock,
  ClipboardList,
  HeartPulse,
  Layers,
  Loader2,
  Package,
  PanelLeft,
  RotateCcw,
  Scale,
  Search,
  SquarePen,
  Syringe,
  Tag,
  TriangleAlert,
  Warehouse,
  type LucideIcon,
} from 'lucide-react';
import { useSearchParams } from 'react-router-dom';
import { newAiKey, type AgentMessage, type Proposal } from '@/api/tenant/agent';
import { searchCattleByCode } from '@/api/tenant/herd';
import { useAuth } from '@/hooks/useAuth';
import { useFarmSession } from '@/hooks/useFarmSession';
import {
  useConversation,
  useConversations,
  useCreateConversation,
  useProposals,
  useSendToAgent,
  type SendMode,
} from '@/hooks/queries/tenant/useAgent';
import { useBarnHerd, useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useInventory } from '@/hooks/queries/tenant/useInventory';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import {
  dayGroups,
  dayGroup,
  missingOf,
  withAnswer,
  proposalState,
  type Names,
} from '../agentLabels';
import { useNow } from '../useNow';
import { shortAnswerFieldOf } from '../quickAnswers';
import {
  buildSuggestionSpecs,
  workEditText,
  offerDraftChoice,
  visibleHistory,
  type WorkEdit,
  bindMentions,
  classifyAgentFailure,
  extractExplicitCattleCodes,
  matchCattleCodeInList,
  isCancelledDraft,
  isDraftClarification,
  prepareAgentTurn,
  type AgentFailure,
  type AvailableSlot,
  type DraftFollowup,
  type SuggestionSpec,
} from '../assistantFeedback';
import { QuotaNotice } from '../components/QuotaNotice';
import { useAssistantQuota } from '../useAssistantQuota';
import { useAgentTiming } from '../agentTiming';
import { adviceUnavailable } from '../agentResult';
import { AssistantPanel, type PanelTab } from '../components/AssistantPanel';
import { glassBackdropClass, glassCardClass } from '@/components/ui/classes';
import { Composer, type Person, type Suggestion } from '../components/Composer';
import { AssistantMessage, AssistantTurn, Mascot, UserBubble } from '../components/MessageItem';

interface Pending {
  previousId?: string;
  original: string;
  mentions: Person[];
  farmId: string;
  conversationId: string;
  content: string;
  mode: SendMode;
  /** Kept for idempotent retries; replaced with a fresh key when retrying terminal server errors. */
  key: string;
  failure: AgentFailure | null;
}

type ComposerDraft = { text: string; mode: SendMode; mentions: Person[] };
const EMPTY_COMPOSER_DRAFT: ComposerDraft = { text: '', mode: 'ask', mentions: [] };

const failureCopy = (failure: AgentFailure): { label: string; text: string } => {
  const missingList = failure.missingCodes?.join(', ');
  const sampleList = failure.knownCodes?.length ? failure.knownCodes.join(', ') : null;
  switch (failure.kind) {
    case 'not_found_empty_herd':
      return {
        label: tr`Chưa có hồ sơ bò`,
        text: missingList
          ? tr`Trang trại hiện chưa có bò đang nuôi và không tìm thấy mã bò ${missingList}. Hãy thêm hồ sơ bò hoặc hỏi về tổng quan trang trại.`
          : tr`Trang trại hiện chưa có bò đang nuôi và không tìm thấy dữ liệu khớp yêu cầu. Hãy thêm hồ sơ bò hoặc sửa câu hỏi.`,
      };
    case 'not_found_resource':
      return {
        label: tr`Không tìm thấy dữ liệu`,
        text: missingList
          ? sampleList
            ? tr`Không tìm thấy mã bò ${missingList} trong trang trại hiện tại (đang nuôi: ${sampleList}). Kiểm tra lại mã bò rồi sửa câu hỏi.`
            : tr`Không tìm thấy mã bò ${missingList} trong trang trại hiện tại. Kiểm tra lại mã bò rồi sửa câu hỏi.`
          : tr`Không tìm thấy mã bò hoặc dữ liệu bạn hỏi trong trang trại hiện tại. Kiểm tra lại mã bò rồi sửa câu hỏi.`,
      };
    case 'not_found_conversation':
      return {
        label: tr`Không tìm thấy hội thoại`,
        text: tr`Hội thoại này không còn tồn tại ở trang trại hiện tại. Mở hội thoại mới để tiếp tục.`,
      };
    case 'ambiguous_cattle':
      return {
        label: tr`Mã bò bị trùng`,
        text: missingList
          ? tr`Mã bò ${missingList} khớp nhiều bản ghi khác nhau. Nhập chính xác hoa thường mã bò rồi sửa câu hỏi.`
          : tr`Mã bò khớp nhiều bản ghi khác nhau. Nhập chính xác hoa thường mã bò rồi sửa câu hỏi.`,
      };
    case 'forbidden':
      return {
        label: tr`Không có quyền`,
        text: tr`Bạn không có quyền xem dữ liệu hoặc thực hiện yêu cầu này ở trang trại hiện tại.`,
      };
    case 'unauthorized':
      return {
        label: tr`Hết phiên đăng nhập`,
        text: tr`Phiên đăng nhập đã hết hạn. Đăng nhập lại để tiếp tục.`,
      };
    case 'feature_not_included':
      return {
        label: tr`Chưa mở tính năng`,
        text: tr`Gói hiện tại của tài khoản chưa có Trợ lý AI.`,
      };
    case 'usage_limit_exceeded':
      return { label: tr`Hạn mức đang dùng`, text: tr`Đã hết` };
    case 'request_too_large':
      return {
        label: tr`Câu hỏi quá dài`,
        text: tr`Nội dung quá dài (tối đa 2.000 ký tự). Rút gọn lại rồi gửi lại.`,
      };
    case 'invalid_input':
      return {
        label: tr`Câu hỏi chưa hợp lệ`,
        text: tr`Hãy kiểm tra lại nội dung rồi sửa câu trước khi gửi lại.`,
      };
    case 'sensitive_input':
      return {
        label: tr`Có thông tin nhạy cảm`,
        text: tr`Hãy bỏ thông tin đăng nhập hoặc thanh toán khỏi câu trước khi gửi lại.`,
      };
    case 'time_conflict':
    case 'time_unverified':
      return {
        label: tr`Yêu cầu bị xung đột`,
        text:
          failure.kind === 'time_conflict'
            ? tr`Người này đã có việc trùng giờ. Chọn người hoặc giờ khác.`
            : tr`Lịch của người này chưa rõ giờ. Chọn người khác.`,
      };
    case 'conflict':
      return {
        label: tr`Yêu cầu bị xung đột`,
        text: tr`Hãy xem lại hội thoại và kiểm tra yêu cầu trước khi gửi lại.`,
      };
    case 'conversation_full':
      return {
        label: tr`Hội thoại đã đầy`,
        text: tr`Hội thoại này đã đạt giới hạn. Mở hội thoại mới để tiếp tục.`,
      };
    case 'request_in_progress':
      return {
        label: tr`Đang xử lý câu trước`,
        text: tr`Trợ lý còn đang trả lời câu trước. Đợi vài giây rồi thử lại.`,
      };
    case 'request_expired':
      return {
        label: tr`Yêu cầu đã hết hạn`,
        text: tr`Yêu cầu trước đã hết thời gian chờ. Bấm Thử lại để gửi lượt mới.`,
      };
    case 'rate_limited':
      return {
        label: tr`Gửi hơi nhanh`,
        text: tr`Hỏi hơi nhanh, đợi một chút rồi thử lại.`,
      };
    case 'provider_unavailable':
      return {
        label: tr`Trợ lý tạm gián đoạn`,
        text: tr`Trợ lý tạm thời không phản hồi. Thử lại sau ít phút.`,
      };
    case 'server_error':
      return {
        label: tr`Máy chủ gặp lỗi`,
        text: tr`Máy chủ đang gặp sự cố khi xử lý yêu cầu. Thử lại sau ít phút.`,
      };
    case 'network':
      return {
        label: tr`Mất kết nối`,
        text: tr`Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.`,
      };
  }
};

const greeting = () => {
  const h = new Date().getHours();
  return h < 11
    ? tr`Chào buổi sáng`
    : h < 14
      ? tr`Chào buổi trưa`
      : h < 18
        ? tr`Chào buổi chiều`
        : tr`Chào buổi tối`;
};

const pad = (n: number) => String(n).padStart(2, '0');
/** A day from today as "02/11/2026" (dates the assistant reads in Vietnamese order) and "2026-11-02". */
const dayFrom = (offset: number) => {
  const d = new Date();
  d.setDate(d.getDate() + offset);
  return {
    vi: `${pad(d.getDate())}/${pad(d.getMonth() + 1)}/${d.getFullYear()}`,
    iso: `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`,
  };
};

const UUID = /(thành viên )?\b([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\b/gi;

/**
 * The text a request is sent as. Every farm member named in it — picked after "@", typed or pasted, with or without
 * the "@" — becomes the member id the assistant needs to assign work ("thành viên <id>"), and "hôm nay", "ngày mai",
 * "ngày kia" become the dates the assistant reads (it never guesses a relative day).
 */
const toServer = (text: string, people: Person[], mentions: Person[]) =>
  bindMentions(text, people, mentions)
    ?.replace(/hôm nay/giu, dayFrom(0).iso)
    .replace(/ngày mai/giu, dayFrom(1).iso)
    .replace(/ngày (kia|mốt)/giu, dayFrom(2).iso);

/** And back: a stored question shows the person's name, never their id. */
const forReader = (text: string, people: Map<string, string>) =>
  text.replace(UUID, (all, _lead, id: string) => {
    const name = people.get(id.toLowerCase());
    return name ? `@${name}` : all;
  });

/** Each assistant turn with the proposal stored with it: the turn saved closest in time (within 3 s). */
const pairProposals = (
  messages: AgentMessage[],
  proposals: Proposal[],
  times: Map<string, string>,
) => {
  const byMessage = new Map<string, Proposal>();
  const turns = messages.filter((m) => m.role === 'ASSISTANT' && !m.kind && !isCancelledDraft(m));
  for (const p of proposals) {
    const t = new Date(times.get(p.proposalId) ?? 0).getTime();
    let best: AgentMessage | null = null;
    let gap = 3000;
    for (const m of turns) {
      const d = Math.abs(new Date(m.createdAt).getTime() - t);
      if (d < gap && !byMessage.has(m.id)) {
        best = m;
        gap = d;
      }
    }
    if (best) byMessage.set(best.id, p);
  }
  return byMessage;
};

/**
 * "Trợ lý AI" (design Assistant / AssistantLookup): conversations by day on the left, the chat in the middle —
 * questions answered from the farm's records, "Nhờ làm" requests turned into proposals to confirm — and on the
 * right what the assistant did, its rules and this month's use.
 */
const SlotTask = ({ onPick }: { onPick: (title: string) => void }) => {
  const { t } = useLingui();
  const [open, setOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null);
  const action =
    'min-h-11 self-start text-left text-sm font-semibold text-brand-ink focus-visible:outline-2 focus-visible:outline-focus';
  return (
    <>
      <button
        ref={trigger}
        type="button"
        className={action}
        aria-expanded={open}
        onClick={() => setOpen(!open)}
      >
        <Trans>Soạn việc cho người này</Trans>
      </button>
      {open && (
        <form
          className="flex flex-wrap gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            const title = String(new FormData(event.currentTarget).get('title') ?? '').trim();
            if (title) onPick(title);
          }}
        >
          <input
            autoFocus
            required
            name="title"
            aria-label={t`Tên việc`}
            placeholder={t`Tên việc`}
            className="min-h-11 min-w-0 flex-1 rounded-lg border border-line bg-surface px-3 text-ink focus-visible:outline-2 focus-visible:outline-focus"
            onKeyDown={(event) => {
              if (event.key === 'Escape') {
                setOpen(false);
                trigger.current?.focus();
              }
            }}
          />
          <button type="submit" className={action}>
            <Trans>Điền vào ô soạn</Trans>
          </button>
        </form>
      )}
    </>
  );
};

const AssistantPage: React.FC = () => {
  const { t: tr, i18n } = useLingui();
  const { user } = useAuth();
  const { currentFarm, currentFarmId, role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const [params, setParams] = useSearchParams();
  const current = params.get('c');
  const [listOpen, setListOpen] = useState(true);
  const [query, setQuery] = useState('');
  const draftKey = JSON.stringify([user?.id, currentFarmId, current]);
  const activeDraftKey = useRef(draftKey);
  useLayoutEffect(() => {
    activeDraftKey.current = draftKey;
  }, [draftKey]);
  // ponytail: drafts stay in this page's memory; no storage or server sync.
  const [drafts, setDrafts] = useState<Record<string, ComposerDraft>>({});
  const { text, mode, mentions } = drafts[draftKey] ?? EMPTY_COMPOSER_DRAFT;
  const updateDraft = (change: (draft: ComposerDraft) => ComposerDraft) =>
    setDrafts((all) => {
      const before = all[draftKey] ?? EMPTY_COMPOSER_DRAFT;
      const after = change(before);
      return before === after ? all : { ...all, [draftKey]: after };
    });
  const [focusKey, setFocusKey] = useState(0);
  const [pending, setPending] = useState<Pending | null>(null);
  const [validating, setValidating] = useState(false);
  const [choice, setChoice] = useState<string | null>(null);
  const [slowKey, setSlowKey] = useState<string | null>(null);
  const [ambiguousDraft, setAmbiguousDraft] = useState<string | null>(null);
  const [panelTab, setPanelTab] = useState<PanelTab>('activity');
  const [unverified, setUnverified] = useState<ReadonlySet<string>>(() => new Set());
  const mention = (p: Person) =>
    updateDraft((draft) => ({
      ...draft,
      mentions: [...draft.mentions.filter((x) => x.name !== p.name), p],
    }));

  const quota = useAssistantQuota();
  const conversations = useConversations();
  const conversation = useConversation(current);
  // An existing conversation needs its last message ID before we can distinguish retries.
  const waitingForHistory = !!current && conversation.isPending;
  const proposals = useProposals();
  const checkProposal = async (id: string) => {
    const result = await proposals.refetch();
    if (!result.isSuccess || !result.data.items.some((p) => p.proposal.proposalId === id)) return;
    setUnverified((ids) => {
      const next = new Set(ids);
      next.delete(id);
      return next;
    });
  };
  const create = useCreateConversation();
  const send = useSendToAgent();

  const herd = useBarnHerd();
  const overview = useBarnOverview();
  const workers = useWorkers();
  const stock = useInventory(owner);
  const members = useMemo(
    () =>
      (workers.data?.items ?? []).map((w) => {
        const privateLabels = [w.username, w.email, w.phone].map((s) => s?.trim().toLowerCase());
        const safeLabel = (s?: string | null) => {
          const value = s?.trim();
          return value && !privateLabels.includes(value.toLowerCase()) ? value : undefined;
        };
        const name = safeLabel(w.farmDisplayName) || safeLabel(w.displayName);
        const code = safeLabel(w.employeeCode);
        return {
          id: w.id,
          name: name || `${tr`Thành viên trại`} · ${code || w.id.slice(-8)}`,
          code: name ? code : undefined,
          active: w.status === 'ACTIVE' && !w.invitationPending,
        };
      }),
    [workers.data, tr],
  );
  const names = useMemo<Names>(
    () => ({
      cattle: new Map((herd.data?.cattle ?? []).map((c) => [c.id, c.code] as const)),
      lots: new Map(
        (herd.data?.lots ?? []).flatMap((l) => (l.id ? [[l.id, l.name ?? tr`Lô`] as const] : [])),
      ),
      barns: new Map((overview.data?.barns ?? []).map((b) => [b.id, b.name] as const)),
      people: new Map(members.map((w) => [w.id, w.name])),
      feeds: new Map(
        (stock.data ?? []).filter((i) => i.kind === 'FEED').map((i) => [i.itemId, i.name] as const),
      ),
      feedUnits: new Map(
        (stock.data ?? []).filter((i) => i.kind === 'FEED').map((i) => [i.itemId, i.unit] as const),
      ),
    }),
    [herd.data, overview.data, members, stock.data, tr],
  );

  const people = useMemo<Person[]>(() => members.filter((w) => w.active), [members]);
  const list = useMemo(() => conversations.data?.items ?? [], [conversations.data]);
  const allProposals = useMemo(() => proposals.data?.items ?? [], [proposals.data]);
  const waiting = useMemo(
    () =>
      new Set(
        allProposals
          .filter(
            (p) =>
              p.proposal.confirmationStatus === 'PENDING' &&
              p.proposal.executionStatus === 'NOT_EXECUTED' &&
              new Date(p.proposal.expiresAt).getTime() > new Date(p.createdAt).getTime(),
          )
          .map((p) => p.proposal.conversationId),
      ),
    [allProposals],
  );
  const shownList = useMemo(() => {
    const q = query.trim().toLowerCase();
    return q ? list.filter((c) => (c.title ?? '').toLowerCase().includes(q)) : list;
  }, [list, query]);

  const messages = useMemo(() => conversation.data?.messages ?? [], [conversation.data]);
  const paired = useMemo(() => {
    const mine = allProposals.filter((p) => p.proposal.conversationId === current);
    return pairProposals(
      messages,
      mine.map((p) => p.proposal),
      new Map(mine.map((p) => [p.proposal.proposalId, p.createdAt] as const)),
    );
  }, [messages, allProposals, current]);
  const title = (() => {
    const t = list.find((c) => c.id === current)?.title;
    return t ? forReader(t, names.people) : current ? tr`Hội thoại` : tr`Hội thoại mới`;
  })();
  const pendingInFarm = pending && pending.farmId === (currentFarmId ?? '') ? pending : null;
  const pendingHere =
    pendingInFarm && pendingInFarm.conversationId === (current ?? '') ? pendingInFarm : null;
  const waitingKey = pendingHere && !pendingHere.failure ? pendingHere.key : null;
  useEffect(() => {
    if (!waitingKey) return;
    const timer = window.setTimeout(() => setSlowKey(waitingKey), 8000);
    return () => window.clearTimeout(timer);
  }, [waitingKey]);

  // Keeps the newest turn in view.
  const end = useRef<HTMLDivElement>(null);
  useEffect(() => {
    end.current?.scrollIntoView({ block: 'end' });
  }, [messages.length, pendingHere?.content, pendingHere?.failure, current]);

  const open = (id: string | null) => {
    setChoice(null);
    setParams(id ? { c: id } : {});
    setFocusKey((k) => k + 1);
  };

  const activeCattleCount = herd.isSuccess ? herd.data.cattle.length : null;

  const validateCattleCodes = async (body: string, how: SendMode): Promise<AgentFailure | null> => {
    const mentioned = extractExplicitCattleCodes(body);
    if (mentioned.length === 0 || !currentFarmId) return null;
    const activeCodes = (herd.data?.cattle ?? []).map((c) => c.code);
    const knownCodes = activeCodes.slice(0, 4);
    const missing: string[] = [];
    const ambiguous: string[] = [];
    for (const code of mentioned) {
      if (herd.isSuccess) {
        const cached = matchCattleCodeInList(code, activeCodes);
        if (cached === 'found') continue;
        if (cached === 'ambiguous') {
          ambiguous.push(code);
          continue;
        }
      }
      try {
        const { items, truncated } = await searchCattleByCode(
          currentFarmId,
          code,
          how === 'act' ? 'ACTIVE' : undefined,
        );
        const result = matchCattleCodeInList(
          code,
          items.map((r) => r.code),
        );
        if (result === 'ambiguous') ambiguous.push(code);
        else if (result === 'missing' && !truncated) missing.push(code);
      } catch {
        // Probe failed (offline/auth): let normal send handle and classify the error cleanly.
        return null;
      }
    }
    if (ambiguous.length > 0) {
      return {
        kind: 'ambiguous_cattle',
        retryable: false,
        freshKeyOnRetry: false,
        suggestNewConversation: false,
        missingCodes: ambiguous,
      };
    }
    if (missing.length > 0) {
      return {
        kind: activeCattleCount === 0 ? 'not_found_empty_herd' : 'not_found_resource',
        retryable: false,
        freshKeyOnRetry: false,
        suggestNewConversation: false,
        missingCodes: missing,
        knownCodes,
      };
    }
    return null;
  };

  const run = async (p: Pending) => {
    setPending({ ...p, failure: null });
    try {
      await send.mutateAsync(p);
      setPending(null);
    } catch (e) {
      setPending({ ...p, failure: classifyAgentFailure(e, { activeCattleCount }) });
    }
  };

  const retry = (p: Pending) => {
    if (!p.failure?.retryable || busy) return;
    const nextKey = p.failure.freshKeyOnRetry ? newAiKey() : p.key;
    const replay = { ...p, key: nextKey, failure: null };
    if (p.conversationId) {
      // A retry must address the same conversation even if a subsequent history refresh failed.
      setSlowKey(null);
      timing.start(p.mode, nextKey);
      void run(replay);
    } else {
      void dispatch(replay);
    }
  };

  const editFailed = (p: Pending) => {
    // The failed request's route is for Retry; an edit keeps the user's current composer mode.
    updateDraft((draft) => ({ ...draft, text: p.original, mentions: p.mentions }));
    setPending(null);
    setFocusKey((k) => k + 1);
  };

  const deferQuestion = (p: Pending) => {
    if (text.trim()) setPending(null);
    else editFailed(p);
  };

  const submit = async (
    content: string,
    asked: SendMode,
    followup?: DraftFollowup,
    selected = mentions,
    readOnly = false,
  ) => {
    // Route this turn only. Do not persist an inferred route as the user's selected mode.
    const replyingWithPerson =
      followup?.shortAnswerField === 'assignee' &&
      people.some((p) => [p.name, '@' + p.name].includes(content.trim()));
    const { mode: how, content: prepared } = readOnly
      ? { mode: 'ask' as const, content }
      : prepareAgentTurn(content, replyingWithPerson ? 'act' : asked, followup, i18n.locale);
    const body =
      how === 'act'
        ? toServer(prepared.trim(), people, selected)
        : selected.reduce((t, p) => t.split(`@${p.name}`).join(p.name), prepared.trim());
    setAmbiguousDraft(body == null ? draftKey : null);
    if (!body || waitingForHistory || send.isPending || create.isPending || validating) return;

    setChoice(null);
    await dispatch({
      previousId: messages.at(-1)?.id,
      original: content,
      mentions: selected,
      farmId: currentFarmId ?? '',
      conversationId: current ?? '',
      content: body,
      mode: how,
      key: newAiKey(),
      failure: null,
    });
  };

  const dispatch = async (turn: Pending) => {
    const leftConversation = () => {
      if (activeDraftKey.current === draftKey) return false;
      // Browser history can switch conversations without going through open().
      setPending((pending) => (pending === turn ? null : pending));
      return true;
    };
    setSlowKey(null);
    setPending(turn);
    timing.start(turn.mode, turn.key);
    setValidating(true);
    try {
      const failure = await validateCattleCodes(turn.content, turn.mode);
      if (leftConversation()) return;
      const clearSubmittedText = () =>
        updateDraft((draft) =>
          draft.text === turn.original ? { ...draft, text: '', mentions: [] } : draft,
        );
      if (failure) {
        clearSubmittedText();
        setPending({ ...turn, failure });
        return;
      }
      let id = turn.conversationId;
      if (!id || conversation.isError) {
        try {
          id = (await create.mutateAsync()).id;
        } catch (e) {
          if (leftConversation()) return;
          clearSubmittedText();
          setPending({ ...turn, failure: classifyAgentFailure(e, { activeCattleCount }) });
          return;
        }
        if (leftConversation()) return;
        const createdDraftKey = JSON.stringify([user?.id, currentFarmId, id]);
        setDrafts((all) => ({
          ...all,
          [createdDraftKey]: { ...EMPTY_COMPOSER_DRAFT, mode: all[draftKey]?.mode ?? mode },
        }));
        setParams({ c: id });
      }
      clearSubmittedText();
      setValidating(false);
      await run({ ...turn, conversationId: id });
    } finally {
      setValidating(false);
    }
  };

  // For draft clarifications (last.kind is null), the server already keeps multi-turn draft context open,
  // so sending the concise answer directly avoids stacking repeated dates/times across turns.
  const lastUser = [...messages].reverse().find((m) => m.role === 'USER');
  const last = messages.at(-1);
  const cancelled = last != null && isCancelledDraft(last);
  const hasDraftClarification =
    !!last && !pendingHere && !paired.has(last.id) && isDraftClarification(last);
  const shortAnswerField = last && hasDraftClarification ? shortAnswerFieldOf(last.content) : null;
  const awaitingDraftFinish =
    !!lastUser &&
    last?.role === 'ASSISTANT' &&
    !last.kind &&
    !cancelled &&
    !paired.has(last.id) &&
    !pendingHere &&
    missingOf(last.content) === 'busyUntil';
  const latest = last?.role === 'ASSISTANT' && !pendingHere ? paired.get(last.id) : undefined;
  const now = useNow(latest?.confirmationStatus === 'PENDING');
  const hasRevisableProposal =
    latest?.toolName === 'work_task.create' &&
    !unverified.has(latest.proposalId) &&
    proposalState(latest, now) === 'pending';
  const editField = (field: WorkEdit, value: string, person?: Person) => {
    if (text.trim() || !hasRevisableProposal) return;
    // Submitting replaces the editor and its trigger; keep keyboard focus in the conversation.
    setFocusKey((k) => k + 1);
    void submit(workEditText(field, value, i18n.locale), 'act', undefined, person ? [person] : []);
  };
  const answer =
    last && last.role === 'ASSISTANT' && !cancelled && lastUser && !pendingHere
      ? (addition: string) =>
          submit(
            last.kind ? withAnswer(lastUser.content, addition) : addition,
            last.kind ? 'ask' : 'act',
          )
      : undefined;

  const cattleCode = herd.data?.cattle[0]?.code ?? null;
  const barnName = overview.data?.barns[0]?.name ?? null;
  const person = people[0] ?? null;
  const feedName =
    stock.data?.find((item) => item.kind === 'FEED' && item.unit === 'kg')?.name ?? null;
  const next = dayFrom(1);
  const today = dayFrom(0);
  type Card = Suggestion & { icon: LucideIcon; tone: string };
  const cardFromSpec = (spec: SuggestionSpec): Card => {
    switch (spec.kind) {
      case 'ask_cow': {
        const { cow } = spec;
        return {
          mode: 'ask',
          label: tr`Tình trạng bò ${cow}`,
          text: tr`Bò ${cow} đang thế nào?`,
          icon: Tag,
          tone: '#0f766e',
        };
      }
      case 'ask_herd_count':
        return {
          mode: 'ask',
          text: tr`Đàn bò hiện có bao nhiêu con?`,
          icon: Layers,
          tone: '#0f766e',
        };
      case 'ask_barn': {
        const { barn } = spec;
        return {
          mode: 'ask',
          label: tr`Số bò ở ${barn}`,
          text: tr`${barn} đang nuôi bao nhiêu con?`,
          icon: Warehouse,
          tone: '#c2410c',
        };
      }
      case 'ask_barns_overview':
        return {
          mode: 'ask',
          text: tr`Các chuồng hiện đang nuôi bao nhiêu con?`,
          icon: Warehouse,
          tone: '#c2410c',
        };
      case 'ask_health_month':
        return {
          mode: 'ask',
          text: tr`Tình hình sức khoẻ đàn tháng này`,
          icon: HeartPulse,
          tone: '#7c3aed',
        };
      case 'ask_today_work':
        return {
          mode: 'ask',
          text: tr`Hôm nay có việc gì cần làm?`,
          icon: ClipboardList,
          tone: '#0369a1',
        };
      case 'ask_stock':
        return {
          mode: 'ask',
          text: tr`Kho còn bao nhiêu thức ăn?`,
          icon: Package,
          tone: '#c2410c',
        };
      case 'ask_vaccination':
        return {
          mode: 'ask',
          text: tr`Lịch tiêm tuần này`,
          icon: Syringe,
          tone: '#7c3aed',
        };
      case 'plan_clean': {
        const { cow } = spec;
        return {
          mode: 'act',
          label: tr`Lên lịch vệ sinh chuồng`,
          text: tr`Lên lịch vệ sinh chuồng cho ${cow} ngày ${next.vi} lúc 08:30 trong 30 phút`,
          icon: CalendarClock,
          tone: '#7c3aed',
        };
      }
      case 'plan_feed': {
        const { barn, feed } = spec;
        return {
          mode: 'act',
          label: tr`Lên lịch cho ăn`,
          text: tr`Lên lịch cho ${barn} ăn 2,5 kg ${feed} một lần lúc 08:00 ngày ${next.vi}, trong 30 phút`,
          icon: CalendarClock,
          tone: '#0369a1',
        };
      }
      case 'plan_assign': {
        const { person: assignee } = spec;
        return {
          mode: 'act',
          label: tr`Giao việc dọn máng ăn`,
          text: tr`Nhờ @${assignee.name} dọn máng ăn, bắt đầu ${next.vi} lúc 07:00, dự kiến xong ${next.vi} lúc 07:45, hạn ${next.vi} lúc 08:00.`,
          mentions: [assignee],
          icon: ClipboardList,
          tone: '#0369a1',
        };
      }
      case 'act_weigh': {
        const { cow } = spec;
        return {
          mode: 'act',
          label: tr`Ghi cân nặng của bò`,
          text: tr`Ghi nhận cân bò ${cow} lúc ${today.iso} 07:00 khối lượng 320 kg`,
          icon: Scale,
          tone: '#c2410c',
        };
      }
      case 'act_care': {
        const { cow } = spec;
        return {
          mode: 'act',
          label: tr`Ghi nhận chăm sóc bò`,
          text: tr`Ghi nhận chăm sóc bò ${cow} lúc ${today.iso} 07:00 nội dung kiểm tra móng, kết quả bình thường`,
          icon: CalendarClock,
          tone: '#7c3aed',
        };
      }
    }
  };
  const suggestions = buildSuggestionSpecs({ cattleCode, barnName, person, owner, feedName }).map(
    cardFromSpec,
  );
  const pick = (s: Suggestion) => {
    updateDraft(() => ({ text: s.text, mode: s.mode, mentions: s.mentions ?? [] }));
    setFocusKey((k) => k + 1);
  };

  const busy = send.isPending || create.isPending || validating;
  const scheduleAction = (id: string, slot: AvailableSlot) => {
    const person = people.find((p) => p.id === id);
    if (!person) return null;
    const duplicate = people.some(
      (p) => p.id !== id && p.name.toLowerCase() === person.name.toLowerCase(),
    );
    if (duplicate && !person.code) return null;
    return (
      <>
        {duplicate && <span className="text-sm text-ink-muted">{person.code}</span>}
        <SlotTask
          onPick={(title) => {
            updateDraft(() => ({
              mode: 'act',
              text: tr`Nhờ @${person.name} ${title}, bắt đầu ${slot.start} lúc ${slot.startTime}, dự kiến xong ${slot.end} lúc ${slot.endTime}`,
              mentions: [person],
            }));
            setFocusKey((k) => k + 1);
          }}
        />
      </>
    );
  };
  const timing = useAgentTiming(
    busy,
    pendingHere?.failure != null ||
      last?.kind === 'FAILURE' ||
      (last?.kind === 'ADVICE' && adviceUnavailable(last.data)),
    draftKey,
  );
  const chooseMode = choice === draftKey && !busy;
  const composer = (
    <>
      {ambiguousDraft === draftKey && (
        <p role="alert" className="mb-2 text-sm text-ink">
          {tr`Chưa xác định được người nhận việc. Gõ @ rồi chọn lại theo mã nhân viên.`}
        </p>
      )}
      {chooseMode && (
        <div className="mb-2 flex flex-wrap items-center gap-2 text-sm text-ink">
          <span role="status">
            <Trans>Bạn muốn soạn đề xuất cho yêu cầu này?</Trans>
          </span>
          <button
            type="button"
            autoFocus
            onClick={() => void submit(text, 'ask', undefined, mentions, true)}
            className="min-h-10 cursor-pointer rounded-xl border border-line bg-surface px-3 font-semibold focus-visible:outline-2"
          >
            <Trans>Chỉ hỏi</Trans>
          </button>
          <button
            type="button"
            onClick={() => void submit(text, 'act')}
            className="min-h-10 cursor-pointer rounded-xl bg-brand px-3 font-semibold text-white hover:bg-brand-hover focus-visible:outline-2"
          >
            <Trans>Soạn đề xuất</Trans>
          </button>
        </div>
      )}
      <Composer
        key={draftKey}
        value={text}
        onChange={(value) => {
          setChoice(null);
          setAmbiguousDraft(null);
          updateDraft((draft) => ({
            ...draft,
            text: value,
            mentions: draft.mentions.filter((p) => value.includes('@' + p.name)),
          }));
        }}
        mode={mode}
        onMode={(value) => {
          setChoice(null);
          updateDraft((draft) => ({ ...draft, mode: value }));
        }}
        onSend={() =>
          offerDraftChoice(text, mode)
            ? setChoice(draftKey)
            : void submit(text, mode, {
                awaitingDraftFinish,
                hasRevisableProposal,
                hasDraftClarification,
                shortAnswerField,
              })
        }
        busy={busy || waitingForHistory}
        suggestions={suggestions}
        people={people}
        onMention={mention}
        focusKey={focusKey}
      />
    </>
  );
  const firstName = user?.fullName.trim().split(/\s+/).at(-1) ?? '';
  const empty = !current || (conversation.isSuccess && messages.length === 0 && !pendingHere);

  return (
    <section
      aria-label={tr`Trợ lý AI`}
      className={`grid h-full min-h-0 grid-rows-[minmax(0,1fr)] bg-ground ${
        listOpen
          ? 'lg:grid-cols-[248px_minmax(0,1fr)] xl:grid-cols-[248px_minmax(0,1fr)_320px]'
          : 'xl:grid-cols-[minmax(0,1fr)_320px]'
      }`}
    >
      <h1 className="sr-only">
        <Trans>Trợ lý AI</Trans>
      </h1>

      {listOpen && (
        <nav
          aria-label={tr`Hội thoại`}
          className="hidden min-h-0 flex-col border-r border-line/60 bg-surface/75 backdrop-blur-xl lg:flex"
        >
          <div className="flex shrink-0 items-center gap-2 px-3 pb-2 pt-4">
            <label className="flex h-10 min-w-0 flex-1 items-center gap-2 rounded-xl bg-surface-sunken/80 backdrop-blur-sm px-3 text-ink-muted ring-1 ring-inset ring-transparent focus-within:ring-1.5 focus-within:ring-brand focus-within:bg-surface">
              <Search className="h-4 w-4 shrink-0" aria-hidden />
              <input
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder={tr`Tìm hội thoại`}
                aria-label={tr`Tìm hội thoại`}
                className="min-w-0 flex-1 border-0 bg-transparent text-[14px] text-ink outline-none placeholder:text-ink-muted"
              />
            </label>
            <button
              type="button"
              onClick={() => open(null)}
              aria-label={tr`Hội thoại mới`}
              title={tr`Hội thoại mới`}
              className="inline-flex h-10 w-10 shrink-0 cursor-pointer items-center justify-center rounded-xl border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink"
            >
              <SquarePen className="h-[18px] w-[18px]" aria-hidden />
            </button>
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto px-2 pb-4">
            {conversations.isLoading && (
              <p className="m-0 px-3 py-2 text-[13.5px] text-ink-muted">
                <Trans>Đang tải…</Trans>
              </p>
            )}
            {!conversations.isLoading && shownList.length === 0 && (
              <p className="m-0 px-3 py-2 text-[13.5px] text-ink-muted">
                {query ? tr`Không có hội thoại khớp.` : tr`Chưa có hội thoại nào.`}
              </p>
            )}
            {dayGroups().map((g) => {
              const rows = shownList.filter((c) => dayGroup(c.updatedAt) === g);
              if (!rows.length) return null;
              return (
                <section key={g} className="mt-2">
                  <h2 className="m-0 px-3 pb-1 pt-2 text-[13px] font-semibold text-ink-muted">
                    {g}
                  </h2>
                  <ul className="m-0 list-none p-0">
                    {rows.map((c) => {
                      const active = c.id === current;
                      return (
                        <li key={c.id}>
                          <button
                            type="button"
                            onClick={() => open(c.id)}
                            aria-current={active ? 'page' : undefined}
                            className={`flex h-10 w-full cursor-pointer items-center gap-2 rounded-[10px] border-0 px-3 text-left text-[14px] ${
                              active
                                ? 'bg-[color-mix(in_srgb,var(--color-brand)_11%,var(--color-surface))] font-bold text-ink'
                                : 'bg-transparent text-ink hover:bg-surface-sunken'
                            }`}
                          >
                            <span className="min-w-0 flex-1 truncate">
                              {c.title ? forReader(c.title, names.people) : tr`Hội thoại trống`}
                            </span>
                            {waiting.has(c.id) && (
                              <span
                                className="h-2 w-2 shrink-0 rounded-full bg-[#c2410c]"
                                title={tr`Có đề xuất chờ bạn xác nhận`}
                              />
                            )}
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                </section>
              );
            })}
          </div>
        </nav>
      )}

      <div className="flex min-h-0 min-w-0 flex-1 flex-col">
        <header className="flex h-14 shrink-0 items-center gap-3 border-b border-line/60 bg-surface/60 backdrop-blur-md px-4">
          <button
            type="button"
            onClick={() => setListOpen((v) => !v)}
            aria-label={listOpen ? tr`Ẩn danh sách hội thoại` : tr`Hiện danh sách hội thoại`}
            aria-pressed={listOpen}
            className="hidden h-9 w-9 cursor-pointer items-center justify-center rounded-[9px] border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink lg:inline-flex"
          >
            <PanelLeft className="h-[18px] w-[18px]" aria-hidden />
          </button>
          <strong className="min-w-0 flex-1 truncate text-[16px] text-ink">{title}</strong>
          {current && (
            <button
              type="button"
              onClick={() => open(null)}
              aria-label={tr`Hội thoại mới`}
              title={tr`Hội thoại mới`}
              className="inline-flex h-9 w-9 cursor-pointer items-center justify-center rounded-[9px] border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink lg:hidden"
            >
              <SquarePen className="h-[18px] w-[18px]" aria-hidden />
            </button>
          )}
        </header>

        {empty && !pendingHere ? (
          <div className="relative min-h-0 flex-1 overflow-y-auto">
            <div
              aria-hidden
              className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 h-[460px] opacity-80`}
            />
            <div className="@container relative mx-auto flex w-full max-w-[620px] flex-col items-center px-4 pb-10 pt-6 sm:pt-[min(10vh,96px)]">
              <span className="rounded-full p-1.5 shadow-[0_0_32px_rgba(0,135,90,.22),0_0_0_1px_rgba(255,255,255,.6)] bg-white/40 backdrop-blur-md dark:shadow-[0_0_32px_rgba(16,185,129,.22),0_0_0_1px_rgba(255,255,255,.15)] dark:bg-white/[.06]">
                <Mascot size={96} />
              </span>
              <h2 className="m-0 mt-5 text-center text-[30px] font-extrabold tracking-[-0.02em] text-ink">
                {greeting()}
                {firstName ? `, ${firstName}` : ''}
              </h2>
              <p className="m-0 mt-2 text-center text-[15px] text-ink-muted">
                <Trans>Hôm nay muốn xem gì ở</Trans> {currentFarm?.name ?? tr`trại`}?
              </p>
              <div className="mt-7 w-full">{composer}</div>
              <ul className="m-0 mt-5 grid w-full auto-rows-fr list-none grid-cols-1 gap-3 p-0 @xs:grid-cols-2 @lg:grid-cols-3">
                {suggestions.map((s) => {
                  const Icon = s.icon;
                  return (
                    <li key={s.text} className="min-w-0">
                      <button
                        type="button"
                        onClick={() => pick(s)}
                        className={`flex h-full w-full cursor-pointer flex-col gap-2 p-3 text-left @lg:gap-3 @lg:p-4 ${glassCardClass} hover:ring-1 hover:ring-brand/50 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus`}
                      >
                        <span className="flex items-center justify-between">
                          <span
                            className="inline-flex h-8 w-8 items-center justify-center rounded-[9px] shadow-[0_1px_2px_rgba(0,0,0,.04)]"
                            style={{
                              color: s.tone,
                              background: `color-mix(in srgb, ${s.tone} 14%, var(--color-surface))`,
                            }}
                          >
                            <Icon className="h-4 w-4" aria-hidden />
                          </span>
                          <span className="text-[12.5px] font-semibold text-ink-muted">
                            {s.mode === 'ask' ? tr`Hỏi` : tr`Nhờ làm`}
                          </span>
                        </span>
                        <span className="wrap-anywhere text-[14px] font-semibold leading-5 text-ink">
                          {s.label ?? s.text}
                        </span>
                      </button>
                    </li>
                  );
                })}
              </ul>
            </div>
          </div>
        ) : (
          <>
            <div className="min-h-0 flex-1 overflow-y-auto">
              <div className="mx-auto flex w-full max-w-[760px] flex-col gap-6 px-4 py-6">
                {conversation.isLoading && !pendingHere && (
                  <p className="m-0 text-center text-[13.5px] text-ink-muted">
                    <Trans>Đang tải hội thoại…</Trans>
                  </p>
                )}
                {conversation.isError && !pendingHere && (
                  <div
                    role="alert"
                    className="mx-auto flex max-w-[460px] flex-col items-center gap-2 rounded-2xl bg-surface px-4 py-4 text-center shadow-[0_0_0_1px_var(--color-line)]"
                  >
                    <p className="m-0 text-[14px] font-semibold text-ink">
                      {failureCopy(classifyAgentFailure(conversation.error)).text}
                    </p>
                    <button
                      type="button"
                      onClick={() => open(null)}
                      className="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[10px] border-0 bg-brand px-3.5 text-[14px] font-bold text-white hover:bg-brand-hover"
                    >
                      <SquarePen className="h-4 w-4" aria-hidden />
                      <Trans>Hội thoại mới</Trans>
                    </button>
                  </div>
                )}
                {visibleHistory(messages, pendingHere).map((m, i) =>
                  m.role === 'USER' ? (
                    <UserBubble key={m.id} text={forReader(m.content, names.people)} />
                  ) : (
                    <AssistantMessage
                      key={m.id}
                      message={m}
                      scheduleAction={
                        owner && m.id === last?.id && !busy && !pendingHere && !text.trim()
                          ? scheduleAction
                          : undefined
                      }
                      proposal={paired.get(m.id) ?? null}
                      previousProposal={
                        i >= 2 && messages[i - 1]?.role === 'USER'
                          ? paired.get(messages[i - 2].id)
                          : undefined
                      }
                      unverified={unverified}
                      onUnverified={(id) => setUnverified((ids) => new Set(ids).add(id))}
                      onCheck={checkProposal}
                      checking={proposals.isFetching}
                      names={names}
                      busy={busy}
                      editPeople={people}
                      lastUserText={lastUser?.content}
                      onAnswer={i === messages.length - 1 ? answer : undefined}
                      onEdit={
                        m.id === last?.id && hasRevisableProposal && !text.trim()
                          ? editField
                          : undefined
                      }
                      onAbilities={() => setPanelTab('abilities')}
                    />
                  ),
                )}
                {pendingHere && (
                  <>
                    <UserBubble text={pendingHere.original} faded={!pendingHere.failure} />
                    {pendingHere.failure ? (
                      (() => {
                        const copy = failureCopy(pendingHere.failure);
                        if (pendingHere.failure.kind === 'usage_limit_exceeded') {
                          return (
                            <AssistantTurn label={copy.label} icon={TriangleAlert}>
                              <QuotaNotice
                                quota={quota}
                                owner={owner}
                                onDismiss={() => deferQuestion(pendingHere)}
                              />
                            </AssistantTurn>
                          );
                        }
                        const primaryEdit =
                          !pendingHere.failure.retryable &&
                          !pendingHere.failure.suggestNewConversation;
                        return (
                          <AssistantTurn label={copy.label} icon={TriangleAlert}>
                            <p
                              role="alert"
                              className="m-0 max-w-[620px] rounded-[18px] rounded-tl-[6px] bg-surface px-4 py-3 text-[15px] leading-6 text-ink shadow-[0_0_0_1px_var(--color-line)]"
                            >
                              {copy.text}
                              {timing.reference && (
                                <span className="mt-1 block text-sm text-ink-muted">
                                  <Trans>Mã hỗ trợ</Trans>: {timing.reference}
                                </span>
                              )}
                            </p>
                            <span className="flex flex-wrap gap-2">
                              {pendingHere.failure.retryable && (
                                <button
                                  type="button"
                                  onClick={() => retry(pendingHere)}
                                  className="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[10px] border-0 bg-brand px-3.5 text-[14px] font-bold text-white hover:bg-brand-hover"
                                >
                                  <RotateCcw className="h-4 w-4" aria-hidden />
                                  <Trans>Thử lại</Trans>
                                </button>
                              )}
                              {pendingHere.failure.suggestNewConversation && (
                                <button
                                  type="button"
                                  onClick={() => open(null)}
                                  className="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[10px] border-0 bg-brand px-3.5 text-[14px] font-bold text-white hover:bg-brand-hover"
                                >
                                  <SquarePen className="h-4 w-4" aria-hidden />
                                  <Trans>Hội thoại mới</Trans>
                                </button>
                              )}
                              <button
                                type="button"
                                onClick={() => editFailed(pendingHere)}
                                className={
                                  primaryEdit
                                    ? 'inline-flex h-9 cursor-pointer items-center rounded-[10px] border-0 bg-brand px-3.5 text-[14px] font-bold text-white hover:bg-brand-hover'
                                    : 'h-9 cursor-pointer rounded-[10px] border-0 bg-transparent px-3 text-[14px] font-semibold text-ink-muted hover:bg-surface-sunken hover:text-ink'
                                }
                              >
                                <Trans>Sửa câu</Trans>
                              </button>
                            </span>
                          </AssistantTurn>
                        );
                      })()
                    ) : (
                      <AssistantTurn
                        label={
                          validating
                            ? tr`Đang kiểm tra yêu cầu`
                            : pendingHere.mode === 'ask'
                              ? tr`Đang xử lý yêu cầu…`
                              : tr`Đang soạn đề xuất`
                        }
                        icon={Loader2}
                      >
                        {slowKey === waitingKey ? (
                          <span role="status" className="text-sm text-ink">
                            <Trans>Trợ lý vẫn đang xử lý. Bạn không cần gửi lại.</Trans>
                          </span>
                        ) : (
                          <span
                            className="inline-flex h-11 w-[72px] items-center justify-center gap-1.5 rounded-[18px] rounded-tl-[6px] bg-surface shadow-[0_0_0_1px_var(--color-line)]"
                            role="status"
                            aria-label={tr`Đang trả lời`}
                          >
                            {[0, 1, 2].map((d) => (
                              <span
                                key={d}
                                className="h-1.5 w-1.5 rounded-full bg-ink-muted motion-safe:animate-pulse"
                                style={{ animationDelay: `${d * 140}ms` }}
                              />
                            ))}
                          </span>
                        )}
                      </AssistantTurn>
                    )}
                  </>
                )}
                <div ref={end} />
              </div>
            </div>
            <div className="shrink-0 px-4 pb-4 pt-2">
              <div className="mx-auto w-full max-w-[760px]">{composer}</div>
            </div>
          </>
        )}
      </div>

      <div className="hidden min-h-0 xl:flex xl:flex-col">
        <AssistantPanel
          quota={quota}
          proposals={allProposals}
          unverified={unverified}
          names={names}
          owner={owner}
          tab={panelTab}
          onTab={setPanelTab}
          onOpen={(id) => open(id)}
        />
      </div>
    </section>
  );
};

export default AssistantPage;
