// Ticket types shared by the admin desk (api/admin/tickets.ts) and the farm portal (api/tenant/supportTickets.ts).
// Contract: docs/api/openapi-support-v1.yaml, typed once in @smartcattle/support-core.
export type {
  MemberRole,
  TicketAttachment,
  TicketCategory,
  TicketCloseReason,
  TicketDetail,
  TicketEvent,
  TicketMessage,
  TicketPriority,
  TicketQuota,
  TicketStats,
  TicketStatus,
  TicketSummary,
} from '@smartcattle/support-core';
export { NEXT_STATUSES, TICKET_MESSAGE_PAGE_SIZE } from '@smartcattle/support-core';
