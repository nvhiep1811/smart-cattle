import { Trans } from '@lingui/react/macro';
import React from 'react';
import { ArrowUp } from 'lucide-react';
import type { TicketPriority, TicketStatus } from '@/api/tickets';
import { Badge } from '@/components/ui/Badge';
import { TICKET_STATUS } from './ticketLabels';

export const TicketStatusBadge: React.FC<{ status: TicketStatus }> = ({ status }) => (
  <Badge tone={TICKET_STATUS[status].tone} dot>
    {TICKET_STATUS[status].label}
  </Badge>
);

/** Only high priority is flagged; normal and low would just add noise to every card. */
export const HighPriorityBadge: React.FC<{ priority: TicketPriority }> = ({ priority }) =>
  priority === 'HIGH' ? (
    <Badge tone="danger" icon={<ArrowUp className="w-3 h-3" aria-hidden="true" />}>
      <Trans>Ưu tiên cao</Trans>
    </Badge>
  ) : null;
