import type { components } from '@/api/generated/support';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-support-v1.yaml (admin support tickets).
export type TicketSummary = components['schemas']['TicketSummary'];
export type TicketDetail = components['schemas']['TicketDetail'];
export type TicketMessage = components['schemas']['TicketMessage'];
export type TicketStatus = components['schemas']['TicketStatus'];
export type TicketCategory = components['schemas']['TicketCategory'];
export type TicketPriority = components['schemas']['TicketPriority'];

export const TICKET_MESSAGE_PAGE_SIZE = 50;

/** Server-side transitions; CLOSED is terminal. */
export const NEXT_STATUSES: Record<TicketStatus, TicketStatus[]> = {
  OPEN: ['IN_PROGRESS'],
  IN_PROGRESS: ['RESOLVED'],
  RESOLVED: ['IN_PROGRESS', 'CLOSED'],
  CLOSED: [],
};

export const listTickets = (params: { page: number; status?: TicketStatus; farmId?: string }) =>
  apiRequest<PageResponse<TicketSummary>>('/admin/support-tickets', {
    query: { page: params.page, size: 20, status: params.status, farmId: params.farmId },
  });

export const getTicket = (id: string) => apiRequest<TicketDetail>(`/admin/support-tickets/${id}`);

export const listTicketMessages = (id: string, page: number) =>
  apiRequest<PageResponse<TicketMessage>>(`/admin/support-tickets/${id}/messages`, {
    query: { page, size: TICKET_MESSAGE_PAGE_SIZE },
  });

export const replyToTicket = (id: string, content: string, idempotencyKey: string) =>
  apiRequest<TicketMessage>(`/admin/support-tickets/${id}/messages`, {
    method: 'POST',
    body: { content },
    idempotencyKey,
  });

export const changeTicketStatus = (id: string, status: TicketStatus, expectedVersion: number) =>
  apiRequest<TicketDetail>(`/admin/support-tickets/${id}/status`, {
    method: 'PATCH',
    body: { status, expectedVersion },
  });

export const assignTicket = (id: string, assignedAdminId: string, expectedVersion: number) =>
  apiRequest<TicketDetail>(`/admin/support-tickets/${id}/assignment`, {
    method: 'PATCH',
    body: { assignedAdminId, expectedVersion },
  });

export const classifyTicket = (
  id: string,
  category: TicketCategory,
  priority: TicketPriority,
  expectedVersion: number,
) =>
  apiRequest<TicketDetail>(`/admin/support-tickets/${id}/classification`, {
    method: 'PATCH',
    body: { category, priority, expectedVersion },
  });
