import React from 'react';
import { ChevronUp, ChevronDown, Inbox, TrendingUp, TriangleAlert, Warehouse } from 'lucide-react';
import type { BarnOverviewFarm } from '@/api/tenant/barns';

const kg = (n: number) => n.toLocaleString('vi-VN', { maximumFractionDigits: 2 });

const Tile: React.FC<{
  label: string;
  icon?: React.ReactNode;
  tone?: 'brand' | 'amber' | 'grey';
  children: React.ReactNode;
}> = ({ label, icon, tone = 'brand', children }) => (
  <section
    aria-label={label}
    className="flex min-h-[112px] min-w-0 flex-col justify-between gap-3 rounded-2xl border border-line bg-surface px-4 py-3.5 shadow-[0_1px_2px_rgba(15,23,42,0.04)]"
  >
    <div className="flex items-start justify-between gap-2.5">
      <h2 className="m-0 text-xs font-semibold leading-4 text-ink-muted">{label}</h2>
      {icon && (
        <span
          aria-hidden
          className={`flex h-8 w-8 shrink-0 items-center justify-center rounded-[10px] ${
            tone === 'amber'
              ? 'bg-[color-mix(in_srgb,#f59e0b_16%,var(--color-surface))] text-warning'
              : tone === 'grey'
                ? 'bg-surface-sunken text-ink-muted'
                : 'bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] text-brand-ink'
          }`}
        >
          {icon}
        </span>
      )}
    </div>
    {children}
  </section>
);

const Big: React.FC<{ value: React.ReactNode; unit?: string }> = ({ value, unit }) => (
  <strong className="whitespace-nowrap text-[30px] font-extrabold leading-8 tracking-[-0.03em] text-ink tabular-nums">
    {value}
    {unit && <span className="text-[13px] font-bold tracking-normal text-ink-muted"> {unit}</span>}
  </strong>
);

/** Weekly gains as a small area line; weeks without weigh-ins are skipped. */
const Sparkline: React.FC<{ values: (number | null)[] }> = ({ values }) => {
  const known = values.map((v, i) => (v == null ? null : { i, v })).filter((p) => p !== null);
  if (known.length < 2) return null;
  // Scale from 0 so a small change does not look like a cliff.
  const min = Math.min(0, ...known.map((p) => p.v));
  const max = Math.max(...known.map((p) => p.v));
  const y = (v: number) => (max === min ? 20 : 36 - ((v - min) / (max - min)) * 30);
  const x = (i: number) => (i / (values.length - 1)) * 100;
  const line = known.map((p) => `${x(p.i)},${y(p.v)}`).join(' ');
  const area = `${line} ${x(known[known.length - 1].i)},40 ${x(known[0].i)},40`;
  return (
    <svg
      viewBox="0 0 100 40"
      preserveAspectRatio="none"
      aria-hidden
      className="block h-11 max-w-[132px] flex-1 overflow-visible"
    >
      <polygon
        points={area}
        className="fill-[color-mix(in_srgb,var(--color-brand)_14%,transparent)]"
      />
      <polyline
        points={line}
        fill="none"
        className="stroke-brand"
        strokeWidth={2.2}
        strokeLinecap="round"
        strokeLinejoin="round"
        vectorEffect="non-scaling-stroke"
      />
    </svg>
  );
};

