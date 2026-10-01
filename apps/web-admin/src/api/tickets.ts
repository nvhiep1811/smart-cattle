import type { components } from '@/api/generated/support';

// Ticket types shared by the admin desk (api/admin/tickets.ts) and the farm portal (api/tenant/supportTickets.ts).
// Contract: docs/api/openapi-support-v1.yaml.
export type TicketSummary = components['schemas']['TicketSummary'];
export type TicketDetail = components['schemas']['TicketDetail'];
export type TicketMessage = components['schemas']['TicketMessage'];
export type TicketStatus = components['schemas']['TicketStatus'];
export type TicketCategory = components['schemas']['TicketCategory'];
export type TicketPriority = components['schemas']['TicketPriority'];
export type TicketQuota = components['schemas']['TicketQuota'];
export type TicketCloseReason = components['schemas']['TicketCloseReason'];
export type TicketStats = components['schemas']['TicketStats'];
export type TicketEvent = components['schemas']['TicketEvent'];
export type TicketAttachment = components['schemas']['TicketAttachment'];
export type MemberRole = components['schemas']['MemberRole'];

export const TICKET_MESSAGE_PAGE_SIZE = 50;

/** Server-side admin transitions; CLOSED is terminal. */
export const NEXT_STATUSES: Record<TicketStatus, TicketStatus[]> = {
  OPEN: ['IN_PROGRESS'],
  IN_PROGRESS: ['RESOLVED'],
  RESOLVED: ['IN_PROGRESS', 'CLOSED'],
  CLOSED: [],
};
