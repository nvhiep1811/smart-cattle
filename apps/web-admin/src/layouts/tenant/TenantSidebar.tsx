import { useLingui } from '@lingui/react/macro';
import { Cross, PanelLeftClose, PanelLeftOpen, Siren } from 'lucide-react';
import { Link, NavLink, useLocation } from 'react-router-dom';
import logoUrl from '@/assets/smartcattle-logo.svg';
import markUrl from '@/assets/smartcattle-mark.svg';
import { useHealthCases } from '@/hooks/queries/tenant/useHealthCases';
import { tenantNav } from '../tenantNav';
import { FarmSwitcher } from './FarmSwitcher';
import { UpgradeCard } from './UpgradeCard';

/** The SVG logo painted white through a mask, so one currentColor file serves light and dark surfaces. */
const Logo = ({ src, className }: { src: string; className: string }) => (
  <span
    role="img"
    aria-label="SmartCattle"
    className={`block bg-white ${className}`}
    style={{
      mask: `url(${src}) center / contain no-repeat`,
      WebkitMask: `url(${src}) center / contain no-repeat`,
    }}
  />
);

const itemBase =
  'flex h-10 shrink-0 items-center rounded-[10px] text-[13.5px] text-white no-underline transition-colors focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-white';
const itemOn =
  'bg-white/12 font-semibold shadow-[inset_0_0_0_1px_rgba(255,255,255,.14),0_2px_6px_-4px_rgba(0,30,20,.3)]';
// Folding animates the width only; nothing inside jumps. Icons sit 29px from the left edge in both states (centred in
// the 76px column), labels and headings fade while the edge clips them, and the logo cross-fades into the mark.
const EASE = 'duration-[260ms] ease-[cubic-bezier(.2,.8,.2,1)] motion-reduce:transition-none';
const shownClass = (shown: boolean) =>
  shown ? 'opacity-100 delay-75' : 'pointer-events-none opacity-0';
const fade = (shown: boolean) => `transition-opacity ${EASE} ${shownClass(shown)}`;
// The column scrolls on short windows without drawing a scrollbar over the green.
const noScrollbar = '[scrollbar-width:none] [&::-webkit-scrollbar]:hidden';

/**
 * Sổ bệnh's sign: an ambulance siren on red, flashing, while a suspected case waits for the owner's decision; a calm
 * medical cross when none does. Reads the book's open cases (shared cache, polled by the hook).
 */
const HealthBeacon = ({ collapsed }: { collapsed: boolean }) => {
  const { t } = useLingui();
  const open = useHealthCases('OPEN').data;
  if (!open) return null;
  const waiting = open.filter((c) => c.status === 'SUSPECTED').length;
  const label = waiting ? t`${waiting} ca chờ quyết` : t`Không có ca chờ quyết`;
  const Sign = waiting ? Siren : Cross;
  return (
    <span
      role="img"
      aria-label={label}
      title={label}
      className={`flex shrink-0 items-center justify-center ${
        collapsed
          ? 'absolute left-[35px] top-[2px] h-[18px] w-[18px] rounded-[5px]'
          : 'ml-auto h-6 w-6 rounded-[7px]'
      } ${
        waiting
          ? 'animate-[sc-siren_1s_ease-in-out_infinite] bg-[#ff3b30] text-white shadow-[0_0_0_1.5px_rgba(255,255,255,.85)] motion-reduce:animate-none'
          : 'bg-white/14 text-[#86efac]'
      }`}
    >
      <Sign
        className={collapsed ? 'h-[11px] w-[11px]' : 'h-[14px] w-[14px]'}
        strokeWidth={2.2}
        aria-hidden
      />
    </span>
  );
};

/**
 * Navigation column in the panels' header green (the brand-header token: #00875a light, deep emerald dark): the stacked logo, a
 * "Điều hướng" bar that folds the column to icons, and raised glass for the active tab. In the phone drawer
 * (`onNavigate`) it never folds. The layout owns the folded state (`collapsed`, `onToggle`) so it can move the page
 * in step; while folding, the page beside it slides edge to edge with it (no z-index, so full-screen overlays stay on top).
 */
