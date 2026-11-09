import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';

interface SlotPickerProps {
  rowCount: number;
  slotsPerRow: number;
  /** Slots other cattle stand in; they cannot be picked. */
  occupied: number[];
  value: number | null;
  onChange: (slot: number) => void;
  /** The animal's own slot when it stays in the barn. */
  current?: number | null;
  label: string;
}

/** Radio grid of a barn's slots, one line per row, numbered row by row from 1. */
export const SlotPicker: React.FC<SlotPickerProps> = ({
  rowCount,
  slotsPerRow,
  occupied,
  value,
  onChange,
  current,
  label,
}) => {
  const { t } = useLingui();
  const taken = new Set(occupied);
  return (
    <fieldset className="m-0 flex min-w-0 flex-col gap-1.5 border-0 p-0">
      <legend className="sr-only">{label}</legend>
      {Array.from({ length: rowCount }, (_, row) => (
        <div key={row} className="flex items-start gap-2">
          <span className="w-12 shrink-0 pt-1.5 text-[11px] font-bold leading-4 text-ink-muted">
            <Trans>Dãy</Trans> {row + 1}
          </span>
          <div className="flex min-w-0 flex-1 flex-wrap gap-1">
            {Array.from({ length: slotsPerRow }, (_, i) => {
              const slot = row * slotsPerRow + i + 1;
              const own = slot === current;
              const blocked = taken.has(slot) || own;
              const on = slot === value;
              return (
                <label
                  key={slot}
                  title={own ? t`Ô đang ở` : blocked ? t`Đã có bò` : t`Ô ${slot}`}
                  className={`flex h-7 min-w-9 items-center justify-center rounded-md border px-1 font-mono text-[11px] font-bold tabular-nums has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-focus ${
                    on
                      ? 'border-brand bg-brand text-on-brand'
                      : own
                        ? 'border-brand/50 bg-[color-mix(in_srgb,var(--color-brand)_12%,transparent)] text-brand-ink'
                        : blocked
                          ? 'cursor-not-allowed border-line bg-surface-sunken text-ink-placeholder line-through'
                          : 'cursor-pointer border-dashed border-line-strong bg-surface text-ink hover:border-brand hover:text-brand-ink'
                  }`}
                >
                  <input
                    type="radio"
                    name={label}
                    value={slot}
                    checked={on}
                    disabled={blocked}
                    onChange={() => onChange(slot)}
                    className="sr-only"
                  />
                  {slot}
                </label>
              );
            })}
          </div>
        </div>
      ))}
    </fieldset>
  );
};
