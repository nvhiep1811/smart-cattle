import type { TicketScope } from '@smartcattle/support-core';

export { inScope, matchesQuery, type TicketScope } from '@smartcattle/support-core';

/** The portal keeps the scope in the URL (?scope=closed) so a shared link opens the same list. */
export const readScope = (params: URLSearchParams): TicketScope =>
  params.get('scope') === 'closed' ? 'closed' : 'open';
