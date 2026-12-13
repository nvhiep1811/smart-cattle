// Support tickets: everything the Super Admin desk, the farm portal and the field app must word and
// order the same way. Pure TypeScript, no UI: each app renders these with its own components.
// Contract: docs/api/openapi-support-v1.yaml (regenerate types with `pnpm --filter @smartcattle/support-core gen`).
import { translate, type MessageDescriptor } from '@smartcattle/i18n';
import type { components } from './generated/support.ts';
export * from './uploads.ts';

type Schemas = components['schemas'];
export type TicketSummary = Schemas['TicketSummary'];
export type TicketDetail = Schemas['TicketDetail'];
export type TicketMessage = Schemas['TicketMessage'];
export type TicketStatus = Schemas['TicketStatus'];
export type TicketCategory = Schemas['TicketCategory'];
export type TicketPriority = Schemas['TicketPriority'];
export type TicketQuota = Schemas['TicketQuota'];
export type TicketCloseReason = Schemas['TicketCloseReason'];
export type TicketStats = Schemas['TicketStats'];
export type TicketEvent = Schemas['TicketEvent'];
export type TicketAttachment = Schemas['FileSummary'];
export type MemberRole = Schemas['MemberRole'];

/** Sequence zero binds opening files. It is not a second message, even on a later page. */
export function buildTicketThread(
  files: TicketAttachment[] | undefined,
  messages: TicketMessage[],
) {
  const opening = messages.find((message) => message.sequence === 0);
  return {
    openingFiles: files?.length ? files : (opening?.attachments ?? []),
    replies: messages.filter((message) => message.sequence !== 0),
  };
}

// Labels are Lingui messages with stable ids (catalog: packages/i18n, `pnpm --filter @smartcattle/i18n extract`).
// They translate when read, so `TICKET_STATUS[s].label` stays a plain string in the current language.
const lazyText = <K extends string>(messages: Record<K, MessageDescriptor>): Record<K, string> => {
  const out = {} as Record<K, string>;
  for (const key of Object.keys(messages) as K[]) {
    Object.defineProperty(out, key, { enumerable: true, get: () => translate(messages[key]) });
  }
  return out;
};
const toned = (label: MessageDescriptor, tone: Tone) => ({
  get label() {
    return translate(label);
  },
  tone,
});
const hinted = (label: MessageDescriptor, hint: MessageDescriptor) => ({
  get label() {
    return translate(label);
  },
  get hint() {
    return translate(hint);
  },
});

/** Semantic tone; each app maps it to its own colours (web Badge, mobile StatusPill). */
export type Tone = 'neutral' | 'info' | 'success' | 'warning' | 'danger';

export const TICKET_MESSAGE_PAGE_SIZE = 50;

/** Status as the member sees it. */
export const TICKET_STATUS: Record<TicketStatus, { label: string; tone: Tone }> = {
  OPEN: toned(/*i18n*/ { id: 'support.status.open', message: 'Mở' }, 'info'),
  IN_PROGRESS: toned(
    /*i18n*/ { id: 'support.status.inProgress', message: 'Đang xử lý' },
    'warning',
  ),
  RESOLVED: toned(/*i18n*/ { id: 'support.status.resolved', message: 'Đã giải quyết' }, 'success'),
  CLOSED: toned(/*i18n*/ { id: 'support.status.closed', message: 'Đã đóng' }, 'neutral'),
};

/** Status as the Super Admin desk words it: a resolved ticket is waiting for the customer. */
export const DESK_STATUS: Record<TicketStatus, { label: string; tone: Tone }> = {
  OPEN: toned(/*i18n*/ { id: 'support.desk.open', message: 'Mới' }, 'warning'),
  IN_PROGRESS: toned(/*i18n*/ { id: 'support.desk.inProgress', message: 'Đang xử lý' }, 'info'),
  RESOLVED: toned(/*i18n*/ { id: 'support.desk.resolved', message: 'Chờ xác nhận' }, 'success'),
  CLOSED: toned(/*i18n*/ { id: 'support.desk.closed', message: 'Đã đóng' }, 'neutral'),
};

/** What the member is told about their own ticket, e.g. on the field app's ticket card. */
export const MEMBER_STATUS_TEXT: Record<TicketStatus, string> = lazyText({
  OPEN: /*i18n*/ { id: 'support.member.open', message: 'Đã gửi · chờ tiếp nhận' },
  IN_PROGRESS: /*i18n*/ { id: 'support.member.inProgress', message: 'Đang xử lý' },
  RESOLVED: /*i18n*/ { id: 'support.member.resolved', message: 'Chờ bạn xác nhận' },
  CLOSED: /*i18n*/ { id: 'support.member.closed', message: 'Đã đóng' },
});

