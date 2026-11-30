import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { ArrowLeft, Compass } from 'lucide-react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { websiteOrigin } from '@/config/hosts';
import { BrandLogo } from './BrandLogo';
import { EmptyState } from './EmptyState';

const buttonBase =
  'inline-flex h-11 items-center justify-center gap-2 rounded-full px-5 text-sm font-bold no-underline transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus';

/**
 * A path that matches no page. Never a silent redirect: the visitor sees the address was wrong and picks where to go.
 * `home` is the first place of the surface (landing, /app, the console dashboard).
 */
export const NotFound: React.FC<{ to: 'landing' | 'app' | 'console' }> = ({ to }) => {
  const { t } = useLingui();
  const inShell = to !== 'landing';
  const site = to === 'landing' ? websiteOrigin() : null;
  const home = to === 'app' ? '/app' : to === 'console' ? '/dashboard' : '/';
  const homeLabel =
    to === 'app' ? t`Về bảng điều khiển` : to === 'console' ? t`Về tổng quan` : t`Về trang chủ`;
  const { pathname } = useLocation();
  const navigate = useNavigate();
  const canGoBack = typeof window !== 'undefined' && window.history.length > 1;

  const actions = (
    <div className="flex flex-wrap items-center justify-center gap-3">
      {site ? (
        <a href={site} className={`${buttonBase} bg-ink text-surface hover:opacity-90`}>
          {homeLabel}
        </a>
      ) : (
        <Link to={home} replace className={`${buttonBase} bg-ink text-surface hover:opacity-90`}>
          {homeLabel}
        </Link>
      )}
      {canGoBack && (
        <button
          type="button"
          onClick={() => navigate(-1)}
          className={`${buttonBase} cursor-pointer border-0 bg-transparent text-ink shadow-[inset_0_0_0_1px_var(--color-line-strong)] hover:bg-surface-sunken`}
        >
          <ArrowLeft className="h-4 w-4" aria-hidden />
          {t`Quay lại`}
        </button>
      )}
    </div>
  );

  // Inside the app or the console: the sidebar stays, the page area says what happened.
  if (inShell)
    return (
      <div className="flex h-full min-h-0 flex-col">
        <EmptyState
          icon={<Compass />}
          title={t`Không tìm thấy trang này`}
          description={t`Địa chỉ ${pathname} không có trong hệ thống. Có thể trang đã đổi chỗ hoặc gõ nhầm.`}
          action={actions}
        />
      </div>
    );

  return (
    <main className="flex min-h-dvh flex-col bg-ground font-sans text-ink">
      <header className="flex h-16 items-center px-6 sm:px-10">
        {site ? (
          <a href={site} className="text-ink no-underline">
            <BrandLogo textClassName="text-ink" />
          </a>
        ) : (
          <Link to="/" className="text-ink no-underline">
            <BrandLogo textClassName="text-ink" />
          </Link>
        )}
      </header>
      <section className="flex flex-1 flex-col items-center justify-center px-6 pb-24 text-center">
        <p className="m-0 font-mono text-[13px] font-semibold tracking-[0.3em] text-brand-ink">
          404
        </p>
        <h1 className="m-0 mt-4 text-[34px] font-bold leading-tight tracking-[-0.02em] sm:text-[44px]">
          {t`Không tìm thấy trang này`}
        </h1>
        <p className="m-0 mt-3 max-w-md text-[15px] leading-7 text-ink-muted">
          {t`Địa chỉ ${pathname} không có trong hệ thống. Có thể trang đã đổi chỗ hoặc gõ nhầm.`}
        </p>
        <div className="mt-8">{actions}</div>
      </section>
    </main>
  );
};
