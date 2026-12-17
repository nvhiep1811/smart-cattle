import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { glassBackdropClass, glassCardClass, panelClass } from '@/components/ui/classes';
import { QueryState } from '@/components/ui/QueryState';
import { LotTabs } from './LotTabs';

/** The board's two sheets: the main one (a green CarePanelHeader over its rows) and the sunken side one. */
export const LotBoardPanels: React.FC<{
  mainLabel: string;
  main: React.ReactNode;
  asideLabel: string;
  aside: React.ReactNode;
}> = ({ mainLabel, main, asideLabel, aside }) => (
  <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 pt-4 max-lg:auto-rows-max max-lg:overflow-y-auto lg:grid-cols-[minmax(0,1fr)_clamp(300px,30vw,360px)]">
    <section
      aria-label={mainLabel}
      className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface max-lg:min-h-[360px]`}
    >
      {main}
    </section>
    <aside
      aria-label={asideLabel}
      className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]`}
    >
      {aside}
    </aside>
  </div>
);

/**
 * A lot board under Lô nuôi, built like Lịch chăm sóc: the tabs, a glass toolbar card, then the two sheets. A board
 * whose sheets share state renders them itself as children (LotBoardPanels).
 */
export const LotBoardFrame: React.FC<{
  title: string;
  toolbar: React.ReactNode;
  isLoading: boolean;
  error: unknown;
  onRetry: () => void;
  isEmpty?: boolean;
  empty?: { title: string; description?: string; action?: React.ReactNode; icon?: React.ReactNode };
  mainLabel: string;
  main: React.ReactNode;
  asideLabel: string;
  aside: React.ReactNode;
  children?: React.ReactNode;
}> = ({
  title,
  toolbar,
  isLoading,
  error,
  onRetry,
  isEmpty,
  empty,
  mainLabel,
  main,
  asideLabel,
  aside,
  children,
}) => {
  const { t } = useLingui();
  return (
    <section aria-label={title} className="relative isolate flex h-full min-h-0 flex-col bg-ground">
      <h1 className="sr-only">{title}</h1>
      <div
        aria-hidden
        className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
      />
      <LotTabs />
      <QueryState
        isLoading={isLoading}
        error={error}
        onRetry={onRetry}
        isEmpty={isEmpty}
        empty={empty}
      >
        {toolbar && (
          <div className="shrink-0 px-4 pt-3">
            <div
              role="toolbar"
              aria-label={t`Công cụ ${{ title: title.toLowerCase() }}`}
              className={`${glassCardClass} flex flex-wrap items-center gap-2 bg-white/92! p-2 dark:bg-[#111714]/92!`}
            >
              {toolbar}
            </div>
          </div>
        )}
        {children ?? (
          <LotBoardPanels mainLabel={mainLabel} main={main} asideLabel={asideLabel} aside={aside} />
        )}
      </QueryState>
    </section>
  );
};
