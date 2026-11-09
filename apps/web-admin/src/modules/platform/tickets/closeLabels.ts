import { t } from '@lingui/core/macro';
import type { TicketSummary } from '@/api/admin/tickets';

/** How a closed ticket ended, worded for the Super Admin. */
export const CLOSE_LABEL: Record<NonNullable<TicketSummary['closeReason']>, string> = {
  get MEMBER_ACCEPTED() {
    return t`Khách xác nhận`;
  },
  get AUTO() {
    return t`Tự đóng sau 72 giờ`;
  },
  get ADMIN() {
    return t`Admin đóng`;
  },
};
