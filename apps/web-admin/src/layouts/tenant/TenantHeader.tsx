import { useLingui } from '@lingui/react/macro';
import { LanguageSwitcher } from '@/components/ui/LanguageSwitcher';
import { Link } from 'react-router-dom';
import { Menu, Settings } from 'lucide-react';
import { ThemeToggle } from '@/components/ui/ThemeToggle';
import { useTheme } from '@/hooks/useTheme';
import { GuideMenu } from '../../modules/tenant/guide/GuideMenu';
import { FarmSwitcher } from './FarmSwitcher';
import { NotificationBell } from './NotificationBell';
import { UserMenu } from './UserMenu';

// Over the photo the controls keep only their outline: no fill, a white hairline, a faint wash on hover. Only the
// triggers are reached (direct children and their first button/summary), never the menus they open.
const clearControls = (night: boolean) =>
  (night
    ? [
        '[&>*]:bg-transparent! [&>*]:border-white/25! [&>*]:shadow-none!',
        '[&>*>button]:bg-transparent! [&>*>button]:border! [&>*>button]:border-solid! [&>*>button]:border-white/25! [&>*>button]:shadow-none!',
        '[&>*>summary]:bg-transparent! [&>*>summary]:border-white/25!',
        '[&>*>button:hover]:bg-white/10! [&>*>summary:hover]:bg-white/10! [&>a:hover]:bg-white/10!',
        '[&>[role=group]>button]:bg-transparent! [&>[role=group]>button]:border-0!',
        '[&>[role=group]>button[aria-pressed=true]]:ring-1 [&>[role=group]>button[aria-pressed=true]]:ring-white/40',
      ]
    : [
        '[&>*]:bg-transparent! [&>*]:border-white/45! [&>*]:shadow-none!',
        '[&>*>button]:bg-transparent! [&>*>button]:border! [&>*>button]:border-solid! [&>*>button]:border-white/45! [&>*>button]:shadow-none!',
        '[&>*>summary]:bg-transparent! [&>*>summary]:border-white/45!',
        '[&>*>button:hover]:bg-white/15! [&>*>summary:hover]:bg-white/15! [&>a:hover]:bg-white/15!',
        '[&>[role=group]>button]:bg-transparent! [&>[role=group]>button]:border-0! [&>[role=group]>button]:text-white!',
        '[&>[role=group]>button[aria-pressed=true]]:ring-1 [&>[role=group]>button[aria-pressed=true]]:ring-white/60',
      ]
  ).join(' ');

const iconButton =
  'flex h-9 w-9 shrink-0 items-center justify-center rounded-full border border-line bg-surface text-ink no-underline hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus';

/**
 * Top bar: the selected farm on the left; language, light/dark, settings, notifications and the signed-in person.
 * `overPhoto` (the overview) lays it clear over the page's farm photo in the dark tokens (white type, white hairlines);
 * over the bright day photo the hairlines are stronger and the type carries a faint shadow.
 */
export const TenantHeader = ({
  onOpenMenu,
  overPhoto = false,
}: {
  onOpenMenu: () => void;
  overPhoto?: boolean;
}) => {
  const { t } = useLingui();
  const night = useTheme().theme === 'dark';
  return (
    <header
      className={`flex h-14 shrink-0 items-center gap-3 border-b px-4 md:px-5 ${
        overPhoto
          ? `relative z-10 col-start-1 row-start-1 bg-transparent text-ink max-md:backdrop-blur-xl dark border-white/12 ${night ? '' : '[--color-ink-muted:rgba(255,255,255,.86)] [&_*]:[text-shadow:0_1px_2px_rgba(0,0,0,.28)]'}`
          : 'border-line bg-surface'
      }`}
    >
      <button
        type="button"
        aria-label={t`Mở menu`}
        onClick={onOpenMenu}
        className={`${iconButton} md:hidden ${overPhoto ? 'border-white/25! bg-transparent!' : ''}`}
      >
        <Menu className="h-[18px] w-[18px]" aria-hidden />
      </button>
      {/* On phones the farm sits at the top of the drawer; the bar keeps room for its buttons. */}
      <div className="hidden min-w-0 md:block">
        <FarmSwitcher overPhoto={overPhoto} />
      </div>
      <div className={`ml-auto flex items-center gap-2 ${overPhoto ? clearControls(night) : ''}`}>
        <ThemeToggle />
        <Link to="/app/account" aria-label={t`Cài đặt`} title={t`Cài đặt`} className={iconButton}>
          <Settings className="h-[17px] w-[17px]" aria-hidden />
        </Link>
        <GuideMenu triggerClassName={iconButton} />
        <LanguageSwitcher variant="app" />
        <NotificationBell className={iconButton} />
        <UserMenu />
      </div>
    </header>
  );
};
