import React from 'react';
import type { BarnAttention, BarnSummary } from '@/api/tenant/barns';

/** Above this many places a barn plan switches from cow cells to compact dots. */
const CELL_LIMIT = 40;

type Tone = 'ok' | 'moderate' | 'severe';

const TONE_STYLE: Record<Tone, string> = {
  ok: '[--c:var(--color-brand)]',
  moderate: '[--c:#d97706] dark:[--c:#fbbf24]',
  severe: '[--c:var(--color-danger)]',
};

const CowMark = () => (
  <svg width="20" height="12" viewBox="0 0 20 12" aria-hidden className="block rotate-90">
    <ellipse cx="11.5" cy="6" rx="7.5" ry="4.6" style={{ fill: 'var(--c)' }} />
    <circle cx="3.4" cy="6" r="2.6" style={{ fill: 'var(--c)' }} />
  </svg>
);

/**
 * One place per cell, occupied ones first: flagged cattle (worst first) take the first cells so the colours
 * read at a glance, then the rest of the herd, then empty places.
 */
const places = (barn: BarnSummary): { tone: Tone | null; code?: string }[] => {
  const flagged = barn.attention.map((a: BarnAttention) => ({
    tone: (a.severity === 'SEVERE' ? 'severe' : 'moderate') as Tone,
    code: a.code,
  }));
  const healthy = Math.max(0, barn.occupancy - flagged.length);
  const empty = Math.max(0, barn.capacity - barn.occupancy);
  return [
    ...flagged,
    ...Array.from({ length: healthy }, () => ({ tone: 'ok' as Tone })),
    ...Array.from({ length: empty }, () => ({ tone: null })),
  ];
};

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

/** Barn card: name and attention chip, a plan with one cell per place, and four numbers pinned to the bottom. */
export const BarnCard: React.FC<{ barn: BarnSummary }> = ({ barn }) => {
  const inactive = barn.status === 'INACTIVE';
  const severe = barn.attention.filter((a) => a.severity === 'SEVERE').length;
  const cells = places(barn);
  const compact = barn.capacity > CELL_LIMIT;
  const cols = Math.max(1, compact ? Math.ceil(barn.capacity / 4) : Math.ceil(barn.capacity / 2));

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
      className={`flex min-w-0 flex-col overflow-hidden rounded-2xl border border-line bg-surface ${inactive ? 'opacity-70' : ''}`}
    >
      <header className="flex items-center justify-between gap-3 px-4 py-3">
        <h3 className="m-0 min-w-0 truncate text-[15px] font-extrabold leading-5 text-ink">
          {barn.name}
        </h3>
        <span
          className={`inline-flex shrink-0 items-center gap-1.5 rounded-full border py-0.5 pl-[7px] pr-[9px] text-[11px] font-bold leading-4 ${chip.className}`}
        >
          <span aria-hidden className={`h-1.5 w-1.5 rounded-full ${chip.dot}`} />
          {chip.text}
        </span>
      </header>

      <div
        role="img"
        aria-label={`${barn.occupancy} trên ${barn.capacity} chỗ, ${barn.attention.length} con cần chú ý`}
        className="relative flex flex-1 flex-col justify-center border-y border-line bg-surface bg-[linear-gradient(color-mix(in_srgb,var(--color-ink)_4.5%,transparent)_1px,transparent_1px),linear-gradient(90deg,color-mix(in_srgb,var(--color-ink)_4.5%,transparent)_1px,transparent_1px)] bg-[size:24px_24px] px-4 py-3.5"
      >
        {barn.capacity === 0 ? (
          <p className="m-0 text-center text-xs text-ink-muted">Chưa đặt sức chứa</p>
        ) : (
          <div
            className="grid gap-1"
            style={{ gridTemplateColumns: `repeat(${cols}, minmax(0, 1fr))` }}
          >
            {cells.map((cell, i) =>
              cell.tone === null ? (
                <span
                  key={i}
                  className={`${compact ? 'h-3 rounded-full' : 'h-[30px] rounded-md'} border border-dashed border-line-strong`}
                />
              ) : (
                <span
                  key={i}
                  title={cell.code}
                  className={`${TONE_STYLE[cell.tone]} flex items-center justify-center border border-[color-mix(in_srgb,var(--c)_38%,transparent)] bg-[color-mix(in_srgb,var(--c)_10%,transparent)] ${
                    compact ? 'h-3 rounded-full !bg-[var(--c)]' : 'h-[30px] rounded-md'
                  }`}
                >
                  {!compact && <CowMark />}
                </span>
              ),
            )}
          </div>
        )}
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
