import { useLingui } from '@lingui/react/macro';
import { Link, NavLink, useNavigate } from 'react-router-dom';
import { LogOut, PanelLeftClose, PanelLeftOpen } from 'lucide-react';
import markUrl from '@/assets/smartcattle-mark.svg';
import { useTickets } from '@/hooks/queries/admin/useSupportTickets';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { platformNav, platformSettingsNav, type PlatformNavItem } from '../platformNav';
import { NavGrass } from '../tenant/NavGrass';

// Design: Super Admin navigation column — brand header matches TenantSidebar's stacked emblem + "Điều hướng" bar,
// and collapses into a floating vertical pill dock centered on the left edge.

const noScrollbar = '[scrollbar-width:none] [&::-webkit-scrollbar]:hidden';

/** White cow emblem painted through CSS mask, matching TenantSidebar's crisp SVG mark. */
const CowMark = ({ className }: { className: string }) => (
  <span
    role="img"
    aria-label="SmartCattle"
    className={`block shrink-0 bg-white ${className}`}
    style={{
      mask: `url(${markUrl}) center / contain no-repeat`,
      WebkitMask: `url(${markUrl}) center / contain no-repeat`,
    }}
  />
);

const NavItem: React.FC<{
  item: PlatformNavItem;
  collapsed: boolean;
  badge?: number;
  onNavigate?: () => void;
}> = ({ item, collapsed, badge, onNavigate }) => {
  const { t } = useLingui();
  const label = t(item.label);

  if (collapsed) {
    return (
      <NavLink
        to={`/${item.path}`}
        onClick={onNavigate}
        title={label}
        aria-label={label}
        className={({ isActive }) =>
          `relative flex h-10 w-10 shrink-0 items-center justify-center rounded-full no-underline transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white ${
            isActive
              ? 'bg-white/20 text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,0.28)]'
              : 'text-white/78 hover:bg-white/12 hover:text-white'
          }`
        }
      >
        <item.icon className="h-[18px] w-[18px] shrink-0" aria-hidden />
        <span className="sr-only">{label}</span>
        {badge != null && badge > 0 && (
          <span
            aria-label={t`${badge} mới`}
            className="absolute right-1.5 top-1.5 h-2 w-2 rounded-full bg-white shadow-[0_0_0_2px_var(--color-brand-header)]"
          />
        )}
      </NavLink>
    );
  }

  return (
    <NavLink
      to={`/${item.path}`}
      onClick={onNavigate}
      className={({ isActive }) =>
        `relative flex items-center justify-between gap-2 overflow-hidden border-y py-[11px] pl-8 pr-5 text-[13px] leading-[18px] no-underline transition-colors focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-white ${
          isActive
            ? 'border-white/26 bg-white/16 font-bold text-white backdrop-blur-sm'
            : 'border-transparent font-medium text-white/78 hover:bg-white/10 hover:text-white'
        }`
      }
    >
      {({ isActive }) => (
        <>
          {isActive && <NavGrass side="left" />}
          {isActive && <NavGrass side="right" />}
          <span className="relative flex items-center gap-3">
            <item.icon className="h-[18px] w-[18px] shrink-0" aria-hidden />
            {label}
          </span>
          {badge != null && badge > 0 && (
            <span
              aria-label={t`${badge} mới`}
              className={`relative min-w-[18px] rounded-full px-1.5 text-center text-[11px] font-bold leading-[18px] tabular-nums ${
                isActive ? 'bg-white text-nav-active-ink' : 'bg-white/18 text-white'
              }`}
            >
              {badge}
            </span>
          )}
        </>
      )}
    </NavLink>
  );
};

interface PlatformSidebarProps {
  collapsed?: boolean;
  onToggle?: () => void;
  onNavigate?: () => void;
}

/**
 * Green navigation column of the Super Admin console. Expanded, it uses the stacked SmartCattle emblem
 * and "Điều hướng" toggle bar; collapsed, it folds into a floating vertical pill centered on the left.
 */
