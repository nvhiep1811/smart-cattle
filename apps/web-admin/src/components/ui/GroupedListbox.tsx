import React, { useEffect, useRef } from 'react';

export interface ListGroup<T> {
  key: string;
  name: string;
  /** The group's dot; a group without a colour shows its name alone. */
  color?: string;
  items: T[];
}

/**
 * A pickable list in groups, as on the queue boards: an optional column header, a quiet header per group (dot, name,
 * count), and rows that are options (click, Enter or Space picks). Rows lay their cells out on `grid`, a Tailwind
 * grid-template for md and up; below md a row is its first cell and its last one.
 */
export function GroupedListbox<T>({
  groups,
  columns,
  grid,
  getKey,
  selectedKey,
  onPick,
  onPeek,
  renderRow,
  empty,
}: {
  groups: ListGroup<T>[];
  /** Column titles above the rows (md and up). */
  columns?: string[];
  grid: string;
  getKey: (item: T) => string;
  selectedKey?: string;
  onPick: (item: T) => void;
  /** A row about to be picked (pointer over it, or focus): what it opens can be read ahead. */
  onPeek?: (item: T) => void;
  /** The row's cells, in column order. */
  renderRow: (item: T, selected: boolean) => React.ReactNode;
  /** Shown when no group has a row. */
  empty: React.ReactNode;
}) {
  const shown = groups.filter((g) => g.items.length > 0);
  // A row picked from elsewhere (a notification's link) is brought into view; one already in view stays put.
  const picked = useRef<HTMLLIElement | null>(null);
  useEffect(() => {
    picked.current?.scrollIntoView({ block: 'nearest' });
  }, [selectedKey, shown.length]);
  return (
    <>
      {columns && (
        <div
          role="row"
          className={`hidden shrink-0 gap-3 border-b border-line px-4 py-3 text-xs font-bold uppercase tracking-[0.08em] text-ink-muted md:grid xl:gap-4 xl:px-5 ${grid}`}
        >
          {columns.map((c) => (
            <span key={c} role="columnheader" className="truncate">
              {c}
            </span>
          ))}
        </div>
      )}
      <div className="min-h-0 flex-1 overflow-y-auto">
        {shown.length === 0 ? (
          <div className="flex h-full items-center justify-center p-8">{empty}</div>
        ) : (
          shown.map((g) => (
            <section key={g.key}>
              <h2 className="m-0 flex items-center gap-2 border-b border-line bg-[color-mix(in_srgb,var(--color-surface-sunken)_60%,var(--color-surface))] px-5 py-2 text-[13px] font-bold text-ink">
                {g.color && (
                  <span
                    className="h-2.5 w-2.5 rounded-full"
                    style={{ background: g.color }}
                    aria-hidden
                  />
                )}
                {g.name}
                <span className="font-semibold text-ink-muted tabular-nums">{g.items.length}</span>
              </h2>
              <ul role="listbox" aria-label={g.name} className="m-0 list-none p-0">
                {g.items.map((item) => {
                  const key = getKey(item);
                  const on = key === selectedKey;
                  return (
                    <li
                      key={key}
                      ref={on ? picked : undefined}
                      role="option"
                      aria-selected={on}
                      tabIndex={0}
                      onClick={() => onPick(item)}
                      onMouseEnter={onPeek ? () => onPeek(item) : undefined}
                      onFocus={onPeek ? () => onPeek(item) : undefined}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter' || e.key === ' ') {
                          e.preventDefault();
                          onPick(item);
                        }
                      }}
                      className={`grid cursor-pointer grid-cols-[minmax(0,1fr)_auto] items-center gap-x-3 gap-y-1 border-b border-line px-4 py-3 outline-none transition-colors focus-visible:bg-surface-sunken xl:gap-x-4 xl:px-5 ${grid} ${
                        on
                          ? 'bg-[color-mix(in_srgb,var(--color-brand)_9%,var(--color-surface))]'
                          : 'hover:bg-surface-sunken'
                      }`}
                    >
                      {renderRow(item, on)}
                    </li>
                  );
                })}
              </ul>
            </section>
          ))
        )}
      </div>
    </>
  );
}
