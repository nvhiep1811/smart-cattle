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

/** The member's notification choices: which kinds, which channels (IN_APP, PUSH, EMAIL), quiet hours. */
export interface NoticePreferences {
  enabledTypes: string[];
  channels: string[];
  quietHoursEnabled: boolean;
  quietHoursStart: string | null;
  quietHoursEnd: string | null;
  timeZone: string;
}

export const getNoticePreferences = (farmId: string) =>
  api<NoticePreferences>('/notifications/preferences', { farmId });

export const saveNoticePreferences = (farmId: string, body: NoticePreferences) =>
  api<NoticePreferences>('/notifications/preferences', { method: 'PUT', farmId, body });