/** Why the member's own ticket closed, worded like the portal's ticket timeline. */
export const MEMBER_CLOSE_TEXT: Record<TicketCloseReason, string> = lazyText({
  MEMBER_ACCEPTED: /*i18n*/ {
    id: 'support.close.memberAccepted',
    message: 'Bạn xác nhận đã ổn, yêu cầu đã đóng',
  },
  AUTO: /*i18n*/ {
    id: 'support.close.auto',
    message: 'Không có xác nhận sau 72 giờ, yêu cầu tự đóng',
  },
  ADMIN: /*i18n*/ { id: 'support.close.admin', message: 'Hỗ trợ đã đóng yêu cầu' },
});

/** Ticket category names. */
export const TICKET_CATEGORY: Record<TicketCategory, string> = lazyText({
  TECHNICAL: /*i18n*/ { id: 'support.category.technical', message: 'Kỹ thuật' },
  ACCOUNT: /*i18n*/ { id: 'support.category.account', message: 'Tài khoản' },
  BILLING: /*i18n*/ { id: 'support.category.billing', message: 'Thanh toán' },
  OTHER: /*i18n*/ { id: 'support.category.other', message: 'Khác' },
});

/** One-line hint under each category on the create form. */
export const TICKET_CATEGORY_HINT: Record<TicketCategory, string> = lazyText({
  TECHNICAL: /*i18n*/ {
    id: 'support.categoryHint.technical',
    message: 'Lỗi ứng dụng, đồng bộ, ảnh chẩn đoán AI',
  },
  ACCOUNT: /*i18n*/ {
    id: 'support.categoryHint.account',
    message: 'Đăng nhập, mật khẩu, Face ID, quyền truy cập',
  },
  BILLING: /*i18n*/ {
    id: 'support.categoryHint.billing',
    message: 'Gói dịch vụ, hoá đơn, thanh toán',
  },
  OTHER: /*i18n*/ { id: 'support.categoryHint.other', message: 'Câu hỏi hoặc góp ý khác' },
});

/** How the member phrases priority when creating a ticket ("how badly is work affected"). */
export const TICKET_IMPACT: Record<TicketPriority, { label: string; hint: string }> = {
  LOW: hinted(
    /*i18n*/ { id: 'support.impact.low', message: 'Vẫn dùng được' },
    /*i18n*/ { id: 'support.impact.lowHint', message: 'Chỉ hơi bất tiện' },
  ),
  NORMAL: hinted(
    /*i18n*/ { id: 'support.impact.normal', message: 'Bị ảnh hưởng' },
    /*i18n*/ { id: 'support.impact.normalHint', message: 'Một số việc bị chặn' },
  ),
  HIGH: hinted(
    /*i18n*/ { id: 'support.impact.high', message: 'Không dùng được' },
    /*i18n*/ { id: 'support.impact.highHint', message: 'Trại phải dừng việc' },
  ),
};

/** Ticket priority names. */
export const TICKET_PRIORITY: Record<TicketPriority, string> = lazyText({
  LOW: /*i18n*/ { id: 'support.priority.low', message: 'Thấp' },
  NORMAL: /*i18n*/ { id: 'support.priority.normal', message: 'Thường' },
  HIGH: /*i18n*/ { id: 'support.priority.high', message: 'Cao' },
});

/** The sender's role in their farm. */
export const MEMBER_ROLE: Record<MemberRole, string> = lazyText({
  FARM_OWNER: /*i18n*/ { id: 'support.role.owner', message: 'Chủ trại' },
  FIELD_WORKER: /*i18n*/ { id: 'support.role.worker', message: 'Nhân viên trại' },
});

/** Rail initials from a Vietnamese name: the last two words, "Nguyễn Văn Hùng" → "VH". */
export const initialsOf = (name: string) =>
  name
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .map((w) => w[0])
    .join('')
    .toLocaleUpperCase('vi') || 'K';

/** Short, human-readable ticket code shown in lists and headers: "#7F3A2C". */
export const ticketCode = (id: string) => `#${id.replace(/-/g, '').slice(0, 6).toUpperCase()}`;

/** Server-side admin transitions; CLOSED is terminal. */
export const NEXT_STATUSES: Record<TicketStatus, TicketStatus[]> = {
  OPEN: ['IN_PROGRESS'],
  IN_PROGRESS: ['RESOLVED'],
  RESOLVED: ['IN_PROGRESS', 'CLOSED'],
  CLOSED: [],
};

