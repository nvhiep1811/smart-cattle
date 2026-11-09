import React from 'react';
import { glassBackdropClass, panelClass } from './classes';
import { QueryState } from './QueryState';

/**
 * A queue board (Duyệt kết quả, Sổ bệnh): the glass toolbar on top, the list on the left in a panel, the picked item
 * on the right. Loading and errors cover both panels.
 */
export const BoardLayout: React.FC<{
  /** The page's name, for screen readers. */
  title: string;
  toolbar: React.ReactNode;
  isLoading: boolean;
  error: unknown;
  onRetry: () => void;
  listLabel: string;
  list: React.ReactNode;
  asideLabel: string;
  aside: React.ReactNode;
}> = ({ title, toolbar, isLoading, error, onRetry, listLabel, list, asideLabel, aside }) => (
  <section aria-label={title} className="relative isolate flex h-full min-h-0 flex-col bg-ground">
    <h1 className="sr-only">{title}</h1>
    <div
      aria-hidden
      className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
    />
    {toolbar}
    <QueryState isLoading={isLoading} error={error} onRetry={onRetry}>
      <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 lg:grid-cols-[minmax(0,1fr)_420px]">
        <section
          aria-label={listLabel}
          className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface`}
        >
          {list}
        </section>
        <aside
          aria-label={asideLabel}
          className={`${panelClass} flex min-h-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]`}
        >
          {aside}
        </aside>
      </div>
    </QueryState>
  </section>
);
