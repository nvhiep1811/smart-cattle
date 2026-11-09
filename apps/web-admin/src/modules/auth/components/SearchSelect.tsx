import React, {
  useCallback,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from 'react';
import { createPortal } from 'react-dom';
import { Check, ChevronDown, Search } from 'lucide-react';
import { fold } from '../geo/countries';

export interface SearchOption {
  value: string;
  label: string;
  /** Muted text after the label (calling code, "Tỉnh"/"Thành phố"). */
  hint?: string;
  /** Extra words that match a search but are not shown (country code, English name). */
  keywords?: string;
  leading?: React.ReactNode;
}

export interface SearchSection {
  title?: string;
  options: SearchOption[];
}

interface SearchSelectProps {
  id?: string;
  value: string;
  onChange: (value: string) => void;
  sections: SearchSection[];
  placeholder: string;
  searchPlaceholder: string;
  emptyText: string;
  isDark: boolean;
  /** Classes of the trigger, so it matches the form's other fields. */
  triggerClass: string;
  /** What the trigger shows for the chosen option; defaults to its label. */
  renderValue?: (option: SearchOption) => React.ReactNode;
  required?: boolean;
  'aria-label'?: string;
  /** Menu width when wider than the trigger (the calling-code picker is narrow). */
  menuWidth?: number;
}

const MENU_MAX = 320;

/**
 * A select with a search box, as country and region pickers on large signup forms: type to narrow
 * ("dak" finds "Đắk Lắk"), arrows to move, Enter to pick, Esc to close. The menu is portalled so the
 * auth panel's scroll does not clip it.
 */
export const SearchSelect: React.FC<SearchSelectProps> = ({
  id,
  value,
  onChange,
  sections,
  placeholder,
  searchPlaceholder,
  emptyText,
  isDark,
  triggerClass,
  renderValue,
  required,
  'aria-label': ariaLabel,
  menuWidth,
}) => {
  const listId = useId();
  const triggerRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);
  const searchRef = useRef<HTMLInputElement>(null);
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  const [pos, setPos] = useState<{ left: number; top: number; width: number; up: boolean } | null>(
    null,
  );

  const selected = useMemo(() => {
    for (const s of sections) for (const o of s.options) if (o.value === value) return o;
    return null;
  }, [sections, value]);

  // While searching, sections collapse into one list without duplicates (suggested countries repeat in "all").
  const visible = useMemo<SearchSection[]>(() => {
    const q = fold(query.trim());
    if (!q) return sections;
    const seen = new Set<string>();
    const hits: SearchOption[] = [];
    for (const s of sections)
      for (const o of s.options) {
        if (seen.has(o.value)) continue;
        if (fold(`${o.label} ${o.hint ?? ''} ${o.keywords ?? ''}`).includes(q)) {
          seen.add(o.value);
          hits.push(o);
        }
      }
    return [{ options: hits }];
  }, [sections, query]);
  const flat = useMemo(() => visible.flatMap((s) => s.options), [visible]);
  // Index of each section's first option in `flat`, for keyboard focus across section headers.
  const starts = useMemo(
    () =>
      visible.reduce<number[]>(
        (acc, _section, i) => [...acc, i === 0 ? 0 : acc[i - 1] + visible[i - 1].options.length],
        [],
      ),
    [visible],
  );

  const place = useCallback(() => {
    const r = triggerRef.current?.getBoundingClientRect();
    if (!r) return;
    const width = Math.max(r.width, menuWidth ?? 0);
    const below = window.innerHeight - r.bottom;
    const up = below < MENU_MAX + 64 && r.top > below;
    const left = Math.min(r.left, window.innerWidth - width - 8);
    setPos({ left: Math.max(8, left), top: up ? r.top - 6 : r.bottom + 6, width, up });
  }, [menuWidth]);

  const openMenu = () => {
    setQuery('');
    const i = flat.findIndex((o) => o.value === value);
    setActive(Math.max(0, i));
    place();
    setOpen(true);
  };
  const close = (refocus = true) => {
    setOpen(false);
    if (refocus) triggerRef.current?.focus();
  };
  const pick = (o: SearchOption) => {
    onChange(o.value);
    close();
  };

  useLayoutEffect(() => {
    if (!open) return;
    searchRef.current?.focus();
  }, [open]);

  useEffect(() => {
    if (!open) return;
    const onDown = (e: MouseEvent) => {
      const t = e.target as Node;
      if (!menuRef.current?.contains(t) && !triggerRef.current?.contains(t)) close(false);
    };
    window.addEventListener('mousedown', onDown);
    window.addEventListener('resize', place);
    window.addEventListener('scroll', place, true);
    return () => {
      window.removeEventListener('mousedown', onDown);
      window.removeEventListener('resize', place);
      window.removeEventListener('scroll', place, true);
    };
  }, [open, place]);

  useEffect(() => {
    if (!open) return;
    menuRef.current
      ?.querySelector(`[data-index="${active}"]`)
      ?.scrollIntoView({ block: 'nearest' });
  }, [active, open]);

  const onKey = (e: React.KeyboardEvent) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      setActive((i) => Math.min(flat.length - 1, i + 1));
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      setActive((i) => Math.max(0, i - 1));
    } else if (e.key === 'Enter') {
      e.preventDefault();
      if (flat[active]) pick(flat[active]);
    } else if (e.key === 'Escape') {
      e.preventDefault();
      close();
    } else if (e.key === 'Tab') {
      close(false);
    }
  };

  const menuSurface = isDark
    ? 'bg-zinc-900 border-zinc-700 text-zinc-100 shadow-[0_24px_48px_-12px_rgba(0,0,0,0.7)]'
    : 'bg-white border-zinc-200 text-mkt-ink shadow-[0_24px_48px_-16px_rgba(17,24,39,0.28)]';

  return (
    <div className="relative">
      <button
        ref={triggerRef}
        id={id}
        type="button"
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-label={ariaLabel}
        onClick={() => (open ? close() : openMenu())}
        onKeyDown={(e) => {
          if (!open && (e.key === 'ArrowDown' || e.key === 'ArrowUp')) {
            e.preventDefault();
            openMenu();
          }
        }}
        className={`${triggerClass} flex items-center gap-2.5 text-left cursor-pointer`}
      >
        {selected?.leading}
        <span
          className={`flex-1 min-w-0 truncate ${selected ? '' : isDark ? 'text-zinc-500' : 'text-zinc-400'}`}
        >
          {selected ? (renderValue ? renderValue(selected) : selected.label) : placeholder}
        </span>
        <ChevronDown
          aria-hidden
          className={`h-4 w-4 shrink-0 text-zinc-400 transition-transform duration-150 ${open ? 'rotate-180' : ''}`}
        />
      </button>
      {required && (
        // Lets the browser's own "please fill" bubble guard the field like a native control.
        <input
          tabIndex={-1}
          aria-hidden
          required
          value={value}
          onChange={() => undefined}
          onFocus={() => triggerRef.current?.focus()}
          className="pointer-events-none absolute bottom-0 left-1/2 h-px w-px opacity-0"
        />
      )}
      {open &&
        pos &&
        createPortal(
          <div
            ref={menuRef}
            className={`fixed z-[1000] flex flex-col overflow-hidden rounded-2xl border ${menuSurface} animate-[ssIn_140ms_ease-out]`}
            style={{
              left: pos.left,
              width: pos.width,
              maxHeight: MENU_MAX,
              ...(pos.up ? { bottom: window.innerHeight - pos.top } : { top: pos.top }),
            }}
          >
            <style>
              {
                '@keyframes ssIn{from{opacity:0;transform:translateY(-4px)}to{opacity:1;transform:none}}@media (prefers-reduced-motion: reduce){[class*="ssIn"]{animation:none!important}}'
              }
            </style>
            <div
              className={`flex shrink-0 items-center gap-2 px-3.5 h-12 border-b ${isDark ? 'border-zinc-800' : 'border-zinc-100'}`}
            >
              <Search aria-hidden className="h-4 w-4 shrink-0 text-zinc-400" />
              <input
                ref={searchRef}
                role="combobox"
                aria-expanded
                aria-controls={listId}
                aria-activedescendant={flat[active] ? `${listId}-${active}` : undefined}
                aria-autocomplete="list"
                value={query}
                onChange={(e) => {
                  setQuery(e.target.value);
                  setActive(0);
                }}
                onKeyDown={onKey}
                placeholder={searchPlaceholder}
                className={`flex-1 min-w-0 bg-transparent text-sm font-medium outline-none ${isDark ? 'placeholder-zinc-500' : 'placeholder-zinc-400'}`}
              />
            </div>
            <div
              role="listbox"
              id={listId}
              className="flex-1 overflow-y-auto overscroll-contain py-1.5"
            >
              {flat.length === 0 && (
                <p className="m-0 px-4 py-6 text-center text-sm text-zinc-400">{emptyText}</p>
              )}
              {visible.map((section, si) => (
                <div key={section.title ?? si} role="presentation">
                  {section.title && section.options.length > 0 && (
                    <div className="px-4 pt-2.5 pb-1 text-[11px] font-bold uppercase tracking-wider text-zinc-400">
                      {section.title}
                    </div>
                  )}
                  {section.options.map((o, oi) => {
                    const i = starts[si] + oi;
                    const on = o.value === value;
                    const hot = i === active;
                    return (
                      <div
                        key={`${si}-${o.value}`}
                        id={`${listId}-${i}`}
                        data-index={i}
                        role="option"
                        aria-selected={on}
                        onMouseMove={() => setActive(i)}
                        onMouseDown={(e) => e.preventDefault()}
                        onClick={() => pick(o)}
                        className={`mx-1.5 flex items-center gap-3 rounded-xl px-2.5 h-10 cursor-pointer text-sm ${
                          hot ? (isDark ? 'bg-zinc-800' : 'bg-zinc-100') : ''
                        }`}
                      >
                        {o.leading}
                        <span
                          className={`flex-1 min-w-0 truncate ${on ? 'font-bold' : 'font-medium'}`}
                        >
                          {o.label}
                        </span>
                        {o.hint && (
                          <span className="shrink-0 text-xs tabular-nums text-zinc-400">
                            {o.hint}
                          </span>
                        )}
                        <Check
                          aria-hidden
                          className={`h-4 w-4 shrink-0 text-mkt-green ${on ? 'opacity-100' : 'opacity-0'}`}
                          strokeWidth={2.5}
                        />
                      </div>
                    );
                  })}
                </div>
              ))}
            </div>
          </div>,
          document.body,
        )}
    </div>
  );
};

/** Two-letter country code in a quiet chip, in place of a flag emoji. */
export const CodeChip: React.FC<{ code: string; isDark: boolean }> = ({ code, isDark }) => (
  <span
    aria-hidden
    className={`inline-flex h-5 min-w-[28px] shrink-0 items-center justify-center rounded-md px-1 text-[10px] font-bold tracking-wide ${
      isDark ? 'bg-zinc-800 text-zinc-300' : 'bg-zinc-100 text-zinc-600'
    }`}
  >
    {code}
  </span>
);
