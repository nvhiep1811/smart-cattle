import { useLingui } from '@lingui/react/macro';
import { ChevronLeft, ChevronRight, X } from 'lucide-react';
import React from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import type { DirectoryEvent, EventGroup } from '@/api/admin/activity';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { QueryState } from '@/components/ui/QueryState';
import { brandHeaderClass, groupedListClass, panelClass } from '@/components/ui/classes';
import { useDirectoryEvents } from '@/hooks/queries/admin/useActivity';
import { formatDateTime, formatVnd } from '@/utils/format';
import { EVENT_KIND, eventSentence } from '../eventModel';
import { roleLabel } from '../labels';
import { EventRows } from './EventRows';

const SIZE = 30;
type GroupFilter = 'all' | EventGroup;

/**
 * Nhật ký: account, farm and payment events newest first, under their day. Filter by kind in the round filter menu;
 * ?u= or ?f= narrows to one account or farm (opened from their panels). The chosen event opens on the right with who,
 * when, why and links to the account and farm.
 */
export const LogBoard: React.FC = () => {
  const { t } = useLingui();
  const [params, setParams] = useSearchParams();
  const g = params.get('g');
  const group: GroupFilter = g === 'ACCOUNTS' || g === 'FARMS' || g === 'PAYMENTS' ? g : 'all';
  const userId = params.get('u') ?? undefined;
  const farmId = params.get('f') ?? undefined;
  const page = Math.max(0, Number(params.get('page') ?? 0) || 0);
  const chosen = params.get('e');
  const events = useDirectoryEvents({
    userId,
    farmId,
    group: group === 'all' ? undefined : group,
    page,
    size: SIZE,
  });
  const set = (change: Record<string, string | null>) => {
    const next = new URLSearchParams(params);
    for (const [k, v] of Object.entries(change)) {
      if (v) next.set(k, v);
      else next.delete(k);
    }
    setParams(next, { replace: true });
  };
  const items = events.data?.items ?? [];
  const total = events.data?.page.totalElements ?? 0;
  const pages = events.data?.page.totalPages ?? 0;
  const first = page * SIZE + 1;
  const last = Math.min(total, (page + 1) * SIZE);
  const picked = items.find((e) => e.id === chosen) ?? items[0];
  const scope = userId
    ? (items.find((e) => e.userId === userId)?.userName ?? t`Một tài khoản`)
    : farmId
      ? (items.find((e) => e.farmId === farmId)?.farmName ?? t`Một trại`)
      : null;

  return (
    <div className="flex min-h-0 flex-1 flex-col gap-3">
      <div
        role="toolbar"
        aria-label={t`Công cụ nhật ký`}
        className="flex shrink-0 items-center gap-2"
      >
        <FilterMenu
          label={t`Lọc nhật ký`}
          value={group}
          allKey="all"
          align="left"
          onChange={(v) => set({ g: v === 'all' ? null : v, page: null, e: null })}
          options={[
            { key: 'all', label: t`Tất cả` },
            { key: 'ACCOUNTS', label: t`Tài khoản` },
            { key: 'FARMS', label: t`Trang trại` },
            { key: 'PAYMENTS', label: t`Thanh toán` },
          ]}
        />
        {scope && (
          <span className="inline-flex h-9 items-center gap-1 rounded-full bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] pl-3.5 pr-1 text-[13px] font-bold text-brand-ink">
            {scope}
            <button
              type="button"
              aria-label={t`Bỏ lọc ${scope}`}
              onClick={() => set({ u: null, f: null, page: null, e: null })}
              className="flex h-7 w-7 cursor-pointer items-center justify-center rounded-full border-0 bg-transparent text-brand-ink hover:bg-white/60"
            >
              <X className="h-3.5 w-3.5" aria-hidden />
            </button>
          </span>
        )}
      </div>
      <div className="grid min-h-0 flex-1 gap-4 lg:grid-cols-[minmax(0,1fr)_420px]">
        <section
          aria-label={t`Nhật ký`}
          className={`${panelClass} flex min-h-0 flex-col bg-surface`}
        >
          <div className="min-h-0 flex-1 overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
            <QueryState
              isLoading={events.isLoading}
              error={events.error}
              onRetry={() => void events.refetch()}
              isEmpty={!items.length}
              empty={{ title: t`Chưa có sự kiện` }}
            >
              <EventRows events={items} selectedId={picked?.id} onPick={(e) => set({ e: e.id })} />
            </QueryState>
          </div>
          <footer className="flex h-12 shrink-0 items-center justify-between border-t border-line px-4 text-[13px] text-ink-muted">
            <span className="tabular-nums">
              {total ? t`${first}–${last} trong ${total} sự kiện` : t`0 sự kiện`}
            </span>
            <span className="flex gap-1.5">
              <button
                type="button"
                aria-label={t`Trang trước`}
                disabled={page === 0}
                onClick={() => set({ page: page - 1 ? String(page - 1) : null, e: null })}
                className="flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border border-line bg-surface text-ink disabled:cursor-default disabled:opacity-40"
              >
                <ChevronLeft className="h-4 w-4" aria-hidden />
              </button>
              <button
                type="button"
                aria-label={t`Trang sau`}
                disabled={page + 1 >= pages}
                onClick={() => set({ page: String(page + 1), e: null })}
                className="flex h-8 w-8 cursor-pointer items-center justify-center rounded-lg border border-line bg-surface text-ink disabled:cursor-default disabled:opacity-40"
              >
                <ChevronRight className="h-4 w-4" aria-hidden />
              </button>
            </span>
          </footer>
        </section>
        <aside
          aria-label={t`Chi tiết sự kiện`}
          className={`${panelClass} hidden min-h-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))] lg:flex`}
        >
          {picked && <EventDetail event={picked} />}
        </aside>
      </div>
    </div>
  );
};

