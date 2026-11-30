import { useLingui } from '@lingui/react/macro';
import { LanguageSwitcher } from '@/components/ui/LanguageSwitcher';
import { type FormEvent, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { Bell, Menu, Search, Settings } from 'lucide-react';
import { ThemeToggle } from '@/components/ui/ThemeToggle';

const iconButton =
  'flex h-9 w-9 shrink-0 items-center justify-center rounded-full border border-line bg-surface text-ink no-underline hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus';

/** Top bar of the Super Admin console: ticket search, language, light/dark, settings, notifications. */
export const PlatformHeader = ({ onOpenMenu }: { onOpenMenu: () => void }) => {
  const navigate = useNavigate();
  const { t } = useLingui();
  const { pathname, search: currentSearch } = useLocation();
  const onTickets = pathname.startsWith('/tickets');
  // The box mirrors the ticket search in the URL, so "Bỏ lọc" in the list also clears it.
  const urlQuery = onTickets ? (new URLSearchParams(currentSearch).get('q') ?? '') : '';
  const [query, setQuery] = useState(urlQuery);
  const [seenQuery, setSeenQuery] = useState(urlQuery);
  if (urlQuery !== seenQuery) {
    setSeenQuery(urlQuery);
    setQuery(urlQuery);
  }

  const search = (e: FormEvent) => {
    e.preventDefault();
    // On the desk, keep the current view (desk or history) and only change the search.
    const params = new URLSearchParams(onTickets ? currentSearch : '');
    const q = query.trim();
    if (q) params.set('q', q);
    else params.delete('q');
    const qs = params.toString();
    navigate(`/tickets${qs ? `?${qs}` : ''}`);
  };

  return (
    <header className="flex h-14 shrink-0 items-center justify-between gap-4 border-b border-line bg-surface px-4 md:px-5">
      <button
        type="button"
        aria-label={t`Mở menu`}
        onClick={onOpenMenu}
        className={`${iconButton} md:hidden`}
      >
        <Menu className="h-[18px] w-[18px]" aria-hidden />
      </button>
      <form role="search" onSubmit={search} className="hidden min-w-0 flex-1 sm:block">
        <label className="flex h-9 w-full max-w-[360px] items-center gap-2 rounded-lg border border-line bg-surface-sunken px-3 text-ink-muted">
          <Search className="h-[15px] w-[15px]" aria-hidden />
          <span className="sr-only">{t`Tìm đơn hỗ trợ`}</span>
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder={t`Tìm mã phiếu, tiêu đề, trang trại`}
            className="min-w-0 flex-1 bg-transparent text-[13px] text-ink outline-none placeholder:text-ink-placeholder"
          />
        </label>
      </form>
      <div className="flex items-center gap-2">
        <LanguageSwitcher variant="app" />
        <ThemeToggle />
        <Link to="/settings" aria-label={t`Cài đặt`} title={t`Cài đặt`} className={iconButton}>
          <Settings className="h-[17px] w-[17px]" aria-hidden />
        </Link>
        {/* The platform notification inbox is not built yet. */}
        <button
          type="button"
          disabled
          aria-label={t`Thông báo (sắp có)`}
          title={t`Thông báo · sắp có`}
          className={`${iconButton} opacity-60`}
        >
          <Bell className="h-[17px] w-[17px]" aria-hidden />
        </button>
      </div>
    </header>
  );
};
