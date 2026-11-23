import { useLingui } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React from 'react';
import { NavLink } from 'react-router-dom';

const TABS = [
  {
    to: '/app/lots',
    get label() {
      return t`Danh sách lô`;
    },
    end: true,
  },
  {
    to: '/app/lots/profit',
    get label() {
      return t`Mô phỏng lãi`;
    },
    end: false,
  },
  {
    to: '/app/reports',
    get label() {
      return t`Tăng trọng & FCR`;
    },
    end: false,
  },
  {
    to: '/app/lots/sale',
    get label() {
      return t`Xuất bán`;
    },
    end: false,
  },
  {
    to: '/app/lots/plan',
    get label() {
      return t`Lịch chăm sóc`;
    },
    end: false,
  },
  {
    to: '/app/lots/methods',
    get label() {
      return t`Phương pháp chăm sóc`;
    },
    end: false,
  },
];

/** The lots section's one 52px bar: its tabs underlined on the hairline, actions on the same line. */
export const LotTabs: React.FC<{ actions?: React.ReactNode }> = ({ actions }) => {
  const { t } = useLingui();
  return (
    <div className="flex h-[52px] shrink-0 items-stretch justify-between gap-6 border-b border-line px-4 sm:px-8">
      <nav aria-label={t`Mục lô nuôi`} className="flex items-stretch gap-6">
        {TABS.map((t) => (
          <NavLink
            key={t.to}
            to={t.to}
            end={t.end}
            className={({ isActive }) =>
              `relative -mb-px inline-flex items-center border-b-2 px-0.5 pt-0.5 text-[14.5px] leading-5 no-underline focus-visible:outline-2 focus-visible:outline-focus ${
                isActive
                  ? 'border-brand font-bold text-ink'
                  : 'border-transparent font-semibold text-ink-muted hover:text-ink'
              }`
            }
          >
            {t.label}
          </NavLink>
        ))}
      </nav>
      {actions && <span className="flex items-center gap-2">{actions}</span>}
    </div>
  );
};
