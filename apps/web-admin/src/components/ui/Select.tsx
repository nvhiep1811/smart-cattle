import { useLingui } from '@lingui/react/macro';
import React, { useCallback, useEffect, useId, useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Check, ChevronDown } from 'lucide-react';

export interface SelectOption<T extends string> {
  value: T;
  label: string;
  /** Second, muted line under the label. */
  description?: string;
  icon?: React.ReactNode;
  disabled?: boolean;
  /** Shows the chosen value in the danger colour (e.g. "Không dùng được"). */
  tone?: 'danger';
}

interface SelectProps<T extends string> {
  value: T;
  onChange: (value: T) => void;
  options: SelectOption<T>[];
  /** Lets a `<label htmlFor>` name the control. */
  id?: string;
  'aria-label'?: string;
  'aria-invalid'?: boolean;
  /** Muted text in front of the value inside the trigger: "Loại  Kỹ thuật". */
  prefix?: React.ReactNode;
  /** Icon at the start of the trigger. */
  leading?: React.ReactNode;
  /** Shown when `value` matches no option. */
  placeholder?: string;
  /** "field": bordered, for forms and filters. "ghost": borderless, for toolbars and tab rows. */
  variant?: 'field' | 'ghost';
  size?: 'sm' | 'md';
  disabled?: boolean;
  /** Also submits the value with a surrounding `<form>`. */
  name?: string;
  /** Which trigger edge the menu lines up with when it is wider than the trigger. */
  align?: 'start' | 'end';
  className?: string;
}

const MENU_MAX_HEIGHT = 288;

/** Whether `fixed` descendants are placed against this element rather than the viewport. */
const boxesFixed = (el: Element) => {
  const cs = getComputedStyle(el);
  return (
    cs.transform !== 'none' ||
    cs.filter !== 'none' ||
    (cs.backdropFilter ?? 'none') !== 'none' ||
    cs.perspective !== 'none' ||
    /paint|layout|strict|content/.test(cs.contain)
  );
};
const GAP = 6;

/** Lower-case and strip Vietnamese marks so typing "dong" finds "Đồng Xanh". */
const fold = (text: string) =>
  text.normalize('NFD').replace(/\p{M}/gu, '').replace(/đ/g, 'd').replace(/Đ/g, 'D').toLowerCase();

const TRIGGER = {
  base: 'group inline-flex min-w-0 items-center gap-2 text-left text-ink transition-[border-color,box-shadow,background-color] duration-150 focus-visible:outline-none',
  field:
    'border border-line-strong bg-surface hover:enabled:border-[color-mix(in_srgb,var(--color-ink)_28%,var(--color-line-strong))] focus-visible:border-focus focus-visible:ring-2 focus-visible:ring-focus/25 data-[open=true]:border-focus data-[open=true]:ring-2 data-[open=true]:ring-focus/25 dark:bg-white/10 dark:border-white/20 dark:text-white dark:hover:enabled:bg-white/15 dark:data-[open=true]:bg-white/15 dark:data-[open=true]:border-brand',
  ghost:
    'border border-transparent bg-transparent hover:enabled:bg-surface-sunken focus-visible:ring-2 focus-visible:ring-focus/40 data-[open=true]:bg-surface-sunken',
  md: 'h-10 rounded-xl px-3.5 text-sm font-medium',
  sm: 'h-8 rounded-lg px-2.5 text-[13px] font-medium',
};

/**
 * Design System: Select — a single-choice dropdown that replaces the native `<select>` so it matches the
 * app's tokens in light and dark mode. Follows the WAI-ARIA "select-only combobox" pattern: the trigger
 * keeps focus and points at the active option; ↑/↓, Home/End, Enter/Space, Esc and type-ahead work.
 * The menu renders in a portal, so `overflow: hidden` parents never clip it, and flips up near the
 * bottom of the screen.
 */
