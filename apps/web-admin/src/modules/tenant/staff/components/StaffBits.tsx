import React from 'react';
import type { EmploymentType, Worker } from '@/api/tenant/workers';
import { EMPLOYMENT_META, STATE_META, barnMark, dayMonth, initials } from '../staffLabels';

export const card =
  'rounded-2xl border border-line bg-surface shadow-[0_1px_2px_rgba(16,24,40,0.04),0_1px_3px_rgba(16,24,40,0.06)]';

/** Icon + colour + word for the worker's state. */
export const StatePill: React.FC<{ state: Worker['state']; big?: boolean }> = ({ state, big }) => {
  const meta = STATE_META[state];
  const Icon = meta.icon;
  return (
    <span
      className={`${meta.color} inline-flex shrink-0 items-center gap-1.5 whitespace-nowrap rounded-full border border-[color-mix(in_srgb,var(--sc)_26%,transparent)] bg-[color-mix(in_srgb,var(--sc)_10%,var(--color-surface))] pl-2 pr-[11px] font-bold text-[var(--sc)] ${big ? 'h-[30px] text-[13px]' : 'h-[26px] text-xs'}`}
    >
      <Icon className={big ? 'h-[15px] w-[15px]' : 'h-3.5 w-3.5'} strokeWidth={2.2} aria-hidden />
      {meta.label}
    </span>
  );
};

export const Avatar: React.FC<{ name: string; size?: number; muted?: boolean }> = ({
  name,
  size = 42,
  muted,
}) => (
  <span
    aria-hidden
    style={{ width: size, height: size, fontSize: Math.round(size * 0.36) }}
    className={`flex shrink-0 items-center justify-center rounded-full font-black tracking-[-0.02em] ${
      muted
        ? 'bg-surface-sunken text-ink-muted'
        : 'bg-[color-mix(in_srgb,var(--color-brand)_14%,var(--color-surface))] text-brand-ink'
    }`}
  >
    {initials(name)}
  </span>
);

/** "Thời vụ · 31/10" — the employment type, with the end date when there is one. */
export const EmploymentText: React.FC<{
  type: EmploymentType | null | undefined;
  endDate?: string | null;
}> = ({ type, endDate }) => {
  if (!type) return <span className="text-ink-muted">—</span>;
  const meta = EMPLOYMENT_META[type];
  const Icon = meta.icon;
  return (
    <span className="inline-flex items-center gap-2 whitespace-nowrap text-sm font-semibold text-ink">
      <Icon className="h-4 w-4 text-ink-muted" aria-hidden />
      {meta.label}
      {type !== 'PERMANENT' && endDate && ` · ${dayMonth(endDate)}`}
    </span>
  );
};

export const BarnChips: React.FC<{ barns: Worker['barns']; max?: number }> = ({
  barns,
  max = 3,
}) => {
  if (barns.length === 0) return <span className="text-sm text-ink-muted">—</span>;
  const shown = barns.slice(0, max);
  return (
    <span className="flex flex-wrap gap-1.5" aria-label={barns.map((b) => b.name).join(', ')}>
      {shown.map((b) => (
        <span
          key={b.id}
          title={b.name}
          className="inline-flex h-6 min-w-6 items-center justify-center rounded-md border border-line bg-surface-sunken px-1.5 text-xs font-extrabold text-ink"
        >
          {barnMark(b.name)}
        </span>
      ))}
      {barns.length > max && (
        <span className="inline-flex h-6 items-center px-1 text-xs font-bold text-ink-muted">
          +{barns.length - max}
        </span>
      )}
    </span>
  );
};
