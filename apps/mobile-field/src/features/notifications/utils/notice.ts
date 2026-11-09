// Where a notice leads and how it is marked, from the resource it is about.

export type NoticeLink =
  | { to: 'task'; id: string }
  | { to: 'support'; id: string }
  | { to: 'requests' }
  | null;

export function noticeLink(type: string | null, id: string | null): NoticeLink {
  if (type === 'FIELD_REQUEST') return { to: 'requests' };
  if (!id) return null;
  if (type === 'WORK_TASK') return { to: 'task', id };
  if (type === 'SUPPORT_TICKET') return { to: 'support', id };
  return null;
}

export type NoticeKind = 'task' | 'health' | 'request' | 'support' | 'other';

export function noticeKind(resource: string | null, priority: string): NoticeKind {
  if (resource === 'HEALTH_RECORD') return 'health';
  if (resource === 'FIELD_REQUEST') return 'request';
  if (resource === 'SUPPORT_TICKET') return 'support';
  if (resource === 'WORK_TASK' || priority === 'HIGH') return 'task';
  return 'other';
}
