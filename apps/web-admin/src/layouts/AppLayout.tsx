import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Outlet, useLocation } from 'react-router-dom';
import { ThemeProvider } from '../contexts/ThemeContext';
import { TenantHeader } from './tenant/TenantHeader';
import { TenantSidebar } from './tenant/TenantSidebar';

/**
 * Pages rebuilt on the design tokens (light/dark, full-bleed panes). Every other tenant page is still a
 * dark mock and keeps its own dark, padded frame until it is rebuilt.
 */
const TOKEN_PAGES = [
  '/app/support',
  '/app/barns',
  '/app/lots',
  '/app/inventory',
  '/app/staff',
  '/app/tasks',
  '/app/assistant',
  '/app/approvals',
  '/app/health',
  '/app/cattle',
];

export const AppLayout: React.FC = () => {
  const { t } = useLingui();
  const { pathname } = useLocation();
  const [menuOpen, setMenuOpen] = useState(false);
  const tokenPage = TOKEN_PAGES.some((p) => pathname === p || pathname.startsWith(`${p}/`));

  return (
    <ThemeProvider>
      <div className="flex h-dvh overflow-hidden bg-ground font-sans text-ink">
        <div className="hidden shrink-0 md:flex">
          <TenantSidebar />
        </div>

        {menuOpen && (
          <div
            className="fixed inset-0 z-50 flex md:hidden"
            role="dialog"
            aria-modal="true"
            aria-label="Menu"
          >
            <TenantSidebar onNavigate={() => setMenuOpen(false)} />
            <button
              type="button"
              aria-label={t`Đóng menu`}
              className="flex-1 bg-black/40"
              onClick={() => setMenuOpen(false)}
            />
          </div>
        )}

        <div className="grid min-w-0 flex-1 grid-rows-[56px_minmax(0,1fr)]">
          <TenantHeader onOpenMenu={() => setMenuOpen(true)} />
          <main className="relative min-h-0 overflow-hidden">
            {tokenPage ? (
              <Outlet />
            ) : (
              <div className="h-full overflow-y-auto bg-[#090d0b] p-3 text-zinc-100 sm:p-6 lg:p-8">
                <div className="mx-auto w-full max-w-[1600px]">
                  <Outlet />
                </div>
              </div>
            )}
          </main>
        </div>
      </div>
    </ThemeProvider>
  );
};
