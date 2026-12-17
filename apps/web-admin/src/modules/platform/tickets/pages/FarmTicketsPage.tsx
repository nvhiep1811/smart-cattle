import { t as tr } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { Building2, ChevronLeft, Star } from 'lucide-react';
import { TICKET_PAGE_SIZE, type TicketStatus } from '@/api/admin/tickets';
import { MEMBER_ROLE, ticketCode } from '@/components/domain/ticketLabels';
import { QueryState } from '@/components/ui/QueryState';
import { panelClass } from '@/components/ui/classes';
import { useFarm } from '@/hooks/queries/admin/useFarms';
import { useTicketPage, useTicketStats } from '@/hooks/queries/admin/useSupportTickets';
import { PlatformCanvas } from '@/layouts/platform/PlatformCanvas';
import { formatTime } from '@/utils/format';
import { DESK_STATUS } from '../statusLabels';
import { currentTicketData, ticketRange } from '../ticketRange';

// Design: "SmartCattle Bàn hỗ trợ Super Admin" · FarmTickets — https://claude.ai/artifact/GHLQTj3GNFXimVG4uSFVRK
// Every ticket of one farm, opened from "Xem tất cả đơn của trại" in a conversation's side panel.

type Tab = 'ALL' | TicketStatus;

const TABS: { key: Tab; label: string }[] = [
  {
    key: 'ALL',
    get label() {
      return t`Tất cả`;
    },
  },
  ...(['OPEN', 'IN_PROGRESS', 'RESOLVED', 'CLOSED'] as const).map((key) => ({
    key,
    get label() {
      return DESK_STATUS[key].label;
    },
  })),
];

const headers = () => [t`Mã`, t`Đơn`, t`Khách gửi`, t`Trạng thái`, t`Cập nhật`, t`Đánh giá`];

/** "09:41 · hôm nay", "12:10 · 24-09". */
const updatedText = (iso: string) => {
  const d = new Date(iso);
  const today = new Date().toDateString() === d.toDateString();
  const day = today
    ? t`hôm nay`
    : `${String(d.getDate()).padStart(2, '0')}-${String(d.getMonth() + 1).padStart(2, '0')}`;
  return `${formatTime(iso)} · ${day}`;
};

/** Where "back" goes: the conversation that linked here, else the desk. */
interface BackState {
  from?: string;
  label?: string;
}

