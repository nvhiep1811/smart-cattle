import React from 'react';
import { glassCardClass } from './classes';
import { SymbolTile, type SymbolTileState } from './SymbolTile';

/** One glass number widget: a state-reactive icon tile and label on top, the number and its detail below. */
export const GlassStat: React.FC<{
  label: string;
  icon: React.ReactNode;
  state: SymbolTileState;
  statusLabel?: string;
  children: React.ReactNode;
}> = ({ label, icon, state, statusLabel, children }) => (
  <section
    aria-label={label}
    className={`group ${glassCardClass} flex min-h-[112px] min-w-0 flex-col justify-between gap-3 p-4 pl-5`}
  >
    <h2 className="m-0 flex items-center gap-2 text-[13px] font-semibold leading-4 text-ink-muted">
      <SymbolTile state={state} title={statusLabel}>
        {icon}
      </SymbolTile>
      {label}
    </h2>
    {children}
  </section>
);

/** The big number of a GlassStat, with an optional small unit. */
export const StatValue: React.FC<{ value: React.ReactNode; unit?: string }> = ({ value, unit }) => (
  <strong className="whitespace-nowrap text-[30px] font-bold leading-8 tracking-[-0.035em] text-ink tabular-nums">
    {value}
    {unit && (
      <span className="text-[13px] font-semibold tracking-normal text-ink-muted"> {unit}</span>
    )}
  </strong>
);
