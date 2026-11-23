import { useLingui } from '@lingui/react/macro';
import { useEffect, useRef, useState } from 'react';
import { Check, ChevronRight, ChevronsUpDown, Plus, Search } from 'lucide-react';
import { Link } from 'react-router-dom';
import { glassSheetClass } from '@/components/ui/classes';
import { useAuth } from '@/hooks/useAuth';
import { useTheme } from '@/hooks/useTheme';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useProvinceNames } from '@/hooks/queries/tenant/useMyFarms';
import type { Farm } from '@/api/tenant/farms';

const TILE_COLOURS = ['#00875a', '#0e7490', '#a16207', '#7c3aed', '#be123c'];

/** The list's look: the shared sheet (white by day, glass by night) off the button; by day on a plain bar, a white
 * sheet joined to the button as one frame. */
const GLASS = {
  panel: `${glassSheetClass} top-[calc(100%+8px)] w-[min(320px,calc(100vw-24px))] transition-[opacity,translate] duration-150 ease-out starting:-translate-y-1 starting:opacity-0`,
  line: 'border-line dark:border-white/10',
  hover: 'hover:bg-surface-sunken dark:hover:bg-white/10',
  on: 'bg-surface-sunken dark:bg-white/12',
  muted: 'text-ink-muted dark:opacity-75',
  accent: 'text-brand-ink',
  placeholder: 'placeholder:text-ink-placeholder dark:placeholder:text-white/60',
};
const SOLID = {
  panel:
    'top-full w-full min-w-[320px] rounded-b-xl border border-t-0 border-line bg-surface text-ink shadow-[0_22px_40px_-18px_rgba(0,0,0,0.3)] transition-opacity duration-150 ease-out starting:opacity-0',
  line: 'border-line',
  hover: 'hover:bg-surface-sunken',
  on: 'bg-surface-sunken',
  muted: 'text-ink-muted',
  accent: 'text-brand-ink',
  placeholder: 'placeholder:text-ink-placeholder',
};

const initials = (name: string) =>
  name
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .map((word) => word[0])
    .join('')
    .toUpperCase();

/**
 * The selected farm at the left of the top bar (in the phone drawer, `onGreen`, on the sidebar green); with several
 * farms it opens a searchable list. An owner's list ends with "Thêm trại" and "Gói các trại". By night, over the
 * overview's photo (`overPhoto`) and in the drawer it is the shared sheet; by day on a plain bar the open button and
 * the list form one white frame.
 */
