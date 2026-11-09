import { useLingui } from '@lingui/react/macro';
import { Link, NavLink, useNavigate } from 'react-router-dom';
import { LogOut, PanelLeftClose, PanelLeftOpen } from 'lucide-react';
import logoImg from '@/assets/cow-logo-square.png';
import { useTickets } from '@/hooks/queries/admin/useSupportTickets';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { platformNav, platformSettingsNav, type PlatformNavItem } from '../platformNav';
import { NavGrass } from '../tenant/NavGrass';

// Design: "SmartCattle Bàn hỗ trợ Super Admin" sidebar — https://claude.ai/artifact/GHLQTj3GNFXimVG4uSFVRK
// The same green column as the farm portal; collapses to an icon rail.

const toggleButton =
  'flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-white/78 hover:bg-white/12 hover:text-white focus-visible:outline-2 focus-visible:outline-white cursor-pointer';

const Logo = () => (
  <img
    src={logoImg}
    alt=""
    className="block h-9 w-9 shrink-0 rounded-[10px] bg-white object-cover shadow-[0_0_0_1px_rgba(255,255,255,0.28),0_2px_6px_rgba(0,0,0,0.18)]"
  />
);

/** "Smart" light + "Cattle" bold with a white-to-mint sheen, over a spaced "Super Admin" caption. */
const Wordmark = () => (
  <span aria-hidden className="flex min-w-0 flex-col gap-[3px]">
    <span className="whitespace-nowrap font-display text-[19px] leading-5 tracking-[-0.035em]">
      <span className="font-normal text-white/88">Smart</span>
      <span className="bg-[linear-gradient(100deg,#ffffff_0%,#d1fae5_45%,#6ee7b7_100%)] bg-clip-text font-extrabold text-transparent">
        Cattle
      </span>
    </span>
    <span className="flex items-center gap-1.5 whitespace-nowrap text-[9px] font-bold uppercase leading-[10px] tracking-[0.22em] text-[rgba(209,250,229,0.72)]">
      <span className="h-px w-3 bg-[rgba(110,231,183,0.7)]" />
      Super Admin
    </span>
  </span>
);

const NavItem: React.FC<{
  item: PlatformNavItem;
  collapsed: boolean;
  badge?: number;
  onNavigate?: () => void;
}> = ({ item, collapsed, badge, onNavigate }) => {
  const { t } = useLingui();
  const label = t(item.label);
  return (
    <NavLink
      to={`/${item.path}`}
      onClick={onNavigate}
      title={collapsed ? label : undefined}
      className={({ isActive }) =>
        `relative flex items-center overflow-hidden border-y py-[11px] text-[13px] leading-[18px] no-underline transition-colors focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-white ${
          collapsed ? 'justify-center px-0' : 'justify-between gap-2 pl-8 pr-5'
        } ${
          isActive
            ? 'border-white/26 bg-white/16 font-bold text-white backdrop-blur-sm'
            : 'border-transparent font-medium text-white/78 hover:bg-white/10 hover:text-white'
        }`
      }
    >
      {({ isActive }) => (
        <>
          {isActive && <NavGrass side="left" />}
          {isActive && !collapsed && <NavGrass side="right" />}
          <span className="relative flex items-center gap-3">
            <item.icon className="h-[18px] w-[18px] shrink-0" aria-hidden />
            {collapsed ? <span className="sr-only">{label}</span> : label}
          </span>
          {badge != null &&
            badge > 0 &&
            (collapsed ? (
              <span
                aria-label={t`${badge} mới`}
                className="absolute right-4 top-2 h-2 w-2 rounded-full bg-white shadow-[0_0_0_2px_var(--color-nav)]"
              />
            ) : (
              <span
                aria-label={t`${badge} mới`}
                className={`relative min-w-[18px] rounded-full px-1.5 text-center text-[11px] font-bold leading-[18px] tabular-nums ${
                  isActive ? 'bg-white text-nav-active-ink' : 'bg-white/18 text-white'
                }`}
              >
                {badge}
              </span>
            ))}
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
 * Green navigation column of the Super Admin console. Collapsed, it is an icon rail whose logo turns
 * into the expand button on hover or focus.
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

  return (
    <aside
      className={`flex h-full flex-col bg-nav text-white transition-[width] duration-200 ${collapsed ? 'w-[72px]' : 'w-64'}`}
    >
      <div
        className={`flex h-14 shrink-0 items-center border-b border-white/14 ${collapsed ? 'justify-center' : 'justify-between gap-3 pl-5 pr-3'}`}
      >
        {collapsed ? (
          <button
            type="button"
            onClick={onToggle}
            aria-label={t`Mở rộng thanh bên`}
            title={t`Mở rộng thanh bên`}
            aria-expanded="false"
            className="group relative flex h-9 w-9 items-center justify-center rounded-[10px] cursor-pointer focus-visible:outline-2 focus-visible:outline-white"
          >
            <span className="group-hover:opacity-0 group-focus-visible:opacity-0">
              <Logo />
            </span>
            <PanelLeftOpen
              className="absolute h-[18px] w-[18px] text-white opacity-0 group-hover:opacity-100 group-focus-visible:opacity-100"
              aria-hidden
            />
          </button>
        ) : (
          <>
            <Link
              to="/dashboard"
              onClick={onNavigate}
              aria-label={t`SmartCattle Super Admin, về Dashboard`}
              className="flex min-w-0 items-center gap-2.5 no-underline"
            >
              <Logo />
              <Wordmark />
            </Link>
            {onToggle && (
              <button
                type="button"
                onClick={onToggle}
                aria-label={t`Thu gọn thanh bên`}
                title={t`Thu gọn thanh bên`}
                aria-expanded="true"
                className={toggleButton}
              >
                <PanelLeftClose className="h-[18px] w-[18px]" aria-hidden />
              </button>
            )}
          </>
        )}
      </div>

      <nav
        aria-label={t`Điều hướng quản trị`}
        className="flex min-h-0 flex-1 flex-col gap-1 overflow-y-auto py-4"
      >
        {platformNav.map((item) => (
          <NavItem
            key={item.path}
            item={item}
            collapsed={collapsed}
            badge={badges[item.path]}
            onNavigate={onNavigate}
          />
        ))}
      </nav>

      <div className="border-t border-white/14 py-2">
        <NavItem item={platformSettingsNav} collapsed={collapsed} onNavigate={onNavigate} />
      </div>

      <div
        className={`flex h-16 shrink-0 items-center gap-3 border-t border-white/14 ${collapsed ? 'justify-center' : 'px-4'}`}
      >
        <span
          aria-hidden
          title={collapsed ? displayName : undefined}
          className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-white/18 text-xs font-bold text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,0.22)]"
        >
          {initials}
        </span>
        {!collapsed && (
          <>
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
              onClick={async () => {
                await signOut();
                navigate('/login', { replace: true });
              }}
              className="flex h-8 w-8 shrink-0 items-center justify-center bg-white/8 text-white/78 hover:bg-white/14 hover:text-white cursor-pointer"
            >
              <LogOut className="h-4 w-4" aria-hidden />
            </button>
          </>
        )}
      </div>
    </aside>
  );
};
