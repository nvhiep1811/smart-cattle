import { useLingui, Trans } from '@lingui/react/macro';
import React, { useId } from 'react';
import { ChevronDown, ChevronUp, Inbox, TrendingUp, TriangleAlert, Warehouse } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { BarnOverviewFarm } from '@/api/tenant/barns';
import { glassCardClass } from '@/components/ui/classes';
import { GlassStat, StatValue } from '@/components/ui/GlassStat';
import { SymbolTile } from '@/components/ui/SymbolTile';

const kg = (n: number) => n.toLocaleString('vi-VN', { maximumFractionDigits: 2 });

/** Weekly gains as a small area line with a fading fill; weeks without weigh-ins are skipped. */
const Sparkline: React.FC<{ values: (number | null)[] }> = ({ values }) => {
  const id = useId();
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
      <defs>
        <linearGradient id={id} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stopColor="var(--color-brand)" stopOpacity="0.28" />
          <stop offset="1" stopColor="var(--color-brand)" stopOpacity="0" />
        </linearGradient>
      </defs>
      <polygon points={area} fill={`url(#${id})`} />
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

/** Activity-ring style occupancy: a brand gradient arc on a frosted track. */
const Ring: React.FC<{ pct: number }> = ({ pct }) => {
  const id = useId();
  return (
    <span className="relative flex h-[72px] w-[72px] shrink-0 items-center justify-center">
      <svg viewBox="0 0 72 72" aria-hidden className="absolute inset-0 -rotate-90">
        <defs>
          <linearGradient id={id} x1="0" y1="0" x2="1" y2="1">
            <stop offset="0" stopColor="#3ad16a" />
            <stop offset="1" stopColor="var(--color-brand)" />
          </linearGradient>
        </defs>
        <circle
          cx="36"
          cy="36"
          r="30"
          fill="none"
          strokeWidth="8"
          className="stroke-[color-mix(in_srgb,var(--color-brand)_12%,transparent)]"
        />
        <circle
          cx="36"
          cy="36"
          r="30"
          fill="none"
          strokeWidth="8"
          strokeLinecap="round"
          pathLength={100}
          strokeDasharray={`${pct} 100`}
          stroke={`url(#${id})`}
        />
      </svg>
      <span className="relative text-[15px] font-bold text-ink tabular-nums">{pct}%</span>
    </span>
  );
};

/**
 * Farm numbers above the barn cards (occupancy, cattle needing attention, daily gain, cattle without a barn)
 * as iOS 26 glass widgets on a soft colour field.
 */
export const BarnKpis: React.FC<{ farm: BarnOverviewFarm }> = ({ farm }) => {
  const { t } = useLingui();
  const fillPct = farm.capacity > 0 ? Math.round((farm.occupancy / farm.capacity) * 100) : 0;
  const attention = farm.attentionSevere + farm.attentionModerate;
  const share = (n: number) => (farm.occupancy > 0 ? (n / farm.occupancy) * 100 : 0);
  const delta =
    farm.dailyGainKg != null && farm.previousDailyGainKg != null
      ? Math.round((farm.dailyGainKg - farm.previousDailyGainKg) * 100) / 100
      : null;

  return (
    // Transparent: the page carries glassBackdropClass, so the glow runs on behind the barn cards.
    <div className="grid shrink-0 grid-cols-2 gap-3 px-4 pb-0 pt-4 xl:grid-cols-4">
      <section
        aria-label={t`Đang nuôi`}
        className={`${glassCardClass} flex min-h-[112px] min-w-0 items-center justify-between gap-3 p-4 pl-5`}
      >
        <div className="flex min-w-0 flex-col justify-between gap-3 self-stretch">
          <h2 className="m-0 flex items-center gap-2 text-[13px] font-semibold leading-4 text-ink-muted">
            <SymbolTile tone="green">
              <Warehouse />
            </SymbolTile>

            <Trans>Đang nuôi</Trans>
          </h2>
          <div className="flex flex-col gap-0.5">
            <StatValue value={farm.occupancy} unit={`/ ${farm.capacity}`} />
            <span className="text-xs text-ink-muted">
              <strong className="font-bold text-ink tabular-nums">
                {farm.capacity - farm.occupancy}
              </strong>{' '}
              <Trans>chỗ trống ·</Trans> {farm.barnCount} <Trans>chuồng</Trans>
            </span>
          </div>
        </div>
        <Ring pct={fillPct} />
      </section>

      <GlassStat label={t`Cần chú ý`} tone="orange" icon={<TriangleAlert />}>
        <div className="flex flex-col gap-2">
          <div className="flex flex-wrap items-baseline gap-x-2.5">
            <StatValue value={attention} unit={t`con`} />
            <span className="whitespace-nowrap text-xs font-semibold">
              <span className="text-[#d70015] dark:text-[#ff6961]">
                {farm.attentionSevere} <Trans>nặng</Trans>
              </span>
              <span className="text-ink-muted"> · </span>
              <span className="text-[#c93400] dark:text-[#ffb340]">
                {farm.attentionModerate} <Trans>vừa</Trans>
              </span>
            </span>
          </div>
          {/* Share of the herd: severe then moderate on one capsule track. */}
          <span
            aria-hidden
            className="flex h-1.5 overflow-hidden rounded-full bg-[color-mix(in_srgb,var(--color-ink)_8%,transparent)]"
          >
            <span className="bg-[#ff3b30]" style={{ width: `${share(farm.attentionSevere)}%` }} />
            <span className="bg-[#ff9500]" style={{ width: `${share(farm.attentionModerate)}%` }} />
          </span>
        </div>
      </GlassStat>

      <GlassStat label={t`Tăng trọng 30 ngày`} tone="green" icon={<TrendingUp />}>
        <div className="flex items-end justify-between gap-3">
          <div className="flex flex-col gap-1">
            {/* Opens Tăng trọng & FCR: the same gain lot by lot, cow by cow. */}
            <Link
              to="/app/reports"
              title={t`Xem tăng trọng từng lô`}
              className="self-start text-inherit no-underline hover:underline focus-visible:outline-2 focus-visible:outline-focus"
            >
              <StatValue
                value={farm.dailyGainKg != null ? kg(farm.dailyGainKg) : '—'}
                unit={farm.dailyGainKg != null ? t`kg/ngày` : undefined}
              />
            </Link>
            {delta != null && (
              <span
                className={`inline-flex items-center gap-0.5 self-start rounded-full bg-white/60 px-2 text-[11px] font-bold leading-[18px] tabular-nums ring-1 ring-inset ring-black/5 dark:bg-white/10 dark:ring-white/10 ${
                  delta >= 0 ? 'text-brand-ink' : 'text-[#c93400] dark:text-[#ffb340]'
                }`}
              >
                {delta >= 0 ? (
                  <ChevronUp className="h-3 w-3" aria-hidden />
                ) : (
                  <ChevronDown className="h-3 w-3" aria-hidden />
                )}
                <span className="sr-only">{delta >= 0 ? t`Tăng` : t`Giảm`}</span>
                {kg(Math.abs(delta))} <Trans>kỳ trước</Trans>
              </span>
            )}
          </div>
          <Sparkline values={farm.weeklyGain.map((w) => w.dailyGainKg)} />
        </div>
      </GlassStat>

      <GlassStat label={t`Chưa xếp chuồng`} tone="grey" icon={<Inbox />}>
        <div className="flex flex-col gap-2">
          <StatValue value={farm.unassignedCount} unit={t`con`} />
          {farm.unassignedCodes.length > 0 && (
            <span className="flex min-w-0 flex-wrap gap-1">
              {farm.unassignedCodes.map((code) => (
                <span
                  key={code}
                  className="rounded-full bg-white/65 px-2 font-mono text-[11px] font-bold leading-[18px] text-ink ring-1 ring-inset ring-black/5 dark:bg-white/10 dark:ring-white/10"
                >
                  {code}
                </span>
              ))}
              {farm.unassignedCount > farm.unassignedCodes.length && (
                <span className="text-[11px] font-semibold leading-[18px] text-ink-muted">
                  +{farm.unassignedCount - farm.unassignedCodes.length}
                </span>
              )}
            </span>
          )}
        </div>
      </GlassStat>
    </div>
  );
};
