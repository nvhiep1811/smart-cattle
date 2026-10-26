import React, { useMemo, useState } from 'react';
import { buttonClasses, iconButtonClass } from '@/components/ui/classes';
import { IconButton } from '@/components/ui/IconButton';
import { Button } from '@/components/ui/Button';
import { useNavigate } from 'react-router-dom';
import {
  Hourglass,
  Leaf,
  ListFilter,
  Phone,
  Plus,
  QrCode,
  RefreshCw,
  RefreshCwOff,
  Search,
  Users,
} from 'lucide-react';
import type { EmploymentType, Worker } from '@/api/tenant/workers';
import { EmptyState } from '@/components/ui/EmptyState';
import { QueryState } from '@/components/ui/QueryState';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { useFarmSession } from '@/hooks/useFarmSession';
import { formatInboxTime } from '@/utils/format';
import { Avatar, BarnChips, EmploymentText, StatePill, card } from '../components/StaffBits';
import { WorkerFormDialog } from '../components/WorkerFormDialog';
import { WorkerRowMenu } from '../components/WorkerRowMenu';
import { useWorkerActions } from '../components/useWorkerActions';
import {
  EMPLOYMENT_META,
  EMPLOYMENT_ORDER,
  STALE_SYNC_DAYS,
  STATE_META,
  STATE_ORDER,
  attentionOf,
  daysSinceSync,
  formatPhone,
  nameOf,
  type Attention,
  type StateFilter,
} from '../staffLabels';

// Nhân viên hiện trường (docs/api/openapi-farm-workers-v1.yaml): one staff type; each worker signs in to the
// field app with their phone number after activating with a code / QR or an emailed link.

const GRID =
  'md:grid-cols-[minmax(220px,1.5fr)_150px_minmax(96px,0.8fr)_minmax(150px,1fr)_168px_96px_84px]';

const normalize = (text: string) =>
  text.normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/đ/gi, 'd').toLowerCase();

const SyncCell: React.FC<{ worker: Worker }> = ({ worker }) => {
  if (worker.state === 'LEFT' || !worker.lastSyncAt)
    return <span className="text-sm text-ink-muted">—</span>;
  const days = daysSinceSync(worker) ?? 0;
  if (days >= STALE_SYNC_DAYS && worker.state === 'ACTIVE')
    return (
      <span className="inline-flex items-center gap-1.5 text-sm font-bold text-[#c2410c] dark:text-[#fdba74]">
        <RefreshCwOff className="h-4 w-4" aria-hidden />
        {days} ngày
      </span>
    );
  return (
    <span className="inline-flex items-center gap-1.5 whitespace-nowrap text-sm font-semibold text-ink tabular-nums">
      <RefreshCw className="h-4 w-4 text-ink-muted" aria-hidden />
      {formatInboxTime(worker.lastSyncAt)}
    </span>
  );
};

