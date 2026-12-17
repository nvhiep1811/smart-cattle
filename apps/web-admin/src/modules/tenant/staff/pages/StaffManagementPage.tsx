import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useEffect, useMemo, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import {
  Hourglass,
  Leaf,
  Plus,
  RefreshCw,
  RefreshCwOff,
  Settings,
  UserRound,
  Users,
} from 'lucide-react';
import type { EmploymentType, Worker } from '@/api/tenant/workers';
import { ActionMenu } from '@/components/ui/ActionMenu';
import { Button } from '@/components/ui/Button';
import { glassBackdropClass, panelClass } from '@/components/ui/classes';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GlassToolbar, glassRoundClass } from '@/components/ui/GlassToolbar';
import { QueryState } from '@/components/ui/QueryState';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { formatInboxTime } from '@/utils/format';
import { Avatar, BarnChips, EmploymentText, StatePill } from '../components/StaffBits';
import { WorkerFormDialog } from '../components/WorkerFormDialog';
import { WorkerPanel } from '../components/WorkerPanel';
import { useWorkerActions } from '../components/useWorkerActions';
import {
  EMPLOYMENT_META,
  EMPLOYMENT_ORDER,
  STALE_SYNC_DAYS,
  STATE_META,
  STATE_ORDER,
  attentionOf,
  daysSinceSync,
  nameOf,
  type Attention,
  type StateFilter,
} from '../staffLabels';

// Nhân viên hiện trường (docs/api/openapi-farm-workers-v1.yaml), built like "Phương pháp chăm sóc": a glass
// toolbar (search, employment, add), the team on a green band with the state filter, and on the right the
// selected person: avatar in the middle, the facts that matter for their state and the chain of next actions.

const GRID =
  'md:grid-cols-[minmax(0,1.25fr)_minmax(80px,0.55fr)_minmax(120px,0.85fr)_136px] 2xl:grid-cols-[minmax(0,1.15fr)_minmax(84px,0.5fr)_minmax(124px,0.8fr)_136px_minmax(152px,auto)]';

const normalize = (text: string) =>
  text.normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/đ/gi, 'd').toLowerCase();

/** What needs the owner, said under the name in the attention colour. */
const ATTENTION: Record<Attention['kind'], { icon: React.ElementType; tone: string }> = {
  ENDING: { icon: Leaf, tone: 'text-[#c2410c] dark:text-[#fdba74]' },
  STALE: { icon: RefreshCwOff, tone: 'text-[#c2410c] dark:text-[#fdba74]' },
  EXPIRED: { icon: Hourglass, tone: 'text-[#be123c] dark:text-[#fb7185]' },
};
const attentionText = (a: Attention) =>
  a.kind === 'ENDING'
    ? t`Thời vụ còn ${{ days: a.days }} ngày`
    : a.kind === 'STALE'
      ? t`Chưa cập nhật ${{ days: a.days }} ngày`
      : t`Lời mời đã hết hạn`;

const SyncCell: React.FC<{ worker: Worker; onOpenHistory: () => void }> = ({
  worker,
  onOpenHistory,
}) => {
  const { t } = useLingui();
  if (worker.state === 'LEFT' && !worker.lastSyncAt)
    return <span className="text-sm text-ink-muted">—</span>;
  const days = daysSinceSync(worker) ?? 0;
  const stale = !!worker.lastSyncAt && days >= STALE_SYNC_DAYS && worker.state === 'ACTIVE';
  const Icon = stale ? RefreshCwOff : RefreshCw;
  const label = !worker.lastSyncAt
    ? t`Chưa cập nhật`
    : stale
      ? t`${days} ngày`
      : formatInboxTime(worker.lastSyncAt);
  return (
    <button
      type="button"
      onClick={(e) => {
        e.stopPropagation();
        onOpenHistory();
      }}
      title={t`Xem lịch sử cập nhật trên điện thoại`}
      className={`inline-flex max-w-full cursor-pointer items-center gap-1.5 rounded-lg px-2 py-1 -mx-2 text-sm font-semibold tabular-nums transition-colors hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus ${
        stale
          ? 'text-[#c2410c] dark:text-[#fdba74]'
          : worker.lastSyncAt
            ? 'text-ink'
            : 'font-medium text-ink-muted'
      }`}
    >
      <Icon className={`h-3.5 w-3.5 shrink-0 ${stale ? '' : 'text-ink-muted'}`} aria-hidden />
      <span className="whitespace-nowrap">{label}</span>
    </button>
  );
};

