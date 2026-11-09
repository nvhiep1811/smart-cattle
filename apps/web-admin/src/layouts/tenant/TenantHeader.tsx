import { useLingui } from '@lingui/react/macro';
import { LanguageSwitcher } from '@/components/ui/LanguageSwitcher';
import { Link } from 'react-router-dom';
import { Menu, Settings } from 'lucide-react';
import { ThemeToggle } from '@/components/ui/ThemeToggle';
import { NotificationBell } from './NotificationBell';

const iconButton =
  'flex h-9 w-9 shrink-0 items-center justify-center rounded-full border border-line bg-surface text-ink no-underline hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus';

/** Top bar: language, light/dark, settings, notifications. */
export const TenantHeader = ({ onOpenMenu }: { onOpenMenu: () => void }) => {
  const { t } = useLingui();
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
      <div className="ml-auto flex items-center gap-2">
        <ThemeToggle />
        <Link to="/app/settings" aria-label={t`Cài đặt`} title={t`Cài đặt`} className={iconButton}>
          <Settings className="h-[17px] w-[17px]" aria-hidden />
        </Link>
        <LanguageSwitcher variant="app" />
        <NotificationBell className={iconButton} />
      </div>
    </header>
  );
};
