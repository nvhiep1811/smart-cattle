import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { Plus } from 'lucide-react';
import type { TicketSummary } from '@/api/tickets';
import { Button } from '@/components/ui/Button';
import { Tooltip } from '@/components/ui/Tooltip';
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

// The open-ticket quota as one small ring (3/3); the numbers in words live in its tooltip.
const QuotaRing = () => {
  const { t } = useLingui();
  const { data: quota } = useTicketQuota();
  if (!quota) return null;
  const open = quota.activeCount;
  const cap = quota.activeLimit;
  const today = Math.max(0, quota.dailyLimit - quota.createdToday);
  const full = open >= cap || today === 0;
  const share = cap > 0 ? Math.min(1, open / cap) : 0;
  const r = 7;
  const c = 2 * Math.PI * r;
  return (
    <Tooltip label={t`${open}/${cap} yêu cầu đang mở · còn ${today} lượt hôm nay`} align="end">
      <span
        tabIndex={0}
        aria-label={t`${open}/${cap} yêu cầu đang mở · còn ${today} lượt hôm nay`}
        className="inline-flex items-center gap-1.5 rounded-md text-xs font-semibold tabular-nums text-ink-muted focus-visible:outline-2 focus-visible:outline-brand"
      >
        <svg viewBox="0 0 18 18" width={16} height={16} aria-hidden className="-rotate-90">
          <circle
            cx="9"
            cy="9"
            r={r}
            fill="none"
            stroke="var(--color-line-strong)"
            strokeWidth="2.5"
          />
          <circle
            cx="9"
            cy="9"
            r={r}
            fill="none"
            stroke={full ? 'var(--color-warning)' : 'var(--color-brand)'}
            strokeWidth="2.5"
            strokeLinecap="round"
            strokeDasharray={`${share * c} ${c}`}
          />
        </svg>
        {open}/{cap}
      </span>
    </Tooltip>
  );
};

/** Left pane: title and create button, then one tab bar (open/closed, quota ring) and the member's tickets. */
export const TicketListPane: React.FC<{ selectedId?: string }> = ({ selectedId }) => {
  const { t } = useLingui();
  const [params, setParams] = useSearchParams();
  const scope = readScope(params);
  const q = params.get('q') ?? '';
  const query = useMyTickets();
  const { data: quota } = useTicketQuota();
  const full =
    !!quota && (quota.activeCount >= quota.activeLimit || quota.createdToday >= quota.dailyLimit);
  const openCap = quota?.activeLimit ?? 0;
  const fullReason =
    quota && quota.activeCount >= openCap
      ? t`Đã đủ ${openCap} yêu cầu đang mở`
      : t`Hết lượt tạo hôm nay`;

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
          // aria-disabled, not disabled: a disabled button gets no hover, so its reason would never show.
          <Tooltip label={fullReason} align="end">
            <button
              type="button"
              aria-disabled
              aria-label={fullReason}
              className="inline-flex h-9 cursor-not-allowed items-center gap-1.5 rounded-[10px] border-0 bg-brand px-3.5 text-[13px] font-bold text-on-brand opacity-45"
            >
              <Plus className="h-4 w-4" aria-hidden />
              <Trans>Tạo yêu cầu</Trans>
            </button>
          </Tooltip>
        ) : (
          <Link
            to="/app/support/new"
            className="inline-flex h-9 items-center gap-1.5 rounded-[10px] bg-brand px-3.5 text-[13px] font-bold text-on-brand no-underline hover:bg-brand-hover"
          >
            <Plus className="h-4 w-4" aria-hidden />
            <Trans>Tạo yêu cầu</Trans>
          </Link>
        )}
      </div>
      {/* One bar: the tabs' underline sits on the full-width hairline, the quota ring on the same centre line. */}
      <div className="flex h-11 shrink-0 items-stretch gap-5 border-b border-line px-5">
        <div role="tablist" aria-label={t`Lọc yêu cầu`} className="flex items-stretch gap-5">
          {(['open', 'closed'] as const).map((key) => (
            <button
              key={key}
              type="button"
              role="tab"
              aria-selected={scope === key}
              onClick={() => setScope(key)}
              className={`-mb-px inline-flex h-[calc(100%+1px)] cursor-pointer items-center gap-1.5 border-0 border-b-2 bg-transparent px-0 text-[13px] ${
                scope === key
                  ? 'border-brand font-bold text-ink'
                  : 'border-transparent font-semibold text-ink-muted hover:text-ink'
              }`}
            >
              {key === 'open' ? t`Đang mở` : t`Đã đóng`}
              <span className="tabular-nums text-ink-muted">{counts[key]}</span>
            </button>
          ))}
        </div>
        <span className="ml-auto flex items-center">
          <QuotaRing />
        </span>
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
