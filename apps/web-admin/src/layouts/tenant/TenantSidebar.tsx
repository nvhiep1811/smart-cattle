import { useLingui } from '@lingui/react/macro';
import { Link, NavLink } from 'react-router-dom';
import { CowHeadIcon } from '@/components/ui/CowHeadIcon';
import { tenantNav } from '../tenantNav';
import { FarmSwitcher } from './FarmSwitcher';
import { NavGrass } from './NavGrass';
import { SidebarUser } from './SidebarUser';
import { UpgradeCard } from './UpgradeCard';

const itemBase =
  'relative flex items-center gap-2.5 overflow-hidden px-6 py-2.5 text-xs no-underline transition-colors border-y focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-white';

/** Green navigation column: square edges, the active tab is a frosted strip with grass in its corners. */
export const TenantSidebar = ({ onNavigate }: { onNavigate?: () => void }) => {
  const { t } = useLingui();
  return (
    <aside className="flex h-full w-64 flex-col bg-nav text-white">
      <div className="border-b border-white/14">
        <Link
          to="/app"
          onClick={onNavigate}
          className="flex items-center gap-2.5 p-4 text-white no-underline"
        >
          <span className="h-8 w-8 overflow-hidden bg-white">
            <CowHeadIcon className="h-full w-full object-cover" />
          </span>
          <span className="text-base font-bold tracking-[-0.02em]">SmartCattle</span>
        </Link>
        <FarmSwitcher />
      </div>

      <nav
        aria-label={t`Menu trang trại`}
        className="flex min-h-0 flex-1 flex-col gap-0.5 overflow-y-auto py-3"
      >
        {tenantNav.map((group) => (
          <div key={group.label.id} className="flex flex-col gap-0.5">
            <span className="px-6 pb-1.5 pt-3.5 text-[10px] font-bold uppercase tracking-[0.05em] text-white/78 first:pt-1.5">
              {t(group.label)}
            </span>
            {group.items.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                end={item.end}
                onClick={onNavigate}
                className={({ isActive }) =>
                  `${itemBase} ${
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
                    <item.icon className="relative h-4 w-4" aria-hidden />
                    <span className="relative">{t(item.label)}</span>
                  </>
                )}
              </NavLink>
            ))}
          </div>
        ))}
      </nav>

      <UpgradeCard />
      <SidebarUser />
    </aside>
  );
};
