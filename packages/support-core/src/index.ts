// Support tickets: everything the Super Admin desk, the farm portal and the field app must word and
// order the same way. Pure TypeScript, no UI: each app renders these with its own components.
// Contract: docs/api/openapi-support-v1.yaml (regenerate types with `pnpm --filter @smartcattle/support-core gen`).
import type { components } from './generated/support.ts';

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

/** Semantic tone; each app maps it to its own colours (web Badge, mobile StatusPill). */
export type Tone = 'neutral' | 'info' | 'success' | 'warning' | 'danger';

export const TICKET_MESSAGE_PAGE_SIZE = 50;

/** Status as the member sees it. */
export const TICKET_STATUS: Record<TicketStatus, { label: string; tone: Tone }> = {
  OPEN: { label: 'Mở', tone: 'info' },
  IN_PROGRESS: { label: 'Đang xử lý', tone: 'warning' },
  RESOLVED: { label: 'Đã giải quyết', tone: 'success' },
  CLOSED: { label: 'Đã đóng', tone: 'neutral' },
};

/** Status as the Super Admin desk words it: a resolved ticket is waiting for the customer. */
export const DESK_STATUS: Record<TicketStatus, { label: string; tone: Tone }> = {
  OPEN: { label: 'Mới', tone: 'warning' },
  IN_PROGRESS: { label: 'Đang xử lý', tone: 'info' },
  RESOLVED: { label: 'Chờ xác nhận', tone: 'success' },
  CLOSED: { label: 'Đã đóng', tone: 'neutral' },
};

/** What the member is told about their own ticket, e.g. on the field app's ticket card. */
export const MEMBER_STATUS_TEXT: Record<TicketStatus, string> = {
  OPEN: 'Đã gửi · chờ tiếp nhận',
  IN_PROGRESS: 'Đang xử lý',
  RESOLVED: 'Chờ bạn xác nhận',
  CLOSED: 'Đã đóng',
};

export const TICKET_CATEGORY: Record<TicketCategory, string> = {
  TECHNICAL: 'Kỹ thuật',
  ACCOUNT: 'Tài khoản',
  BILLING: 'Thanh toán',
  OTHER: 'Khác',
};

/** One-line hint under each category on the create form. */
export const TICKET_CATEGORY_HINT: Record<TicketCategory, string> = {
  TECHNICAL: 'Lỗi ứng dụng, đồng bộ, ảnh chẩn đoán AI',
  ACCOUNT: 'Đăng nhập, mật khẩu, Face ID, quyền truy cập',
  BILLING: 'Gói dịch vụ, hoá đơn, thanh toán',
  OTHER: 'Câu hỏi hoặc góp ý khác',
};

/** How the member phrases priority when creating a ticket ("how badly is work affected"). */
export const TICKET_IMPACT: Record<TicketPriority, { label: string; hint: string }> = {
  LOW: { label: 'Vẫn dùng được', hint: 'Chỉ hơi bất tiện' },
  NORMAL: { label: 'Bị ảnh hưởng', hint: 'Một số việc bị chặn' },
  HIGH: { label: 'Không dùng được', hint: 'Trại phải dừng việc' },
};

export const TICKET_PRIORITY: Record<TicketPriority, string> = {
  LOW: 'Thấp',
  NORMAL: 'Thường',
  HIGH: 'Cao',
};

/** The sender's role in their farm. */
export const MEMBER_ROLE: Record<MemberRole, string> = {
  FARM_OWNER: 'Chủ trại',
  FIELD_WORKER: 'Nhân viên trại',
};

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

export const TICKET_STAGES = ['Gửi', 'Xử lý', 'Giải quyết', 'Xác nhận', 'Đóng'] as const;

const STAGE_INDEX: Record<TicketStatus, number> = {
  OPEN: 0,
  IN_PROGRESS: 1,
  RESOLVED: 3,
  CLOSED: 4,
};

/** Where a ticket stands on the five-step bar every surface shows. */
export const ticketStage = (status: TicketStatus) => {
  const index = STAGE_INDEX[status];
  return { index, label: TICKET_STAGES[index], total: TICKET_STAGES.length };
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

/**
 * Vietnamese text for a failed ticket command. Branches on HTTP status and machine code, never on the
 * server message, so the web ApiError and the mobile ApiError both fit (`{ status, code }`).
 */
export const supportErrorText = (error: unknown) => {
  const e = error as { status?: unknown; code?: unknown } | null | undefined;
  const status = typeof e?.status === 'number' ? e.status : undefined;
  const code = typeof e?.code === 'string' ? e.code : undefined;
  if (code === 'SUPPORT_TICKET_QUOTA_EXCEEDED')
    return 'Bạn đã đạt giới hạn yêu cầu (3 đang mở hoặc 5 mỗi ngày). Nhắn thêm vào yêu cầu cũ hoặc thử lại sau.';
  if (status === 409)
    return 'Yêu cầu vừa được cập nhật (hoặc đã tự đóng). Đã tải lại, bạn xem lại nhé.';
  if (status === 429) return 'Bạn thao tác quá nhanh, vui lòng đợi một phút.';
  if (status === 400) return 'Nội dung chưa hợp lệ, bạn kiểm tra lại nhé.';
  if (status === 401) return 'Phiên đăng nhập đã hết hạn. Đăng nhập lại để tiếp tục.';
  return 'Không kết nối được máy chủ, vui lòng thử lại.';
};
