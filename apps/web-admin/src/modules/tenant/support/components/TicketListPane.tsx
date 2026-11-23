import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Plus } from 'lucide-react';
import type { TicketSummary } from '@/api/tickets';
import { Button } from '@/components/ui/Button';
import { QueryState } from '@/components/ui/QueryState';
import { Badge } from '@/components/ui/Badge';
import { TicketStatusBadge } from '@/components/domain/TicketBadges';
import { ticketCode } from '@/components/domain/ticketLabels';
import { useMyTickets, useTicketQuota } from '@/hooks/queries/tenant/useSupportTickets';
import { formatInboxTime } from '@/utils/format';
import { inScope, matchesQuery, readScope, type TicketScope } from '../filters';

const Row = ({
  ticket,
  selected,
  search,
}: {
  ticket: TicketSummary;
  selected: boolean;
  search: string;
}) => (
  <li>
    <Link
      to={{ pathname: `/app/support/${ticket.id}`, search }}
      aria-current={selected ? 'page' : undefined}
      className={`relative flex flex-col gap-1.5 border-b border-line px-5 py-3 no-underline hover:bg-surface-sunken ${
        selected
          ? 'bg-brand-soft/70 before:absolute before:inset-y-0 before:left-0 before:w-[3px] before:bg-brand'
          : ''
      }`}
    >
      <span className="flex items-center justify-between gap-2 text-[11px] tabular-nums text-ink-muted">
        <span className="font-mono font-bold">{ticketCode(ticket.id)}</span>
        <span>{formatInboxTime(ticket.updatedAt)}</span>
      </span>
      <span className="truncate text-sm font-semibold text-ink">{ticket.title}</span>
      <span className="flex flex-wrap items-center gap-1.5">
        <TicketStatusBadge status={ticket.status} />
        {ticket.status === 'RESOLVED' && (
          <Badge tone="warning">
            <Trans>Chờ bạn xác nhận</Trans>
          </Badge>
        )}
        {ticket.status !== 'RESOLVED' &&
          ticket.status !== 'CLOSED' &&
          ticket.lastMessageBy === 'ADMIN' && (
            <Badge tone="brand" dot>
              <Trans>Có phản hồi mới</Trans>
            </Badge>
          )}
      </span>
    </Link>
  </li>
);

const QuotaBar = () => {
  const { t } = useLingui();
  const { data: quota } = useTicketQuota();
  if (!quota) return null;
  const left = Math.max(0, quota.activeLimit - quota.activeCount);
  return (
    <div className="flex flex-col gap-1.5 px-5 pb-3">
      <span className="flex items-baseline justify-between text-xs">
        <span className="font-semibold text-ink">
          <span className="tabular-nums">
            {quota.activeCount}/{quota.activeLimit}
          </span>{' '}
          <Trans>yêu cầu đang mở</Trans>
        </span>
        <span className="text-ink-muted">
          {left > 0 ? t`Mở thêm được ${left}` : t`Đã đủ giới hạn`}
          {' · '}
          <Trans>còn</Trans>{' '}
          <span className="tabular-nums">{Math.max(0, quota.dailyLimit - quota.createdToday)}</span>{' '}
          <Trans>lượt hôm nay</Trans>
        </span>
      </span>
      <span aria-hidden className="h-1.5 overflow-hidden rounded-full bg-surface-sunken">
        <span
          className="block h-full rounded-full bg-brand"
          style={{ width: `${Math.min(100, (quota.activeCount / quota.activeLimit) * 100)}%` }}
        />
      </span>
    </div>
  );
};

