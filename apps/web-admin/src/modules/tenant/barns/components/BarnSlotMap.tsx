import { t } from '@lingui/core/macro';
import { Trans } from '@lingui/react/macro';
import React from 'react';
import type { BarnAttention, BarnSlots, SlotCattle } from '@/api/tenant/barns';
import { TONE_COLOR, cowTone } from '../barnLabels';

interface BarnSlotMapProps {
  barn: BarnSlots;
  attention: BarnAttention[];
  selectedId: string | null;
  onSelect: (cattleId: string) => void;
}

const CowCell: React.FC<{
  cow: SlotCattle;
  attention: BarnAttention | undefined;
  selected: boolean;
  onSelect: () => void;
}> = ({ cow, attention, selected, onSelect }) => {
  const tone = cowTone(attention, cow.healthIndex.score);
  const score = cow.healthIndex.score;
  return (
    <button
      type="button"
      onClick={onSelect}
      aria-pressed={selected}
      aria-label={`${t`Bò ${cow.code}`}${cow.slotNo != null ? t`, ô ${cow.slotNo}` : ''}${t`, sức khoẻ ${score ?? '—'}%`}`}
      className={`${TONE_COLOR[tone]} flex h-10 w-full min-w-0 shrink-0 cursor-pointer items-center gap-2 rounded-[10px] border pl-2 pr-2.5 text-left focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-focus ${
        selected
          ? 'border-[var(--c)] bg-[color-mix(in_srgb,var(--c)_16%,var(--color-surface))] shadow-[0_0_0_1px_var(--c)]'
          : 'border-[color-mix(in_srgb,var(--c)_35%,transparent)] bg-[color-mix(in_srgb,var(--c)_7%,var(--color-surface))] hover:bg-[color-mix(in_srgb,var(--c)_13%,var(--color-surface))]'
      }`}
    >
      <span aria-hidden className="h-5 w-1 shrink-0 rounded-full bg-[var(--c)]" />
      <span className="flex min-w-0 flex-1 flex-col gap-1">
        <span className="flex items-baseline gap-2">
          {cow.slotNo != null && (
            <span className="w-5 shrink-0 font-mono text-[10px] font-bold leading-4 text-ink-muted tabular-nums">
              {String(cow.slotNo).padStart(2, '0')}
            </span>
          )}
          <span className="min-w-0 flex-1 truncate font-mono text-xs font-extrabold leading-4 text-ink">
            {cow.code}
          </span>
          <span className="shrink-0 text-xs font-bold leading-4 text-ink tabular-nums">
            {score != null ? `${score}%` : '—'}
          </span>
        </span>
        <span className="block h-1 rounded-full bg-[color-mix(in_srgb,var(--color-ink)_10%,transparent)]">
          <span
            className="block h-1 rounded-full bg-[var(--c)]"
            style={{ width: `${score ?? 0}%` }}
          />
        </span>
      </span>
    </button>
  );
};

const EmptyCell: React.FC<{ slot: number }> = ({ slot }) => (
  <span className="flex h-10 shrink-0 items-center gap-2 rounded-[10px] border border-dashed border-line-strong px-2.5 text-xs leading-4 text-ink-placeholder">
    <span className="font-mono text-[10px] font-bold tabular-nums">
      {String(slot).padStart(2, '0')}
    </span>

    <Trans>Trống</Trans>
  </span>
);

const Alley: React.FC = () => (
  <div aria-hidden className="relative flex w-[22px] shrink-0 items-center justify-center">
    <span className="absolute inset-y-0 left-1/2 border-l border-dashed border-line-strong" />
    <span className="relative rotate-180 bg-surface py-2 font-mono text-[9px] font-bold uppercase tracking-[0.18em] text-ink-muted [writing-mode:vertical-rl]">
      <Trans>Lối cho ăn</Trans>
    </span>
  </div>
);

/**
 * Tie-stall and pen barns: each row is a column of slots, rows facing each other across a feed alley in pairs.
 * Group housing lists its cattle without places.
 */
export const BarnSlotMap: React.FC<BarnSlotMapProps> = ({
  barn,
  attention,
  selectedId,
  onSelect,
}) => {
  const flagged = new Map(attention.map((a) => [a.cattleId, a]));
  const cell = (cow: SlotCattle) => (
    <CowCell
      key={cow.id}
      cow={cow}
      attention={flagged.get(cow.id)}
      selected={cow.id === selectedId}
      onSelect={() => onSelect(cow.id)}
    />
  );
  const { rowCount, slotsPerRow } = barn.layout;

  if (barn.layout.layoutType === 'GROUP' || !rowCount || !slotsPerRow) {
    return barn.cattle.length === 0 ? (
      <p className="m-0 py-6 text-center text-[13px] text-ink-muted">
        <Trans>Chuồng chưa có bò.</Trans>
      </p>
    ) : (
      <div className="grid grid-cols-[repeat(auto-fill,minmax(136px,1fr))] content-start gap-1.5">
        {barn.cattle.map(cell)}
      </div>
    );
  }

  const bySlot = new Map(barn.cattle.filter((c) => c.slotNo != null).map((c) => [c.slotNo, c]));
  const unplaced = barn.cattle.filter((c) => c.slotNo == null);
  const rows = Array.from({ length: rowCount }, (_, r) => (
    <div key={r} className="flex min-w-[150px] flex-1 flex-col gap-1.5">
      <span className="text-[11px] font-bold leading-4 text-ink-muted">
        <Trans>Dãy</Trans> {r + 1}
      </span>
      {Array.from({ length: slotsPerRow }, (_, i) => {
        const slot = r * slotsPerRow + i + 1;
        const cow = bySlot.get(slot);
        return cow ? cell(cow) : <EmptyCell key={slot} slot={slot} />;
      })}
    </div>
  ));

  return (
    <div className="flex flex-col gap-3">
      <div className="flex items-stretch gap-2">
        {rows.map((row, r) => (
          <React.Fragment key={r}>
            {row}
            {r % 2 === 0 && r + 1 < rows.length && <Alley />}
            {r % 2 === 1 && r + 1 < rows.length && <span aria-hidden className="w-2 shrink-0" />}
          </React.Fragment>
        ))}
      </div>
      {unplaced.length > 0 && (
        <div className="flex flex-col gap-1.5">
          <span className="text-[11px] font-bold leading-4 text-ink-muted">
            <Trans>Chưa xếp ô</Trans>
          </span>
          <div className="grid grid-cols-[repeat(auto-fill,minmax(136px,1fr))] gap-1.5">
            {unplaced.map(cell)}
          </div>
        </div>
      )}
    </div>
  );
};
