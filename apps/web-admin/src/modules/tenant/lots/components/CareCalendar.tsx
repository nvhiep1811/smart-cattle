import { t } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
import React, { useEffect, useRef } from 'react';
import type { CarePhase, CareTask } from '@/api/tenant/careTemplates';
import { KIND, cellLines, cellName, milestonesOn, phaseColor, shortTime } from '../careCalendar';

export type PickMode = 'single' | 'range' | 'toggle';

interface CareCalendarProps {
  lengthDays: number;
  tasks: CareTask[];
  /** Each day takes a soft fill of its phase's colour. */
  phases?: CarePhase[];
  selected: ReadonlySet<number>;
  onPick: (day: number, mode: PickMode) => void;
  /** A lot's plan marks the day it is at; the days before it are dimmed. */
  today?: number;
  /** Inside a card: no own rounding or ring. */
  flush?: boolean;
  /**
   * A lot's plan: day 1's date. Cells then show their dates under weekday heads, with the plan's day on the right.
   */
  startDate?: string;
  /** Not applied yet: the tasks show faded. */
  preview?: boolean;
  /** A lot's plan the owner changes: a drag across days, let go, gives its days (never before firstOpenDay). */
  onPickRange?: (from: number, to: number) => void;
  firstOpenDay?: number;
}

const weekdays = () => [t`Thứ 2`, t`Thứ 3`, t`Thứ 4`, t`Thứ 5`, t`Thứ 6`, t`Thứ 7`, t`Chủ nhật`];
const DAY_MS = 86_400_000;

const MAX_ROWS = 4;

/**
 * The method's days as a week grid (design: Mẫu chăm sóc): each cell is tinted by its phase and shows its
 * milestones as solid bars and its daily routine as one line per task name. Click picks a day; dragging across
 * cells or Shift picks a range; ⌘ / Ctrl adds or removes one. On a lot (startDate) the grid follows the real week.
 */
