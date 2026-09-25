import React, { useMemo, useState } from 'react';
import { Link, useLocation, useParams, useSearchParams } from 'react-router-dom';
import { ArrowLeft, Info, Ticket } from 'lucide-react';
import { NEXT_STATUSES, type TicketStatus } from '@/api/admin/tickets';
import { ChatComposer } from '@/components/domain/ChatComposer';
import { ChatThread, type ChatMessage } from '@/components/domain/ChatThread';
import { HighPriorityBadge } from '@/components/domain/TicketBadges';
import { TICKET_CATEGORY, TICKET_STATUS } from '@/components/domain/ticketLabels';
import { EmptyState } from '@/components/ui/EmptyState';
import { QueryState } from '@/components/ui/QueryState';
import { SideSheet } from '@/components/ui/SideSheet';
import { useFarm, useFarmsById } from '@/hooks/queries/admin/useFarms';
import {
  useTicket,
  useTicketActions,
  useTicketMessages,
  useTickets,
} from '@/hooks/queries/admin/useSupportTickets';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { TicketAttributes } from '../components/TicketAttributes';
import { actionErrorText } from '../errors';
import { TicketList } from '../components/TicketList';
import { readFilters, serverStatus, writeFilters, type TicketFilters } from '../filters';

// Design: "Ticket · Phiếu hỗ trợ có trạng thái" — https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW
// Three panes on wide screens (list · ticket · attributes); one pane at a time on phones.

const iconButton =
  'flex p-2 rounded-xl border border-line text-ink-muted hover:text-ink hover:bg-surface-sunken cursor-pointer focus-visible:outline-2 focus-visible:outline-focus';

const shortId = (id: string) => `#${id.slice(0, 6).toUpperCase()}`;

const TicketPane: React.FC<{ id: string }> = ({ id }) => {
  const { user } = usePlatformSession();
  const { search } = useLocation();
  const ticket = useTicket(id);
  const farm = useFarm(ticket.data?.farmId);
  const replies = useTicketMessages(id);
  const actions = useTicketActions(id);
  const [infoOpen, setInfoOpen] = useState(false);
  const [sentCount, setSentCount] = useState(0);
  const farmName = farm.data?.name ?? 'Trang trại';
  const t = ticket.data;

  // The ticket body opens the thread as the customer's first message.
  const messages = useMemo<ChatMessage[]>(
    () =>
      t
        ? [
            {
              id: `${t.id}-body`,
              senderUserId: t.createdBy,
              content: t.content,
              createdAt: t.createdAt,
            },
            ...replies.messages,
          ]
        : [],
    [t, replies.messages],
  );

  const changeStatus = (to: TicketStatus) => t && actions.status.mutate({ to, version: t.version });
  const next = t ? NEXT_STATUSES[t.status] : [];

  return (
    <div className="flex flex-1 min-w-0 min-h-0">
      <section className="flex flex-1 min-w-0 flex-col bg-surface">
        <header className="flex flex-col gap-3 px-4 py-4 sm:px-6 border-b border-line">
          <div className="flex items-center gap-2">
            <Link
              to={`/tickets${search}`}
              className={`${iconButton} lg:hidden`}
              aria-label="Về danh sách ticket"
            >
              <ArrowLeft className="w-4 h-4" />
            </Link>
            <nav aria-label="Vị trí" className="flex-1 min-w-0 text-xs leading-4 text-ink-muted">
              <Link to={`/tickets${search}`} className="text-ink-muted no-underline hover:text-ink">
                Ticket
              </Link>{' '}
              / <span className="font-mono font-bold text-ink">{shortId(id)}</span>
            </nav>
            <button
              type="button"
              onClick={() => setInfoOpen(true)}
              className={`${iconButton} min-[1400px]:hidden`}
              aria-label="Thuộc tính ticket"
            >
              <Info className="w-4 h-4" />
            </button>
          </div>
          {t && (
            <div className="flex flex-col gap-2">
              <h2 className="m-0 font-display text-xl leading-7 font-bold text-ink">{t.title}</h2>
              <div className="flex flex-wrap items-center gap-2 text-xs leading-4 text-ink-muted">
                <label className="sr-only" htmlFor="ticket-status">
                  Đổi trạng thái
                </label>
                <select
                  id="ticket-status"
                  value={t.status}
                  disabled={next.length === 0 || actions.status.isPending}
                  onChange={(e) => changeStatus(e.target.value as TicketStatus)}
                  className="pl-3 pr-8 py-1.5 rounded-full border border-line-strong bg-surface text-xs leading-4 font-bold text-ink cursor-pointer disabled:cursor-default disabled:opacity-80 focus-visible:outline-2 focus-visible:outline-focus"
                >
                  <option value={t.status}>● {TICKET_STATUS[t.status].label}</option>
                  {next.map((s) => (
                    <option key={s} value={s}>
                      Chuyển sang: {TICKET_STATUS[s].label}
                    </option>
                  ))}
                </select>
                <HighPriorityBadge priority={t.priority} />
                <span>
                  {TICKET_CATEGORY[t.category]} · {farmName}
                </span>
              </div>
              {actions.status.error != null && (
                <p role="alert" className="m-0 text-xs leading-4 font-semibold text-danger">
                  {actionErrorText(actions.status.error)}
                </p>
              )}
            </div>
          )}
        </header>

        <QueryState
          isLoading={ticket.isLoading || replies.isLoading}
          error={ticket.error ?? replies.error}
          onRetry={() => {
            void ticket.refetch();
            void replies.refetch();
          }}
        >
          {t && (
            <ChatThread
              customerId={t.createdBy}
              messages={messages}
              customerName={farmName}
              currentUserId={user?.id}
              hasOlder={replies.hasPreviousPage}
              isLoadingOlder={replies.isFetchingPreviousPage}
              onLoadOlder={() => void replies.fetchPreviousPage()}
              stickToBottom={sentCount}
            />
          )}
        </QueryState>

        {t && (
          <div className="px-4 pt-3 pb-4 sm:px-6 border-t border-line">
            <ChatComposer
              recipient={farmName}
              disabledReason={
                t.status === 'CLOSED' ? 'Ticket đã đóng, không thể trả lời thêm.' : undefined
              }
              onSend={async (content) => {
                await actions.reply.mutateAsync(content);
                setSentCount((n) => n + 1);
              }}
              secondary={
                t.status === 'OPEN' || t.status === 'IN_PROGRESS'
                  ? {
                      label: 'Gửi & đánh dấu đã giải quyết',
                      onSend: async (content) => {
                        await actions.replyAndResolve(content);
                        setSentCount((n) => n + 1);
                      },
                    }
                  : undefined
              }
            />
          </div>
        )}
      </section>

      {t && (
        <aside className="relative hidden min-[1400px]:block w-[320px] shrink-0 overflow-y-auto border-l border-line bg-surface px-5 py-6">
          <TicketAttributes
            ticket={t}
            farm={farm.data}
            currentUserId={user?.id}
            actions={actions}
          />
        </aside>
      )}
      {t && (
        <SideSheet
          open={infoOpen}
          onClose={() => setInfoOpen(false)}
          title="Thuộc tính ticket"
          className="min-[1400px]:hidden"
        >
          <TicketAttributes
            ticket={t}
            farm={farm.data}
            currentUserId={user?.id}
            actions={actions}
          />
        </SideSheet>
      )}
    </div>
  );
};

