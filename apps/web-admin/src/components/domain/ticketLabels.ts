import type { TicketCategory, TicketPriority, TicketStatus } from '@/api/admin/tickets';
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

export const TICKET_PRIORITY: Record<TicketPriority, string> = {
  LOW: 'Thấp',
  NORMAL: 'Thường',
  HIGH: 'Cao',
};