export const FarmTicketsPage: React.FC = () => {
  const { t } = useLingui();
  const { farmId = '' } = useParams();
  const navigate = useNavigate();
  const back = (useLocation().state ?? {}) as BackState;
  const [searchParams, setSearchParams] = useSearchParams();
  const raw = searchParams.get('status') as Tab | null;
  const tab: Tab = raw && TABS.some((t) => t.key === raw) ? raw : 'ALL';
  const [page, setPage] = useState(0);
  const scope = `${farmId}:${tab}`;
  const [seenScope, setSeenScope] = useState(scope);
  if (seenScope !== scope) {
    setSeenScope(scope);
    setPage(0);
  }

  const farm = useFarm(farmId);
  const stats = useTicketStats(undefined, farmId);
  // size 1: only the totals are read, for the tab counts and the "đơn đang mở" number.
  const counts = {
    ALL: useTicketPage({ farmId }, 0, 1),
    OPEN: useTicketPage({ farmId, status: 'OPEN' }, 0, 1),
    IN_PROGRESS: useTicketPage({ farmId, status: 'IN_PROGRESS' }, 0, 1),
    RESOLVED: useTicketPage({ farmId, status: 'RESOLVED' }, 0, 1),
    CLOSED: useTicketPage({ farmId, status: 'CLOSED' }, 0, 1),
  };
  const countOf = (key: Tab) => currentTicketData(counts[key])?.page.totalElements;
  const list = useTicketPage({ farmId, status: tab === 'ALL' ? undefined : tab }, page);
  // Never label rows from a placeholder with the new farm, filter or page number.
  const data = currentTicketData(list);
  const tickets = data?.items ?? [];
  const total = data?.page.totalElements ?? 0;
  const pages = Math.max(1, data?.page.totalPages ?? 1);
  const {
    page: validPage,
    first,
    last,
  } = ticketRange(page, TICKET_PAGE_SIZE, tickets.length, data?.page.totalPages);
  if (seenScope === scope && validPage !== page) setPage(validPage);

  const openCount = (['OPEN', 'IN_PROGRESS', 'RESOLVED'] as const).every(
    (k) => countOf(k) !== undefined,
  )
    ? (countOf('OPEN') ?? 0) + (countOf('IN_PROGRESS') ?? 0) + (countOf('RESOLVED') ?? 0)
    : null;
  const s = stats.data;
  const headline = [
    { value: openCount ?? '—', label: t`đơn đang mở`, brand: true },
    { value: s ? s.closedCount : '—', label: t`đơn đã đóng` },
    {
      value: s?.avgRating != null ? `${s.avgRating.toFixed(1).replace('.', ',')} ★` : '—',
      label: t`đánh giá trung bình`,
    },
  ];
  const f = farm.data;
  const title = f?.name ? t`Đơn hỗ trợ của ${{ farmName: f.name }}` : t`Đơn hỗ trợ của trang trại`;
  const meta = [f?.provinceName, f?.address].filter(Boolean).join(' · ');

  return (
    <PlatformCanvas label={title}>
      <section
        aria-label={title}
        className={`${panelClass} flex h-full min-h-0 min-w-0 flex-1 flex-col bg-surface`}
      >
        <div className="flex shrink-0 flex-wrap items-end justify-between gap-6 px-6 pb-3.5 pt-[18px]">
          <div className="flex min-w-0 flex-col gap-1">
            <Link
              to={back.from ?? '/tickets'}
              className="inline-flex w-fit items-center gap-1 text-xs font-semibold text-ink-muted no-underline hover:text-ink"
            >
              <ChevronLeft className="h-4 w-4" aria-hidden />
              {back.label ?? t`Đơn hỗ trợ`}
            </Link>
            <div className="flex items-center gap-3">
              <span
                aria-hidden
                className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-brand-soft text-brand-ink"
              >
                <Building2 className="h-5 w-5" />
              </span>
              <div className="flex min-w-0 flex-col">
                <h1 className="m-0 truncate text-[22px] font-extrabold leading-7 tracking-[-0.02em] text-ink">
                  {f?.name ?? t`Trang trại`}
                </h1>
                <span className="truncate text-[13px] leading-[18px] text-ink-muted">
                  {meta || '—'}
                </span>
              </div>
            </div>
          </div>
          <dl className="m-0 flex items-center gap-5">
            {headline.map((h, i) => (
              <React.Fragment key={h.label}>
                {i > 0 && <span aria-hidden className="h-8 w-px bg-line" />}
                <div className="flex flex-col-reverse items-end">
                  <dt className="whitespace-nowrap text-xs text-ink-muted">{h.label}</dt>
                  <dd
                    className={`m-0 text-lg font-extrabold leading-6 tabular-nums ${h.brand ? 'text-brand-ink' : 'text-ink'}`}
                  >
                    {h.value}
                  </dd>
                </div>
              </React.Fragment>
            ))}
          </dl>
        </div>

        <div className="flex shrink-0 items-center justify-between gap-4 border-b border-line px-6">
          <div role="tablist" aria-label={t`Trạng thái đơn`} className="flex gap-6">
            {TABS.map((t) => {
              const on = tab === t.key;
              const count = countOf(t.key);
              return (
                <button
                  key={t.key}
                  type="button"
                  role="tab"
                  aria-selected={on}
                  onClick={() =>
                    setSearchParams(t.key === 'ALL' ? {} : { status: t.key }, {
                      replace: true,
                      state: back,
                    })
                  }
                  className={`-mb-px flex items-baseline gap-1.5 whitespace-nowrap border-b-2 pb-[11px] pt-2.5 text-[13px] cursor-pointer ${
                    on
                      ? 'border-brand font-bold text-ink'
                      : 'border-transparent font-medium text-ink-muted hover:text-ink'
                  }`}
                >
                  {t.label}
                  {count !== undefined && (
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
          <span className="text-xs text-ink-muted">
            <Trans>Mới cập nhật trước</Trans>
          </span>
        </div>

        <div className="min-h-0 flex-1 overflow-y-auto px-6">
          <QueryState
            isLoading={list.isLoading || list.isPlaceholderData}
            error={list.error}
            onRetry={() => void list.refetch()}
            isEmpty={tickets.length === 0}
            empty={{ title: t`Không có đơn nào ở đây` }}
          >
            <table className="w-full border-collapse text-left text-[13px] leading-[18px]">
              <thead className="sticky top-0 z-[1]">
                <tr className="text-[11px] font-bold uppercase tracking-[0.05em] text-ink-muted">
                  {headers().map((h) => (
                    <th
                      key={h}
                      scope="col"
                      className="whitespace-nowrap border-b border-line bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))] px-3 py-2.5 font-bold"
                    >
                      {h}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {tickets.map((t) => {
                  const href = `/tickets/${t.id}`;
                  const status = DESK_STATUS[t.status];
                  return (
                    <tr
                      key={t.id}
                      onClick={() => navigate(href)}
                      className="cursor-pointer border-b border-line hover:bg-surface-sunken"
                    >
                      <td className="whitespace-nowrap px-3 py-3 font-mono text-xs font-bold text-ink-muted">
                        {ticketCode(t.id)}
                      </td>
                      <td className="w-full max-w-0 px-3 py-3">
                        {/* The row is clickable for the mouse; this link is the keyboard path. */}
                        <Link
                          to={href}
                          onClick={(e) => e.stopPropagation()}
                          className="block truncate font-bold text-ink no-underline hover:underline"
                        >
                          {t.title}
                        </Link>
                      </td>
                      <td className="whitespace-nowrap px-3 py-3">
                        <span className="flex flex-col">
                          <span className="text-ink">{t.createdByName}</span>
                          <span className="text-xs text-ink-muted">
                            {t.createdByRole
                              ? MEMBER_ROLE[t.createdByRole]
                              : tr`Không còn trong trại`}
                          </span>
                        </span>
                      </td>
                      <td className="whitespace-nowrap px-3 py-3">
                        <span className="inline-flex items-center gap-[7px] font-semibold text-ink">
                          <span aria-hidden className={`h-2 w-2 rounded-full ${status.dot}`} />
                          {status.label}
                        </span>
                      </td>
                      <td className="whitespace-nowrap px-3 py-3 tabular-nums text-ink-muted">
                        {updatedText(
                          t.status === 'CLOSED' && t.closedAt ? t.closedAt : t.updatedAt,
                        )}
                      </td>
                      <td className="whitespace-nowrap px-3 py-3">
                        {t.rating != null ? (
                          <span className="inline-flex items-center gap-1 font-bold tabular-nums text-ink">
                            <Star
                              className="h-3.5 w-3.5 fill-amber-400 text-amber-400"
                              aria-hidden
                            />
                            {t.rating}
                          </span>
                        ) : (
                          <span className="text-ink-muted">
                            <Trans>Chưa có</Trans>
                          </span>
                        )}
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
            {data ? (
              <Trans>
                Hiển thị{' '}
                <strong className="tabular-nums text-ink">
                  {first}–{last}
                </strong>{' '}
                trên <strong className="tabular-nums text-ink">{total}</strong> đơn
              </Trans>
            ) : (
              '—'
            )}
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
              {page + 1} / {data ? pages : '…'}
            </span>
            <button
              type="button"
              onClick={() => setPage((p) => p + 1)}
              disabled={page + 1 >= pages}
              className="font-bold text-brand-ink cursor-pointer hover:underline disabled:cursor-default disabled:font-normal disabled:text-ink-muted disabled:no-underline"
            >
              <Trans>Trang sau</Trans>
            </button>
          </span>
        </div>
      </section>
    </PlatformCanvas>
  );
};

export default FarmTicketsPage;
