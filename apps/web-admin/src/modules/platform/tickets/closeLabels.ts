import type { TicketSummary } from '@/api/admin/tickets';

/** How a closed ticket ended, worded for the Super Admin. */
export const CLOSE_LABEL: Record<NonNullable<TicketSummary['closeReason']>, string> = {
  MEMBER_ACCEPTED: 'Khách xác nhận',
  AUTO: 'Tự đóng sau 72 giờ',
  ADMIN: 'Admin đóng',
};
