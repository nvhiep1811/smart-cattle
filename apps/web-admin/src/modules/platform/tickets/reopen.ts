import type { TicketSummary } from '@/api/admin/tickets';

/**
 * The customer's "Chưa ổn" is still the last word: nothing was sent after its reason (the reason
 * message and the reopen are written together, so they share a timestamp).
 */
export const reopenedByMember = (t: TicketSummary) =>
  t.status === 'IN_PROGRESS' &&
  t.lastReopenedAt != null &&
  t.lastMessageAt != null &&
  Date.parse(t.lastMessageAt) <= Date.parse(t.lastReopenedAt);
