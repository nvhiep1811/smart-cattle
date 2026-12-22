/**
 * Pure submission routing, failure classification, cattle-code extraction, and suggestion rules
 * for the farm assistant. Kept free of UI/i18n macro imports so Node's test runner verifies every rule directly.
 */

import {
  feedingFrequencyAnswer,
  isShortCalendarReply,
  shortDateTimeAnswer,
  type ShortAnswerField,
} from './quickAnswers.ts';

import type { components } from '../../../api/generated/agent.ts';

type AgentSendMode = 'ask' | 'act';

type ProposalSnapshot = Pick<
  components['schemas']['Proposal'],
  'confirmationStatus' | 'executionStatus' | 'expiresAt' | 'superseded'
>;

export type ProposalState =
  'pending' | 'confirmed' | 'done' | 'rejected' | 'expired' | 'superseded';
export const proposalState = (p: ProposalSnapshot, now: number): ProposalState => {
  if (p.executionStatus === 'SUCCEEDED') return 'done';
  if (p.superseded) return 'superseded';
  if (p.confirmationStatus === 'REJECTED') return 'rejected';
  if (p.confirmationStatus === 'EXPIRED' || p.executionStatus === 'EXPIRED') return 'expired';
  if (new Date(p.expiresAt).getTime() <= now) return 'expired';
  return p.confirmationStatus === 'CONFIRMED_PENDING_EXECUTION' ? 'confirmed' : 'pending';
};

type Member = { id: string; name: string };

/** The local failure offers Retry. Hide only its freshly persisted copy, never older identical turns. */
export function visibleHistory<
  T extends { id: string; role: string; content: string; kind?: string | null },
>(messages: T[], pending: { previousId?: string; content: string } | null) {
  if (!pending) return messages;
  const start = pending.previousId ? messages.findIndex((m) => m.id === pending.previousId) + 1 : 0;
  if (pending.previousId && !start) return messages;
  let end = start;
  while (
    messages[end]?.role === 'USER' &&
    messages[end].content === pending.content &&
    messages[end + 1]?.role === 'ASSISTANT' &&
    messages[end + 1].kind === 'FAILURE'
  ) {
    end += 2;
  }
  return end === start ? messages : [...messages.slice(0, start), ...messages.slice(end)];
}

/** Only a deliberate @ selection disambiguates namesakes. Never match part of a word. */
export function bindMentions(text: string, people: Member[], selected: Member[]): string | null {
  // Recheck the picked identity before a now-unique namesake can win by text alone.
  if (
    selected.some(
      (p) =>
        text.includes('@' + p.name) &&
        !people.some((current) => current.id === p.id && current.name === p.name),
    )
  )
    return null;
  const byName = new Map<string, Member[]>();
  for (const p of people) {
    const name = p.name.trim().normalize('NFC').toLowerCase();
    if (!name) continue;
    const group = byName.get(name) ?? [];
    group.push(p);
    byName.set(name, group);
  }
  if (!byName.size) return text;
  const names = [...byName.keys()]
    .sort((a, b) => b.length - a.length)
    .map((name) => name.replace(/[.*+?^$\x7b\x7d()|[\]\\]/g, '\\$&'));
  const pattern = new RegExp(
    '(?<![\\p{L}\\p{N}_@])(@?)(' + names.join('|') + ')(?![\\p{L}\\p{N}_])',
    'giu',
  );
  let ambiguous = false;
  const result = text.normalize('NFC').replace(pattern, (original, at, name, offset, source) => {
    const matches = byName.get(name.toLowerCase());
    // A name may also be an ordinary word in a task title or a date (e.g. Mai).
    if (
      !matches ||
      (!at &&
        source.trim() !== original &&
        !/(?:^|\s)(?:assign|cho|phân công|giao)\s+$/iu.test(source.slice(0, offset)))
    )
      return original;
    const chosen =
      matches.length === 1
        ? matches
        : matches.filter((p) => at && selected.some((s) => s.id === p.id && s.name === p.name));
    if (chosen.length !== 1) {
      ambiguous = true;
      return original;
    }
    // eslint-disable-next-line lingui/no-unlocalized-strings -- Core membership token
    return 'thành viên ' + chosen[0].id;
  });
  return ambiguous ? null : result;
}
export type DraftFollowup = {
  awaitingDraftFinish?: boolean;
  /** The last assistant turn produced a proposal, which Core replaces when it gets an explicit finish edit. */
  hasRevisableProposal?: boolean;
  hasDraftClarification?: boolean;
  shortAnswerField?: ShortAnswerField | null;
};