const Line: React.FC<{ label: string; children: React.ReactNode }> = ({ label, children }) => (
  <div className="flex min-h-11 items-center justify-between gap-4 px-4 py-2.5">
    <span className="shrink-0 text-[13px] text-ink-muted">{label}</span>
    <span className="min-w-0 text-right text-[13.5px] font-semibold text-ink">{children}</span>
  </div>
);

const EventDetail: React.FC<{ event: DirectoryEvent }> = ({ event: e }) => {
  const { t } = useLingui();
  const kind = EVENT_KIND[e.kind];
  const link = 'font-bold text-brand-ink no-underline hover:underline';
  return (
    <>
      <header
        className={`${brandHeaderClass} flex h-20 shrink-0 flex-col justify-center gap-0.5 px-5`}
      >
        <span className="text-[18px] font-bold leading-6">{kind.label()}</span>
        <span className="text-[13px] text-white/90">{formatDateTime(e.at)}</span>
      </header>
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-3 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        <p className="m-0 px-1 pt-1 text-[15px] font-semibold leading-6 text-ink">
          {eventSentence(e)}
        </p>
        <div className={groupedListClass}>
          {e.userId && (
            <Line label={t`Tài khoản`}>
              <Link to={`/users/${e.userId}`} className={link}>
                {e.userName ?? '—'}
              </Link>
            </Line>
          )}
          {e.farmId && (
            <Line label={t`Trang trại`}>
              <Link to={`/users/farms/${e.farmId}`} className={link}>
                {e.farmName ?? '—'}
              </Link>
            </Line>
          )}
          {e.actorName && <Line label={t`Người thực hiện`}>{e.actorName}</Line>}
          {e.kind === 'MEMBER_JOINED' && e.detail && (
            <Line label={t`Vai trò`}>{roleLabel(e.detail)}</Line>
          )}
          {e.kind === 'PLAN_PAID' && e.detail && <Line label={t`Gói`}>{e.detail}</Line>}
          {e.amount != null && <Line label={t`Số tiền`}>{formatVnd(e.amount)}</Line>}
        </div>
        {e.reason && (
          <div className={`${groupedListClass} px-4 py-3`}>
            <span className="text-[13px] text-ink-muted">{t`Lý do`}</span>
            <p className="m-0 mt-1 text-[14px] leading-5 text-ink">{e.reason}</p>
          </div>
        )}
      </div>
    </>
  );
};
