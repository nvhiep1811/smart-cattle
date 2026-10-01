import type { MemberRole, TicketCategory, TicketPriority, TicketStatus } from '@/api/tickets';
import type { BadgeTone } from '@/components/ui/Badge';

// Vietnamese labels for ticket enums, shared by the ticket list, detail and badges.
export const TICKET_STATUS: Record<TicketStatus, { label: string; tone: BadgeTone }> = {
  OPEN: { label: 'Mở', tone: 'info' },
  IN_PROGRESS: { label: 'Đang xử lý', tone: 'warning' },
  RESOLVED: { label: 'Đã giải quyết', tone: 'success' },
  CLOSED: { label: 'Đã đóng', tone: 'neutral' },
};

export const TICKET_CATEGORY: Record<TicketCategory, string> = {
  TECHNICAL: 'Kỹ thuật',
  ACCOUNT: 'Tài khoản',
  BILLING: 'Thanh toán',
  OTHER: 'Khác',
};

/** How the farm owner phrases priority when creating a ticket ("how badly is work affected"). */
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
