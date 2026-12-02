import React from 'react';
import { Ellipsis, type LucideIcon } from 'lucide-react';
import { menuItemClass, menuPanelClass } from './classes';
import { useDetailsDismiss } from './useDetailsDismiss';

export interface ActionMenuItem {
  key: string;
  label: string;
  icon: LucideIcon;
  onSelect: () => void;
  /** The screen's main command is drawn in brand colour. */
  primary?: boolean;
  /** A command that removes something, in iOS red. */
  destructive?: boolean;
  /** Keeps the command visible when temporarily unavailable (e.g. nothing in stock to issue). */
  disabled?: boolean;
}

interface ActionMenuProps {
  /** Names the menu, e.g. "Thao tác chuồng". */
  label: string;
  items: ActionMenuItem[];
  /** Classes of the ⋯ trigger, e.g. glassIconButtonClass on a brand band. */
  triggerClassName: string;
  /** The trigger's symbol; ⋯ by default. */
  icon?: LucideIcon;
  align?: 'left' | 'right';
}

/** iOS-style pull-down: one round button (⋯ by default) that gathers a screen's commands. */
export const ActionMenu: React.FC<ActionMenuProps> = ({
  label,
  items,
  triggerClassName,
  icon: Trigger = Ellipsis,
  align = 'right',
}) => {
  const { ref, close, onToggle } = useDetailsDismiss();
  return (
    <details ref={ref} onToggle={onToggle} className="relative shrink-0">
      <summary
        aria-label={label}
        title={label}
        className={`${triggerClassName} list-none [&::-webkit-details-marker]:hidden`}
      >
        <Trigger className="h-[18px] w-[18px]" strokeWidth={2.2} aria-hidden />
      </summary>
      <div
        role="menu"
        aria-label={label}
        className={`${menuPanelClass} ${align === 'right' ? 'right-0' : 'left-0'}`}
      >
        {items.map(({ key, label: text, icon: Icon, onSelect, primary, destructive, disabled }) => (
          <button
            key={key}
            type="button"
            role="menuitem"
            disabled={disabled}
            onClick={() => {
              close();
              onSelect();
            }}
            className={`${menuItemClass} bg-transparent disabled:cursor-not-allowed disabled:opacity-45 disabled:hover:bg-transparent ${
              destructive
                ? 'text-[#d70015] dark:text-[#ff6961]'
                : primary
                  ? 'text-brand-ink'
                  : 'text-ink'
            }`}
          >
            <Icon className="h-[18px] w-[18px] shrink-0" aria-hidden />
            {text}
          </button>
        ))}
      </div>
    </details>
  );
};