export const TenantSidebar = ({
  onNavigate,
  collapsed: folded = false,
  onToggle,
}: {
  onNavigate?: () => void;
  collapsed?: boolean;
  onToggle?: () => void;
}) => {
  const { t } = useLingui();
  const { pathname } = useLocation();
  const collapsed = !onNavigate && folded;
  const toggle = () => onToggle?.();
  const toggleLabel = collapsed ? t`Mở rộng thanh bên` : t`Thu gọn thanh bên`;

  return (
    <aside
      className={`flex h-full shrink-0 flex-col overflow-hidden bg-brand-header text-white transition-[width] ${EASE} ${collapsed ? 'w-[76px]' : 'w-64'}`}
    >
      <Link
        to="/app"
        onClick={onNavigate}
        aria-label="SmartCattle"
        className={`relative block shrink-0 no-underline transition-[height] ${EASE} focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-white ${collapsed ? 'h-[84px]' : 'h-[166px]'}`}
      >
        {/* Both drawn, centred on the column, so the swap is a cross-fade rather than a jump. */}
        <span
          className={`absolute left-1/2 top-1/2 -translate-x-1/2 -translate-y-1/2 transition-[opacity,scale] ${EASE} ${shownClass(!collapsed)} ${collapsed ? 'scale-50' : 'scale-100'}`}
        >
          <Logo src={logoUrl} className="h-[112px] w-[180px]" />
        </span>
        <span
          className={`absolute left-1/2 top-1/2 -translate-x-1/2 -translate-y-1/2 transition-[opacity,scale] ${EASE} ${shownClass(collapsed)} ${collapsed ? 'scale-100' : 'scale-75'}`}
        >
          <Logo src={markUrl} className="h-12 w-12" />
        </span>
      </Link>

      {onNavigate && (
        <div className="shrink-0 px-3 pb-3">
          <FarmSwitcher onGreen onNavigate={onNavigate} />
        </div>
      )}

      {/* The toggle is pinned 22px from the right edge in both widths (centred when folded), so it rides the edge; the fading label never pushes it out. */}
      <div className="relative flex h-12 shrink-0 items-center border-y border-white/16 pl-6">
        <span
          aria-hidden={collapsed}
          className={`whitespace-nowrap text-[11px] font-semibold uppercase tracking-[0.12em] ${fade(!collapsed)}`}
        >
          {t`Điều hướng`}
        </span>
        {!onNavigate && onToggle && (
          <button
            type="button"
            aria-label={toggleLabel}
            title={toggleLabel}
            aria-expanded={!collapsed}
            onClick={toggle}
            className="absolute right-[22px] top-1/2 flex h-8 w-8 -translate-y-1/2 cursor-pointer items-center justify-center rounded-[9px] border-0 bg-white/10 text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,.14)] hover:bg-white/16 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-white"
          >
            {collapsed ? (
              <PanelLeftOpen className="h-4 w-4" strokeWidth={1.9} aria-hidden />
            ) : (
              <PanelLeftClose className="h-4 w-4" strokeWidth={1.9} aria-hidden />
            )}
          </button>
        )}
      </div>

      <nav
        aria-label={t`Menu trang trại`}
        className={`flex min-h-0 flex-1 flex-col gap-0.5 overflow-y-auto overflow-x-hidden py-2 ${noScrollbar}`}
      >
        {tenantNav.map((group, index) => (
          <div key={group.label.id} className="flex flex-col gap-0.5">
            {/* The bar above names the first group; later ones keep their own heading. */}
            {index > 0 && (
              <span className="relative block h-[34px] shrink-0">
                <span
                  aria-hidden={collapsed}
                  className={`absolute bottom-1 left-6 whitespace-nowrap text-[11px] font-semibold uppercase tracking-[0.12em] ${fade(!collapsed)}`}
                >
                  {t(group.label)}
                </span>
                <span
                  aria-hidden
                  className={`absolute left-5 top-1/2 h-px w-9 bg-white/16 ${fade(collapsed)}`}
                />
              </span>
            )}
            {group.items.map((item) => {
              const label = t(item.label);
              return (
                <NavLink
                  key={item.to}
                  to={item.to}
                  end={item.end}
                  onClick={onNavigate}
                  aria-label={collapsed ? label : undefined}
                  title={collapsed ? label : undefined}
                  className={({ isActive }) =>
                    `${itemBase} relative mx-3 gap-3 pl-[17px] pr-3 ${
                      isActive ? itemOn : 'font-medium hover:bg-white/8'
                    }`
                  }
                >
                  <item.icon
                    className="h-[18px] w-[18px] shrink-0"
                    strokeWidth={1.75}
                    aria-hidden
                  />
                  <span
                    aria-hidden={collapsed}
                    className={`overflow-hidden whitespace-nowrap ${fade(!collapsed)}`}
                  >
                    {label}
                  </span>
                  {item.to === '/app/health' && <HealthBeacon collapsed={collapsed} />}
                </NavLink>
              );
            })}
          </div>
        ))}
      </nav>

      {/* The billing board already offers every plan; the card would only repeat it. */}
      {/* Not beside the billing page itself (Gói cước, and Cài đặt which opens it). */}
      {!pathname.startsWith('/app/billing') && !pathname.startsWith('/app/settings') && (
        // Folds its height too (grid rows 1fr → 0fr), so the menu above grows smoothly.
        <div
          inert={collapsed}
          className={`grid shrink-0 transition-[grid-template-rows,opacity] ${EASE} ${collapsed ? 'grid-rows-[0fr]' : 'grid-rows-[1fr]'} ${shownClass(!collapsed)}`}
        >
          <div className="min-h-0 w-64 overflow-hidden">
            <UpgradeCard />
          </div>
        </div>
      )}
    </aside>
  );
};
