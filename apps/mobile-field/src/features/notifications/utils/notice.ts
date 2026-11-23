// Where a notice leads and how it is marked, from the resource it is about.

export type NoticeLink =
  { to: 'task'; id: string } | { to: 'support'; id: string } | { to: 'requests' } | null;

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

type Sortable = { relatedResourceType: string | null; priority: string; readAt?: string | null };

/**
 * What the worker should act on first: unread notices that are urgent (work to redo, a late task), about a cow's
 * health or about their own requests. Both lists keep the server's newest-first order.
 */
export function splitNotices<T extends Sortable>(rows: T[]): { now: T[]; rest: T[] } {
  const first = (n: T) =>
    !n.readAt &&
    (n.priority === 'HIGH' ||
      n.priority === 'URGENT' ||
      n.relatedResourceType === 'HEALTH_RECORD' ||
      n.relatedResourceType === 'FIELD_REQUEST');
  return { now: rows.filter(first), rest: rows.filter((n) => !first(n)) };
}

export interface PushDestination {
  eventId: string;
  farmId: string;
  destination: string;
  resourceId: string;
}

export type PushRoute =
  | { pathname: '/task/[id]' | '/support/[id]'; params: { id: string } }
  | { pathname: '/bell'; params: { tab?: 'requests' } };

/** Where a tapped push opens: its task, ticket or the worker's requests; the bell for anything else or another farm. */
export function pushRoute(to: PushDestination, farmId: string): PushRoute {
  if (to.farmId !== farmId) return { pathname: '/bell', params: {} };
  if (to.destination === 'WORK_TASK')
    return { pathname: '/task/[id]', params: { id: to.resourceId } };
  if (to.destination === 'SUPPORT_TICKET')
    return { pathname: '/support/[id]', params: { id: to.resourceId } };
  if (to.destination === 'FIELD_REQUEST') return { pathname: '/bell', params: { tab: 'requests' } };
  return { pathname: '/bell', params: {} };
}
