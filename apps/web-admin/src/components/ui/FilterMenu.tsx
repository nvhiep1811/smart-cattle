import { useLingui } from '@lingui/react/macro';
import { ListFilter, type LucideIcon } from 'lucide-react';
import { glassControlClass, glassIconButtonClass, menuItemClass, menuPanelClass } from './classes';
import { useDetailsDismiss } from './useDetailsDismiss';

export interface FilterOption<T extends string> {
  key: T;
  label: string;
  icon?: LucideIcon;
  count?: number;
  /** Colour class of the count, e.g. amber when something needs attention. */
  countClassName?: string;
  /** A colour key instead of an icon, e.g. a lot's colour. */
  swatch?: string;
}

interface FilterMenuProps<T extends string> {
  /** The chosen option; equal to `allKey` when nothing is filtered. */
  value: T;
  // T comes from `value` alone; the rest are checked against it (TS 5.9 would widen T to string otherwise).
  allKey: NoInfer<T>;
  options: FilterOption<NoInfer<T>>[];
  onChange: (value: NoInfer<T>) => void;
  /** Names the choices for screen readers, e.g. "Trạng thái lô". */
  label: string;
  /** Matches the toolbar's controls: 32, 36 or 40 px. */
  size?: 'sm' | 'md' | 'lg';
  /** Which edge of the button the menu lines up with. */
  align?: 'left' | 'right';
  /**
   * 'glass': a round 40px icon-only button for the iOS glass toolbars, tinted brand while filtering; 'band': the
   * same on a green head band (white glass, solid white while filtering).
   */
  variant?: 'plain' | 'glass' | 'band';
}

const HEIGHT = { sm: 'h-8 text-[13px]', md: 'h-9 text-sm', lg: 'h-10 text-sm' } as const;

/**
 * The portal's one list filter: a funnel button that reads "Lọc" until something is chosen, then the
 * choice in brand colour; the choices drop down with their icons and counts. Closes on choice, outside
 * click or Escape.
 */
export const FilterMenu = <T extends string>({
  value,
  allKey,
  options,
  onChange,
  label,
  size = 'md',
  align,
  variant = 'plain',
}: FilterMenuProps<T>) => {
  const { t } = useLingui();
  const { ref, close, onToggle } = useDetailsDismiss();
  const active = value !== allKey;
  const resolvedAlign = align ?? (variant === 'glass' ? 'left' : 'right');

  return (
    <details ref={ref} onToggle={onToggle} className="relative shrink-0">
      <summary
        aria-label={active ? `${label}: ${options.find((o) => o.key === value)?.label}` : label}
        className={`cursor-pointer list-none whitespace-nowrap focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus [&::-webkit-details-marker]:hidden ${
          variant === 'band'
            ? `${glassIconButtonClass} ${active ? 'bg-white! text-brand-ink!' : ''}`
            : variant === 'glass'
              ? `${glassControlClass} w-10 justify-center px-0! ${active ? 'bg-[color-mix(in_srgb,var(--color-brand)_16%,white)]! text-brand-ink ring-[color-mix(in_srgb,var(--color-brand)_45%,transparent)]! dark:bg-[color-mix(in_srgb,var(--color-brand)_24%,transparent)]!' : 'text-ink hover:bg-white/80 dark:hover:bg-white/10'}`
              : `inline-flex ${HEIGHT[size]} items-center gap-2 rounded-[10px] border bg-surface px-3 font-bold ${active ? 'border-brand text-brand-ink' : 'border-line-strong text-ink hover:bg-surface-sunken'}`
        }`}
      >
        <ListFilter className="h-4 w-4" aria-hidden />
        {variant !== 'plain' ? null : active ? options.find((o) => o.key === value)?.label : t`Lọc`}
      </summary>
      <div
        role="radiogroup"
        aria-label={label}
        className={`${menuPanelClass} ${resolvedAlign === 'right' ? 'right-0' : 'left-0'}`}
      >
        {options.map(({ key, label: text, icon: Icon, count, countClassName, swatch }) => {
          const on = value === key;
          return (
            <button
              key={key}
              type="button"
              role="radio"
              aria-checked={on}
              onClick={() => {
                onChange(key);
                close();
              }}
              className={`${menuItemClass} ${
                on
                  ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,transparent)] text-brand-ink'
                  : 'bg-transparent text-ink'
              }`}
            >
              {swatch ? (
                <span
                  aria-hidden
                  className="mx-[3px] h-3 w-3 shrink-0 rounded-[4px]"
                  style={{ background: swatch }}
                />
              ) : (
                Icon && <Icon className="h-[18px] w-[18px] shrink-0" aria-hidden />
              )}
              <span className="flex-1">{text}</span>
              {count != null && (
                <span
                  className={`text-[13px] font-bold tabular-nums ${countClassName ?? 'text-ink-placeholder'}`}
                >
                  {count}
                </span>
              )}
            </button>
          );
        })}
      </div>
    </details>
  );
};