type DraftHistoryMessage = {
  role: string;
  kind?: string | null;
  toolName?: string | null;
  data?: unknown;
};

const hasDraftOutcome = (
  { role, kind, toolName, data }: DraftHistoryMessage,
  outcome: string,
): boolean =>
  role === 'ASSISTANT' &&
  kind == null &&
  toolName == null &&
  !!data &&
  typeof data === 'object' &&
  'draftOutcome' in data &&
  data.draftOutcome === outcome;

export const isCancelledDraft = (message: DraftHistoryMessage) =>
  hasDraftOutcome(message, 'CANCELLED');
export const isDraftClarification = (message: DraftHistoryMessage) =>
  hasDraftOutcome(message, 'CLARIFICATION');

const WORK_ASSIGNMENT_REQUEST =
  /^(?:(?:hãy|nhờ bạn|giúp tôi|vui lòng|làm ơn|please)\s+)?(?:giao\s+(?:(?:việc|cho|anh|chị|cô|chú|bác|bạn)(?=[\s:]|$)|@)|phân\s+công(?=\s+(?!ai\b|gì\b|nào\b))|assign(?=[\s:]|$)|(?:lên|tạo|lập)\s+lịch\s+(?:vệ sinh|chăm sóc|kiểm tra|cho ăn|tiêm phòng)(?=\s|$)|schedule\s+(?:barn cleaning|cleaning|feeding|vaccination|care|a task)\b)/iu;
const ASSIGNMENT_QUESTION =
  /[?？]|(?<![\p{L}\p{N}_])(?:(?:việc|cho)\s+(?:gì|nào|ai)|(?:lúc|khi)\s+nào|bao\s+nhiêu|mấy|what|which|who|whether)(?![\p{L}\p{N}_])|(?:^|\s)(?:chưa|không)[.!]*$/iu;
