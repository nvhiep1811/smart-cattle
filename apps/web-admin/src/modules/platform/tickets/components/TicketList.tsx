import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Link } from 'react-router-dom';
import { Building2, ChevronLeft, History, Star } from 'lucide-react';
import type { PlatformFarm } from '@/api/admin/farms';
import type { TicketSummary } from '@/api/admin/tickets';
import { TICKET_IMPACT, ticketCode } from '@/components/domain/ticketLabels';
import { Button } from '@/components/ui/Button';
import { QueryState } from '@/components/ui/QueryState';
import { useFarmsById } from '@/hooks/queries/admin/useFarms';
import { useTickets } from '@/hooks/queries/admin/useSupportTickets';
import { useNow } from '@/hooks/useNow';
import { formatDuration, formatInboxTime } from '@/utils/format';
import { CLOSE_LABEL } from '../closeLabels';
import { DESK_TABS, historyQuery, writeFilters, type TicketFilters } from '../filters';
import { reopenedByMember } from '../reopen';

const HOUR = 3_600_000;

type ChipTone = 'neutral' | 'warning' | 'danger' | 'brand';

const CHIP_TONES: Record<ChipTone, string> = {
  neutral: 'bg-surface-sunken text-ink-muted',
  warning: 'bg-[color-mix(in_srgb,var(--color-warning)_12%,var(--color-surface))] text-warning',
  danger: 'bg-[color-mix(in_srgb,var(--color-danger)_10%,var(--color-surface))] text-danger',
  brand: 'bg-brand-soft text-brand-ink',
};