const STAGES = [
  /*i18n*/ { id: 'support.stage.sent', message: 'Gửi' },
  /*i18n*/ { id: 'support.stage.handling', message: 'Xử lý' },
  /*i18n*/ { id: 'support.stage.resolved', message: 'Giải quyết' },
  /*i18n*/ { id: 'support.stage.confirm', message: 'Xác nhận' },
  /*i18n*/ { id: 'support.stage.closed', message: 'Đóng' },
] as const;

/** Names of the five steps, in the current language. */
export const ticketStages = () => STAGES.map((stage) => translate(stage));

const STAGE_INDEX: Record<TicketStatus, number> = {
  OPEN: 0,
  IN_PROGRESS: 1,
  RESOLVED: 3,
  CLOSED: 4,
};

/** Where a ticket stands on the five-step bar every surface shows. */
export const ticketStage = (status: TicketStatus) => {
  const index = STAGE_INDEX[status];
  return { index, label: translate(STAGES[index]), total: STAGES.length };
};

/** A resolved ticket waits for its creator to confirm ("Đã ổn") or reopen ("Chưa ổn"). */
export const awaitingMember = (status: TicketStatus) => status === 'RESOLVED';

/** "open" = every status except CLOSED (what the member still follows up); "closed" = history. */
export type TicketScope = 'open' | 'closed';

export const inScope = (status: TicketStatus, scope: TicketScope) =>
  (scope === 'closed') === (status === 'CLOSED');

/** Search matches the title or the short code, e.g. "7F3A" or "#7F3A2C". */
export const matchesQuery = (ticket: { id: string; title: string }, q: string) => {
  const needle = q.trim().toLowerCase().replace(/^#/, '');
  if (!needle) return true;
  return (
    ticket.title.toLowerCase().includes(needle) ||
    ticketCode(ticket.id).toLowerCase().includes(needle)
  );
};

/** How many tickets the member may still open: the tighter of "active" and "today" limits. */
export const quotaLeft = (
  q: Pick<TicketQuota, 'activeCount' | 'activeLimit' | 'createdToday' | 'dailyLimit'>,
) => {
  const active = Math.max(0, q.activeLimit - q.activeCount);
  const daily = Math.max(0, q.dailyLimit - q.createdToday);
  const left = Math.min(active, daily);
  return {
    left,
    canCreate: left > 0,
    blockedBy: left > 0 ? null : active === 0 ? ('active' as const) : ('daily' as const),
  };
};

const SUPPORT_ERRORS = {
  quota: /*i18n*/ {
    id: 'support.error.quota',
    message:
      'Bạn đã đạt giới hạn yêu cầu (3 đang mở hoặc 5 mỗi ngày). Nhắn thêm vào yêu cầu cũ hoặc thử lại sau.',
  },
  conflict: /*i18n*/ {
    id: 'support.error.conflict',
    message: 'Yêu cầu vừa được cập nhật (hoặc đã tự đóng). Đã tải lại, bạn xem lại nhé.',
  },
  tooFast: /*i18n*/ {
    id: 'support.error.tooFast',
    message: 'Bạn thao tác quá nhanh, vui lòng đợi một phút.',
  },
  invalid: /*i18n*/ {
    id: 'support.error.invalid',
    message: 'Nội dung chưa hợp lệ, bạn kiểm tra lại nhé.',
  },
  session: /*i18n*/ {
    id: 'support.error.session',
    message: 'Phiên đăng nhập đã hết hạn. Đăng nhập lại để tiếp tục.',
  },
  network: /*i18n*/ {
    id: 'support.error.network',
    message: 'Không kết nối được máy chủ, vui lòng thử lại.',
  },
};

/**
 * Text for a failed ticket command, in the current language. Branches on HTTP status and machine code, never on the
 * server message, so the web ApiError and the mobile ApiError both fit (`{ status, code }`).
 */
export const supportErrorText = (error: unknown) => {
  const e = error as { status?: unknown; code?: unknown } | null | undefined;
  const status = typeof e?.status === 'number' ? e.status : undefined;
  const code = typeof e?.code === 'string' ? e.code : undefined;
  if (code === 'SUPPORT_TICKET_QUOTA_EXCEEDED') return translate(SUPPORT_ERRORS.quota);
  if (status === 409) return translate(SUPPORT_ERRORS.conflict);
  if (status === 429) return translate(SUPPORT_ERRORS.tooFast);
  if (status === 400) return translate(SUPPORT_ERRORS.invalid);
  if (status === 401) return translate(SUPPORT_ERRORS.session);
  return translate(SUPPORT_ERRORS.network);
};
