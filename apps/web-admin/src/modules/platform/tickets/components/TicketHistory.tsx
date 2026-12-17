import { t as tr } from '@lingui/core/macro';
import { t } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { CheckCircle2, ChevronLeft, Clock, History, Lock } from 'lucide-react';
import { TICKET_PAGE_SIZE, type TicketSummary } from '@/api/admin/tickets';
import { RatingStars } from '@/components/domain/RatingStars';
import { ticketCode } from '@/components/domain/ticketLabels';
import { QueryState } from '@/components/ui/QueryState';
import { Select } from '@/components/ui/Select';
import { useFarmsById } from '@/hooks/queries/admin/useFarms';
import { useTicketPage, useTicketStats } from '@/hooks/queries/admin/useSupportTickets';
import { formatDuration, formatTime } from '@/utils/format';
import { CLOSE_LABEL } from '../closeLabels';
import {
  CLOSE_FILTERS,
  HISTORY_PERIODS,
  historyQuery,
  periodStart,
  writeFilters,
  type TicketFilters,
} from '../filters';

const handledIn = (t: TicketSummary) =>
  t.closedAt ? new Date(t.closedAt).getTime() - new Date(t.createdAt).getTime() : null;

const dayMonth = (iso: string | null) => {
  if (!iso) return '—';
  const d = new Date(iso);
  return `${formatTime(iso)} · ${String(d.getDate()).padStart(2, '0')}-${String(d.getMonth() + 1).padStart(2, '0')}`;
};

const CloseReason: React.FC<{ reason: TicketSummary['closeReason'] }> = ({ reason }) => {
  if (reason === 'MEMBER_ACCEPTED')
    return (
      <span className="inline-flex items-center gap-1.5 font-semibold text-brand-ink">
        <CheckCircle2 className="h-3.5 w-3.5" aria-hidden />
        {CLOSE_LABEL.MEMBER_ACCEPTED}
      </span>
    );
  if (reason === 'AUTO')
    return (
      <span className="inline-flex items-center gap-1.5 font-semibold text-ink-muted">
        <Clock className="h-3.5 w-3.5" aria-hidden />
        {CLOSE_LABEL.AUTO}
      </span>
    );
  return (
    <span className="inline-flex items-center gap-1.5 font-semibold text-ink-muted">
      <Lock className="h-3.5 w-3.5" aria-hidden />
      {CLOSE_LABEL.ADMIN}
    </span>
  );
};

const headers = () => [
  t`Mã`,
  t`Đơn`,
  t`Trang trại · Khách`,
  t`Cách đóng`,
  t`Đánh giá`,
  t`Đóng lúc`,
  t`Xử lý trong`,
];

interface TicketHistoryProps {
  filters: TicketFilters;
  onFiltersChange: (patch: Partial<TicketFilters>) => void;
}

/**
 * Closed tickets, full width, for review only: numbers for the chosen period, a filter by how each
 * ticket closed and a paged table. Numbers and tab counts come from the stats endpoint, so they
 * cover the whole period rather than the page on screen; a search narrows only the table.
 */
