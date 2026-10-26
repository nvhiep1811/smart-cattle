import { type FormEvent, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Bell, Menu, Search, Settings } from 'lucide-react';
import { ThemeToggle } from '@/components/ui/ThemeToggle';

const iconButton =
  'flex h-9 w-9 shrink-0 items-center justify-center rounded-full border border-line bg-surface text-ink no-underline hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus';

/** Top bar: ticket search, light/dark, settings, notifications. */
export const TenantHeader = ({ onOpenMenu }: { onOpenMenu: () => void }) => {
  const navigate = useNavigate();
  const [query, setQuery] = useState('');

  const search = (e: FormEvent) => {
    e.preventDefault();
    const q = query.trim();
    navigate(q ? `/app/support?q=${encodeURIComponent(q)}` : '/app/support');
  };

  return (
    <header className="flex h-14 shrink-0 items-center justify-between gap-4 border-b border-line bg-surface px-4 md:px-5">
      <button
        type="button"
        aria-label="Mở menu"
        onClick={onOpenMenu}
        className={`${iconButton} md:hidden`}
      >
        <Menu className="h-[18px] w-[18px]" aria-hidden />
      </button>
      <form role="search" onSubmit={search} className="hidden min-w-0 flex-1 sm:block">
        <label className="flex h-9 w-full max-w-80 items-center gap-2 rounded-lg border border-line bg-surface-sunken px-3 text-ink-muted">
          <Search className="h-[15px] w-[15px]" aria-hidden />
          <span className="sr-only">Tìm yêu cầu hỗ trợ</span>
          <input
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Tìm yêu cầu, mã #…"
            className="min-w-0 flex-1 bg-transparent text-[13px] text-ink outline-none placeholder:text-ink-placeholder"
          />
        </label>
      </form>
      <div className="flex items-center gap-2">
        <ThemeToggle />
        <Link to="/app/settings" aria-label="Cài đặt" title="Cài đặt" className={iconButton}>
          <Settings className="h-[17px] w-[17px]" aria-hidden />
        </Link>
        {/* The notification inbox screen is not built yet. */}
        <button
          type="button"
          disabled
          aria-label="Thông báo (sắp có)"
          title="Thông báo · sắp có"
          className={`${iconButton} opacity-60`}
        >
          <Bell className="h-[17px] w-[17px]" aria-hidden />
        </button>
      </div>
    </header>
  );
};