// A second instruction addressed to the assistant is different from another duty for the assignee.
const LATER_HOLD_OR_LOOKUP =
  /(?:[,;.!…\r\n]\s*|(?<![\p{L}\p{N}_])(?:rồi|sau\s+đó|xong|và|nhưng|then|and|but)\s+)(?:(?:đừng|khoan|chưa|không)\s+(?:tạo|giao|lên\s+lịch)|cho\s+tôi\s+(?:xem|biết)|chỉ\s+xem|(?:show|tell)\s+me|(?:do\s+not|don['’]t)\s+(?:create|assign|schedule)|hold\s+off)(?![\p{L}\p{N}_])/iu;
const TIMED_MENTION_START = /[,;]\s*bắt\s+đầu\s*:?\s*(?=\d)/iu;
const TIMED_MENTION_END =
  /[,;]\s*(?:hạn(?:\s+hoàn\s+thành)?|bận\s+đến|kết\s+thúc(?:\s+dự\s+kiến)?)\s*:?\s*(?=\d)/iu;
const MENTION_LOOKUP_OR_NEGATION =
  /(?<![\p{L}\p{N}_])(?:xem|tra\s+cứu|cho\s+biết|kiểm\s+tra\s+lịch|hỏi|đừng|không)(?![\p{L}\p{N}_])/iu;
const WORK_FINISH_CORRECTION =
  /^(?:(?:à|không|no|actually),\s*)?(?:(?:đổi|sửa)\s+(?:giờ\s+)?kết\s+thúc(?:\s+dự\s+kiến)?\s+(?:sang|thành)|change\s+(?:the\s+)?(?:planned\s+)?(?:end|finish)(?:\s+time)?\s+to)\s+(?:(?:lúc|at)\s+)?(?:[01]?\d|2[0-3])\s*(?:[:h]\s*[0-5]\d|h|giờ)\s*[.!]?$/iu;
const SHORT_CLOCK = /^(?:(?:lúc|at)\s+)?([01]?\d|2[0-3])\s*[:h]\s*([0-5]\d)(?:\s+nhé)?\s*[.!]?$/iu;
// These are command prefixes parsed by Core, not display labels. Keep the grammar stable across catalog edits.
/* eslint-disable lingui/no-unlocalized-strings -- bilingual work draft protocol */
const workEdits = {
  task: ['Đổi việc sang ', 'Change task to '],
  start: ['Đổi bắt đầu sang ', 'Change start to '],
  finish: ['Đổi kết thúc sang ', 'Change finish to '],
  deadline: ['Đổi hạn sang ', 'Change deadline to '],
  assignee: ['Đổi người làm sang ', 'Change assignee to '],
};
/* eslint-enable lingui/no-unlocalized-strings */
export type WorkEdit = keyof typeof workEdits;
export const editCommand = (field: WorkEdit, locale: string) =>
  workEdits[field][/^en(?:-|$)/i.test(locale) ? 1 : 0];

export function workEditText(field: WorkEdit, value: string, locale: string) {
  const prefix = editCommand(field, locale);
  if (field === 'assignee') return prefix + '@' + value;
  if (field === 'task') return prefix + value;
  // Keep the farm's local time even if the browser is in a different time zone.
  return prefix + value.replace(/^(\d{4})-(\d{2})-(\d{2})T(\d{2}:\d{2})$/, '$3/$2/$1 $4');
}

// Route only whole edits. Keep the original text for Core to validate against the saved proposal.
const DEADLINE_CLOCK = String.raw`(?:[01]?\d|2[0-3])(?::[0-5]\d(?::[0-5]\d)?| *(?:gio|h|g)(?: *(?:[0-5]?\d(?: *(?:phut|p))?|ruoi|kem [0-5]?\d))?)(?: (?:sang|trua|chieu|toi|dem))?`;
const SPOKEN_DEADLINE_REPLY = new RegExp(
  String.raw`^(?:luc |at |by )?${DEADLINE_CLOCK}(?: (?:nhe|please))?[.!]?$`,
  'u',
);
const DEADLINE_EDIT = new RegExp(
  String.raw`^(?:(?:a|vay|khoan|thoi|actually|then),? )?(?:chi )?(?:(?:cho|gia|doi|lui|sua|chinh|extend|move) )?(?:the )?(?:han(?: chot| hoan thanh)?|deadline|due)` +
    String.raw`(?: *(?:them |by |\+ *)\d{1,4} *(?:phut|minutes?|mins?)|(?: *: *| )(?:(?:sang|thanh|la|luc|to|at) )?${DEADLINE_CLOCK}(?: (?:ngay )?(?<date>\d{1,2}/\d{1,2}(?:/\d{4})?))?)` +
    String.raw`(?: (?:nua|thoi))?(?:(?: nhe)?,? giu nguyen (?:gio lam|ban nhap(?: vua tao)?|(?:cac )?thong tin con lai))?` +
    String.raw`(?:,? (?:may cai kia|(?:cac )?(?:thong tin|muc|phan|truong) (?:khac|con lai)|con lai) giu nguyen)?(?: (?:giup|cho) (?:minh|toi|em))?(?: (?:nha|nhe|please))?[.!]?$`,
  'u',
);
const SAME_WORKER = /^van @?[\p{L}\d .'-]+? *[,;] */u;

const EDIT_WORK =
  /^(?:(?:à|actually),?\s+)?(?:(?:đổi|sửa|thay|chuyển)\s+(?:(?:giờ\s+)?(?:bắt đầu|kết thúc|hạn(?: chót)?|người làm|người thực hiện|công việc|việc|thời lượng)\s+)?(?:sang|thành|bằng)|change\s+(?:the\s+)?(?:start|end|finish|deadline|assignee|task|duration)(?: time)?\s+to|reassign\s+to)\s+\S/iu;
const OFFSET_REPLY =
  /^(?:(?:hạn(?: chót)?|deadline|due)\s+)?(?:sau\s+|in\s+)?\d{1,4}\s*(?:phút|minutes?|mins?)(?:\s+(?:tính từ|kể từ|từ|from|after)\s+(?:lúc |khi |the )?(?:bắt đầu|start|kết thúc|xong|finish|end))?[.!]?$/iu;

function clockReply(text: string) {
  const match =
    /^(?:(?:lúc|at|by)\s+)?([01]?\d|2[0-3])(?:\s*(?::|h|giờ)\s*([0-5]\d)|\s*(?:h|giờ))\s*(?:([ap])\.?m\.?)?(?:\s+nhé)?[.!]?$/iu.exec(
      text,
    );
  if (!match) return null;
  let hour = Number(match[1]);
  if (match[3]) {
    if (!hour || hour > 12) return null;
    hour = (hour % 12) + (match[3].toLowerCase() === 'p' ? 12 : 0);
  }
  return String(hour).padStart(2, '0') + ':' + (match[2] ?? '00');
}
const SHORT_DURATION =
  /^(?:(?:trong|for)\s+)?(?:(\d{1,4})\s*(?:phút|minutes?|mins?)|(nửa\s+(?:tiếng|giờ)|half\s+an\s+hour))(?:\s+nhé)?\s*[.!]?$/iu;
// Exact standalone phrases also recognized by Core. Don't discard the second half of a mixed request.
const DRAFT_CANCELLATION =
  /^(?:thôi(?:(?:\s*,\s*|\s+)không\s+giao\s+việc(?:\s+đó)?\s+nữa)?|stop|(?:thôi(?:\s*,\s*|\s+))?(?:đừng\s+(?:tạo|ghi|lên\s+lịch)(?:\s+nữa)?|không\s+cần\s+nữa)|hủy\s+bỏ(?:\s+bản\s+nháp)?|never\s+mind|cancel\s+that)\s*[.!]*$/iu;

/** Route clear assignments and bounded draft follow-ups without changing the selected mode. */
export const resolveAgentSendMode = (
  content: string,
  asked: AgentSendMode,
  {
    awaitingDraftFinish,
    hasRevisableProposal,
    hasDraftClarification,
    shortAnswerField,
  }: DraftFollowup = {},
): AgentSendMode => {
  if (asked === 'act') return asked;
  const text = content.trim().normalize('NFC');
  // A complete edit can contain “mấy cái kia giữ nguyên”; that is not a question.
  if (hasRevisableProposal || hasDraftClarification) {
    const folded = text
      .toLowerCase()
      .normalize('NFD')
      .replace(/\p{M}+/gu, '')
      .replace(/đ/gu, 'd')
      .replace(/\s+/gu, ' ');
    const edit = folded.replace(SAME_WORKER, '');
    if (
      hasDraftClarification &&
      shortAnswerField === 'deadline' &&
      SPOKEN_DEADLINE_REPLY.test(folded)
    )
      return 'act';
    const deadline = DEADLINE_EDIT.exec(edit);
    // A named deadline can resume a work edit even when a clarification is now the last message.
    if (
      (hasRevisableProposal ||
        shortAnswerField === 'workEdit' ||
        shortAnswerField === 'deadline' ||
        /^(?:chi )?(?:doi|lui|sua|chinh|gia|extend|move) /u.test(edit)) &&
      deadline &&
      (!deadline.groups?.date || isShortCalendarReply(deadline.groups.date))
    )
      return 'act';
  }
  if (ASSIGNMENT_QUESTION.test(text)) return 'ask';
  if (hasDraftClarification && DRAFT_CANCELLATION.test(text)) return 'act';
  if (LATER_HOLD_OR_LOOKUP.test(text)) return 'ask';
  if ((hasRevisableProposal || hasDraftClarification) && EDIT_WORK.test(text)) return 'act';
  if ((awaitingDraftFinish || hasRevisableProposal) && WORK_FINISH_CORRECTION.test(text))
    return 'act';
  if (
    WORK_ASSIGNMENT_REQUEST.test(text) &&
    !/(?:^|\s)(?:đừng|khoan|chưa tạo|không tạo|do not|don't|don’t)(?=\s|$)/iu.test(text)
  )
    return 'act';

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

// Evaluate without draft context so a short reply or explicit edit never opens the mode chooser.
export const offerDraftChoice = (content: string, mode: AgentSendMode) =>
  mode === 'ask' && resolveAgentSendMode(content, 'ask') === 'act';

const DEADLINE_UPDATE =
  /^(?:(?:vậy|thế|then|so),?\s+)?(?:(?:đặt\s+)?hạn(?:\s+chót)?(?:\s+(?:là|vào))?|(?:set\s+)?(?:the\s+)?deadline(?:\s+(?:is|to))?|due)\s+(.+?)(?:\s+(?:nhé|please))?[.!]?$/iu;

export const prepareAgentTurn = (
  content: string,
  mode: AgentSendMode,
  followup?: DraftFollowup,
  locale = 'vi',
): { mode: AgentSendMode; content: string } => {
  const input = content.trim().normalize('NFC');
  const english = /^en(?:-|$)/i.test(locale);
  // eslint-disable-next-line lingui/no-unlocalized-strings -- Core deadline protocol
  const deadlineCue = english ? 'deadline ' : 'hạn ';
  if (
    followup?.hasRevisableProposal ||
    (followup?.hasDraftClarification && followup.shortAnswerField === 'deadline')
  ) {
    const match = DEADLINE_UPDATE.exec(input);
    const time = match && (shortDateTimeAnswer(match[1]) ?? clockReply(match[1]));
    if (time) {
      const cue = followup.hasRevisableProposal ? editCommand('deadline', locale) : deadlineCue;
      return { mode: 'act', content: cue + time };
    }
  }
  if (followup?.hasDraftClarification) {
    /* eslint-disable lingui/no-unlocalized-strings -- request text parsed by Core */
    const finishCue = english ? 'finish at' : 'bận đến';
    if (followup.shortAnswerField === 'reschedule' || followup.shortAnswerField === 'workDate') {
      const replacement = shortDateTimeAnswer(input);
      if (replacement) return { mode: 'act', content: replacement };
      if (followup.shortAnswerField === 'workDate' && isShortCalendarReply(input))
        return { mode: 'act', content: input };
    }
    if (followup.shortAnswerField === 'finish') {
      const time = clockReply(input);
      if (time) return { mode: 'act', content: finishCue + ' ' + time };
    }
    if (
      followup.shortAnswerField === 'workDate' &&
      /^(?:(?:ngày|on)\s+)?(?:today|tomorrow|hôm nay|ngày mai|mai)[.!]?$/iu.test(input)
    ) {
      return { mode: 'act', content: input };
    }
    if (followup.shortAnswerField === 'deadline') {
      const full = shortDateTimeAnswer(input);
      if (full) return { mode: 'act', content: deadlineCue + full };
      const time = clockReply(input);
      if (time) return { mode: 'act', content: deadlineCue + time };
      if (
        OFFSET_REPLY.test(input) ||
        /^(?:hạn )?(?:bằng (?:giờ |lúc )?(?:kết thúc|xong)|same as (?:the )?(?:finish|end)(?: time)?)[.!]?$/iu.test(
          input,
        )
      )
        return { mode: 'act', content: input };
    }
    if (followup.shortAnswerField === 'feedingFrequency') {
      const answer = feedingFrequencyAnswer(input);
      if (answer) return { mode: 'act', content: answer };
    } else if (followup.shortAnswerField === 'datetime') {
      const answer = shortDateTimeAnswer(input);
      if (answer) return { mode: 'act', content: answer };
    } else if (followup.shortAnswerField === 'minutes' || followup.shortAnswerField === 'finish') {
      const duration = SHORT_DURATION.exec(input);
      if (duration) {
        const minutes = duration[2] ? 30 : Number(duration[1]);
        if (minutes >= 1 && minutes <= 1440)
          return {
            mode: 'act',
            content: english
              ? `for ${minutes} ${minutes === 1 ? 'minute' : 'minutes'}`
              : `trong ${minutes} phút`,
          };
      }
    } else if (followup.awaitingDraftFinish || followup.shortAnswerField === 'time') {
      const time = SHORT_CLOCK.exec(input);
      if (time) {
        // Name the requested field without supplying a calendar date.
        const cue = followup.awaitingDraftFinish ? finishCue : english ? 'at' : 'lúc';
        return { mode: 'act', content: `${cue} ${time[1].padStart(2, '0')}:${time[2]}` };
      }
    }
    /* eslint-enable lingui/no-unlocalized-strings */
  }
  return { mode: resolveAgentSendMode(content, mode, followup), content };
};

const HERD_COUNTS = [
  'activeCattleCount',
  'soldCattleCount',
  'exitedCattleCount',
  'totalCattleCount',
] as const;

export const herdReadFacts = (data: Record<string, unknown>) => ({
  counts: HERD_COUNTS.flatMap((key) => {
    const value = data[key];
    return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0
      ? [{ key, value }]
      : [];
  }),
  truncated: data.byBarnTruncated === true || data.byProductionBatchTruncated === true,
});

export const visibleReadPage = <T>(items: readonly T[], reportedTotal: unknown) => ({
  // Core allows up to ten projected rows per read page; also bound legacy history here.
  items: items.slice(0, 10),
  total:
    typeof reportedTotal === 'number' &&
    Number.isSafeInteger(reportedTotal) &&
    reportedTotal >= items.length
      ? reportedTotal
      : items.length,
});

const workLocalDate = (value: unknown): Date | null => {
  if (
    typeof value !== 'string' ||
    !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?$/.test(value)
  )
    return null;
  // UTC carries the farm wall-clock fields without letting the browser apply its own DST.
  const date = new Date(`${value}Z`);
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 16) === value.slice(0, 16)
    ? date
    : null;
};

export const deadlineDifference = (
  before: Record<string, unknown>,
  after: Record<string, unknown>,
) => {
  if (!before.assignedMembershipId || !before.title || !before.scheduledAt || !before.busyUntil)
    return null;
  const from = before.dueAt;
  const to = after.dueAt;
  if (
    typeof from !== 'string' ||
    typeof to !== 'string' ||
    !workLocalDate(from) ||
    !workLocalDate(to) ||
    from.slice(0, 16) === to.slice(0, 16)
  )
    return null;
  for (const key of new Set([...Object.keys(before), ...Object.keys(after)])) {
    if (key !== 'dueAt' && before[key] !== after[key]) return null;
  }
  return [from, to] as const;
};

export type AvailableSlot = {
  start: string;
  startTime: string;
  end: string;
  endTime: string;
};

export const availableSlot = (
  page: Record<string, unknown>,
  row: Record<string, unknown>,
): AvailableSlot | null => {
  if (!row.membershipId || row.availabilityVerified !== true || row.state !== 'AVAILABLE')
    return null;
  const start = workLocalDate(page.windowFrom);
  const end = workLocalDate(page.windowTo);
  if (!start || !end || end <= start || end.getTime() - start.getTime() > 86_400_000) return null;
  if (start.getTime() % 60_000 || end.getTime() % 60_000) return null;
  const date = (d: Date) => d.toISOString().slice(0, 10).split('-').reverse().join('/');
  const time = (d: Date) => d.toISOString().slice(11, 16);
  return { start: date(start), startTime: time(start), end: date(end), endTime: time(end) };
};

export const workReadFacts = ({
  scheduledAt,
  dueAt,
  progressPercent,
}: Record<string, unknown>) => ({
  scheduled: workLocalDate(scheduledAt),
  deadline: workLocalDate(dueAt),
  progress:
    typeof progressPercent === 'number' &&
    Number.isInteger(progressPercent) &&
    progressPercent >= 0 &&
    progressPercent <= 100
      ? progressPercent / 100
      : null,
});

export const feedingReadFacts = (data: Record<string, unknown>) => {
  const asDay = (value: unknown) =>
    typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value)
      ? workLocalDate(`${value}T00:00`)
      : null;
  const occurrence = data.sourceKind === 'LOT_CALENDAR_ITEM' || data.sourceKind === 'WORK_TASK';
  const frequency =
    !occurrence && (data.frequency === 'ONCE' || data.frequency === 'DAILY')
      ? data.frequency
      : null;
  const start = occurrence ? null : asDay(data.startDate);
  const end = frequency === 'DAILY' ? asDay(data.endDate) : null;
  const time =
    !occurrence && typeof data.scheduledTime === 'string'
      ? workLocalDate(`2000-01-01T${data.scheduledTime}`)
      : null;
  const amount = data.plannedQuantity;
  const minutes = data.durationMinutes;
  return {
    frequency,
    occurrence: occurrence ? workLocalDate(data.scheduledAt) : null,
    start,
    end: end && (!start || end >= start) ? end : null,
    time,
    amount: occurrence
      ? typeof amount === 'string'
        ? amount.trim() || null
        : null
      : typeof amount === 'number' && Number.isFinite(amount) && amount > 0
        ? amount
        : null,
    minutes:
      typeof minutes === 'number' && Number.isInteger(minutes) && minutes >= 1 && minutes <= 1440
        ? minutes
        : null,
  };
};

export type AgentFailureKind =
  | 'not_found_resource'
  | 'not_found_empty_herd'
  | 'not_found_conversation'
  | 'forbidden'
  | 'unauthorized'
  | 'invalid_input'
  | 'sensitive_input'
  | 'request_too_large'
  | 'ambiguous_cattle'
  | 'time_conflict'
  | 'time_unverified'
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

export interface AgentFailure {
  kind: AgentFailureKind;
  /** True only when repeating the exact same request can reasonably succeed. */
  retryable: boolean;
  /**
   * Only confirmed terminal replays or expired operations can start a new keyed attempt.
   * A network or 5xx response alone says nothing about whether Core committed the old operation.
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
  data?: unknown;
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
    if (code === 'WORK_TASK_TIME_CONFLICT' || code === 'WORK_TASK_TIME_UNVERIFIED') {
      return {
        kind: code === 'WORK_TASK_TIME_CONFLICT' ? 'time_conflict' : 'time_unverified',
        retryable: false,
        freshKeyOnRetry: false,
        suggestNewConversation: false,
      };
    }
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

const UUID_PATTERN = /\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi;
const HYPHENATED_TAG_PATTERN = /(?<![A-Za-z0-9_-])([A-Za-z]{2,6}-\d{2,8})(?![A-Za-z0-9_-])/g;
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
