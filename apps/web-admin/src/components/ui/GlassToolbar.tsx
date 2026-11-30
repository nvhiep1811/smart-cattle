import { useLingui } from '@lingui/react/macro';
import React, { useEffect, useRef } from 'react';
import { CircleX, Search } from 'lucide-react';
import { glassCardClass, glassControlClass } from './classes';

/** Round 40px glass icon button for the toolbar (filter, tools). */
export const glassRoundClass = `${glassControlClass} w-10 cursor-pointer justify-center px-0! text-ink hover:bg-white/80 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus dark:hover:bg-white/10`;

const MAC = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform);

/** Typing somewhere else must not trigger "/". */
const typing = (target: EventTarget | null) =>
  target instanceof HTMLElement &&
  (target.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName));

interface GlassToolbarProps {
  /** Names the toolbar, e.g. "Công cụ chuồng". */
  label: string;
  query: string;
  onQuery: (query: string) => void;
  /** Placeholder and accessible name of the search field. */
  searchLabel: string;
  /** Slid away while the list scrolls down (useHideOnScroll); ⌘F / Ctrl+F or "/" brings it back. */
  hidden: boolean;
  /** Sticking at the top of the scroller: it then gets the plain ground the list slips under. */
  stuck: boolean;
  onReveal: () => void;
  /** Right after the search field, e.g. a round FilterMenu. */
  filter?: React.ReactNode;
  /** Right edge, e.g. the round tools ActionMenu or a picking bar. */
  actions?: React.ReactNode;
  /** Under the bar and sliding with it, e.g. the outcome of a bulk command. */
  children?: React.ReactNode;
}

/**
 * iOS 26 floating glass toolbar over a list: a search capsule, a filter and actions. It sticks to the top of
 * the list's scroller and slides away while the list scrolls down; a slight scroll up, ⌘F / Ctrl+F or "/"
 * brings it back with the search focused.
 */
export const GlassToolbar: React.FC<GlassToolbarProps> = ({
  label,
  query,
  onQuery,
  searchLabel,
  hidden,
  stuck,
  onReveal,
  filter,
  actions,
  children,
}) => {
  const { t } = useLingui();
  const search = useRef<HTMLInputElement>(null);
  const root = useRef<HTMLDivElement>(null);

  // A bar sliding away drops the focus it held, so typing never goes to an unseen field.
  useEffect(() => {
    const active = document.activeElement;
    if (hidden && active instanceof HTMLElement && root.current?.contains(active)) active.blur();
  }, [hidden]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const find = (MAC ? e.metaKey : e.ctrlKey) && !e.altKey && e.key.toLowerCase() === 'f';
      if (!find && !(e.key === '/' && !typing(e.target))) return;
      e.preventDefault();
      onReveal();
      // After the bar is back, so the focus is not lost on a still-inert field.
      requestAnimationFrame(() => {
        search.current?.focus({ preventScroll: true });
        search.current?.select();
      });
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onReveal]);

  return (
    // Once stuck (the colour field has scrolled away with the numbers) it gets the plain ground, so the list
    // slips under a clean edge. No fixed background and no backdrop blur: both repaint on every scroll frame.
    // Hiding slides it up (transform only), so the scroller never resizes.
    <div
      ref={root}
      inert={hidden}
      className={`sticky top-0 z-40 px-4 pb-3 pt-3 transition-[translate,opacity] duration-300 ease-out will-change-transform motion-reduce:transition-none md:pl-[calc(1rem+var(--platform-pill-inset,0px))] ${
        stuck ? 'bg-ground' : ''
      } ${hidden ? 'pointer-events-none -translate-y-full opacity-0' : ''}`}
    >
      <div
        role="toolbar"
        aria-label={label}
        className={`${glassCardClass} flex flex-wrap items-center gap-2 bg-white/92! p-2 dark:bg-[#111714]/92!`}
      >
        {/* iOS search field: a filled capsule inside the bar. */}
        <label className="flex h-10 min-w-[200px] flex-1 items-center gap-2 rounded-full bg-[color-mix(in_srgb,var(--color-ink)_6%,transparent)] px-4 text-ink-muted ring-1 ring-transparent transition-shadow focus-within:ring-[color-mix(in_srgb,var(--color-brand)_45%,transparent)] sm:max-w-[420px]">
          <Search className="h-4 w-4 shrink-0" aria-hidden />
          <input
            ref={search}
            type="search"
            value={query}
            onChange={(e) => onQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Escape') e.currentTarget.blur();
            }}
            placeholder={searchLabel}
            aria-label={searchLabel}
            className="min-w-0 flex-1 border-0 bg-transparent text-sm text-ink outline-none placeholder:text-ink-placeholder [&::-webkit-search-cancel-button]:hidden"
          />
          {query ? (
            <button
              type="button"
              onClick={() => onQuery('')}
              aria-label={t`Xoá tìm kiếm`}
              className="-mr-1.5 inline-flex h-6 w-6 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 bg-transparent text-ink-placeholder hover:text-ink-muted"
            >
              <CircleX className="h-[17px] w-[17px]" aria-hidden />
            </button>
          ) : (
            <kbd className="hidden shrink-0 rounded-md bg-white/70 px-1.5 font-sans text-[11px] font-semibold leading-5 text-ink-muted ring-1 ring-black/5 xl:inline dark:bg-white/10 dark:ring-white/10">
              {MAC ? '⌘F' : 'Ctrl F'}
            </kbd>
          )}
        </label>
        {filter}
        {actions && (
          <span className="ml-auto flex max-w-full flex-wrap items-center justify-end gap-2">
            {actions}
          </span>
        )}
      </div>
      {children}
    </div>
  );
};
