import type { SupportReply } from '@smartcattle/support-core';
import { apiRequest, type PageResponse } from '@/api/http';
import {
  TICKET_MESSAGE_PAGE_SIZE,
  type TicketCategory,
  type TicketCloseReason,
  type TicketDetail,
  type TicketEvent,
  type TicketMessage,
  type TicketPriority,
  type TicketStats,
  type TicketStatus,
  type TicketSummary,
} from '@/api/tickets';

// Contract: docs/api/openapi-support-v1.yaml (admin support tickets). Shared types live in api/tickets.ts.
export * from '@/api/tickets';

export interface TicketListFilter {
  status?: TicketStatus;
  farmId?: string;
  closeReason?: TicketCloseReason;
  /** Closed at or after this ISO instant. */
  closedFrom?: string;
  /** Title, farm name or ticket code ("#7F3A2C"); matched on the server. */
  q?: string;
}

export const TICKET_PAGE_SIZE = 20;

export const listTickets = ({
  page,
  size = TICKET_PAGE_SIZE,
  ...filter
}: TicketListFilter & { page: number; size?: number }) =>
  apiRequest<PageResponse<TicketSummary>>('/admin/support-tickets', {
    query: { page, size, ...filter, q: filter.q?.trim() || undefined },
  });

/** Closed-ticket numbers for the whole platform (or one farm), not just the loaded pages. */
export const getTicketStats = (params: { farmId?: string; closedFrom?: string } = {}) =>
  apiRequest<TicketStats>('/admin/support-tickets/stats', { query: params });

/** Lifecycle steps from the audit log, oldest first. */
export const listTicketEvents = (id: string) =>
  apiRequest<TicketEvent[]>(`/admin/support-tickets/${id}/events`);

export const getTicket = (id: string) => apiRequest<TicketDetail>(`/admin/support-tickets/${id}`);

export const listTicketMessages = (id: string, page: number) =>
  apiRequest<PageResponse<TicketMessage>>(`/admin/support-tickets/${id}/messages`, {
    query: { page, size: TICKET_MESSAGE_PAGE_SIZE },
  });

export const replyToTicket = (id: string, body: SupportReply, idempotencyKey: string) =>
  apiRequest<TicketMessage>(`/admin/support-tickets/${id}/messages`, {
    method: 'POST',
    body,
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
