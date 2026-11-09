import type { components } from '@/api/generated/notification-inbox';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-notification-inbox-v1.json (GET /notifications, PATCH /notifications/{id}/read).
// The server fills every field; the generated schema only marks them optional.
type Raw = components['schemas']['Notification'];
export type AppNotification = Required<
  Omit<Raw, 'farmId' | 'readAt' | 'relatedResourceType' | 'relatedResourceId'>
> &
  Pick<Raw, 'farmId' | 'readAt' | 'relatedResourceType' | 'relatedResourceId'>;

/** The member's notifications in the farm, newest first. */
export const listNotifications = (farmId: string, unreadOnly = false, size = 30) =>
  apiRequest<PageResponse<AppNotification>>('/notifications', {
    farmId,
    query: { unreadOnly, page: 0, size },
  });

export const markNotificationRead = (farmId: string, id: string) =>
  apiRequest<AppNotification>(`/notifications/${id}/read`, { method: 'PATCH', farmId });
