import React from 'react';
import { Check, ChevronDown } from 'lucide-react';
import { glassControlClass, menuItemClass, menuPanelClass } from '@/components/ui/classes';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';

export interface LotMenuItem {
  id: string;
  name: string;
  sub: string;
}

/**
 * The glass picker of a lot board's toolbar (as Lịch chăm sóc's): the chosen item with its code badge, and a menu of
 * groups ("Lô đang nuôi", "Lô đã bán", "Phiếu đang mở").
 */
export const LotMenu: React.FC<{
  label: string;
  badge: string;
  current: string;
  groups: { title: string; items: LotMenuItem[] }[];
  selectedId: string | null;
  onPick: (id: string) => void;
}> = ({ label, badge, current, groups, selectedId, onPick }) => {
  const { ref, close, onToggle } = useDetailsDismiss();
  return (
    <details ref={ref} onToggle={onToggle} className="relative shrink-0">
      <summary
        aria-label={`${label}: ${current}`}
        className={`${glassControlClass} max-w-[340px] cursor-pointer list-none font-bold text-ink hover:bg-white/80 focus-visible:outline-2 focus-visible:outline-focus dark:hover:bg-white/10 [&::-webkit-details-marker]:hidden`}
      >
        <span className="inline-flex h-6 min-w-6 shrink-0 items-center justify-center rounded-md bg-brand px-1 text-[11px] font-extrabold text-on-brand">
          {badge}
        </span>
        <span className="truncate">{current}</span>
        <ChevronDown className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
      </summary>
      <div role="menu" aria-label={label} className={`${menuPanelClass} left-0 w-[340px]`}>
        {groups
          .filter((g) => g.items.length > 0)
          .map((g) => (
            <React.Fragment key={g.title}>
              <span className="px-3 pb-1 pt-1.5 text-[11.5px] font-bold uppercase tracking-[.07em] text-ink-muted">
                {g.title} · {g.items.length}
              </span>
              {g.items.map((i) => {
                const on = i.id === selectedId;
                return (
                  <button
                    key={i.id}
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      close();
                      onPick(i.id);
                    }}
                    className={`${menuItemClass} h-auto py-2 ${on ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)] text-brand-ink' : 'bg-transparent text-ink'}`}
                  >
                    <span className="flex min-w-0 flex-1 flex-col">
                      <span className="truncate">{i.name}</span>
                      <span className="text-xs font-medium text-ink-muted">{i.sub}</span>
                    </span>
                    {on && <Check className="h-4 w-4 shrink-0" aria-hidden />}
                  </button>
                );
              })}
            </React.Fragment>
          ))}
      </div>
    </details>
  );
};
