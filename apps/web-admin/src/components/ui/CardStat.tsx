import React from 'react';

/**
 * One number of a card's bottom row, with an optional muted note under it; the first one lines up with the
 * card's text inset.
 */
export const CardStat: React.FC<{
  label: string;
  children: React.ReactNode;
  note?: React.ReactNode;
  first?: boolean;
  /** Colour class of the number, e.g. amber when below target. */
  tone?: string;
}> = ({ label, children, note, first, tone = 'text-ink' }) => (
  <div
    className={`flex min-w-0 flex-col gap-1 py-2.5 pb-3 ${first ? 'pl-8 pr-4' : 'border-l border-line px-4'}`}
  >
    <dt className="text-[11px] font-semibold leading-[14px] text-ink-muted">{label}</dt>
    <dd className={`m-0 truncate text-[13px] font-extrabold leading-[18px] tabular-nums ${tone}`}>
      {children}
    </dd>
    {note != null && (
      <dd className="m-0 -mt-0.5 truncate text-[11.5px] leading-[14px] text-ink-muted">{note}</dd>
    )}
  </div>
);
