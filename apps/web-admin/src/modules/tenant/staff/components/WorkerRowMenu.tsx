import React, { useEffect, useRef, useState } from 'react';
import { IconButton } from '@/components/ui/IconButton';
import { MoreHorizontal } from 'lucide-react';

export type MenuItem = {
  label: string;
  icon: React.ElementType;
  onSelect: () => void;
  danger?: boolean;
};

/** "…" menu for one worker; closes on outside click, Escape and after a choice. */
export const WorkerRowMenu: React.FC<{ label: string; items: MenuItem[] }> = ({ label, items }) => {
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!open) return;
    const away = (e: PointerEvent) => {
      if (!root.current?.contains(e.target as Node)) setOpen(false);
    };
    const esc = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false);
    document.addEventListener('pointerdown', away);
    document.addEventListener('keydown', esc);
    return () => {
      document.removeEventListener('pointerdown', away);
      document.removeEventListener('keydown', esc);
    };
  }, [open]);
  return (
    <div ref={root} className="relative">
      <IconButton
        type="button"
        label={label}
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={(e) => {
          e.stopPropagation();
          setOpen((o) => !o);
        }}
      >
        <MoreHorizontal className="h-5 w-5" aria-hidden />
      </IconButton>
      {open && (
        <ul
          role="menu"
          className="absolute right-0 top-10 z-30 m-0 min-w-[208px] list-none rounded-xl border border-line bg-surface p-1.5 shadow-[0_16px_40px_-12px_rgba(16,24,40,0.3)]"
        >
          {items.map((item) => {
            const Icon = item.icon;
            return (
              <li key={item.label} role="none">
                <button
                  type="button"
                  role="menuitem"
                  onClick={(e) => {
                    e.stopPropagation();
                    setOpen(false);
                    item.onSelect();
                  }}
                  className={`flex h-10 w-full cursor-pointer items-center gap-3 rounded-lg px-3 text-left text-sm font-semibold hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus ${item.danger ? 'text-danger' : 'text-ink'}`}
                >
                  <Icon className="h-[18px] w-[18px] shrink-0" aria-hidden />
                  {item.label}
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
};