export const PlatformSidebar: React.FC<PlatformSidebarProps> = ({
  collapsed = false,
  onToggle,
  onNavigate,
}) => {
  const { user, signOut } = usePlatformSession();
  const { t } = useLingui();
  const navigate = useNavigate();
  const newTickets = useTickets('OPEN').total;
  const displayName = user?.displayName || user?.username || 'Super Admin';
  const initials =
    displayName
      .split(/\s+/)
      .filter(Boolean)
      .slice(-2)
      .map((w) => w[0])
      .join('')
      .toUpperCase() || 'SA';
  const badges: Record<string, number> = { tickets: newTickets };

  const handleSignOut = async () => {
    await signOut();
    navigate('/login', { replace: true });
  };

  if (collapsed && !onNavigate) {
    return (
      <aside
        aria-label={t`Điều hướng quản trị`}
        className="flex max-h-full w-[60px] flex-col items-center rounded-full bg-brand-header/92 py-3 text-white shadow-[0_18px_40px_-10px_rgba(0,0,0,0.58),inset_0_0_0_1px_rgba(255,255,255,0.2)] backdrop-blur-md"
      >
        <Link
          to="/dashboard"
          aria-label={t`SmartCattle Super Admin, về Dashboard`}
          title="SmartCattle · Super Admin"
          className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full no-underline hover:bg-white/10 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white"
        >
          <CowMark className="h-9 w-9" />
        </Link>

        {onToggle && (
          <button
            type="button"
            onClick={onToggle}
            aria-label={t`Mở rộng thanh bên`}
            title={t`Mở rộng thanh bên`}
            aria-expanded="false"
            className="mt-2 flex h-9 w-9 shrink-0 cursor-pointer items-center justify-center rounded-full bg-white/12 text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,0.18)] transition-colors hover:bg-white/22 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white"
          >
            <PanelLeftOpen className="h-4 w-4" strokeWidth={1.9} aria-hidden />
          </button>
        )}

        <span aria-hidden className="my-2.5 h-px w-6 shrink-0 bg-white/16" />

        <nav
          aria-label={t`Điều hướng quản trị`}
          className={`flex min-h-0 flex-col items-center gap-1 overflow-y-auto ${noScrollbar}`}
        >
          {platformNav.map((item) => (
            <NavItem
              key={item.path}
              item={item}
              collapsed
              badge={badges[item.path]}
            />
          ))}
        </nav>

        <span aria-hidden className="my-2.5 h-px w-6 shrink-0 bg-white/16" />

        <NavItem item={platformSettingsNav} collapsed />

        <span aria-hidden className="my-2.5 h-px w-6 shrink-0 bg-white/16" />

        <span
          aria-hidden
          title={displayName}
          className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-white/18 text-[11px] font-bold text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,0.22)]"
        >
          {initials}
        </span>
        <button
          type="button"
          aria-label={t`Đăng xuất`}
          title={t`Đăng xuất`}
          onClick={() => void handleSignOut()}
          className="mt-1.5 flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-full bg-white/8 text-white/78 transition-colors hover:bg-white/18 hover:text-white focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white"
        >
          <LogOut className="h-3.5 w-3.5" aria-hidden />
        </button>
      </aside>
    );
  }

  return (
    <aside className="flex h-full w-64 flex-col bg-brand-header text-white">
      <Link
        to="/dashboard"
        onClick={onNavigate}
        aria-label={t`SmartCattle Super Admin, về Dashboard`}
        className="flex h-[166px] shrink-0 flex-col items-center justify-center px-5 no-underline focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-white"
      >
        <CowMark className="h-[68px] w-[68px]" />
        <span
          aria-hidden
          className="mt-2.5 whitespace-nowrap font-display text-[18px] font-extrabold uppercase leading-none tracking-[0.14em] text-white"
        >
          SMARTCATTLE
        </span>
        <span aria-hidden className="mt-2 h-px w-[164px] bg-white/45" />
        <span
          aria-hidden
          className="mt-2 whitespace-nowrap text-[10px] font-semibold uppercase leading-none tracking-[0.22em] text-white/90"
        >
          SUPER ADMIN
        </span>
      </Link>

      <div className="relative flex h-12 shrink-0 items-center border-y border-white/16 pl-6">
        <span className="whitespace-nowrap text-[11px] font-semibold uppercase tracking-[0.12em] text-white/92">
          {t`Điều hướng`}
        </span>
        {!onNavigate && onToggle && (
          <button
            type="button"
            onClick={onToggle}
            aria-label={t`Thu gọn thanh bên`}
            title={t`Thu gọn thanh bên`}
            aria-expanded="true"
            className="absolute right-[18px] top-1/2 flex h-8 w-8 -translate-y-1/2 cursor-pointer items-center justify-center rounded-[9px] border-0 bg-white/10 text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,0.16)] transition-colors hover:bg-white/18 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white"
          >
            <PanelLeftClose className="h-4 w-4" strokeWidth={1.9} aria-hidden />
          </button>
        )}
      </div>

      <nav
        aria-label={t`Điều hướng quản trị`}
        className={`flex min-h-0 flex-1 flex-col gap-1 overflow-y-auto py-4 ${noScrollbar}`}
      >
        {platformNav.map((item) => (
          <NavItem
            key={item.path}
            item={item}
            collapsed={false}
            badge={badges[item.path]}
            onNavigate={onNavigate}
          />
        ))}
      </nav>

      <div className="border-t border-white/14 py-2">
        <NavItem item={platformSettingsNav} collapsed={false} onNavigate={onNavigate} />
      </div>

      <div className="flex h-16 shrink-0 items-center gap-3 border-t border-white/14 px-4">
        <span
          aria-hidden
          className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-white/18 text-xs font-bold text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,0.22)]"
        >
          {initials}
        </span>
        <span className="flex min-w-0 flex-1 flex-col gap-0.5">
          <span className="truncate text-[13px] font-semibold leading-[18px] text-white">
            {displayName}
          </span>
          <span
            className="truncate text-[11px] leading-[14px] text-white/78"
            title={user?.email}
          >
            {user?.email}
          </span>
        </span>
        <button
          type="button"
          aria-label={t`Đăng xuất`}
          title={t`Đăng xuất`}
          onClick={() => void handleSignOut()}
          className="flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-lg bg-white/8 text-white/78 transition-colors hover:bg-white/14 hover:text-white focus-visible:outline-2 focus-visible:outline-white"
        >
          <LogOut className="h-4 w-4" aria-hidden />
        </button>
      </div>
    </aside>
  );
};
