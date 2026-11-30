import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { ChevronUp, Ellipsis } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { ActionIcon } from './IosPanel';
import { useDetailsDismiss } from './useDetailsDismiss';

export interface FooterAction {
  key: string;
  label: string;
  icon: React.ElementType;
  /** The icon tile's colour (the Settings-app look of the old Thao tác list). */
  color: string;
  onSelect?: () => void;
  /** A page to open instead. */
  to?: string;
  /** Removes or ends something: said in red. */
  danger?: boolean;
}

/**
 * A side panel's Thao tác, pinned under its scrolling body: one button that opens the commands upward over the panel,
 * each with its coloured icon tile, the one that ends something last and in red. Closes on a choice, an outside press
 * or Escape. Nothing to do, no footer.
 */
export const ActionFooter: React.FC<{ actions: FooterAction[]; label?: string }> = ({
  actions,
  label,
}) => {
  const { t } = useLingui();
  const { ref, open, close, onToggle } = useDetailsDismiss();
  const navigate = useNavigate();
  if (actions.length === 0) return null;
  const name = label ?? t`Thao tác`;
  return (
    <div className="relative shrink-0 border-t border-line bg-surface px-4 py-3">
      <details ref={ref} onToggle={onToggle}>
        <summary
          className={`flex h-11 cursor-pointer list-none items-center justify-center gap-2 rounded-xl text-[14.5px] font-bold transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus [&::-webkit-details-marker]:hidden ${
            open ? 'bg-ink text-surface' : 'bg-surface-sunken text-ink hover:bg-line'
          }`}
        >
          <Ellipsis className="h-[18px] w-[18px]" strokeWidth={2.2} aria-hidden />
          {name}
          <ChevronUp
            className={`h-4 w-4 transition-transform ${open ? '' : 'rotate-180'}`}
            aria-hidden
          />
        </summary>
        {/* Opens upward, over the panel's body; the footer itself never moves. */}
        <div
          role="menu"
          aria-label={name}
          className="absolute inset-x-4 bottom-[calc(100%+8px)] z-30 flex flex-col rounded-2xl border border-line bg-surface/97 p-1.5 shadow-[0_-18px_48px_-14px_rgba(16,24,40,.35)] backdrop-blur-2xl"
        >
          {actions.map(({ key, label: text, icon: Icon, color, onSelect, to, danger }) => (
            <button
              key={key}
              type="button"
              role="menuitem"
              onClick={() => {
                close();
                if (to) navigate(to);
                else onSelect?.();
              }}
              className={`flex min-h-12 w-full cursor-pointer items-center gap-3 rounded-[10px] border-0 bg-transparent px-2.5 text-left text-[15px] font-medium hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus ${
                danger ? 'text-[#d70015] dark:text-[#ff6961]' : 'text-ink'
              }`}
            >
              <ActionIcon color={color}>
                <Icon className="h-4 w-4" />
              </ActionIcon>
              {text}
            </button>
          ))}
        </div>
      </details>
    </div>
  );
};
