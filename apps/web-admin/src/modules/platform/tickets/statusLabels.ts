import { DESK_STATUS as DESK, type Tone } from '@smartcattle/support-core';
import type { TicketStatus } from '@/api/admin/tickets';

const DOT: Record<Tone, string> = {
  warning: 'bg-[#d97706]',
  info: 'bg-[#0d9488]',
  success: 'bg-brand',
  neutral: 'bg-[#a1a1aa]',
  danger: 'bg-danger',
};

/**
 * Status as the desk words it (a resolved ticket is waiting for the customer), with the dot colour the
 * farm ticket table and the conversation panel use. Words come from @smartcattle/support-core.
 */
export const DESK_STATUS: Record<TicketStatus, { label: string; dot: string }> = {
  OPEN: {
    get label() {
      return DESK.OPEN.label;
    },
    dot: DOT[DESK.OPEN.tone],
  },
  IN_PROGRESS: {
    get label() {
      return DESK.IN_PROGRESS.label;
    },
    dot: DOT[DESK.IN_PROGRESS.tone],
  },
  RESOLVED: {
    get label() {
      return DESK.RESOLVED.label;
    },
    dot: DOT[DESK.RESOLVED.tone],
  },
  CLOSED: {
    get label() {
      return DESK.CLOSED.label;
    },
    dot: DOT[DESK.CLOSED.tone],
  },
};
