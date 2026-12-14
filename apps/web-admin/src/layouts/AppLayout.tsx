import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useRef, useState } from 'react';
import { X } from 'lucide-react';
import { Outlet, useLocation } from 'react-router-dom';
import { ThemeProvider } from '../contexts/ThemeContext';
import { clearSessionSwitched, hasSessionSwitched } from '../contexts/sessionNotice';
import { GuideProvider } from '../modules/tenant/guide/GuideProvider';
import { TenantHeader } from './tenant/TenantHeader';
import { NAV_FOLD_EASING, NAV_FOLD_MS, readNavCollapsed, saveNavCollapsed } from './tenant/navFold';
import { TenantSidebar } from './tenant/TenantSidebar';

/** Width the page gains or gives back when the column folds (256 → 76). */
const FOLD_SHIFT = 256 - 76;

/**
 * Pages rebuilt on the design tokens (light/dark, full-bleed panes). Every other tenant page is still a
 * dark mock and keeps its own dark, padded frame until it is rebuilt.
 */
/** Pages still drawn as dark mocks, inside the old dark padded frame. */
const LEGACY_DARK_PAGES = ['/app/ai-scan'];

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
  '/app/billing',
  '/app/account',
  '/app/reports',
];

export const AppLayout: React.FC = () => {
  const { t } = useLingui();
  const { pathname } = useLocation();
  const [menuOpen, setMenuOpen] = useState(false);
  const [navFolded, setNavFolded] = useState(readNavCollapsed);
  const [sessionNotice, setSessionNotice] = useState(hasSessionSwitched);
  const page = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!sessionNotice) return;
    clearSessionSwitched();
    const id = window.setTimeout(() => setSessionNotice(false), 6000);
    return () => window.clearTimeout(id);
  }, [sessionNotice]);

  /**
   * Folding widens the page, and widening it frame by frame (re-layout and repaint at 2x) stutters. So the page takes
   * its final width at once and slides left from where it stood with a transform, in step with the column,
   * whose narrowing edge it follows exactly. Unfolding narrows the page, which is cheap, so it simply follows the width.
   */
  const toggleNav = () => {
    const next = !navFolded;
    setNavFolded(next);
    saveNavCollapsed(next);
    const el = page.current;
    if (!next || !el || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    // Its own layer from the first frame to well after the motion, so the one repaint when it is dropped lands
    // while nothing moves.
    el.style.willChange = 'transform';
    el.style.transition = 'none';
    el.style.transform = `translateX(${FOLD_SHIFT}px)`;
    // Flush that start, then ease to rest in this same task: the slide begins on the very frame the column starts
    // to narrow, so no gap opens between them.
    void el.offsetWidth;
    el.style.transition = `transform ${NAV_FOLD_MS}ms ${NAV_FOLD_EASING}`;
    el.style.transform = '';
    window.setTimeout(() => {
      el.style.transition = '';
      el.style.willChange = '';
    }, NAV_FOLD_MS + 150);
  };
  // The overview (/app itself) draws its own photo ground edge to edge, under a clear top bar.
  const overview = pathname === '/app' || pathname === '/app/';
  // The old dark frame is kept only for the pages still drawn as dark mocks; anything else (incl. the 404) is a
  // token page.
  const tokenPage =
    overview ||
    TOKEN_PAGES.some((p) => pathname === p || pathname.startsWith(`${p}/`)) ||
    !LEGACY_DARK_PAGES.some((p) => pathname === p || pathname.startsWith(`${p}/`));

  return (
    <ThemeProvider>
      <GuideProvider>
        {/*
        overflow-clip, not hidden: a hidden box is still a scroll container that focus, scrollIntoView or a dialog can
        shift, sliding two-panel boards under their sticky toolbar. Clip makes the frame impossible to scroll; only the
        panels' own scrollers move.
      */}
        <div className="flex h-dvh overflow-clip bg-ground font-sans text-ink">
          {/* The slot snaps narrower when folding (the page slides instead) and eases wider when unfolding. */}
          <div
            className={`hidden shrink-0 md:flex ${navFolded ? 'w-[76px]' : `w-64 transition-[width] duration-[260ms] ease-[cubic-bezier(.2,.8,.2,1)] motion-reduce:transition-none`}`}
          >
            <TenantSidebar collapsed={navFolded} onToggle={toggleNav} />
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

          <div ref={page} className="grid min-w-0 flex-1 grid-rows-[56px_minmax(0,1fr)]">
            <TenantHeader onOpenMenu={() => setMenuOpen(true)} overPhoto={overview} />
            <main
              className={`relative min-h-0 overflow-clip ${overview ? 'col-start-1 row-span-2 row-start-1' : ''}`}
            >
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

          {sessionNotice && (
            <div
              role="status"
              className="fixed bottom-5 right-5 z-50 flex items-center gap-2.5 rounded-2xl border border-line bg-surface px-4 py-3 text-sm font-semibold text-ink shadow-xl"
            >
              <span className="h-2 w-2 shrink-0 rounded-full bg-brand" aria-hidden />
              <span>{t`Phiên đã chuyển sang tài khoản khác`}</span>
              <button
                type="button"
                onClick={() => setSessionNotice(false)}
                aria-label={t`Đóng thông báo`}
                className="ml-1 flex h-6 w-6 cursor-pointer items-center justify-center rounded-full border-0 bg-transparent text-ink-muted hover:bg-surface-sunken hover:text-ink"
              >
                <X className="h-3.5 w-3.5" aria-hidden />
              </button>
            </div>
          )}
        </div>
      </GuideProvider>
    </ThemeProvider>
  );
};
