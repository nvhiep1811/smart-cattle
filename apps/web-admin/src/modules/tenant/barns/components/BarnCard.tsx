import React from 'react';
import { Settings } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { BarnSummary } from '@/api/tenant/barns';
import { BarnPlan } from './BarnPlan';

const Stat: React.FC<{ label: string; children: React.ReactNode; first?: boolean }> = ({
  label,
  children,
  first,
}) => (
  <div className={`flex min-w-0 flex-col gap-1 px-4 py-2.5 ${first ? '' : 'border-l border-line'}`}>
    <dt className="text-[11px] font-semibold leading-[14px] text-ink-muted">{label}</dt>
    <dd className="m-0 truncate text-[13px] font-extrabold leading-[18px] text-ink tabular-nums">
      {children}
    </dd>
  </div>
);

interface BarnCardProps {
  barn: BarnSummary;
  /** Owners get a settings button that opens the barn setup. */
  onSetup?: () => void;
}

/**
 * Barn card: name and attention chip, a plan with one cell per place, and four numbers pinned to the bottom.
 * The whole card opens the barn; the settings button sits above that link.
 */
export const BarnCard: React.FC<BarnCardProps> = ({ barn, onSetup }) => {
  const inactive = barn.status === 'INACTIVE';
  const severe = barn.attention.filter((a) => a.severity === 'SEVERE').length;
  const slotted = barn.layout.layoutType !== 'GROUP';

  const chip = inactive
    ? {
        text: 'Ngừng dùng',
        className: 'bg-surface-sunken text-ink-muted border-line',
        dot: 'bg-ink-muted',
      }
    : barn.attention.length > 0
      ? severe > 0
        ? {
            text: `${barn.attention.length} cần chú ý`,
            className:
              'bg-[color-mix(in_srgb,#fb7185_16%,transparent)] text-danger border-[color-mix(in_srgb,#fb7185_40%,transparent)]',
            dot: 'bg-[#fb7185]',
          }
        : {
            text: `${barn.attention.length} cần chú ý`,
            className:
              'bg-[color-mix(in_srgb,#fbbf24_16%,transparent)] text-warning border-[color-mix(in_srgb,#fbbf24_40%,transparent)]',
            dot: 'bg-[#fbbf24]',
          }
      : {
          text: 'Ổn định',
          className:
            'bg-[color-mix(in_srgb,var(--color-brand)_12%,transparent)] text-brand-ink border-[color-mix(in_srgb,var(--color-brand)_30%,transparent)]',
          dot: 'bg-brand',
        };

  return (
    <article
      aria-label={barn.name}
      className={`relative flex min-w-0 flex-col overflow-hidden rounded-2xl border border-line bg-surface transition-colors hover:border-line-strong ${inactive ? 'opacity-70' : ''}`}
    >
      <header className="flex items-center justify-between gap-3 px-4 py-3">
        <h3 className="m-0 min-w-0 truncate text-[15px] font-extrabold leading-5 text-ink">
          <Link
            to={`/app/barns/${barn.id}`}
            className="text-inherit no-underline outline-none after:absolute after:inset-0 after:rounded-2xl after:content-[''] focus-visible:after:outline-2 focus-visible:after:-outline-offset-2 focus-visible:after:outline-focus"
          >
            {barn.name}
          </Link>
        </h3>
        <span className="flex shrink-0 items-center gap-2">
          <span
            className={`inline-flex items-center gap-1.5 rounded-full border py-0.5 pl-[7px] pr-[9px] text-[11px] font-bold leading-4 ${chip.className}`}
          >
            <span aria-hidden className={`h-1.5 w-1.5 rounded-full ${chip.dot}`} />
            {chip.text}
          </span>
          {onSetup && (
            <button
              type="button"
              onClick={onSetup}
              aria-label={`Thiết lập ${barn.name}`}
              title="Thiết lập chuồng"
              className="relative z-10 flex h-7 w-7 items-center justify-center rounded-lg text-ink-muted cursor-pointer hover:bg-surface-sunken hover:text-ink focus-visible:outline-2 focus-visible:outline-focus"
            >
              <Settings className="h-4 w-4" aria-hidden />
            </button>
          )}
        </span>
      </header>

      <div
        role="img"
        aria-label={`${barn.occupancy} trên ${barn.capacity} chỗ${slotted ? `, ${barn.layout.rowCount} dãy × ${barn.layout.slotsPerRow} ô` : ''}, ${barn.attention.length} con cần chú ý`}
        className="relative flex flex-1 flex-col justify-center border-y border-line bg-surface bg-[linear-gradient(color-mix(in_srgb,var(--color-ink)_4.5%,transparent)_1px,transparent_1px),linear-gradient(90deg,color-mix(in_srgb,var(--color-ink)_4.5%,transparent)_1px,transparent_1px)] bg-[size:24px_24px] px-4 py-3.5"
      >
        <BarnPlan
          capacity={barn.capacity}
          occupancy={barn.occupancy}
          attention={barn.attention}
          slotsPerRow={slotted ? barn.layout.slotsPerRow : null}
          occupiedSlots={slotted ? barn.occupiedSlots : undefined}
        />
      </div>

      <dl className="m-0 grid grid-cols-4">
        <Stat label="Lấp đầy" first>
          {barn.occupancy}/{barn.capacity}
        </Stat>
        <Stat label="Cân TB">
          {barn.averageWeightKg != null
            ? `${barn.averageWeightKg.toLocaleString('vi-VN')} kg`
            : '—'}
        </Stat>
        <Stat label="Ca bệnh 14 ngày">
          {barn.caseCount}
          {barn.severeCaseCount > 0 && (
            <span className="text-danger"> · {barn.severeCaseCount} nặng</span>
          )}
        </Stat>
        <Stat label="Việc hôm nay">{barn.careDueToday}</Stat>
      </dl>
    </article>
  );
};
