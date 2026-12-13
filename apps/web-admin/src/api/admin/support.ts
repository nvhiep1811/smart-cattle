import type { SupportReply } from '@smartcattle/support-core';
import type { components } from '@/api/generated/support';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-support-v1.yaml (admin support conversations).
export type Conversation = components['schemas']['Conversation'];
export type ConversationMessage = components['schemas']['ConversationMessage'];

/** Largest page the contract allows; messages are ordered by ascending sequence. */
export const MESSAGE_PAGE_SIZE = 50;

export const listConversations = (page: number, farmId?: string, size = 20) =>
  apiRequest<PageResponse<Conversation>>('/admin/support-conversations', {
    query: { page, size, farmId },
  });

export const getConversation = (id: string) =>
  apiRequest<Conversation>(`/admin/support-conversations/${id}`);

export const listConversationMessages = (id: string, page: number) =>
  apiRequest<PageResponse<ConversationMessage>>(`/admin/support-conversations/${id}/messages`, {
    query: { page, size: MESSAGE_PAGE_SIZE },
  });

export const sendConversationMessage = (id: string, body: SupportReply, idempotencyKey: string) =>
  apiRequest<ConversationMessage>(`/admin/support-conversations/${id}/messages`, {
    method: 'POST',
    body,
    idempotencyKey,
  });
