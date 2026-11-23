import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Link } from 'react-router-dom';

interface BarnTabsProps {
  /** On the overview the tab is the page itself; on a barn it leads back to the overview. */
  current?: boolean;
  /** Commands on the same centre line, right side. */
  actions?: React.ReactNode;
}

/**
 * The barns section's one 52px bar (design: Barns / BarnDetail boards): the tab underlined on the hairline,
 * actions on the same line. "Chuyển bò" joins once that page exists.
 */
export const BarnTabs: React.FC<BarnTabsProps> = ({ current = true, actions }) => {
  const { t } = useLingui();
  const tab =
    'relative -mb-px inline-flex items-center border-b-2 border-brand px-0.5 pt-0.5 text-[14.5px] font-bold leading-5 text-ink';
  return (
    <div className="flex h-[52px] shrink-0 items-stretch justify-between gap-6 border-b border-line px-4 sm:px-8">
      <nav aria-label={t`Mục chuồng trại`} className="flex items-stretch gap-6">
        {current ? (
          <span aria-current="page" className={tab}>
            <Trans>Tổng quan chuồng</Trans>
          </span>
        ) : (
          <Link
            to="/app/barns"
            className={`${tab} no-underline focus-visible:outline-2 focus-visible:outline-focus`}
          >
            <Trans>Tổng quan chuồng</Trans>
          </Link>
        )}
      </nav>
      {actions && <span className="flex items-center gap-2">{actions}</span>}
    </div>
  );
};
