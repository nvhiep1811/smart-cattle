import { useLingui } from '@lingui/react/macro';
import { useEffect, useRef, useState } from 'react';
import { Building2, Check, ChevronsUpDown, Search } from 'lucide-react';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useProvinceNames } from '@/hooks/queries/tenant/useMyFarms';
import type { Farm } from '@/api/tenant/farms';

const TILE_COLOURS = ['#00875a', '#0e7490', '#a16207', '#7c3aed', '#be123c'];

const initials = (name: string) =>
  name
    .split(/\s+/)
    .filter(Boolean)
    .slice(-2)
    .map((word) => word[0])
    .join('')
    .toUpperCase();

/** Farm card at the top of the sidebar; with several farms it opens a searchable list. */
export const FarmSwitcher = () => {
  const { t } = useLingui();
  const { farms, currentFarm, selectFarm } = useFarmSession();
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
  const shown = farms.filter((f) => f.name.toLowerCase().includes(query.trim().toLowerCase()));

  return (
    <div ref={root} className="relative">
      <button
        type="button"
        disabled={!several}
        aria-haspopup={several ? 'listbox' : undefined}
        aria-expanded={several ? open : undefined}
        onClick={() => setOpen((v) => !v)}
        className="flex w-full items-center gap-2.5 border-t border-white/14 bg-white/8 px-4 py-3 text-left enabled:cursor-pointer enabled:hover:bg-white/12 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-white"
      >
        <span className="flex h-8 w-8 shrink-0 items-center justify-center bg-white/12 text-white">
          <Building2 className="h-4 w-4" aria-hidden />
        </span>
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="text-[10px] font-bold uppercase tracking-[0.06em] text-white/78">
            {t`Trang trại`}
            {several && index >= 0 ? ` · ${index + 1}/${farms.length}` : ''}
          </span>
          <span className="truncate text-[13px] font-semibold leading-[18px] text-white">
            {currentFarm?.name ?? t`Đang tải…`}
          </span>
          {currentFarm && (
            <span className="truncate text-[11px] leading-[14px] text-white/78">
              {place(currentFarm)}
            </span>
          )}
        </span>
        {several && <ChevronsUpDown className="h-4 w-4 shrink-0 text-white/78" aria-hidden />}
      </button>

      {open && (
        <div
          role="dialog"
          aria-label={t`Chọn trang trại`}
          className="absolute left-3 top-[calc(100%+6px)] z-40 flex w-[304px] flex-col border border-line bg-surface text-ink shadow-[0_18px_40px_-12px_rgba(0,0,0,0.38)]"
        >
          {farms.length > 5 && (
            <label className="flex h-[42px] items-center gap-2 border-b border-line px-3 text-ink-muted">
              <Search className="h-4 w-4" aria-hidden />
              <span className="sr-only">{t`Tìm trang trại`}</span>
              <input
                type="search"
                autoFocus
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder={t`Tìm trang trại…`}
                className="min-w-0 flex-1 bg-transparent text-[13px] text-ink outline-none"
              />
            </label>
          )}
          <div className="flex justify-between px-3 pb-1 pt-2.5 text-[10px] font-bold uppercase tracking-[0.06em] text-ink-muted">
            <span>{t`Trang trại của bạn`}</span>
            <span>{farms.length}</span>
          </div>
          <ul role="listbox" aria-label={t`Trang trại`} className="flex flex-col pb-1.5 pt-0.5">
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
                    className={`flex w-full items-center gap-2.5 px-3 py-2 text-left hover:bg-surface-sunken ${selected ? 'bg-brand-soft' : ''}`}
                  >
                    <span
                      aria-hidden
                      className="flex h-[30px] w-[30px] shrink-0 items-center justify-center text-[11px] font-bold text-white"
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
                      <span className="text-[11px] leading-[15px] text-ink-muted">
                        {place(farm)}
                      </span>
                    </span>
                    {selected && (
                      <Check className="ml-auto h-4 w-4 shrink-0 text-brand" aria-hidden />
                    )}
                  </button>
                </li>
              );
            })}
          </ul>
        </div>
      )}
    </div>
  );
};
