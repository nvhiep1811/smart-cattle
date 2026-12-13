import type { SupportReply } from '@smartcattle/support-core';
import { apiRequest, type PageResponse } from '@/api/http';
import {
  TICKET_MESSAGE_PAGE_SIZE,
  type TicketCategory,
  type TicketDetail,
  type TicketMessage,
  type TicketPriority,
  type TicketQuota,
  type TicketStatus,
  type TicketSummary,
} from '@/api/tickets';

// Contract: docs/api/openapi-support-v1.yaml (member tickets). Every call is scoped by X-Farm-Id and the
// server only returns tickets the signed-in member created in that farm.

export interface NewTicket {
  attachmentDraftId?: string;
  attachmentIds?: string[];
  title: string;
  content: string;
  category: TicketCategory;
  priority: TicketPriority;
}

export const listMyTickets = (farmId: string, params: { page: number; status?: TicketStatus }) =>
  apiRequest<PageResponse<TicketSummary>>('/support-tickets', {
    farmId,
    query: { page: params.page, size: 20, status: params.status },
  });

export const getMyTicket = (farmId: string, id: string) =>
  apiRequest<TicketDetail>(`/support-tickets/${id}`, { farmId });

export const listMyTicketMessages = (farmId: string, id: string, page: number) =>
  apiRequest<PageResponse<TicketMessage>>(`/support-tickets/${id}/messages`, {
    farmId,
    query: { page, size: TICKET_MESSAGE_PAGE_SIZE },
  });

export const createTicket = (farmId: string, ticket: NewTicket, idempotencyKey: string) =>
  apiRequest<TicketDetail>('/support-tickets', {
    method: 'POST',
    farmId,
    body: ticket,
    idempotencyKey,
  });

export const replyToMyTicket = (
  farmId: string,
  id: string,
  body: SupportReply,
  idempotencyKey: string,
) =>
  apiRequest<TicketMessage>(`/support-tickets/${id}/messages`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** RESOLVED → CLOSED; rating 1–5 and comment are optional and final. */
export const acceptResolution = (
  farmId: string,
  id: string,
  body: { expectedVersion: number; rating?: number; comment?: string },
) => apiRequest<TicketDetail>(`/support-tickets/${id}/accept`, { method: 'POST', farmId, body });

/** RESOLVED → IN_PROGRESS; the reason is posted as a visible message. */
export const reopenTicket = (
  farmId: string,
  id: string,
  body: { expectedVersion: number; reason: string },
) => apiRequest<TicketDetail>(`/support-tickets/${id}/reopen`, { method: 'POST', farmId, body });

export const getTicketQuota = (farmId: string) =>
  apiRequest<TicketQuota>('/support-tickets/quota', { farmId });