/** Left pane: create button, quota, open/closed filter and the member's tickets. */
export const TicketListPane: React.FC<{ selectedId?: string }> = ({ selectedId }) => {
  const { t } = useLingui();
  const [params, setParams] = useSearchParams();
  const scope = readScope(params);
  const q = params.get('q') ?? '';
  const query = useMyTickets();
  const { data: quota } = useTicketQuota();
  const full =
    !!quota && (quota.activeCount >= quota.activeLimit || quota.createdToday >= quota.dailyLimit);

  const counts = {
    open: query.tickets.filter((t) => inScope(t.status, 'open')).length,
    closed: query.tickets.filter((t) => inScope(t.status, 'closed')).length,
  };
  const shown = query.tickets.filter((t) => inScope(t.status, scope) && matchesQuery(t, q));
  const setScope = (next: TicketScope) => {
    const p = new URLSearchParams(params);
    if (next === 'open') p.delete('scope');
    else p.set('scope', next);
    setParams(p, { replace: true });
  };

  return (
    <section
      aria-label={t`Yêu cầu của tôi`}
      className="flex h-full min-h-0 flex-col border-r border-line bg-surface"
    >
      <div className="flex items-center justify-between gap-3 px-5 pb-3 pt-4">
        <h1 className="m-0 text-lg font-extrabold tracking-[-0.01em] text-ink">
          <Trans>Yêu cầu hỗ trợ</Trans>
        </h1>
        {full ? (
          <Button
            variant="brand"
            size="sm"
            disabled
            title={t`Đã đạt giới hạn tạo yêu cầu`}
            icon={<Plus className="h-4 w-4" />}
          >
            <Trans>Tạo yêu cầu</Trans>
          </Button>
        ) : (
          <Link
            to="/app/support/new"
            className="inline-flex items-center gap-1.5 rounded-xl bg-brand px-4 py-2.5 text-xs font-bold text-on-brand no-underline hover:bg-brand-hover"
          >
            <Plus className="h-4 w-4" aria-hidden />

            <Trans>Tạo yêu cầu</Trans>
          </Link>
        )}
      </div>
      <QuotaBar />
      <div
        role="tablist"
        aria-label={t`Lọc yêu cầu`}
        className="flex gap-2 border-b border-line px-5 pb-3"
      >
        {(['open', 'closed'] as const).map((key) => (
          <button
            key={key}
            type="button"
            role="tab"
            aria-selected={scope === key}
            onClick={() => setScope(key)}
            className={`rounded-full border px-3 py-1.5 text-xs font-semibold ${
              scope === key
                ? 'border-brand bg-brand-soft text-brand-ink'
                : 'border-line-strong text-ink-muted hover:text-ink'
            }`}
          >
            {key === 'open' ? t`Đang mở` : t`Đã đóng`} ·{' '}
            <span className="tabular-nums">{counts[key]}</span>
          </button>
        ))}
      </div>
      {q && (
        <p className="m-0 border-b border-line px-5 py-2 text-xs text-ink-muted">
          <Trans>
            Kết quả cho “{q}” ·{' '}
            <Link
              to={{ search: scope === 'closed' ? '?scope=closed' : '' }}
              className="font-semibold text-brand-ink"
            >
              Bỏ lọc
            </Link>
          </Trans>
        </p>
      )}
      <div className="min-h-0 flex-1 overflow-y-auto">
        <QueryState
          isLoading={query.isLoading}
          error={query.error}
          onRetry={() => void query.refetch()}
          isEmpty={shown.length === 0}
          empty={
            scope === 'open'
              ? {
                  title: t`Chưa có yêu cầu nào đang mở`,
                  description: t`Gặp vấn đề? Bấm “Tạo yêu cầu” để gửi cho bộ phận hỗ trợ.`,
                }
              : { title: t`Chưa có yêu cầu đã đóng` }
          }
        >
          <ul className="m-0 list-none p-0">
            {shown.map((t) => (
              <Row
                key={t.id}
                ticket={t}
                selected={t.id === selectedId}
                search={params.toString() ? `?${params}` : ''}
              />
            ))}
          </ul>
          {query.hasNextPage && (
            <div className="p-4">
              <Button
                variant="secondary"
                size="sm"
                block
                onClick={() => void query.fetchNextPage()}
                disabled={query.isFetchingNextPage}
              >
                {query.isFetchingNextPage ? t`Đang tải…` : t`Xem thêm`}
              </Button>
            </div>
          )}
        </QueryState>
      </div>
    </section>
  );
};