const Chip: React.FC<{ tone: ChipTone; dot?: boolean; children: React.ReactNode }> = ({
  tone,
  dot,
  children,
}) => (
  <span
    className={`inline-flex items-center gap-1.5 rounded px-2 text-[11px] font-bold leading-5 tabular-nums ${CHIP_TONES[tone]}`}
  >
    {dot && <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-current" />}
    {children}
  </span>
);

/** What the admin needs to know at a glance, per status. */
const RowMeta: React.FC<{ ticket: TicketSummary; now: number }> = ({ ticket, now }) => {
  const { t } = useLingui();
  const high = ticket.priority === 'HIGH';
  switch (ticket.status) {
    case 'OPEN': {
      const waited = now - new Date(ticket.createdAt).getTime();
      return (
        <>
          {high && <Chip tone="danger">{TICKET_IMPACT.HIGH.label}</Chip>}
          <Chip tone={waited > HOUR ? 'warning' : 'neutral'}>
            <Trans>Chờ</Trans> {formatDuration(waited)}
          </Chip>
        </>
      );
    }
    case 'IN_PROGRESS':
      return (
        <>
          {high ? (
            <Chip tone="danger">{TICKET_IMPACT.HIGH.label}</Chip>
          ) : (
            <span className="text-[11px] font-semibold text-ink-muted">
              {TICKET_IMPACT[ticket.priority].label}
            </span>
          )}
          {reopenedByMember(ticket) ? (
            <Chip tone="warning" dot>
              <Trans>Khách báo chưa ổn</Trans>
            </Chip>
          ) : (
            ticket.lastMessageBy === 'MEMBER' && (
              <Chip tone="brand" dot>
                <Trans>Khách vừa trả lời</Trans>
              </Chip>
            )
          )}
          {ticket.reopenCount > 0 && (
            <Chip tone="neutral">
              <Trans>Mở lại</Trans>
              {ticket.reopenCount > 1 ? t` ×${{ reopenCount: ticket.reopenCount }}` : ''}
            </Chip>
          )}
        </>
      );
    case 'RESOLVED': {
      if (!ticket.autoCloseAt) return null;
      const left = new Date(ticket.autoCloseAt).getTime() - now;
      return (
        <Chip tone={left < 12 * HOUR ? 'warning' : 'neutral'}>
          <Trans>Tự đóng sau</Trans> {formatDuration(left)}
        </Chip>
      );
    }
    default:
      return (
        <span className="inline-flex items-center gap-1.5 text-[11px] text-ink-muted">
          {ticket.closeReason ? CLOSE_LABEL[ticket.closeReason] : t`Đã đóng`}
          {ticket.rating != null && (
            <span
              aria-label={t`Đánh giá ${{ rating: ticket.rating }}/5`}
              className="inline-flex items-center gap-0.5 font-bold text-ink"
            >
              <Star className="h-3 w-3 fill-amber-400 text-amber-400" aria-hidden />
              {ticket.rating}
            </span>
          )}
        </span>
      );
  }
};

const Row: React.FC<{
  ticket: TicketSummary;
  farm?: PlatformFarm;
  selected: boolean;
  search: string;
  now: number;
}> = ({ ticket, farm, selected, search, now }) => {
  const { t } = useLingui();
  return (
    <li>
      <Link
        to={{ pathname: `/tickets/${ticket.id}`, search }}
        aria-current={selected ? 'page' : undefined}
        className={`relative flex flex-col gap-1.5 border-b border-line px-5 py-3.5 no-underline hover:bg-surface-sunken ${
          selected
            ? 'bg-brand-soft/60 before:absolute before:inset-y-0 before:left-0 before:w-[3px] before:bg-brand'
            : ''
        }`}
      >
        <span className="flex items-center justify-between gap-2 text-[11px] tabular-nums text-ink-muted">
          <span className="font-mono font-bold">{ticketCode(ticket.id)}</span>
          <span>
            {formatInboxTime(ticket.status === 'CLOSED' ? ticket.closedAt : ticket.updatedAt)}
          </span>
        </span>
        <span className="truncate text-[15px] font-bold leading-5 text-ink">{ticket.title}</span>
        <span className="flex min-w-0 items-center gap-1.5 text-xs text-ink-muted">
          <Building2 className="h-3.5 w-3.5 shrink-0" aria-hidden />
          <span className="truncate">
            {farm?.name ?? t`Trang trại`} · {ticket.createdByName}
          </span>
        </span>
        <span className="flex flex-wrap items-center gap-2">
          <RowMeta ticket={ticket} now={now} />
        </span>
      </Link>
    </li>
  );
};

interface TicketListProps {
  filters: TicketFilters;
  onFiltersChange: (patch: Partial<TicketFilters>) => void;
  selectedId?: string;
}

/**
 * Left pane: "Đơn hỗ trợ" with a link to the history, status tabs with counts and the tickets of the
 * chosen status. Opened from the history, it lists the closed tickets instead. The top bar's search
 * fills `q`, which on the desk looks through every open status.
 */
export const TicketList: React.FC<TicketListProps> = ({ filters, onFiltersChange, selectedId }) => {
  const { t } = useLingui();
  const now = useNow(60_000);
  const history = filters.view === 'history';
  const q = filters.q.trim() || undefined;
  const searchingDesk = !history && q !== undefined;
  // The server matches the search (title, farm name, ticket code); without it the keys are the plain
  // per-status lists the sidebar badge and history share.
  const deskQ = searchingDesk ? q : undefined;
  const open = useTickets('OPEN', { q: deskQ });
  const doing = useTickets('IN_PROGRESS', { q: deskQ });
  const waiting = useTickets('RESOLVED', { q: deskQ });
  const closed = useTickets('CLOSED', history ? historyQuery(filters) : {});
  const byTab = { OPEN: open, IN_PROGRESS: doing, RESOLVED: waiting };
  const list = history ? closed : byTab[filters.tab];
  const shown = searchingDesk
    ? [...open.tickets, ...doing.tickets, ...waiting.tickets]
    : list.tickets;
  const farms = useFarmsById(shown.map((t) => t.farmId));
  const desk = [open, doing, waiting];
  const matched = open.total + doing.total + waiting.total;
  const params = writeFilters(filters).toString();
  const search = params ? `?${params}` : '';
  const historySearch = writeFilters({ ...filters, view: 'history' }).toString();

  return (
    <section
      aria-label={t`Danh sách đơn hỗ trợ`}
      className="flex h-full min-h-0 flex-col bg-surface"
    >
      {history ? (
        <div className="flex items-start gap-2 border-b border-line px-4 pb-3.5 pt-4">
          <Link
            to={{ pathname: '/tickets', search: `?${historySearch}` }}
            aria-label={t`Về bảng lịch sử`}
            className="mt-0.5 flex rounded-lg p-1 text-ink-muted hover:bg-surface-sunken hover:text-ink"
          >
            <ChevronLeft className="h-5 w-5" aria-hidden />
          </Link>
          <div className="flex flex-col gap-0.5">
            <h1 className="m-0 text-lg font-extrabold tracking-[-0.02em] text-ink">
              <Trans>Lịch sử</Trans>
            </h1>
            <span className="text-xs text-ink-muted">
              <span className="tabular-nums">{closed.total}</span> <Trans>yêu cầu đã đóng</Trans>
            </span>
          </div>
        </div>
      ) : (
        <>
          <div className="flex items-center justify-between gap-3 px-5 pb-2 pt-4">
            <h1 className="m-0 text-lg font-extrabold tracking-[-0.02em] text-ink">
              <Trans>Đơn hỗ trợ</Trans>
            </h1>
            <Link
              to={{ pathname: '/tickets', search: `?${historySearch}` }}
              className="inline-flex items-center gap-1.5 rounded-lg px-2 py-1 text-[13px] text-ink-muted no-underline hover:bg-surface-sunken hover:text-ink"
            >
              <History className="h-4 w-4" aria-hidden />

              <Trans>Lịch sử</Trans>
            </Link>
          </div>
          {searchingDesk ? (
            <p className="m-0 border-b border-line px-5 py-3 text-xs text-ink-muted">
              <strong className="tabular-nums text-ink">{matched}</strong> <Trans>đơn khớp “</Trans>
              {filters.q}
              <Trans>” trong mọi trạng thái ·</Trans>{' '}
              <button
                type="button"
                onClick={() => onFiltersChange({ q: '' })}
                className="font-semibold text-brand-ink cursor-pointer hover:underline"
              >
                <Trans>Bỏ lọc</Trans>
              </button>
            </p>
          ) : (
            <div
              role="tablist"
              aria-label={t`Trạng thái`}
              className="grid grid-cols-3 border-b border-line"
            >
              {DESK_TABS.map((tab) => {
                const on = filters.tab === tab.key;
                return (
                  <button
                    key={tab.key}
                    type="button"
                    role="tab"
                    aria-selected={on}
                    onClick={() => onFiltersChange({ tab: tab.key })}
                    className={`relative flex items-center justify-center gap-1.5 whitespace-nowrap py-2.5 text-[13px] cursor-pointer ${
                      on
                        ? 'font-bold text-ink after:absolute after:inset-x-0 after:bottom-[-1px] after:h-0.5 after:bg-brand'
                        : 'font-medium text-ink-muted hover:text-ink'
                    }`}
                  >
                    {tab.label}
                    <span className={`tabular-nums ${on ? 'text-brand-ink' : 'text-ink-muted'}`}>
                      {byTab[tab.key].total}
                    </span>
                  </button>
                );
              })}
            </div>
          )}
        </>
      )}

      <div className="min-h-0 flex-1 overflow-y-auto">
        <QueryState
          isLoading={searchingDesk ? desk.some((l) => l.isLoading) : list.isLoading}
          error={searchingDesk ? desk.find((l) => l.error)?.error : list.error}
          onRetry={() => (searchingDesk ? desk : [list]).forEach((l) => void l.refetch())}
          isEmpty={shown.length === 0}
          empty={
            filters.q
              ? {
                  title: t`Không có đơn khớp`,
                  description: t`Không tìm thấy “${{ search: filters.q }}”.`,
                }
              : history
                ? { title: t`Chưa có đơn đã đóng` }
                : { title: t`Không có đơn nào ở đây`, description: t`Đơn mới sẽ hiện ở tab Mới.` }
          }
        >
          <ul className="m-0 list-none p-0">
            {shown.map((t) => (
              <Row
                key={t.id}
                ticket={t}
                farm={farms.get(t.farmId)}
                selected={t.id === selectedId}
                search={search}
                now={now}
              />
            ))}
          </ul>
          {list.hasNextPage && !searchingDesk && (
            <div className="p-4">
              <Button
                variant="secondary"
                size="sm"
                block
                onClick={() => void list.fetchNextPage()}
                disabled={list.isFetchingNextPage}
              >
                {list.isFetchingNextPage ? t`Đang tải…` : t`Tải thêm`}
              </Button>
            </div>
          )}
        </QueryState>
      </div>
    </section>
  );
};