export const TicketsPage: React.FC = () => {
  const { ticketId } = useParams();
  const { search } = useLocation();
  const { user } = usePlatformSession();
  const [searchParams, setSearchParams] = useSearchParams();
  const filters = readFilters(searchParams);
  const list = useTickets(serverStatus(filters.status));
  const farms = useFarmsById(list.tickets.map((t) => t.farmId));

  const updateFilters = (patch: Partial<TicketFilters>) =>
    setSearchParams(writeFilters({ ...filters, ...patch }), { replace: true });

  return (
    <div className="h-full flex min-h-0">
      <aside
        className={`${ticketId ? 'hidden lg:flex' : 'flex'} w-full lg:w-[340px] xl:w-[360px] shrink-0 flex-col border-r border-line bg-ground`}
      >
        <TicketList
          tickets={list.tickets}
          farms={farms}
          currentUserId={user?.id}
          selectedId={ticketId}
          filters={filters}
          onFiltersChange={updateFilters}
          linkSearch={search}
          isLoading={list.isLoading}
          error={list.error}
          onRetry={() => void list.refetch()}
          hasNextPage={list.hasNextPage}
          isFetchingNextPage={list.isFetchingNextPage}
          onLoadMore={() => void list.fetchNextPage()}
        />
      </aside>

      {ticketId ? (
        <TicketPane key={ticketId} id={ticketId} />
      ) : (
        <div className="hidden lg:flex flex-1 items-center justify-center p-8 bg-surface">
          <EmptyState
            icon={<Ticket className="w-6 h-6" aria-hidden="true" />}
            title="Chọn một ticket"
            description="Phiếu hỗ trợ có trạng thái, người phụ trách và mức ưu tiên sẽ mở ở đây."
          />
        </div>
      )}
    </div>
  );
};

export default TicketsPage;