export const FarmSwitcher = ({
  onNavigate,
  onGreen = false,
  overPhoto = false,
}: {
  onNavigate?: () => void;
  onGreen?: boolean;
  overPhoto?: boolean;
}) => {
  const { t } = useLingui();
  const { apiUser } = useAuth();
  const { farms, currentFarm, selectFarm } = useFarmSession();
  const owner = (apiUser?.memberships ?? []).some(
    (m) => m.status === 'ACTIVE' && m.role === 'FARM_OWNER',
  );
  const { data: provinces } = useProvinceNames();
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const root = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onPointer = (e: PointerEvent) => {
      if (!root.current?.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false);
    document.addEventListener('pointerdown', onPointer);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('pointerdown', onPointer);
      document.removeEventListener('keydown', onKey);
    };
  }, [open]);

  const place = (farm: Farm) =>
    (farm.provinceCode && provinces?.get(farm.provinceCode)) || farm.address || t`Chưa có địa chỉ`;
  const index = currentFarm ? farms.findIndex((f) => f.id === currentFarm.id) : -1;
  const several = farms.length > 1;
  // An owner opens the list even with one farm, to add another or see every farm's plan.
  const opens = several || owner;
  const night = useTheme().theme === 'dark';
  const look = onGreen || overPhoto || night ? GLASS : SOLID;
  const joined = look === SOLID;
  const shown = farms.filter((f) => f.name.toLowerCase().includes(query.trim().toLowerCase()));

  return (
    <div ref={root} className="relative">
      <button
        type="button"
        disabled={!opens}
        aria-haspopup={opens ? 'listbox' : undefined}
        aria-expanded={opens ? open : undefined}
        onClick={() => setOpen((v) => !v)}
        className={`flex h-11 max-w-[360px] items-center gap-2.5 rounded-[10px] border-0 py-1 pl-1 pr-2.5 text-left enabled:cursor-pointer focus-visible:outline-2 ${
          onGreen
            ? 'w-full bg-white/10 text-white enabled:hover:bg-white/14 focus-visible:outline-white'
            : !joined
              ? 'bg-transparent text-ink transition-colors enabled:hover:bg-white/10 aria-expanded:bg-white/10 focus-visible:outline-focus'
              : // Open, it becomes the top of the list's frame: same sheet, same edge, square bottom corners.
                'min-w-[320px] border border-solid border-transparent bg-transparent text-ink transition-colors enabled:hover:bg-surface-sunken aria-expanded:rounded-b-none aria-expanded:border-line aria-expanded:border-b-transparent aria-expanded:bg-surface aria-expanded:shadow-[0_8px_24px_-16px_rgba(0,0,0,0.25)] focus-visible:outline-focus'
        }`}
      >
        <span
          aria-hidden
          className={`flex h-[34px] w-[34px] shrink-0 items-center justify-center rounded-[10px] text-[11.5px] font-bold ${
            onGreen ? 'bg-white text-[#00704a]' : 'bg-[#00875a] text-white'
          }`}
        >
          {currentFarm ? initials(currentFarm.name) : '…'}
        </span>
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="truncate text-[14px] font-semibold leading-[18px]">
            {currentFarm?.name ?? t`Đang tải…`}
            {several && index >= 0 && (
              <span
                className={`ml-1.5 text-[11.5px] font-medium ${onGreen ? 'text-white/80' : 'text-ink-muted'}`}
              >
                {`${index + 1}/${farms.length}`}
              </span>
            )}
          </span>
          {currentFarm && (
            <span
              className={`truncate text-[11.5px] leading-[15px] ${onGreen ? 'text-white/80' : 'text-ink-muted'}`}
            >
              {place(currentFarm)}
            </span>
          )}
        </span>
        {opens && (
          <ChevronsUpDown
            className={`h-4 w-4 shrink-0 ${onGreen ? 'text-white/80' : 'text-ink-muted'}`}
            aria-hidden
          />
        )}
      </button>

      {open && (
        <div
          role="dialog"
          aria-label={t`Chọn trang trại`}
          className={`absolute left-0 z-40 flex flex-col overflow-hidden ${look.panel}`}
        >
          {joined && <span aria-hidden className={`mx-3 border-t ${look.line}`} />}
          {farms.length > 5 && (
            <label className={`flex h-[42px] items-center gap-2 border-b px-3.5 ${look.line}`}>
              <Search className="h-4 w-4" aria-hidden />
              <span className="sr-only">{t`Tìm trang trại`}</span>
              <input
                type="search"
                autoFocus
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder={t`Tìm trang trại…`}
                className={`min-w-0 flex-1 bg-transparent text-[13px] outline-none ${look.placeholder}`}
              />
            </label>
          )}
          <div
            className={`flex justify-between px-3.5 pb-1 pt-3 text-[10px] font-bold uppercase tracking-[0.06em] ${look.muted}`}
          >
            <span>{t`Trang trại của bạn`}</span>
            <span>{farms.length}</span>
          </div>
          <ul
            role="listbox"
            aria-label={t`Trang trại`}
            className="m-0 flex list-none flex-col gap-0.5 px-1.5 pb-1.5 pt-0.5"
          >
            {shown.map((farm, i) => {
              const selected = farm.id === currentFarm?.id;
              return (
                <li key={farm.id} role="option" aria-selected={selected}>
                  <button
                    type="button"
                    onClick={() => {
                      selectFarm(farm.id);
                      setOpen(false);
                    }}
                    className={`flex w-full cursor-pointer items-center gap-2.5 rounded-[10px] border-0 px-2 py-2 text-left text-inherit transition-colors ${look.hover} ${selected ? look.on : 'bg-transparent'}`}
                  >
                    <span
                      aria-hidden
                      className="flex h-[30px] w-[30px] shrink-0 items-center justify-center rounded-lg text-[11px] font-bold text-white"
                      style={{ background: TILE_COLOURS[i % TILE_COLOURS.length] }}
                    >
                      {initials(farm.name)}
                    </span>
                    <span className="flex min-w-0 flex-col">
                      <span
                        className={`truncate text-[13px] leading-[18px] ${selected ? 'font-bold' : 'font-semibold'}`}
                      >
                        {farm.name}
                      </span>
                      <span className={`text-[11px] leading-[15px] ${look.muted}`}>
                        {place(farm)}
                      </span>
                    </span>
                    {selected && (
                      <Check className={`ml-auto h-4 w-4 shrink-0 ${look.accent}`} aria-hidden />
                    )}
                  </button>
                </li>
              );
            })}
          </ul>
          {owner && (
            <div className={`flex border-t ${look.line}`}>
              <Link
                to="/app/billing?add=1"
                onClick={() => {
                  setOpen(false);
                  onNavigate?.();
                }}
                className={`flex flex-1 items-center gap-1.5 px-3.5 py-2.5 text-[13px] font-semibold no-underline transition-colors ${look.hover} ${look.accent}`}
              >
                <Plus className="h-4 w-4" aria-hidden />
                {t`Thêm trại`}
              </Link>
              <Link
                to="/app/billing"
                onClick={() => {
                  setOpen(false);
                  onNavigate?.();
                }}
                className={`flex items-center gap-1 border-l px-3.5 py-2.5 text-[13px] font-semibold no-underline transition-colors ${look.line} ${look.hover}`}
              >
                {t`Gói các trại`}
                <ChevronRight className="h-4 w-4" aria-hidden />
              </Link>
            </div>
          )}
        </div>
      )}
    </div>
  );
};
