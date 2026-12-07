import React from 'react';
import type { DirectoryEvent } from '@/api/admin/activity';
import { formatTime } from '@/utils/format';
import { EVENT_KIND, eventDay, eventSentence } from '../eventModel';

/**
 * Log events grouped under their day: time, kind (dot + word) and the sentence, one 52px row each with fixed columns.
 * `compact` drops the kind column for narrow panes. A row is a button when `onPick` is given.
 */
export const EventRows: React.FC<{
  events: DirectoryEvent[];
  selectedId?: string;
  compact?: boolean;
  onPick?: (event: DirectoryEvent) => void;
}> = ({ events, selectedId, compact = false, onPick }) => {
  const groups: { day: string; items: DirectoryEvent[] }[] = [];
  for (const e of events) {
    const day = eventDay(e.at);
    const last = groups[groups.length - 1];
    if (last?.day === day) last.items.push(e);
    else groups.push({ day, items: [e] });
  }
  return (
    <div className="flex flex-col">
      {groups.map((g) => (
        <section key={g.day + g.items[0].id} aria-label={g.day}>
          <h3 className="sticky top-0 z-[1] m-0 flex h-8 items-center border-b border-line bg-surface-sunken px-4 text-[12px] font-bold text-ink-muted first-letter:uppercase">
            {g.day}
          </h3>
          <ul className="m-0 list-none p-0">
            {g.items.map((e) => {
              const kind = EVENT_KIND[e.kind];
              const on = e.id === selectedId;
              const body = (
                <>
                  <span className="w-11 shrink-0 text-[12.5px] tabular-nums text-ink-muted">
                    {formatTime(e.at)}
                  </span>
                  {!compact && (
                    <span
                      className={`inline-flex w-[132px] shrink-0 items-center gap-1.5 whitespace-nowrap text-[12.5px] font-semibold ${kind.text}`}
                    >
                      <span aria-hidden className={`h-1.5 w-1.5 rounded-full ${kind.dot}`} />
                      {kind.label()}
                    </span>
                  )}
                  {compact && (
                    <span
                      aria-label={kind.label()}
                      className={`h-1.5 w-1.5 shrink-0 rounded-full ${kind.dot}`}
                    />
                  )}
                  <span className="min-w-0 flex-1 truncate text-[13.5px] text-ink">
                    {eventSentence(e)}
                  </span>
                  {!compact && e.reason && (
                    <span className="w-[220px] shrink-0 truncate text-[12.5px] text-ink-muted">
                      {e.reason}
                    </span>
                  )}
                </>
              );
              return (
                <li key={e.id} className="border-b border-line last:border-b-0">
                  {onPick ? (
                    <button
                      type="button"
                      onClick={() => onPick(e)}
                      aria-pressed={on}
                      className={`flex h-[52px] w-full cursor-pointer items-center gap-3 border-0 px-4 text-left hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus ${on ? 'bg-[color-mix(in_srgb,var(--color-brand)_8%,var(--color-surface))]' : 'bg-transparent'}`}
                    >
                      {body}
                    </button>
                  ) : (
                    <div className="flex min-h-[44px] items-center gap-3 px-4 py-2">{body}</div>
                  )}
                </li>
              );
            })}
          </ul>
        </section>
      ))}
    </div>
  );
};