/** One card per kind in "Cần xử lý": the first worker, plus how many more. */
const AttentionStrip: React.FC<{
  items: Attention[];
  onExtend: (w: Worker) => void;
  onActivate: (w: Worker) => void;
}> = ({ items, onExtend, onActivate }) => {
  const kinds = (['ENDING', 'STALE', 'EXPIRED'] as const)
    .map((kind) => ({ kind, list: items.filter((i) => i.kind === kind) }))
    .filter((k) => k.list.length > 0);
  if (kinds.length === 0) return null;
  const view = {
    ENDING: {
      title: 'Thời vụ sắp hết hạn',
      icon: Leaf,
      color: '[--ac:#c2410c] dark:[--ac:#fdba74]',
    },
    STALE: {
      title: `Không đồng bộ ${STALE_SYNC_DAYS} ngày`,
      icon: RefreshCwOff,
      color: '[--ac:#c2410c] dark:[--ac:#fdba74]',
    },
    EXPIRED: {
      title: 'Lời mời đã hết hạn',
      icon: Hourglass,
      color: '[--ac:#be123c] dark:[--ac:#fb7185]',
    },
  } as const;
  return (
    <section
      aria-label="Cần xử lý"
      className={`${card} grid divide-y divide-line md:grid-cols-3 md:divide-x md:divide-y-0`}
    >
      {kinds.map(({ kind, list }) => {
        const first = list[0];
        const meta = view[kind];
        const Icon = meta.icon;
        const more = list.length > 1 ? ` · +${list.length - 1} người` : '';
        const detail =
          first.kind === 'ENDING'
            ? `${nameOf(first.worker)} · còn ${first.days} ngày`
            : nameOf(first.worker);
        return (
          <div key={kind} className={`${meta.color} flex min-w-0 items-center gap-3.5 px-4 py-3.5`}>
            <span className="flex h-[38px] w-[38px] shrink-0 items-center justify-center rounded-xl bg-[color-mix(in_srgb,var(--ac)_12%,var(--color-surface))] text-[var(--ac)]">
              <Icon className="h-[18px] w-[18px]" aria-hidden />
            </span>
            <span className="flex min-w-0 flex-1 flex-col">
              <span className="truncate text-[15px] font-bold text-ink">{meta.title}</span>
              <span className="truncate text-[13px] text-ink-muted">
                {detail}
                {more}
              </span>
            </span>
            {kind === 'ENDING' && (
              <Button
                type="button"
                onClick={() => onExtend(first.worker)}
                variant="secondary"
                size="compact"
                className="h-9 px-3 text-[13px]"
              >
                Gia hạn
              </Button>
            )}
            {kind === 'STALE' && first.worker.phone && (
              <a
                href={`tel:${first.worker.phone}`}
                className={`${buttonClasses({ variant: 'secondary', size: 'compact' })} h-9 px-3 text-[13px]`}
              >
                Gọi
              </a>
            )}
            {kind === 'EXPIRED' && (
              <Button
                type="button"
                onClick={() => onActivate(first.worker)}
                variant="secondary"
                size="compact"
                className="h-9 px-3 text-[13px]"
              >
                Gửi lại
              </Button>
            )}
          </div>
        );
      })}
    </section>
  );
};

const EmploymentFilter: React.FC<{
  value: EmploymentType | null;
  onChange: (v: EmploymentType | null) => void;
}> = ({ value, onChange }) => (
  <details className="group relative">
    <summary
      className={`${buttonClasses({ variant: 'secondary', size: 'compact' })} list-none [&::-webkit-details-marker]:hidden ${value ? 'border-brand text-brand-ink' : ''}`}
    >
      <ListFilter className="h-[18px] w-[18px]" aria-hidden />
      {value ? EMPLOYMENT_META[value].label : 'Lọc'}
    </summary>
    <div
      role="radiogroup"
      aria-label="Hình thức"
      className="absolute right-0 top-12 z-30 flex min-w-[200px] flex-col rounded-xl border border-line bg-surface p-1.5 shadow-[0_16px_40px_-12px_rgba(16,24,40,0.3)]"
    >
      {[null, ...EMPLOYMENT_ORDER].map((key) => {
        const Icon = key ? EMPLOYMENT_META[key].icon : Users;
        const on = value === key;
        return (
          <button
            key={key ?? 'all'}
            type="button"
            role="radio"
            aria-checked={on}
            onClick={(e) => {
              onChange(key);
              e.currentTarget.closest('details')?.removeAttribute('open');
            }}
            className={`flex h-10 cursor-pointer items-center gap-3 rounded-lg px-3 text-left text-sm font-semibold hover:bg-surface-sunken ${on ? 'text-brand-ink' : 'text-ink'}`}
          >
            <Icon className="h-[18px] w-[18px]" aria-hidden />
            {key ? EMPLOYMENT_META[key].label : 'Mọi hình thức'}
          </button>
        );
      })}
    </div>
  </details>
);

