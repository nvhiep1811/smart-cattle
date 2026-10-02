import React from 'react';
import type { BarnAttention } from '@/api/tenant/barns';

/** Above this many places, or this many places per row, cells shrink to dots. */
const CELL_LIMIT = 40;
const ROW_CELL_LIMIT = 20;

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

interface BarnPlanProps {
  capacity: number;
  occupancy: number;
  attention?: BarnAttention[];
  /** Tie-stall and pen barns lay out their real rows; group housing uses two rows. */
  slotsPerRow?: number | null;
}

/**
 * One cell per place, occupied ones first: flagged cattle (worst first) take the first cells so the colours
 * read at a glance, then the rest of the herd, then empty places.
 */
export const BarnPlan: React.FC<BarnPlanProps> = ({
  capacity,
  occupancy,
  attention = [],
  slotsPerRow,
}) => {
  if (capacity <= 0) {
    return <p className="m-0 text-center text-xs text-ink-muted">Chưa đặt sức chứa</p>;
  }
  const flagged = attention.map((a) => ({
    tone: (a.severity === 'SEVERE' ? 'severe' : 'moderate') as Tone,
    code: a.code,
  }));
  const cells: { tone: Tone | null; code?: string }[] = [
    ...flagged,
    ...Array.from({ length: Math.max(0, occupancy - flagged.length) }, () => ({
      tone: 'ok' as Tone,
    })),
    ...Array.from({ length: Math.max(0, capacity - occupancy) }, () => ({ tone: null })),
  ].slice(0, Math.max(capacity, occupancy));
  const cols = slotsPerRow ?? Math.ceil(capacity / (capacity > CELL_LIMIT ? 4 : 2));
  const compact = capacity > CELL_LIMIT || cols > ROW_CELL_LIMIT;

  return (
    <div
      className="grid gap-1"
      style={{ gridTemplateColumns: `repeat(${Math.max(1, cols)}, minmax(0, 1fr))` }}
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
            className={`${TONE_STYLE[cell.tone]} flex items-center justify-center border border-[color-mix(in_srgb,var(--c)_38%,transparent)] ${
              compact
                ? 'h-3 rounded-full bg-[var(--c)]'
                : 'h-[30px] rounded-md bg-[color-mix(in_srgb,var(--c)_10%,transparent)]'
            }`}
          >
            {!compact && <CowMark />}
          </span>
        ),
      )}
    </div>
  );
};
