import { Trans } from '@lingui/react/macro';
import React from 'react';
import type { BarnAttention } from '@/api/tenant/barns';
import cowImg from '@/assets/barn-cow.png';
import { glowRipple } from '@/components/ui/waitingGlow';
import { toneOf, type PlanCow, type Tone } from '../barnLabels';

/** Above this many places, or this many places per row, cells shrink to dots. */
const CELL_LIMIT = 40;
const ROW_CELL_LIMIT = 20;

// Without lots (the setup preview) every animal takes the brand colour.
const BRAND: [string, string] = ['var(--color-brand)', 'var(--color-brand)'];

interface BarnPlanProps {
  capacity: number;
  occupancy: number;
  attention?: BarnAttention[];
  /** Tie-stall and pen barns lay out their real rows; group housing uses two rows. */
  slotsPerRow?: number | null;
  /** Slots cattle stand in; with slotsPerRow, cells sit where the cattle really are. */
  occupiedSlots?: number[];
  /** The barn's cattle grouped by lot (overview): cells take lot colours, two rows, lot by lot. */
  cows?: PlanCow[];
}

type Cell = { tone: Tone; color: [string, string]; tip?: string; awaiting?: boolean } | null;

const CowCell: React.FC<{ cell: NonNullable<Cell>; compact: boolean }> = ({ cell, compact }) => (
  <span
    title={cell.tip}
    style={{ '--cl': cell.color[0], '--cd': cell.color[1] } as React.CSSProperties}
    className={`relative flex items-center justify-center border [--c:var(--cl)] dark:[--c:var(--cd)] ${
      compact
        ? 'h-3 rounded-full border-[color-mix(in_srgb,var(--c)_55%,transparent)] bg-[var(--c)]'
        : 'h-[30px] rounded-md border-[color-mix(in_srgb,var(--c)_55%,transparent)] bg-[color-mix(in_srgb,var(--c)_20%,transparent)]'
    } ${cell.awaiting || cell.tone === 'severe' ? 'shadow-[0_0_0_1.5px_#e11d48]' : ''}`}
  >
    {(cell.tone !== 'ok' || cell.awaiting) && (
      <span
        aria-hidden
        className={`absolute right-[3px] top-[3px] h-[7px] w-[7px] rounded-full bg-[#e11d48] shadow-[0_0_0_1.5px_var(--color-surface)] ${
          cell.awaiting ? glowRipple : ''
        }`}
      />
    )}
    {!compact && (
      <img
        src={cowImg}
        alt=""
        aria-hidden
        draggable={false}
        className="pointer-events-none block h-6 w-auto select-none"
      />
    )}
  </span>
);

/**
 * One cell per place. With the barn's cattle by lot (overview) the cells run lot by lot in two rows, then the
 * empty places. Otherwise slotted barns draw each animal in its own slot, and group housing puts flagged
 * cattle (worst first) before the rest of the herd.
 */
export const BarnPlan: React.FC<BarnPlanProps> = ({
  capacity,
  occupancy,
  attention = [],
  slotsPerRow,
  occupiedSlots,
  cows,
}) => {
  if (capacity <= 0) {
    return (
      <p className="m-0 text-center text-xs text-ink-muted">
        <Trans>Chưa đặt sức chứa</Trans>
      </p>
    );
  }
  let cells: Cell[];
  let cols: number;
  if (cows) {
    cells = [
      ...cows.map((c) => ({ tone: c.tone, color: c.color, tip: c.tip, awaiting: c.awaiting })),
      ...Array.from({ length: Math.max(0, capacity - cows.length) }, () => null),
    ];
    cols = Math.ceil(cells.length / (cells.length > CELL_LIMIT ? 4 : 2));
  } else if (slotsPerRow && occupiedSlots) {
    const taken = new Set(occupiedSlots);
    const flaggedAt = new Map(attention.filter((a) => a.slotNo != null).map((a) => [a.slotNo, a]));
    cells = Array.from({ length: capacity }, (_, i) => {
      const flagged = flaggedAt.get(i + 1);
      return taken.has(i + 1)
        ? { tone: toneOf(flagged), color: BRAND, tip: flagged?.code, awaiting: flagged?.awaiting }
        : null;
    });
    cols = slotsPerRow;
  } else {
    const flagged: Cell[] = attention.map((a) => ({
      tone: toneOf(a),
      color: BRAND,
      tip: a.code,
      awaiting: a.awaiting,
    }));
    cells = [
      ...flagged,
      ...Array.from({ length: Math.max(0, occupancy - flagged.length) }, () => ({
        tone: 'ok' as Tone,
        color: BRAND,
      })),
      ...Array.from({ length: Math.max(0, capacity - occupancy) }, () => null),
    ].slice(0, Math.max(capacity, occupancy));
    cols = Math.ceil(capacity / (capacity > CELL_LIMIT ? 4 : 2));
  }
  const compact = cells.length > CELL_LIMIT || cols > ROW_CELL_LIMIT;

  return (
    <div
      className="grid gap-1"
      style={{ gridTemplateColumns: `repeat(${Math.max(1, cols)}, minmax(0, 1fr))` }}
    >
      {cells.map((cell, i) =>
        cell === null ? (
          <span
            key={i}
            className={`${compact ? 'h-3 rounded-full' : 'h-[30px] rounded-md'} border border-dashed border-[#d4d9d7] dark:border-[rgba(167,243,208,0.22)]`}
          />
        ) : (
          <CowCell key={i} cell={cell} compact={compact} />
        ),
      )}
    </div>
  );
};
