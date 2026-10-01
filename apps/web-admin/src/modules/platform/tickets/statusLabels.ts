import type { TicketStatus } from '@/api/admin/tickets';

/**
 * Status as the desk words it (a resolved ticket is waiting for the customer), with the dot colour the
 * farm ticket table and the conversation panel use.
 */
export const DESK_STATUS: Record<TicketStatus, { label: string; dot: string }> = {
  OPEN: { label: 'Mới', dot: 'bg-[#d97706]' },
  IN_PROGRESS: { label: 'Đang xử lý', dot: 'bg-[#0d9488]' },
  RESOLVED: { label: 'Chờ xác nhận', dot: 'bg-brand' },
  CLOSED: { label: 'Đã đóng', dot: 'bg-[#a1a1aa]' },
};
