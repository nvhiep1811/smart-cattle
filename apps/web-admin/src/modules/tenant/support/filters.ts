import type { TicketStatus, TicketSummary } from '@/api/tickets';
import { ticketCode } from '@/components/domain/ticketLabels';

/** "open" = every status except CLOSED (what the member still has to follow up); "closed" = history. */
export type TicketScope = 'open' | 'closed';

export const readScope = (params: URLSearchParams): TicketScope =>
  params.get('scope') === 'closed' ? 'closed' : 'open';

export const inScope = (status: TicketStatus, scope: TicketScope) =>
  (scope === 'closed') === (status === 'CLOSED');

/** Header search (?q=) matches the title or the short code, e.g. "7F3A" or "#7F3A2C". */
export const matchesQuery = (ticket: TicketSummary, q: string) => {
  const needle = q.trim().toLowerCase().replace(/^#/, '');
  if (!needle) return true;
  return (
    ticket.title.toLowerCase().includes(needle) ||
    ticketCode(ticket.id).toLowerCase().includes(needle)
  );
};
