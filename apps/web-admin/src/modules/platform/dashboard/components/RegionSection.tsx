import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import type { RegionScope, RegionStats } from '@/api/admin/stats';
import { ShareBar } from '@/components/charts/ShareBar';
import { DotRegionMap } from '@/components/maps/DotRegionMap';
import { Card } from '@/components/ui/Card';
import { QueryState } from '@/components/ui/QueryState';
import { SampleDataBadge } from '@/components/ui/SampleDataBadge';
import { useRegionStats } from '@/hooks/queries/admin/useDashboard';
import { formatPercent, formatVnd } from '@/utils/format';

/** Country names in the page language (the browser knows them); provinces keep their own names. */
const placeName = (stats: RegionStats, item: RegionStats['items'][number]) => {
  if (stats.scope !== 'world') return item.name;
  try {
    return (
      new Intl.DisplayNames([document.documentElement.lang], { type: 'region' }).of(item.code) ??
      item.name
    );
  } catch {
    return item.name;
  }
};

const SCOPES: { key: RegionScope; label: string; rankTitle: string }[] = [
  {
    key: 'world',
    get label() {
      return t`Quốc tế`;
    },
    get rankTitle() {
      return t`Top quốc gia theo doanh thu`;
    },
  },
  {
    key: 'vn',
    get label() {
      return t`Việt Nam`;
    },
    get rankTitle() {
      return t`Top tỉnh/thành theo doanh thu`;
    },
  },
];

const ScopeToggle: React.FC<{ value: RegionScope; onChange: (s: RegionScope) => void }> = ({
  value,
  onChange,
}) => {
  const { t } = useLingui();
  return (
    <div
      role="group"
      aria-label={t`Phạm vi bản đồ`}
      className="flex gap-0.5 p-[3px] rounded-full bg-surface-sunken border border-line"
    >
      {SCOPES.map((s) => (
        <button
          key={s.key}
          type="button"
          aria-pressed={value === s.key}
          onClick={() => onChange(s.key)}
          className={`px-3.5 py-1.5 rounded-full text-xs leading-4 font-bold cursor-pointer transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
            value === s.key ? 'bg-action text-on-action' : 'text-ink-muted hover:text-ink'
          }`}
        >
          {s.label}
        </button>
      ))}
    </div>
  );
};

const Ranking: React.FC<{ stats: RegionStats; limit: number }> = ({ stats, limit }) => {
  const rows = [...stats.items].sort((a, b) => b.revenue - a.revenue);
  const shown = rows.slice(0, limit);
  const rest = rows.slice(limit);
  const maxFarms = Math.max(1, ...rows.map((r) => r.farms));
  return (
    <ul className="m-0 p-0 list-none">
      {shown.map((r, i) => (
        <li
          key={r.code}
          className={`grid grid-cols-[36px_minmax(0,1fr)_auto] gap-2.5 items-center py-2 ${i ? 'border-t border-line' : ''}`}
        >
          <span className="font-mono text-[11px] font-bold text-ink-muted">{r.code}</span>
          <div className="flex flex-col gap-1 min-w-0">
            <span className="text-[13px] leading-[18px] font-semibold text-ink truncate">
              {placeName(stats, r)}
            </span>
            <div className="h-1.5 rounded-full bg-surface-sunken overflow-hidden">
              <div
                className="h-full rounded-full bg-brand"
                style={{ width: `${(r.farms / maxFarms) * 100}%` }}
              />
            </div>
          </div>
          <div className="flex flex-col items-end">
            <span className="text-[13px] leading-[18px] font-bold text-ink tabular-nums whitespace-nowrap">
              {formatVnd(r.revenue)}
            </span>
            <span className="text-[11px] leading-4 text-ink-muted tabular-nums">
              {r.farms} <Trans>trại</Trans>
            </span>
          </div>
        </li>
      ))}
      {rest.length > 0 && (
        <li className="pt-2 text-xs leading-4 text-ink-muted">
          <Trans>và</Trans> {rest.length} <Trans>khu vực khác ·</Trans>{' '}
          {rest.reduce((s, r) => s + r.farms, 0)} <Trans>trang trại</Trans>
        </li>
      )}
    </ul>
  );
};

const Stat: React.FC<{ label: string; children: React.ReactNode }> = ({ label, children }) => (
  <div className="flex flex-col gap-2 px-4 py-3.5 rounded-2xl bg-surface-sunken min-w-0">
    <span className="text-[11px] leading-4 font-bold tracking-[0.05em] uppercase text-ink-muted">
      {label}
    </span>
    {children}
  </div>
);

