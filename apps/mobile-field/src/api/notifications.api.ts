import { api } from './client';
import type { Page } from './support.api';

/** GET /notifications: the signed-in member's inbox in this farm, newest first. */
export interface Notice {
  id: string;
  type: string;
  title: string;
  content: string;
  priority: string;
  sentAt: string;
  readAt: string | null;
  relatedResourceType: string | null;
  relatedResourceId: string | null;
}

export const listNotices = (farmId: string, unreadOnly = false) =>
  api<Page<Notice>>('/notifications', {
    farmId,
    query: { unreadOnly: String(unreadOnly), page: 0, size: 50 },
  });

export const markNoticeRead = (farmId: string, id: string) =>
  api<Notice>(`/notifications/${id}/read`, { method: 'PATCH', farmId });
