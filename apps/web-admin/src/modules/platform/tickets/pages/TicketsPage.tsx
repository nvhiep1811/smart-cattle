import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { useParams, useSearchParams } from 'react-router-dom';
import { LifeBuoy } from 'lucide-react';
import { EmptyState } from '@/components/ui/EmptyState';
import { TicketDetail } from '../components/TicketDetail';
import { TicketHistory } from '../components/TicketHistory';
import { TicketList } from '../components/TicketList';
import { readFilters, writeFilters, type TicketFilters } from '../filters';

// Design: "SmartCattle Bàn hỗ trợ Super Admin" — https://claude.ai/artifact/GHLQTj3GNFXimVG4uSFVRK
// List · ticket on wide screens, one pane at a time on phones. The history is a full-width table;
// opening one of its tickets brings back the list, now showing closed tickets.

export const TicketsPage: React.FC = () => {
  const { t } = useLingui();
  const { ticketId } = useParams();
  const [searchParams, setSearchParams] = useSearchParams();
  const filters = readFilters(searchParams);

  const updateFilters = (patch: Partial<TicketFilters>) =>
    setSearchParams(writeFilters({ ...filters, ...patch }), { replace: true });

  if (filters.view === 'history' && !ticketId) {
    return (
      <div className="h-full flex min-h-0">
        <TicketHistory filters={filters} onFiltersChange={updateFilters} />
      </div>
    );
  }

  return (
    <div className="h-full flex min-h-0">
      <aside
        className={`${ticketId ? 'hidden lg:flex' : 'flex'} w-full lg:w-[380px] shrink-0 flex-col border-r border-line`}
      >
        <TicketList filters={filters} onFiltersChange={updateFilters} selectedId={ticketId} />
      </aside>

      {ticketId ? (
        <TicketDetail key={ticketId} id={ticketId} />
      ) : (
        <div className="hidden lg:flex flex-1 items-center justify-center p-8 bg-surface">
          <EmptyState
            icon={<LifeBuoy className="w-6 h-6" aria-hidden="true" />}
            title={t`Chọn một đơn hỗ trợ`}
            description={t`Trao đổi với khách, tiến trình và thông tin trại sẽ mở ở đây.`}
          />
        </div>
      )}
    </div>
  );
};

export default TicketsPage;
