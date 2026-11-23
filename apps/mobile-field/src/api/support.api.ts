import type {
  TicketCategory,
  TicketDetail,
  TicketMessage,
  TicketPriority,
  TicketQuota,
  TicketStatus,
  TicketSummary,
} from '@smartcattle/support-core';
import { TICKET_MESSAGE_PAGE_SIZE } from '@smartcattle/support-core';
import { api } from './client';

export type Page<T> = {
  items: T[];
  page: { page: number; size: number; totalElements: number; totalPages: number };
};

export type NewTicket = {
  title: string;
  content: string;
  category: TicketCategory;
  priority: TicketPriority;
  attachmentDraftId?: string;
  attachmentIds?: string[];
};

export const listTickets = (
  farmId: string,
  params: { page?: number; size?: number; status?: TicketStatus },
) =>
  api<Page<TicketSummary>>('/support-tickets', {
    farmId,
    query: { page: params.page ?? 0, size: params.size ?? 50, status: params.status },
  });

export const getTicket = (farmId: string, id: string) =>
  api<TicketDetail>(`/support-tickets/${id}`, { farmId });

export const listMessages = (farmId: string, id: string, page = 0) =>
  api<Page<TicketMessage>>(`/support-tickets/${id}/messages`, {
    farmId,
    query: { page, size: TICKET_MESSAGE_PAGE_SIZE },
  });

export const getQuota = (farmId: string) => api<TicketQuota>('/support-tickets/quota', { farmId });

export const createTicket = (farmId: string, ticket: NewTicket, key: string) =>
  api<TicketDetail>('/support-tickets', {
    method: 'POST',
    farmId,
    body: ticket,
    headers: { 'Idempotency-Key': key },
  });

export const reply = (
  farmId: string,
  id: string,
  body: { content: string; attachmentIds?: string[] },
  key: string,
) =>
  api<TicketMessage>(`/support-tickets/${id}/messages`, {
    method: 'POST',
    farmId,
    body,
    headers: { 'Idempotency-Key': key },
  });

export const accept = (
  farmId: string,
  id: string,
  body: { expectedVersion: number; rating?: number; comment?: string },
) =>
  api<TicketDetail>(`/support-tickets/${id}/accept`, {
    method: 'POST',
    farmId,
    body,
  });

export const reopen = (
  farmId: string,
  id: string,
  body: { expectedVersion: number; reason: string },
) =>
  api<TicketDetail>(`/support-tickets/${id}/reopen`, {
    method: 'POST',
    farmId,
    body,
  });

export type AttachmentState =
  'PENDING' | 'QUARANTINED' | 'READY' | 'BOUND' | 'REJECTED' | 'DELETED' | string;

export type AttachmentMeta = {
  id: string;
  state: AttachmentState;
  fileName: string;
  mediaType: string;
  uploadPath?: string | null;
  statusPath?: string | null;
  downloadPath?: string | null;
};

export const relative = (path: string) => path.replace(/^\/api\/v\d+/, '');

export const createDraft = (farmId: string, key: string) =>
  api<{ id: string; expiresAt: string }>('/attachment-drafts', {
    method: 'POST',
    farmId,
    body: { purpose: 'SUPPORT_TICKET_CREATE' },
    headers: { 'Idempotency-Key': key },
  });

export const createUpload = (
  farmId: string,
  body: {
    purpose: string;
    draftId?: string;
    parentId?: string;
    fileName: string;
    declaredMediaType: string;
    expectedBytes: number;
  },
  key: string,
) =>
  api<AttachmentMeta>('/attachments/uploads', {
    method: 'POST',
    farmId,
    body,
    headers: { 'Idempotency-Key': key },
  });

export const putContent = (
  farmId: string,
  uploadPath: string,
  bytes: ArrayBuffer,
  contentType: string,
) =>
  api<AttachmentMeta>(relative(uploadPath), {
    method: 'PUT',
    farmId,
    raw: { body: bytes, contentType },
  });

export const getAttachment = (farmId: string, statusPath: string) =>
  api<AttachmentMeta>(relative(statusPath), { farmId });

/** An upload not bound yet, called off: the server drops its bytes (a bound one stays). */
export const cancelUpload = (farmId: string, id: string) =>
  api<AttachmentMeta>(`/attachments/${id}`, { method: 'DELETE', farmId });
