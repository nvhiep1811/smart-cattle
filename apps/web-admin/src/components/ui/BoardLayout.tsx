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
  isEmpty?: boolean;
  empty?: { title: string; description?: string; action?: React.ReactNode; icon?: React.ReactNode };
  listLabel: string;
  list: React.ReactNode;
  asideLabel: string;
  aside: React.ReactNode;
}> = ({
  title,
  toolbar,
  isLoading,
  error,
  onRetry,
  isEmpty,
  empty,
  listLabel,
  list,
  asideLabel,
  aside,
}) => (
  <section aria-label={title} className="relative isolate flex h-full min-h-0 flex-col bg-ground">
    <h1 className="sr-only">{title}</h1>
    <div
      aria-hidden
      className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
    />
    {toolbar}
    <QueryState
      isLoading={isLoading}
      error={error}
      onRetry={onRetry}
      isEmpty={isEmpty}
      empty={empty}
    >
      <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 max-lg:auto-rows-max max-lg:overflow-y-auto md:pl-[calc(1rem+var(--platform-pill-inset,0px))] lg:grid-cols-[minmax(0,1fr)_clamp(340px,32vw,420px)]">
        <section
          aria-label={listLabel}
          className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface max-lg:min-h-[360px]`}
        >
          {list}
        </section>
        <aside
          aria-label={asideLabel}
          className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]`}
        >
          {aside}
        </aside>
      </div>
    </QueryState>
  </section>
);