export function Select<T extends string>({
  value,
  onChange,
  options,
  id,
  'aria-label': ariaLabel,
  'aria-invalid': ariaInvalid,
  prefix,
  leading,
  placeholder,
  variant = 'field',
  size = 'md',
  disabled = false,
  name,
  align = 'start',
  className = '',
}: SelectProps<T>) {
  const { t } = useLingui();
  const autoId = useId();
  const triggerId = id ?? `select-${autoId}`;
  const listId = `${triggerId}-list`;
  const optionId = (i: number) => `${triggerId}-opt-${i}`;

  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(-1);
  const [place, setPlace] = useState<{
    top?: number;
    bottom?: number;
    left?: number;
    right?: number;
    minWidth: number;
    maxHeight: number;
  }>();
  // Inside a modal <dialog> (Dialog) only the top layer takes clicks, so the menu portals into it.
  const [host, setHost] = useState<HTMLElement | null>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLUListElement>(null);
  const typed = useRef({ text: '', at: 0 });

  const selectedIndex = options.findIndex((o) => o.value === value);
  const selected = selectedIndex >= 0 ? options[selectedIndex] : undefined;
  const enabled = (i: number) => i >= 0 && i < options.length && !options[i].disabled;

  const step = (from: number, dir: 1 | -1) => {
    for (let i = from + dir; i >= 0 && i < options.length; i += dir) if (enabled(i)) return i;
    return from;
  };
  const firstEnabled = () => step(-1, 1);
  const lastEnabled = () => step(options.length, -1);

  const measure = useCallback(() => {
    const rect = trigger.current?.getBoundingClientRect();
    if (!rect) return;
    const dialog = trigger.current?.closest('dialog') ?? null;
    setHost(dialog);
    // Inside a modal the menu must live in the dialog (the top layer hides anything else). A glass dialog's
    // backdrop-filter makes it the containing block of `fixed` children, so the menu is placed in the dialog's
    // own coordinates and kept within its box; elsewhere the viewport is the box.
    const box = dialog && boxesFixed(dialog) ? dialog.getBoundingClientRect() : null;
    const top = box?.top ?? 0;
    const left = box?.left ?? 0;
    const bottom = box?.bottom ?? window.innerHeight;
    const right = box?.right ?? window.innerWidth;
    const below = bottom - rect.bottom - GAP;
    const above = rect.top - top - GAP;
    const up = below < Math.min(MENU_MAX_HEIGHT, options.length * 40 + 8) && above > below;
    setPlace({
      minWidth: rect.width,
      maxHeight: Math.max(120, Math.min(MENU_MAX_HEIGHT, (up ? above : below) - 8)),
      ...(up ? { bottom: bottom - rect.top + GAP } : { top: rect.bottom - top + GAP }),
      ...(align === 'end' ? { right: right - rect.right } : { left: rect.left - left }),
    });
  }, [align, options.length]);

  const show = (at?: number) => {
    if (disabled) return;
    measure();
    setActive(at ?? (enabled(selectedIndex) ? selectedIndex : firstEnabled()));
    setOpen(true);
  };
  const hide = () => {
    setOpen(false);
    setActive(-1);
  };
  const choose = (i: number) => {
    if (!enabled(i)) return;
    if (options[i].value !== value) onChange(options[i].value);
    hide();
    trigger.current?.focus();
  };

  // Follow the trigger while open; close when the pointer goes down anywhere else.
  useLayoutEffect(() => {
    if (!open) return;
    const onPointer = (e: PointerEvent) => {
      const target = e.target as Node;
      if (!trigger.current?.contains(target) && !menu.current?.contains(target)) hide();
    };
    window.addEventListener('resize', measure);
    window.addEventListener('scroll', measure, true);
    document.addEventListener('pointerdown', onPointer);
    return () => {
      window.removeEventListener('resize', measure);
      window.removeEventListener('scroll', measure, true);
      document.removeEventListener('pointerdown', onPointer);
    };
  }, [open, measure]);

  // Keep the active option in view.
  useEffect(() => {
    if (open && active >= 0) {
      document.getElementById(optionId(active))?.scrollIntoView({ block: 'nearest' });
    }
    // optionId only depends on triggerId
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, active]);

  const typeahead = (key: string) => {
    const now = Date.now();
    typed.current = {
      text: (now - typed.current.at < 600 ? typed.current.text : '') + fold(key),
      at: now,
    };
    const start = open ? active : selectedIndex;
    const order = options.map((_, i) => (start + 1 + i) % options.length);
    // A repeated single letter cycles through matches; a longer prefix stays on the first match.
    const from =
      typed.current.text.length > 1
        ? order.map((i) => (i - 1 + options.length) % options.length)
        : order;
    const hit = from.find(
      (i) => enabled(i) && fold(options[i].label).startsWith(typed.current.text),
    );
    if (hit === undefined) return;
    if (open) setActive(hit);
    else if (options[hit].value !== value) onChange(options[hit].value);
  };

  const onKeyDown = (e: React.KeyboardEvent) => {
    if (disabled) return;
    const { key } = e;
    if (!open) {
      if (key === 'ArrowDown' || key === 'ArrowUp' || key === 'Enter' || key === ' ') {
        e.preventDefault();
        show(key === 'ArrowUp' && !enabled(selectedIndex) ? lastEnabled() : undefined);
      } else if (key.length === 1 && !e.metaKey && !e.ctrlKey && !e.altKey) {
        typeahead(key);
      }
      return;
    }
    switch (key) {
      case 'ArrowDown':
        e.preventDefault();
        setActive((i) => step(i, 1));
        break;
      case 'ArrowUp':
        e.preventDefault();
        setActive((i) => step(i, -1));
        break;
      case 'Home':
      case 'PageUp':
        e.preventDefault();
        setActive(firstEnabled());
        break;
      case 'End':
      case 'PageDown':
        e.preventDefault();
        setActive(lastEnabled());
        break;
      case 'Enter':
      case ' ':
        e.preventDefault();
        choose(active);
        break;
      case 'Escape':
        e.preventDefault();
        e.stopPropagation();
        hide();
        break;
      case 'Tab':
        hide();
        break;
      default:
        if (key.length === 1 && !e.metaKey && !e.ctrlKey && !e.altKey) typeahead(key);
    }
  };

  return (
    <>
      <button
        ref={trigger}
        id={triggerId}
        type="button"
        role="combobox"
        aria-label={ariaLabel}
        aria-invalid={ariaInvalid || undefined}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? listId : undefined}
        aria-activedescendant={open && active >= 0 ? optionId(active) : undefined}
        data-open={open}
        disabled={disabled}
        onClick={() => (open ? hide() : show())}
        onKeyDown={onKeyDown}
        className={`${TRIGGER.base} ${TRIGGER[variant]} ${TRIGGER[size]} ${
          disabled ? 'cursor-default bg-surface-sunken' : 'cursor-pointer'
        } ${className}`}
      >
        {leading && <span className="flex shrink-0 text-ink-muted">{leading}</span>}
        {prefix && <span className="shrink-0 text-ink-muted">{prefix}</span>}
        <span
          className={`min-w-0 flex-1 truncate ${
            selected
              ? selected.tone === 'danger'
                ? 'font-bold text-danger'
                : prefix
                  ? 'font-bold'
                  : ''
              : 'text-ink-placeholder'
          }`}
        >
          {selected?.label ?? placeholder ?? t`Chọn…`}
        </span>
        {!disabled && (
          <ChevronDown
            aria-hidden
            className={`h-4 w-4 shrink-0 text-ink-muted transition-transform duration-150 ${open ? 'rotate-180' : ''}`}
          />
        )}
      </button>
      {name && <input type="hidden" name={name} value={value} />}

      {open &&
        place &&
        createPortal(
          <ul
            ref={menu}
            id={listId}
            role="listbox"
            aria-labelledby={triggerId}
            tabIndex={-1}
            style={place}
            // Keep focus on the trigger so it keeps handling the keys.
            onMouseDown={(e) => e.preventDefault()}
            className="fixed z-50 m-0 flex max-w-[min(360px,calc(100vw-32px))] list-none flex-col gap-0.5 overflow-y-auto rounded-xl border border-line bg-surface p-1 shadow-[0_12px_32px_-8px_rgba(17,24,39,0.22)] dark:border-white/20 dark:bg-[rgba(28,28,30,.88)] dark:backdrop-blur-2xl dark:shadow-[0_20px_50px_rgba(0,0,0,.65)]"
          >
            {options.map((option, i) => {
              const isSelected = i === selectedIndex;
              return (
                <li
                  key={option.value}
                  id={optionId(i)}
                  role="option"
                  aria-selected={isSelected}
                  aria-disabled={option.disabled || undefined}
                  onMouseMove={() => enabled(i) && active !== i && setActive(i)}
                  onClick={() => choose(i)}
                  className={`flex items-center gap-2.5 rounded-lg px-2.5 py-2 text-sm leading-5 ${
                    option.disabled ? 'cursor-not-allowed opacity-50' : 'cursor-pointer'
                  } ${i === active ? 'bg-surface-sunken' : ''} ${
                    isSelected ? 'font-semibold text-brand-ink' : 'text-ink'
                  }`}
                >
                  {option.icon && (
                    <span className="flex shrink-0 text-ink-muted">{option.icon}</span>
                  )}
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span
                      className={`truncate ${option.tone === 'danger' && !isSelected ? 'text-danger' : ''}`}
                    >
                      {option.label}
                    </span>
                    {option.description && (
                      <span className="truncate text-xs font-normal leading-4 text-ink-muted">
                        {option.description}
                      </span>
                    )}
                  </span>
                  <Check
                    aria-hidden
                    className={`h-4 w-4 shrink-0 text-brand ${isSelected ? 'opacity-100' : 'opacity-0'}`}
                  />
                </li>
              );
            })}
          </ul>,
          host ?? document.body,
        )}
    </>
  );
}