const Overview: React.FC<{ stats: RegionStats }> = ({ stats }) => {
  const { t } = useLingui();
  const total = stats.domestic + stats.international || 1;
  const top = [...stats.items].sort((a, b) => b.revenue - a.revenue)[0];
  const planClasses = ['bg-line-strong', 'bg-brand/45', 'bg-brand'];
  return (
    <div className="grid gap-3 grid-cols-1 sm:grid-cols-2 xl:grid-cols-4">
      <Stat label={t`Khách đăng ký`}>
        <div className="flex items-baseline gap-2">
          <span className="font-display text-2xl leading-7 font-bold text-ink tabular-nums">
            {stats.totalCustomers}
          </span>
          <span className="text-xs font-bold text-success">
            +{stats.newCustomers} <Trans>trong kỳ</Trans>
          </span>
        </div>
      </Stat>
      <Stat label={t`Trong nước / Quốc tế`}>
        <ShareBar
          ariaLabel={t`Việt Nam ${stats.domestic}, quốc tế ${stats.international}`}
          segments={[
            { label: t`Việt Nam`, value: stats.domestic, className: 'bg-brand' },
            { label: t`Quốc tế`, value: stats.international, className: 'bg-line-strong' },
          ]}
        />
        <div className="flex justify-between text-xs leading-4">
          <span className="font-bold text-ink">
            <Trans>Việt Nam</Trans> {formatPercent(stats.domestic / total, 0)} · {stats.domestic}
          </span>
          <span className="text-ink-muted">
            <Trans>Quốc tế</Trans> {formatPercent(stats.international / total, 0)} ·{' '}
            {stats.international}
          </span>
        </div>
      </Stat>
      <Stat label={t`Phân bố theo gói`}>
        <ShareBar
          ariaLabel={stats.byPlan.map((p) => `${p.planName} ${p.farms}`).join(', ')}
          segments={stats.byPlan.map((p, i) => ({
            label: p.planName,
            value: p.farms,
            className: planClasses[i % planClasses.length],
          }))}
        />
        <div className="flex flex-wrap gap-x-3 gap-y-1 text-xs leading-4 text-ink-muted">
          {stats.byPlan.map((p) => (
            <span key={p.planName}>
              {p.planName} {p.farms}
            </span>
          ))}
        </div>
      </Stat>
      <Stat label={t`Khu vực doanh thu cao nhất`}>
        {top ? (
          <div className="flex flex-col gap-0.5">
            <span className="text-base leading-[22px] font-bold text-ink">
              {placeName(stats, top)}
            </span>
            <span className="text-xs leading-4 text-ink-muted tabular-nums">
              {formatVnd(top.revenue)} · {top.farms} <Trans>trang trại</Trans>
            </span>
          </div>
        ) : (
          <span className="text-xs text-ink-muted">
            <Trans>Chưa có dữ liệu</Trans>
          </span>
        )}
      </Stat>
    </div>
  );
};

export const RegionSection: React.FC<{ from: string; to: string }> = ({ from, to }) => {
  const { t } = useLingui();
  const [scope, setScope] = useState<RegionScope>('world');
  const { data, isLoading, error, refetch, isSample } = useRegionStats(scope, from, to);
  const current = SCOPES.find((s) => s.key === scope)!;

  return (
    <Card
      title={t`Khách hàng theo khu vực`}
      description={t`Từ quốc gia và tỉnh/thành khách nhập khi đăng ký`}
      actions={
        <div className="flex items-center gap-2 flex-wrap justify-end">
          {isSample && <SampleDataBadge />}
          <ScopeToggle value={scope} onChange={setScope} />
        </div>
      }
    >
      <QueryState
        isLoading={isLoading}
        error={error}
        onRetry={() => refetch()}
        isEmpty={data?.items.length === 0}
        empty={{
          title: t`Chưa có khách hàng nào để hiển thị`,
          description: t`Khu vực lấy từ thông tin khách nhập khi đăng ký.`,
        }}
      >
        {data && (
          <div className="flex flex-col gap-4">
            <div className="grid gap-6 grid-cols-1 lg:grid-cols-[minmax(0,1fr)_320px] items-start">
              <DotRegionMap
                scope={scope}
                unit={t`trang trại`}
                points={data.items.map((r) => ({
                  code: r.code,
                  name: placeName(data, r),
                  value: r.farms,
                }))}
              />
              <div className="flex flex-col gap-1">
                <span className="text-[11px] leading-4 font-bold tracking-[0.05em] uppercase text-ink-muted">
                  {current.rankTitle}
                </span>
                <Ranking stats={data} limit={6} />
              </div>
            </div>
            <span className="flex items-center gap-1.5 text-xs leading-4 text-ink-muted">
              <Trans>
                <span
                  aria-hidden="true"
                  className="w-3 h-3 shrink-0 rounded-full border-2 border-brand bg-brand/25"
                />
                Kích thước vòng tròn theo số trang trại · xếp hạng theo doanh thu kỳ này
              </Trans>
            </span>
            <Overview stats={data} />
          </div>
        )}
      </QueryState>
    </Card>
  );
};
