import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Outlet } from 'react-router-dom';
import { ThemeProvider } from '../contexts/ThemeContext';
import { PlatformHeader } from './platform/PlatformHeader';
import { PlatformSidebar } from './platform/PlatformSidebar';

// Design: "SmartCattle Bàn hỗ trợ Super Admin" — https://claude.ai/artifact/GHLQTj3GNFXimVG4uSFVRK
// Green sidebar (collapsible to an icon rail) and a 56px top bar; each page manages its own scroll.

const COLLAPSED_KEY = 'sc_admin_nav_collapsed';

const readCollapsed = () => {
  try {
    return localStorage.getItem(COLLAPSED_KEY) === '1';
  } catch {
    return false;
  }
};

export const PlatformLayout: React.FC = () => {
  const { t } = useLingui();
  const [menuOpen, setMenuOpen] = useState(false);
  const [collapsed, setCollapsed] = useState(readCollapsed);

  const toggleCollapsed = () =>
    setCollapsed((prev) => {
      try {
        localStorage.setItem(COLLAPSED_KEY, prev ? '0' : '1');
      } catch {
        // Storage blocked: the choice only lasts for this visit.
      }
      return !prev;
    });

  return (
    <ThemeProvider>
      {/* overflow-clip, not hidden or auto: the frame itself can never scroll; each page's panels scroll inside. */}
      <div className="flex h-dvh overflow-clip bg-ground font-sans text-ink">
        {!collapsed && (
          <div className="hidden shrink-0 md:flex">
            <PlatformSidebar collapsed={false} onToggle={toggleCollapsed} />
          </div>
        )}

        {menuOpen && (
          <div
            className="fixed inset-0 z-50 flex md:hidden"
            role="dialog"
            aria-modal="true"
            aria-label="Menu"
          >
            <PlatformSidebar onNavigate={() => setMenuOpen(false)} />
            <button
              type="button"
              aria-label={t`Đóng menu`}
              className="flex-1 bg-black/40"
              onClick={() => setMenuOpen(false)}
            />
          </div>
        )}

        <div className="grid min-w-0 flex-1 grid-rows-[56px_minmax(0,1fr)]">
          <PlatformHeader onOpenMenu={() => setMenuOpen(true)} />
          <div
            style={
              {
                '--platform-pill-inset': collapsed ? '72px' : '0px',
              } as React.CSSProperties
            }
            className="relative flex min-h-0 flex-1 overflow-clip"
          >
            {collapsed && (
              <div className="pointer-events-none absolute inset-y-0 left-3 z-30 hidden items-center py-3 md:flex">
                <div className="pointer-events-auto flex max-h-full">
                  <PlatformSidebar collapsed onToggle={toggleCollapsed} />
                </div>
              </div>
            )}
            <main className="relative min-h-0 min-w-0 flex-1 overflow-clip">
              <Outlet />
            </main>
          </div>
        </div>
      </div>
    </ThemeProvider>
  );
};
