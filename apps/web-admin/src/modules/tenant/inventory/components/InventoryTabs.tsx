import { useLingui } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React from 'react';
import { NavLink } from 'react-router-dom';

const TABS = [
  {
    to: '/app/inventory',
    get label() {
      return t`Vật tư`;
    },
    end: true,
  },
  {
    to: '/app/inventory/ear-tags',
    get label() {
      return t`Mã tai`;
    },
    end: false,
  },
];

/** Kho's one 52px bar: its tabs underlined on the hairline, actions on the same line. */
export const InventoryTabs: React.FC<{ actions?: React.ReactNode }> = ({ actions }) => {
  const { t } = useLingui();
  return (
    <div className="flex h-[52px] shrink-0 items-stretch justify-between gap-6 border-b border-line px-4 sm:px-8">
      <nav aria-label={t`Mục kho`} className="flex items-stretch gap-6">
        {TABS.map((tab) => (
          <NavLink
            key={tab.to}
            to={tab.to}
            end={tab.end}
            className={({ isActive }) =>
              `relative -mb-px inline-flex items-center border-b-2 px-0.5 pt-0.5 text-[14.5px] leading-5 no-underline focus-visible:outline-2 focus-visible:outline-focus ${
                isActive
                  ? 'border-brand font-bold text-ink'
                  : 'border-transparent font-semibold text-ink-muted hover:text-ink'
              }`
            }
          >
            {tab.label}
          </NavLink>
        ))}
      </nav>
      {actions && <div className="flex items-center gap-2">{actions}</div>}
    </div>
  );
};
