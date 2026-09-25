import React, { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { Search } from 'lucide-react';
import type { PlatformFarm } from '@/api/admin/farms';
import type { TicketCategory, TicketSummary } from '@/api/admin/tickets';
import { HighPriorityBadge, TicketStatusBadge } from '@/components/domain/TicketBadges';
import { TICKET_CATEGORY } from '@/components/domain/ticketLabels';
import { Avatar } from '@/components/ui/Avatar';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { QueryState } from '@/components/ui/QueryState';
import { formatInboxTime } from '@/utils/format';
import { STATUS_FILTERS, type StatusFilter, type TicketFilters, type TicketTab } from '../filters';

const TABS: { key: TicketTab; label: string }[] = [
  { key: 'all', label: 'Tất cả' },
  { key: 'mine', label: 'Của tôi' },
  { key: 'unassigned', label: 'Chưa giao' },
];

const fold = (text: string) =>
  text
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .replace(/đ/gi, 'd')
    .toLowerCase();

const selectClass =
  'min-w-0 flex-1 px-3 py-2 rounded-xl border border-line-strong bg-surface text-xs leading-4 font-semibold text-ink focus-visible:outline-2 focus-visible:outline-focus';

interface TicketListProps {
  tickets: TicketSummary[];
  farms: Map<string, PlatformFarm>;
  currentUserId?: string;
  selectedId?: string;
  filters: TicketFilters;
  onFiltersChange: (next: Partial<TicketFilters>) => void;
  linkSearch: string;
  isLoading: boolean;
  error: unknown;
  onRetry: () => void;
  hasNextPage: boolean;
  isFetchingNextPage: boolean;
  onLoadMore: () => void;
}

export const TicketList: React.FC<TicketListProps> = ({
  tickets,
  farms,
  currentUserId,
  selectedId,
  filters,
  onFiltersChange,
  linkSearch,
  isLoading,
  error,
  onRetry,
  hasNextPage,
  isFetchingNextPage,
  onLoadMore,
}) => {
  const [search, setSearch] = useState('');

  // Status "Chưa đóng", tab and category are filtered here: the API only filters one status.
  const visible = useMemo(() => {
    const needle = fold(search.trim());
    return tickets.filter(
      (t) =>
        (filters.status !== 'UNCLOSED' || t.status !== 'CLOSED') &&
        (filters.category === 'ALL' || t.category === filters.category) &&
        (filters.tab !== 'mine' || t.assignedAdminId === currentUserId) &&
        (filters.tab !== 'unassigned' || t.assignedAdminId == null) &&
        (!needle ||
          fold(t.title).includes(needle) ||
          fold(farms.get(t.farmId)?.name ?? '').includes(needle)),
    );
  }, [tickets, farms, filters, search, currentUserId]);
  const highCount = visible.filter((t) => t.priority === 'HIGH').length;

  return (
    <div className="flex flex-col min-h-0 h-full">
      <div className="flex flex-col gap-3 px-4 pt-6 pb-3 sm:px-5 border-b border-line">
        <div className="flex flex-col gap-0.5">
          <h1 className="m-0 font-display text-2xl leading-8 font-bold text-ink">Ticket</h1>
          <span className="text-xs leading-4 text-ink-muted">
            <strong className="font-bold text-ink">{visible.length}</strong> ticket
            {highCount > 0 && (
              <>
                {' '}
                · <strong className="font-bold text-danger">{highCount}</strong> ưu tiên cao
              </>
            )}
          </span>
        </div>

        <label className="relative flex items-center">
          <span className="sr-only">Tìm ticket theo tiêu đề hoặc trang trại</span>
          <Search
            className="absolute left-3.5 w-4 h-4 text-ink-muted pointer-events-none"
            aria-hidden="true"
          />
          <input
            type="search"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Tìm tiêu đề, trang trại…"
            className="w-full pl-10 pr-3.5 py-2.5 rounded-2xl bg-surface-sunken border border-transparent text-sm leading-5 text-ink placeholder:text-ink-muted focus-visible:outline-2 focus-visible:outline-focus focus-visible:bg-surface focus-visible:border-line-strong"
          />
        </label>

        <div
          role="tablist"
          aria-label="Phụ trách"
          className="flex gap-1 p-1 rounded-2xl bg-surface-sunken"
        >
          {TABS.map((t) => (
            <button
              key={t.key}
              type="button"
              role="tab"
              aria-selected={filters.tab === t.key}
              onClick={() => onFiltersChange({ tab: t.key })}
              className={`flex-1 px-3 py-1.5 rounded-xl text-xs leading-4 font-bold cursor-pointer transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                filters.tab === t.key
                  ? 'bg-surface text-ink shadow-sm'
                  : 'text-ink-muted hover:text-ink'
              }`}
            >
              {t.label}
            </button>
          ))}
        </div>

        <div className="flex gap-2">
          <select
            aria-label="Lọc theo trạng thái"
            value={filters.status}
            onChange={(e) => onFiltersChange({ status: e.target.value as StatusFilter })}
            className={selectClass}
          >
            {STATUS_FILTERS.map((s) => (
              <option key={s.key} value={s.key}>
                Trạng thái: {s.label}
              </option>
            ))}
          </select>
          <select
            aria-label="Lọc theo loại"
            value={filters.category}
            onChange={(e) =>
              onFiltersChange({ category: e.target.value as TicketCategory | 'ALL' })
            }
            className={selectClass}
          >
            <option value="ALL">Loại: Tất cả</option>
            {(Object.keys(TICKET_CATEGORY) as TicketCategory[]).map((c) => (
              <option key={c} value={c}>
                Loại: {TICKET_CATEGORY[c]}
              </option>
            ))}
          </select>
        </div>
      </div>

      <div className="relative flex-1 min-h-0 overflow-y-auto px-2 py-3 sm:px-3">
        <QueryState
          isLoading={isLoading}
          error={error}
          onRetry={onRetry}
          isEmpty={tickets.length === 0}
          empty={{
            title: 'Chưa có ticket nào',
            description: 'Ticket do chủ trại hoặc nhân viên gửi từ ứng dụng sẽ hiện ở đây.',
          }}
        >
          {visible.length === 0 ? (
            <p className="m-0 px-3 py-6 text-sm leading-5 text-ink-muted text-center">
              Không có ticket nào khớp bộ lọc.
            </p>
          ) : (
            <ul className="m-0 p-0 list-none flex flex-col gap-2">
              {visible.map((t) => {
                const farmName = farms.get(t.farmId)?.name ?? 'Đang tải trang trại…';
                const active = t.id === selectedId;
                const assignee =
                  t.assignedAdminId == null
                    ? 'Chưa phân công'
                    : t.assignedAdminId === currentUserId
                      ? 'Bạn'
                      : 'Quản trị viên khác';
                return (
                  <li key={t.id}>
                    <Link
                      to={`/tickets/${t.id}${linkSearch}`}
                      aria-current={active ? 'page' : undefined}
                      className={`flex flex-col gap-2.5 p-3.5 rounded-2xl border no-underline transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                        active
                          ? 'border-brand/40 bg-brand-soft'
                          : 'border-line bg-surface hover:border-line-strong hover:bg-surface-sunken'
                      }`}
                    >
                      <div className="flex gap-3 items-start">
                        <Avatar name={farms.get(t.farmId)?.name ?? '?'} size={36} />
                        <div className="flex flex-col gap-0.5 min-w-0">
                          <span className="text-sm leading-5 font-bold text-ink line-clamp-2">
                            {t.title}
                          </span>
                          <span className="text-xs leading-4 text-ink-muted truncate">
                            {farmName}
                          </span>
                        </div>
                      </div>
                      <div className="flex flex-wrap gap-1.5">
                        <TicketStatusBadge status={t.status} />
                        <Badge>{TICKET_CATEGORY[t.category]}</Badge>
                        <HighPriorityBadge priority={t.priority} />
                      </div>
                      <div className="flex items-center justify-between gap-2 pt-2 border-t border-line text-[11px] leading-4">
                        <span
                          className={
                            t.assignedAdminId == null
                              ? 'text-ink-muted italic'
                              : 'font-semibold text-ink'
                          }
                        >
                          {assignee}
                        </span>
                        <time dateTime={t.updatedAt} className="text-ink-muted whitespace-nowrap">
                          {formatInboxTime(t.updatedAt)}
                        </time>
                      </div>
                    </Link>
                  </li>
                );
              })}
            </ul>
          )}
          {hasNextPage && (
            <div className="flex justify-center pt-3">
              <Button
                variant="secondary"
                size="sm"
                onClick={onLoadMore}
                disabled={isFetchingNextPage}
              >
                {isFetchingNextPage ? 'Đang tải…' : 'Tải thêm ticket'}
              </Button>
            </div>
          )}
        </QueryState>
      </div>
    </div>
  );
};