export const CareCalendar: React.FC<CareCalendarProps> = ({
  lengthDays,
  tasks,
  phases = [],
  selected,
  onPick,
  today,
  flush,
  startDate,
  preview,
  onPickRange,
  firstOpenDay,
}) => {
  const { t } = useLingui();
  const days = Array.from({ length: lengthDays }, (_, i) => i + 1);
  const start = startDate ? Date.parse(`${startDate}T00:00:00Z`) : null;
  const dateOf = (day: number) => new Date((start ?? 0) + (day - 1) * DAY_MS);
  // Monday-first: blank cells before day 1's weekday.
  const lead = start == null ? 0 : (dateOf(1).getUTCDay() + 6) % 7;
  const tint = new Map<number, string>();
  phases.forEach((p, i) => {
    for (let d = p.fromDay; d <= p.toDay; d++) tint.set(d, phaseColor(p, i));
  });

  // While the pointer is held, every cell it passes over extends the range from the pressed one; let go, the days
  // dragged over go to onPickRange.
  const drag = useRef<number | null>(null);
  const anchor = useRef<number | null>(null);
  const picked = useRef({ onPickRange, firstOpenDay });
  useEffect(() => {
    picked.current = { onPickRange, firstOpenDay };
  }, [onPickRange, firstOpenDay]);
  useEffect(() => {
    const end = () => {
      const a = anchor.current;
      const b = drag.current;
      anchor.current = null;
      drag.current = null;
      const { onPickRange: give, firstOpenDay: open } = picked.current;
      if (!give || a == null || b == null || a === b) return;
      const from = Math.max(Math.min(a, b), open ?? 1);
      const to = Math.max(a, b);
      if (from <= to) give(from, to);
    };
    window.addEventListener('pointerup', end);
    window.addEventListener('pointercancel', end);
    return () => {
      window.removeEventListener('pointerup', end);
      window.removeEventListener('pointercancel', end);
    };
  }, []);
  const over = (e: React.PointerEvent) => {
    if (drag.current == null) return;
    const cell = document
      .elementFromPoint(e.clientX, e.clientY)
      ?.closest<HTMLElement>('[data-day]');
    const day = Number(cell?.dataset.day);
    if (day && day !== drag.current) {
      drag.current = day;
      onPick(day, 'range');
    }
  };
  const mode = (e: React.MouseEvent): PickMode =>
    e.shiftKey ? 'range' : e.metaKey || e.ctrlKey ? 'toggle' : 'single';

  return (
    <div
      role="grid"
      aria-label={t`Ngày 1 – ${lengthDays}`}
      aria-multiselectable
      onPointerMove={over}
      className={`grid select-none grid-cols-7 bg-surface ${flush ? '' : 'overflow-hidden rounded-xl shadow-[0_0_0_1px_var(--color-line)]'}`}
    >
      {start != null &&
        weekdays().map((w) => (
          <span
            key={w}
            role="columnheader"
            className="px-2 pb-1.5 pt-2.5 text-[12.5px] font-semibold text-ink-muted shadow-[inset_0_-1px_0_var(--color-line)]"
          >
            {w}
          </span>
        ))}
      {Array.from({ length: lead }, (_, i) => (
        <span
          key={`lead-${i}`}
          aria-hidden
          className="min-h-[132px] bg-surface-sunken/60 shadow-[inset_-1px_-1px_0_var(--color-line)]"
        />
      ))}
      {days.map((day) => {
        const marks = milestonesOn(tasks, day);
        const lines = cellLines(tasks, day);
        const room = Math.max(0, MAX_ROWS - marks.length);
        const hidden = Math.max(0, lines.length - room);
        const on = selected.has(day);
        const past = today != null && day < today;
        const color = tint.get(day);
        return (
          <button
            key={day}
            type="button"
            role="gridcell"
            data-day={day}
            aria-selected={on}
            aria-label={t`Ngày ${day}, ${{ itemCount: marks.length + lines.length }} việc`}
            onPointerDown={(e) => {
              if (e.button !== 0) return;
              drag.current = day;
              anchor.current = day;
              onPick(day, mode(e));
            }}
            // Pointer presses pick on the way down; Enter and Space still pick here.
            onClick={(e) => {
              if (e.detail === 0) onPick(day, mode(e));
            }}
            style={color ? ({ '--tint': color } as React.CSSProperties) : undefined}
            className={`relative flex min-h-[132px] min-w-0 cursor-pointer flex-col gap-[3px] border-0 px-2 pb-2 pt-2 text-left shadow-[inset_-1px_-1px_0_var(--color-line)] focus-visible:z-[1] focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus ${
              color
                ? on
                  ? 'bg-[color-mix(in_srgb,var(--tint)_24%,var(--color-surface))]'
                  : 'bg-[color-mix(in_srgb,var(--tint)_12%,var(--color-surface))] hover:bg-[color-mix(in_srgb,var(--tint)_18%,var(--color-surface))]'
                : on
                  ? 'bg-[color-mix(in_srgb,var(--color-brand)_6%,var(--color-surface))]'
                  : 'bg-surface hover:bg-surface-sunken'
            } ${on ? 'z-[1] outline-2 -outline-offset-2 outline-brand' : ''} ${past ? 'opacity-55' : ''}`}
          >
            {start != null ? (
              <span className="mb-0.5 flex items-center justify-between gap-1 whitespace-nowrap">
                <strong
                  className={`inline-flex h-6 min-w-6 items-center justify-center rounded-md px-1 text-[14px] font-bold tabular-nums ${
                    day === today ? 'bg-brand text-on-brand' : 'text-ink'
                  }`}
                >
                  {dateOf(day).getUTCDate() === 1 || day === 1
                    ? `${dateOf(day).getUTCDate()}/${dateOf(day).getUTCMonth() + 1}`
                    : dateOf(day).getUTCDate()}
                </strong>
                <span className="shrink-0 text-[11px] text-ink-muted tabular-nums">
                  <Trans>Ngày {day}</Trans>
                </span>
              </span>
            ) : (
              <span className="mb-0.5 flex items-baseline justify-between gap-1 whitespace-nowrap">
                <strong
                  className={`text-[14px] font-bold ${day === today ? 'text-brand-ink' : 'text-ink'}`}
                >
                  <Trans>Ngày {day}</Trans>
                </strong>
                {day % 7 === 1 && (
                  <span className="shrink-0 text-[11px] text-ink-muted">
                    <Trans>Tuần</Trans> {Math.ceil(day / 7)}
                  </span>
                )}
              </span>
            )}
            {marks.map((m, i) => (
              <span
                key={`${m.title}-${i}`}
                title={`${m.title} · ${m.time.slice(0, 5)}`}
                style={{ background: KIND[m.kind].color }}
                className={`flex items-center justify-between gap-1 rounded-[5px] px-1.5 py-px text-[12px] font-bold leading-[18px] text-white ${preview ? 'opacity-55' : ''}`}
              >
                <span className="truncate">{cellName(m.title)}</span>
                <span className="shrink-0 font-semibold opacity-90">{shortTime(m.time)}</span>
              </span>
            ))}
            {lines.slice(0, room).map((l) => (
              <span
                key={l.title}
                className={`flex items-center gap-1 text-[12.5px] leading-[20px] text-ink ${preview ? 'opacity-55' : ''}`}
              >
                <span
                  aria-hidden
                  className="h-[7px] w-[7px] shrink-0 rounded-full"
                  style={{ background: KIND[l.kind].color }}
                />
                <span className="min-w-0 flex-1 truncate">{l.title}</span>
                <span className="shrink-0 text-[11.5px] text-ink-muted tabular-nums">
                  {l.times}
                </span>
              </span>
            ))}
            {hidden > 0 && (
              <span className="text-[12px] text-ink-muted">
                <Trans>+{hidden} việc</Trans>
              </span>
            )}
          </button>
        );
      })}
    </div>
  );
};