export const TicketHistory: React.FC<TicketHistoryProps> = ({ filters, onFiltersChange }) => {
  const { t } = useLingui();
  const navigate = useNavigate();
  const query = historyQuery(filters);
  const [page, setPage] = useState(0);
  // Back to the first page whenever the filters change (checked during render, not in an effect).
  const queryKey = JSON.stringify(query);
  const [seenKey, setSeenKey] = useState(queryKey);
  if (seenKey !== queryKey) {
    setSeenKey(queryKey);
    setPage(0);
  }
  const closed = useTicketPage({ status: 'CLOSED', ...query }, page);
  const stats = useTicketStats(periodStart(filters.period));
  const tickets = closed.data?.items ?? [];
  const total = closed.data?.page.totalElements ?? 0;
  const pages = Math.max(1, closed.data?.page.totalPages ?? 1);
  const farms = useFarmsById(tickets.map((t) => t.farmId));
  const params = writeFilters(filters).toString();
  const deskParams = writeFilters({ ...filters, view: 'desk' }).toString();
  const s = stats.data;
  const searching = query.q !== undefined;

  const headline = [
    { value: s ? String(s.closedCount) : '—', label: t`đơn đã đóng` },
    {
      value: s?.avgRating != null ? `${s.avgRating.toFixed(1).replace('.', ',')} ★` : '—',
      label: t`đánh giá trung bình`,
    },
    {
      value: s?.avgHandleMinutes != null ? formatDuration(s.avgHandleMinutes * 60_000) : '—',
      label: t`xử lý trung bình`,
    },
  ];
  const countFor = (key: (typeof CLOSE_FILTERS)[number]['key']) =>
    !s ? null : key === 'ALL' ? s.closedCount : s.byCloseReason[key];
  const first = total === 0 ? 0 : page * TICKET_PAGE_SIZE + 1;
  const last = page * TICKET_PAGE_SIZE + tickets.length;

  return (
    <section
      aria-label={t`Lịch sử đơn hỗ trợ`}
      className="flex h-full min-w-0 min-h-0 flex-1 flex-col overflow-hidden bg-surface"
    >
      <div className="flex shrink-0 flex-wrap items-end justify-between gap-6 px-6 pt-4">
        <div className="flex flex-col gap-1">
          <Link
            to={{ pathname: '/tickets', search: deskParams ? `?${deskParams}` : '' }}
            className="inline-flex w-fit items-center gap-1 text-[13px] text-ink-muted no-underline hover:text-ink"
          >
            <ChevronLeft className="h-4 w-4" aria-hidden />

            <Trans>Đơn hỗ trợ</Trans>
          </Link>
          <h1 className="m-0 text-2xl font-extrabold tracking-[-0.02em] text-ink">
            <Trans>Lịch sử đơn hỗ trợ</Trans>
          </h1>
          <p className="m-0 text-sm text-ink-muted">
            <Trans>Các đơn đã đóng, chỉ để xem lại. Bấm một đơn để mở toàn bộ trao đổi.</Trans>
          </p>
        </div>
        <dl className="m-0 flex items-center gap-5">
          {headline.map((h, i) => (
            <React.Fragment key={h.label}>
              {i > 0 && <span aria-hidden className="h-8 w-px bg-line" />}
              <div className="flex flex-col-reverse items-end">
                <dt className="whitespace-nowrap text-xs text-ink-muted">{h.label}</dt>
                <dd className="m-0 text-lg font-extrabold leading-6 tabular-nums text-ink">
                  {h.value}
                </dd>
              </div>
            </React.Fragment>
          ))}
        </dl>
      </div>

      <div className="mx-6 mt-4 flex shrink-0 items-center justify-between gap-4 border-b border-line">
        <div role="tablist" aria-label={t`Cách đóng`} className="flex gap-6">
          {CLOSE_FILTERS.map((f) => {
            const on = filters.close === f.key;
            const count = searching ? null : countFor(f.key);
            return (
              <button
                key={f.key}
                type="button"
                role="tab"
                aria-selected={on}
                onClick={() => onFiltersChange({ close: f.key })}
                className={`-mb-px flex items-baseline gap-1.5 whitespace-nowrap border-b-2 pb-[11px] pt-2.5 text-[13px] cursor-pointer ${
                  on
                    ? 'border-brand font-bold text-ink'
                    : 'border-transparent font-medium text-ink-muted hover:text-ink'
                }`}
              >
                {f.label}
                {count != null && (
                  <span
                    className={`text-xs font-semibold tabular-nums ${on ? 'text-brand-ink' : 'text-ink-muted'}`}
                  >
                    {count}
                  </span>
                )}
              </button>
            );
          })}
        </div>
        <Select
          aria-label={t`Khoảng thời gian`}
          variant="ghost"
          size="sm"
          align="end"
          leading={<History className="h-3.5 w-3.5" aria-hidden />}
          value={filters.period}
          onChange={(period) => onFiltersChange({ period })}
          options={HISTORY_PERIODS.map((p) => ({ value: p.key, label: p.label }))}
          className="shrink-0 font-semibold"
        />
      </div>

      <div className="min-h-0 flex-1 overflow-y-auto px-6">
        <QueryState
          isLoading={closed.isLoading}
          error={closed.error}
          onRetry={() => void closed.refetch()}
          isEmpty={tickets.length === 0}
          empty={
            searching
              ? {
                  title: t`Không có đơn khớp`,
                  description: t`Không tìm thấy “${{ query: filters.q.trim() }}”.`,
                }
              : { title: t`Không có đơn nào khớp bộ lọc` }
          }
        >
          <table className="w-full border-collapse text-left text-[13px] leading-[18px]">
            <thead className="sticky top-0 z-[1] bg-surface">
              <tr className="text-[11px] font-bold uppercase tracking-[0.05em] text-ink-muted">
                {headers().map((h) => (
                  <th key={h} scope="col" className="border-b border-line px-3 py-2.5 font-bold">
                    {h}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {tickets.map((t) => {
                const d = handledIn(t);
                const href = `/tickets/${t.id}${params ? `?${params}` : ''}`;
                return (
                  <tr
                    key={t.id}
                    onClick={() => navigate(href)}
                    className="cursor-pointer border-b border-line hover:bg-surface-sunken"
                  >
                    <td className="whitespace-nowrap px-3 py-3 font-mono text-xs font-bold text-ink-muted">
                      {ticketCode(t.id)}
                    </td>
                    <td className="px-3 py-3">
                      {/* The row is clickable for the mouse; this link is the keyboard path. */}
                      <Link
                        to={href}
                        onClick={(e) => e.stopPropagation()}
                        className="text-sm font-bold text-ink no-underline hover:underline"
                      >
                        {t.title}
                      </Link>
                    </td>
                    <td className="px-3 py-3">
                      <span className="flex flex-col">
                        <span className="text-ink">
                          {farms.get(t.farmId)?.name ?? tr`Trang trại`}
                        </span>
                        <span className="text-xs text-ink-muted">{t.createdByName}</span>
                      </span>
                    </td>
                    <td className="whitespace-nowrap px-3 py-3">
                      <CloseReason reason={t.closeReason} />
                    </td>
                    <td className="whitespace-nowrap px-3 py-3">
                      {t.rating != null ? (
                        <span className="inline-flex items-center">
                          <RatingStars value={t.rating} />
                          <span className="ml-1.5 font-bold tabular-nums text-ink">{t.rating}</span>
                        </span>
                      ) : (
                        <span className="text-ink-muted">
                          <Trans>Không có</Trans>
                        </span>
                      )}
                    </td>
                    <td className="whitespace-nowrap px-3 py-3 tabular-nums text-ink-muted">
                      {dayMonth(t.closedAt)}
                    </td>
                    <td className="whitespace-nowrap px-3 py-3 tabular-nums text-ink">
                      {d !== null ? formatDuration(d) : '—'}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </QueryState>
      </div>

      <div className="flex shrink-0 items-center justify-between gap-4 border-t border-line px-6 py-3 text-[13px] text-ink-muted">
        <span>
          <Trans>
            Hiển thị{' '}
            <strong className="tabular-nums text-ink">
              {first}–{last}
            </strong>{' '}
            trên <strong className="tabular-nums text-ink">{total}</strong> đơn
          </Trans>
        </span>
        <span className="flex items-center gap-4">
          <button
            type="button"
            onClick={() => setPage((p) => p - 1)}
            disabled={page === 0}
            className="font-bold text-brand-ink cursor-pointer hover:underline disabled:cursor-default disabled:font-normal disabled:text-ink-muted disabled:no-underline"
          >
            <Trans>Trang trước</Trans>
          </button>
          <span className="font-bold tabular-nums text-ink">
            {page + 1} / {pages}
          </span>
          <button
            type="button"
            onClick={() => setPage((p) => p + 1)}
            disabled={page + 1 >= pages}
            className="font-bold text-brand-ink cursor-pointer hover:underline disabled:cursor-default disabled:font-normal disabled:text-ink-muted disabled:no-underline"
          >
            Trang sau
          </button>
        </span>
      </div>
    </section>
  );
};