/** Farm numbers above the barn cards: occupancy, cattle needing attention, daily gain and cattle without a barn. */
export const BarnKpis: React.FC<{ farm: BarnOverviewFarm }> = ({ farm }) => {
  const fillPct = farm.capacity > 0 ? Math.round((farm.occupancy / farm.capacity) * 100) : 0;
  const attention = farm.attentionSevere + farm.attentionModerate;
  const delta =
    farm.dailyGainKg != null && farm.previousDailyGainKg != null
      ? Math.round((farm.dailyGainKg - farm.previousDailyGainKg) * 100) / 100
      : null;

  return (
    <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
      <section
        aria-label="Đang nuôi"
        className="flex min-h-[112px] min-w-0 items-center justify-between gap-3 rounded-2xl border border-line bg-surface px-4 py-3.5 shadow-[0_1px_2px_rgba(15,23,42,0.04)]"
      >
        <div className="flex min-w-0 flex-col justify-between gap-3 self-stretch">
          <h2 className="m-0 flex items-center gap-1.5 text-xs font-semibold leading-4 text-ink-muted">
            <Warehouse className="h-3.5 w-3.5" aria-hidden />
            Đang nuôi
          </h2>
          <div className="flex flex-col gap-0.5">
            <Big value={farm.occupancy} unit={`/ ${farm.capacity}`} />
            <span className="text-xs text-ink-muted">
              <strong className="font-bold text-ink tabular-nums">
                {farm.capacity - farm.occupancy}
              </strong>{' '}
              chỗ trống · {farm.barnCount} chuồng
            </span>
          </div>
        </div>
        <span className="relative flex h-[72px] w-[72px] shrink-0 items-center justify-center">
          <svg viewBox="0 0 72 72" aria-hidden className="absolute inset-0 -rotate-90">
            <circle
              cx="36"
              cy="36"
              r="30"
              fill="none"
              strokeWidth="7"
              className="stroke-surface-sunken"
            />
            <circle
              cx="36"
              cy="36"
              r="30"
              fill="none"
              strokeWidth="7"
              strokeLinecap="round"
              pathLength={100}
              strokeDasharray={`${fillPct} 100`}
              className="stroke-brand"
            />
          </svg>
          <span className="relative text-[15px] font-extrabold text-ink tabular-nums">
            {fillPct}%
          </span>
        </span>
      </section>

      <Tile label="Cần chú ý" tone="amber" icon={<TriangleAlert className="h-4 w-4" />}>
        <div className="flex flex-col gap-2">
          <div className="flex flex-wrap items-baseline gap-x-2.5">
            <Big value={attention} unit="con" />
            <span className="whitespace-nowrap text-xs font-bold">
              <span className="text-danger">{farm.attentionSevere} nặng</span>
              <span className="text-ink-muted"> · </span>
              <span className="text-warning">{farm.attentionModerate} vừa</span>
            </span>
          </div>
          {attention > 0 && (
            <span aria-hidden className="flex flex-wrap gap-1">
              {Array.from({ length: Math.min(attention, 24) }, (_, i) => (
                <span
                  key={i}
                  className={`h-2.5 w-2.5 rounded-full ${i < farm.attentionSevere ? 'bg-danger' : 'bg-[#f59e0b]'}`}
                />
              ))}
            </span>
          )}
        </div>
      </Tile>

      <Tile label="Tăng trọng 30 ngày" icon={<TrendingUp className="h-4 w-4" />}>
        <div className="flex items-end justify-between gap-3">
          <div className="flex flex-col gap-1">
            <Big
              value={farm.dailyGainKg != null ? kg(farm.dailyGainKg) : '—'}
              unit={farm.dailyGainKg != null ? 'kg/ngày' : undefined}
            />
            {delta != null && (
              <span
                className={`inline-flex items-center gap-0.5 self-start rounded-full px-[7px] text-[11px] font-bold leading-4 tabular-nums ${
                  delta >= 0
                    ? 'bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] text-brand-ink'
                    : 'bg-[color-mix(in_srgb,#f59e0b_16%,var(--color-surface))] text-warning'
                }`}
              >
                {delta >= 0 ? (
                  <ChevronUp className="h-3 w-3" aria-hidden />
                ) : (
                  <ChevronDown className="h-3 w-3" aria-hidden />
                )}
                <span className="sr-only">{delta >= 0 ? 'Tăng' : 'Giảm'}</span>
                {kg(Math.abs(delta))} so với kỳ trước
              </span>
            )}
          </div>
          <Sparkline values={farm.weeklyGain.map((w) => w.dailyGainKg)} />
        </div>
      </Tile>

      <Tile label="Chưa xếp chuồng" tone="grey" icon={<Inbox className="h-4 w-4" />}>
        <div className="flex flex-col gap-2">
          <Big value={farm.unassignedCount} unit="con" />
          {farm.unassignedCodes.length > 0 && (
            <span className="flex min-w-0 flex-wrap gap-1">
              {farm.unassignedCodes.map((code) => (
                <span
                  key={code}
                  className="rounded-md border border-line px-1.5 font-mono text-[11px] font-bold leading-4 text-ink"
                >
                  {code}
                </span>
              ))}
              {farm.unassignedCount > farm.unassignedCodes.length && (
                <span className="text-[11px] font-semibold leading-4 text-ink-muted">
                  +{farm.unassignedCount - farm.unassignedCodes.length}
                </span>
              )}
            </span>
          )}
        </div>
      </Tile>
    </div>
  );
};
