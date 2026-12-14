import type { components } from '@/api/generated/platform-admin';
import { apiRequest } from '@/api/http';

export type PlatformNotice = components['schemas']['PlatformNotice'];
type Inbox = components['schemas']['PlatformNoticeInbox'];
type ReadCount = components['schemas']['PlatformReadCount'];

const path = '/admin/notifications';

export const getNotices = (signal: AbortSignal) => apiRequest<Inbox>(path, { signal });

export const readNotice = (id: string) =>
  apiRequest<null>(`${path}/${encodeURIComponent(id)}/read`, { method: 'POST' });

export const readSubject = (id: string) =>
  apiRequest<ReadCount>(`${path}/subjects/${encodeURIComponent(id)}/read`, { method: 'POST' });

export const readAllNotices = () => apiRequest<ReadCount>(`${path}/read-all`, { method: 'POST' });