export const StaffManagementPage: React.FC = () => {
  const { t } = useLingui();
  const { currentFarmId, role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const workers = useWorkers();
  const [notice, setNotice] = useState<string | null>(null);
  const timer = useRef<number | undefined>(undefined);
  const say = (text: string) => {
    setNotice(text);
    window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => setNotice(null), 5000);
  };
  useEffect(() => () => window.clearTimeout(timer.current), []);
  const actions = useWorkerActions(undefined, say);
  const [adding, setAdding] = useState(false);
  const [params, setParams] = useSearchParams();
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
  const attention = useMemo(() => {
    const byWorker = new Map<string, Attention>();
    for (const a of attentionOf(all)) if (!byWorker.has(a.worker.id)) byWorker.set(a.worker.id, a);
    return byWorker;
  }, [all]);
  const shown = useMemo(() => {
    const q = normalize(query.trim());
    // "+84 912…" finds 0912…: numbers are stored nationally.
    const qDigits = query.replace(/\D/g, '').replace(/^84(?=[235789])/, '0');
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

  // The open person lives in the address (?id=), so a reload or a shared link keeps it; else the first shown.
  const selectedId = params.get('id');
  const selected = all.find((w) => w.id === selectedId) ?? shown[0] ?? null;
  const select = (w: Worker) => setParams({ id: w.id }, { replace: true });

  if (!currentFarmId || !owner) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<Users className="h-6 w-6" />}
          title={t`Chỉ chủ trại quản lý nhân viên`}
          description={t`Nhờ chủ trại thêm hoặc mời lại tài khoản nhân viên.`}
        />
      </div>
    );
  }

  const working = counts.ACTIVE;
  return (
    <section
      aria-label={t`Nhân viên`}
      className="relative isolate flex h-full min-h-0 flex-col bg-ground"
    >
      <h1 className="sr-only">
        <Trans>Nhân viên</Trans>
      </h1>
      <div
        aria-hidden
        className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
      />
      <GlassToolbar
        label={t`Công cụ nhân viên`}
        query={query}
        onQuery={setQuery}
        searchLabel={t`Tìm tên, mã hoặc số điện thoại`}
        hidden={false}
        stuck={false}
        onReveal={() => undefined}
        filter={
          <FilterMenu
            variant="glass"
            label={t`Lọc hình thức`}
            value={employment ?? 'ALL'}
            allKey="ALL"
            onChange={(v) => setEmployment(v === 'ALL' ? null : v)}
            options={[
              { key: 'ALL', label: t`Mọi hình thức`, icon: Users, count: all.length },
              ...EMPLOYMENT_ORDER.map((key) => ({
                key,
                label: EMPLOYMENT_META[key].label,
                icon: EMPLOYMENT_META[key].icon,
                count: all.filter((w) => w.employmentType === key).length,
              })),
            ]}
          />
        }
        actions={
          <ActionMenu
            label={t`Thiết lập nhân viên`}
            icon={Settings}
            triggerClassName={glassRoundClass}
            items={[
              {
                key: 'add',
                label: t`Thêm nhân viên`,
                icon: Plus,
                onSelect: () => setAdding(true),
                primary: true,
              },
            ]}
          />
        }
      />

      <QueryState
        isLoading={workers.isLoading}
        error={workers.error}
        onRetry={() => void workers.refetch()}
        isEmpty={!!workers.data && all.length === 0}
        empty={{
          icon: <Users />,
          title: t`Chưa có nhân viên`,
          description: t`Thêm nhân viên, đưa mã QR để họ tự đặt mật khẩu trên app.`,
          action: (
            <Button
              variant="brand"
              size="compact"
              onClick={() => setAdding(true)}
              icon={<Plus className="h-4 w-4" aria-hidden />}
            >
              {t`Thêm nhân viên`}
            </Button>
          ),
        }}
      >
        <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 max-lg:auto-rows-max max-lg:overflow-y-auto lg:grid-cols-[minmax(0,1fr)_clamp(320px,30vw,380px)]">
          <section
            aria-label={t`Đội ngũ`}
            className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface max-lg:min-h-[360px]`}
          >
            <CarePanelHeader
              tile={<span className="text-[17px] tabular-nums">{shown.length}</span>}
              title={t`Đội ngũ`}
              sub={
                t`${working} đang làm việc` +
                (attention.size ? t` · ${{ attentionCount: attention.size }} cần xử lý` : '')
              }
              actions={
                <FilterMenu
                  variant="band"
                  label={t`Lọc trạng thái`}
                  value={tab}
                  allKey="ALL"
                  onChange={setTab}
                  options={STATE_ORDER.map((s) => ({
                    key: s,
                    label: STATE_META[s].label,
                    icon: STATE_META[s].icon,
                    count: counts[s],
                  }))}
                />
              }
            />
            <div
              role="row"
              className={`hidden shrink-0 gap-3 border-b border-line px-4 py-3 text-xs font-bold uppercase tracking-[0.08em] text-ink-muted md:grid xl:gap-4 xl:px-5 ${GRID}`}
            >
              <span role="columnheader" className="truncate">
                <Trans>Nhân viên</Trans>
              </span>
              <span role="columnheader" className="truncate">
                <Trans>Chuồng</Trans>
              </span>
              <span role="columnheader" className="truncate">
                <Trans>Hình thức</Trans>
              </span>
              <span role="columnheader" className="truncate">
                <Trans>Trạng thái</Trans>
              </span>
              <span
                role="columnheader"
                title={t`Lần cuối máy nhân viên gửi và nhận dữ liệu với trang trại. Bấm để xem lịch sử.`}
                className="hidden truncate 2xl:block"
              >
                <Trans>Cập nhật máy</Trans>
              </span>
            </div>
            <div className="min-h-0 flex-1 overflow-y-auto">
              {shown.length === 0 ? (
                <p className="m-0 px-5 py-10 text-center text-sm text-ink-muted">
                  <Trans>Không có nhân viên phù hợp.</Trans>
                </p>
              ) : (
                <ul role="listbox" aria-label={t`Nhân viên`} className="m-0 list-none p-0">
                  {shown.map((w) => {
                    const on = selected?.id === w.id;
                    const left = w.state === 'LEFT';
                    const need = attention.get(w.id);
                    const Need = need ? ATTENTION[need.kind].icon : null;
                    return (
                      <li
                        key={w.id}
                        role="option"
                        aria-selected={on}
                        tabIndex={0}
                        onClick={() => select(w)}
                        onKeyDown={(e) => {
                          if (e.key === 'Enter' || e.key === ' ') {
                            e.preventDefault();
                            select(w);
                          }
                        }}
                        className={`grid cursor-pointer grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 gap-y-2 border-b border-line px-4 py-3 outline-none transition-colors last:border-b-0 focus-visible:bg-surface-sunken xl:gap-x-4 xl:px-5 ${GRID} ${
                          on
                            ? 'bg-[color-mix(in_srgb,var(--color-brand)_9%,var(--color-surface))]'
                            : 'hover:bg-surface-sunken'
                        }`}
                      >
                        <span className="flex min-w-0 items-center gap-3">
                          <Avatar name={nameOf(w)} muted={left} size={40} />
                          <span className="flex min-w-0 flex-col">
                            <span
                              className={`truncate text-[15px] font-bold ${left ? 'text-ink-muted' : 'text-ink'}`}
                            >
                              {nameOf(w)}
                            </span>
                            {need && Need ? (
                              <span
                                className={`inline-flex min-w-0 items-center gap-1 text-xs font-semibold ${ATTENTION[need.kind].tone}`}
                              >
                                <Need className="h-3.5 w-3.5 shrink-0" aria-hidden />
                                <span className="truncate">{attentionText(need)}</span>
                              </span>
                            ) : (
                              <span className="font-mono text-xs font-semibold text-ink-muted">
                                {w.employeeCode ?? '—'}
                              </span>
                            )}
                          </span>
                        </span>
                        <span className="hidden md:block">
                          <BarnChips barns={w.barns} />
                        </span>
                        <span className="hidden md:block">
                          <EmploymentText type={w.employmentType} endDate={w.endDate} />
                        </span>
                        <span>
                          <StatePill state={w.state} />
                        </span>
                        <span className="hidden 2xl:block">
                          <SyncCell
                            worker={w}
                            onOpenHistory={() => actions.open('syncHistory', w)}
                          />
                        </span>
                      </li>
                    );
                  })}
                </ul>
              )}
            </div>
          </section>

          <aside
            aria-label={t`Chi tiết nhân viên`}
            className={`${panelClass} flex min-h-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]`}
          >
            {selected ? (
              <WorkerPanel
                key={selected.id}
                worker={selected}
                notice={notice}
                onAction={(action) => actions.open(action, selected)}
              />
            ) : (
              <div className="flex flex-1 items-center justify-center p-8">
                <EmptyState
                  icon={<UserRound className="h-6 w-6" />}
                  title={t`Chọn một nhân viên`}
                  description={t`Thông tin và thao tác hiện ở đây.`}
                />
              </div>
            )}
          </aside>
        </div>
      </QueryState>

      {adding && (
        <WorkerFormDialog
          onClose={() => setAdding(false)}
          onSaved={(w) => {
            select(w);
            say(t`Đã thêm ${{ workerName: nameOf(w) }}. Đưa mã kích hoạt để họ vào app.`);
          }}
        />
      )}
      {actions.node}
    </section>
  );
};