export const StaffManagementPage: React.FC = () => {
  const { currentFarmId, role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const navigate = useNavigate();
  const workers = useWorkers();
  const actions = useWorkerActions();
  const [adding, setAdding] = useState(false);
  const [tab, setTab] = useState<StateFilter>('ALL');
  const [query, setQuery] = useState('');
  const [employment, setEmployment] = useState<EmploymentType | null>(null);

  const all = useMemo(() => workers.data?.items ?? [], [workers.data]);
  const counts = useMemo(() => {
    const c = Object.fromEntries(STATE_ORDER.map((s) => [s, 0])) as Record<StateFilter, number>;
    for (const w of all) {
      c[w.state] += 1;
      c.ALL += 1;
    }
    return c;
  }, [all]);
  const attention = useMemo(() => attentionOf(all), [all]);
  const shown = useMemo(() => {
    const q = normalize(query.trim());
    const qDigits = query.replace(/\D/g, '');
    return all.filter(
      (w) =>
        (tab === 'ALL' || w.state === tab) &&
        (!employment || w.employmentType === employment) &&
        (!q ||
          normalize(nameOf(w)).includes(q) ||
          (w.employeeCode ?? '').toLowerCase().includes(q) ||
          (qDigits.length >= 3 && (w.phone ?? '').includes(qDigits))),
    );
  }, [all, tab, employment, query]);

  if (!currentFarmId || !owner) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<Users className="h-6 w-6" />}
          title="Chỉ chủ trại quản lý nhân viên"
          description="Nhờ chủ trại thêm hoặc mời lại tài khoản nhân viên."
        />
      </div>
    );
  }

  const profile = (w: Worker) => navigate(`/app/staff/${w.id}`);

  return (
    <section
      aria-label="Nhân viên"
      className="flex h-full min-h-0 flex-col gap-4 overflow-y-auto bg-ground px-4 pb-8 pt-6 sm:px-8"
    >
      <div className="flex flex-wrap items-center gap-3">
        <h1 className="m-0 mr-auto text-[28px] font-extrabold leading-[34px] tracking-[-0.025em] text-ink">
          Nhân viên
        </h1>
        <label className="relative block w-full sm:w-[340px]">
          <span className="sr-only">Tìm nhân viên</span>
          <Search
            className="pointer-events-none absolute left-3.5 top-1/2 h-[18px] w-[18px] -translate-y-1/2 text-ink-muted"
            aria-hidden
          />
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Tìm tên hoặc số điện thoại"
            className="h-10 w-full rounded-xl border border-line-strong bg-surface pl-11 pr-3 text-sm font-medium text-ink placeholder:text-ink-placeholder focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25"
          />
        </label>
        <EmploymentFilter value={employment} onChange={setEmployment} />
        <Button type="button" onClick={() => setAdding(true)} variant="brand" size="compact">
          <Plus className="h-[18px] w-[18px]" aria-hidden />
          Thêm nhân viên
        </Button>
      </div>

      <AttentionStrip
        items={attention}
        onExtend={(w) => actions.open('edit', w)}
        onActivate={(w) => actions.open('activate', w)}
      />

      <div
        role="tablist"
        aria-label="Trạng thái"
        className="flex w-fit max-w-full gap-1 overflow-x-auto rounded-[14px] bg-[color-mix(in_srgb,var(--color-ink)_5%,transparent)] p-1"
      >
        {STATE_ORDER.map((s) => {
          const meta = STATE_META[s];
          const Icon = meta.icon;
          const on = tab === s;
          return (
            <button
              key={s}
              type="button"
              role="tab"
              aria-selected={on}
              onClick={() => setTab(s)}
              className={`${meta.color} inline-flex h-10 shrink-0 cursor-pointer items-center gap-2 whitespace-nowrap rounded-[10px] px-3.5 text-sm font-bold transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                on
                  ? 'bg-surface text-ink shadow-[0_1px_3px_rgba(16,24,40,0.12)]'
                  : 'text-ink-muted hover:text-ink'
              }`}
            >
              <Icon className={`h-4 w-4 ${on ? '' : 'text-[var(--sc)]'}`} aria-hidden />
              {meta.label}
              <span
                className={`inline-flex h-5 min-w-5 items-center justify-center rounded-full px-1.5 text-[11px] font-extrabold tabular-nums ${
                  on && s === 'ALL'
                    ? 'bg-ink text-surface'
                    : 'bg-[color-mix(in_srgb,var(--sc)_14%,var(--color-surface))] text-[var(--sc)]'
                }`}
              >
                {counts[s]}
              </span>
            </button>
          );
        })}
      </div>

      <QueryState
        isLoading={workers.isLoading}
        error={workers.error}
        onRetry={() => void workers.refetch()}
        isEmpty={!!workers.data && all.length === 0}
        empty={{
          title: 'Chưa có nhân viên',
          description: 'Thêm nhân viên, đưa mã QR để họ tự đặt mật khẩu trên app.',
        }}
      >
        <div className={`${card} overflow-visible`}>
          <div
            role="row"
            className={`hidden gap-4 border-b border-line px-5 py-3.5 text-xs font-bold uppercase tracking-[0.08em] text-ink-muted md:grid ${GRID}`}
          >
            <span role="columnheader">Nhân viên</span>
            <span role="columnheader">Điện thoại</span>
            <span role="columnheader">Chuồng</span>
            <span role="columnheader">Hình thức</span>
            <span role="columnheader">Trạng thái</span>
            <span role="columnheader">Đồng bộ</span>
            <span role="columnheader" className="sr-only">
              Thao tác
            </span>
          </div>
          {shown.length === 0 ? (
            <p className="m-0 px-5 py-10 text-center text-sm text-ink-muted">
              Không có nhân viên phù hợp.
            </p>
          ) : (
            <ul role="rowgroup" className="m-0 list-none p-0">
              {shown.map((w) => {
                const left = w.state === 'LEFT';
                const pending = w.state === 'INVITED' || w.state === 'INVITE_EXPIRED';
                return (
                  <li
                    key={w.id}
                    role="row"
                    onClick={() => profile(w)}
                    className={`grid cursor-pointer grid-cols-[minmax(0,1fr)_auto] items-center gap-x-4 gap-y-2 border-b border-line px-5 py-3.5 transition-colors last:border-b-0 hover:bg-[color-mix(in_srgb,var(--color-brand)_4%,var(--color-surface))] ${GRID}`}
                  >
                    <span role="cell" className="flex min-w-0 items-center gap-3">
                      <Avatar name={nameOf(w)} muted={left} />
                      <span className="flex min-w-0 flex-col">
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            profile(w);
                          }}
                          className={`cursor-pointer truncate bg-transparent p-0 text-left text-[15px] font-bold hover:text-brand-ink focus-visible:outline-2 focus-visible:outline-focus ${left ? 'text-ink-muted' : 'text-ink'}`}
                        >
                          {nameOf(w)}
                        </button>
                        <span className="font-mono text-xs font-semibold text-ink-muted">
                          {w.employeeCode ?? '—'}
                        </span>
                      </span>
                    </span>
                    <span
                      role="cell"
                      className="hidden items-center gap-2 text-sm font-semibold text-ink tabular-nums md:flex"
                    >
                      {w.phone ? (
                        <>
                          <Phone className="h-4 w-4 text-ink-muted" aria-hidden />
                          {formatPhone(w.phone)}
                        </>
                      ) : (
                        <span className="font-normal text-ink-muted">—</span>
                      )}
                    </span>
                    <span role="cell" className="hidden md:block">
                      <BarnChips barns={w.barns} />
                    </span>
                    <span role="cell" className="hidden md:block">
                      <EmploymentText type={w.employmentType} endDate={w.endDate} />
                    </span>
                    <span role="cell">
                      <StatePill state={w.state} />
                    </span>
                    <span role="cell" className="hidden md:block">
                      <SyncCell worker={w} />
                    </span>
                    <span
                      role="cell"
                      className="col-span-2 flex justify-end gap-1 md:col-span-1"
                      onClick={(e) => e.stopPropagation()}
                    >
                      {pending ? (
                        <IconButton
                          type="button"
                          label={`Mã kích hoạt cho ${nameOf(w)}`}
                          onClick={() => actions.open('activate', w)}
                        >
                          <QrCode className="h-5 w-5" aria-hidden />
                        </IconButton>
                      ) : w.phone && !left ? (
                        <a
                          href={`tel:${w.phone}`}
                          aria-label={`Gọi ${nameOf(w)}`}
                          className={iconButtonClass}
                        >
                          <Phone className="h-5 w-5" aria-hidden />
                        </a>
                      ) : (
                        <span className="w-9" aria-hidden />
                      )}
                      <WorkerRowMenu
                        label={`Thao tác với ${nameOf(w)}`}
                        items={actions.menu(w, () => profile(w))}
                      />
                    </span>
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      </QueryState>

      {adding && <WorkerFormDialog onClose={() => setAdding(false)} />}
      {actions.node}
    </section>
  );
};
