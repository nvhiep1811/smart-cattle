import React from 'react';
import { groupedListClass } from './classes';

/** One row of an iOS action list: icon tile and label on the left, a chevron on the right. */
export const actionRowClass =
  'flex min-h-[50px] w-full cursor-pointer items-center justify-between gap-3 border-0 bg-transparent px-4 text-left text-base text-ink no-underline hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus';

/** The coloured square icon of an action row (Settings-app look). */
export const ActionIcon: React.FC<{ color: string; children: React.ReactNode }> = ({
  color,
  children,
}) => (
  <span
    aria-hidden
    style={{ background: color }}
    className="inline-flex h-[30px] w-[30px] shrink-0 items-center justify-center rounded-lg text-white"
  >
    {children}
  </span>
);

/** An iOS grouped section: a quiet title (and an aside on the right) over a rounded group of rows. */
export const IosSection: React.FC<{
  title: string;
  aside?: React.ReactNode;
  children: React.ReactNode;
}> = ({ title, aside, children }) => (
  <section className="flex shrink-0 flex-col gap-1.5">
    <div className="flex items-baseline justify-between px-4 text-[13px] font-semibold text-ink-muted">
      <h3 className="m-0 text-[13px] font-semibold">{title}</h3>
      {aside}
    </div>
    <div className={groupedListClass}>{children}</div>
  </section>
);

/** A label and its value on one row of an iOS group (value right-aligned, bold). */
export const IosRow: React.FC<{ label: string; children: React.ReactNode }> = ({
  label,
  children,
}) => (
  <div className="flex min-h-12 items-center justify-between gap-4 px-4 py-2.5 text-[14.5px]">
    <span className="shrink-0 text-ink-muted">{label}</span>
    <span className="min-w-0 text-right font-semibold text-ink">{children}</span>
  </div>
);
