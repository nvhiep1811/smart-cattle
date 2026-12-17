import type { PhaseItem } from '@smartcattle/task-core';
import { useLingui, Trans } from '@lingui/react/macro';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Check, ChevronLeft, ChevronRight, Plus, Users } from 'lucide-react';
import type { PlanDayItem, TaskCatalog } from '@/api/tenant/taskAcceptance';
import type { WorkTask } from '@/api/tenant/workTasks';
import { DAY_END, clock, statusOf, windowOf, type Person } from '../dayModel';
import { TYPE_ICON, minutesOf, typeLook } from '../taskLabels';
import { PersonPicker } from './PersonPicker';
import { PersonMark } from './TeamFreePanel';

const HOUR = 64;
const MIN_H = 66;
const COL_MIN = 220;
const COL = `minmax(${COL_MIN}px, 1fr)`;
const INTERACTIVE_SEL = 'button, a, input, textarea, select, details, summary, [role="menuitem"]';
const pad = (n: number) => String(n).padStart(2, '0');
/** "3g", "0g55", "1g30" as on the design's column heads. */
const gio = (m: number) => `${Math.floor(m / 60)}g${m % 60 ? pad(m % 60) : ''}`;
const minuteOf = (at: string) => Number(at.slice(11, 13)) * 60 + Number(at.slice(14, 16));

interface Block {
  key: string;
  from: number;
  to: number;
  node: (h: number) => React.ReactNode;
}

/** Blocks in time order, each at its time but never over the one before it (short tasks stay readable). */
const flow = (blocks: Block[], top0: number) => {
  let bottom = -Infinity;
  return blocks
    .sort((a, b) => a.from - b.from)
    .map((b) => {
      const top = Math.max(((b.from - top0) / 60) * HOUR, bottom + 4);
      const h = Math.max(((b.to - b.from) / 60) * HOUR - 4, MIN_H);
      bottom = top + h;
      return { ...b, top, h };
    });
};

/**
 * "Theo người" (design TasksBoard): the day as columns on one time axis: work nobody holds yet (the lots' plan tasks,
 * each with its lot and "Giao"), then each person with what they are on, the hours they hold and their tasks in place
 * (done greyed, in progress with its bar, late in red), and their free time from now as dashed "Trống · + Giao việc".
 * One red line marks now across every column.
 */
export const PeopleBoard: React.FC<{
  items: PlanDayItem[];
  people: Person[];
  catalog: TaskCatalog | undefined;
  nowMin: number | null;
  owner: boolean;
  pending: Set<string>;
  errors: Record<string, string>;
  keyOf: (i: PlanDayItem) => string;
  colorOf: (t: WorkTask) => string;
  /** Handed-in (waiting) or returned tasks, by id. */
  reviews: Map<string, 'SUBMITTED' | 'RETURNED'>;
  onAssign: (item: PlanDayItem, membershipId: string) => void;
  onGive: (workerId: string, start: number) => void;
  /** The server's phases by task id (who is really working, what is due). */
  phases?: ReadonlyMap<string, PhaseItem>;
}> = ({
  phases,
  items,
  people,
  catalog,
  nowMin,
  owner,
  pending,
  errors,
  keyOf,
  colorOf,
  reviews,
  onAssign,
  onGive,
}) => {
  const { t } = useLingui();
  const open = items.filter((i) => !i.workTaskId);
  // People who hold most of the day first, the rest by name.
  const cols = [...people].sort(
    (a, b) =>
      b.spans.reduce((n, s) => n + s.to - s.from, 0) -
        a.spans.reduce((n, s) => n + s.to - s.from, 0) || a.name.localeCompare(b.name, 'vi'),
  );
  // The axis: 06:00–18:00, stretched to any work outside it.
  const starts = [
    ...open.map((i) => minutesOf(i.time)),
    ...people.flatMap((p) => p.spans.map((s) => s.from)),
  ];
  const ends = [
    ...open.map((i) => minutesOf(i.time) + i.durationMinutes),
    ...people.flatMap((p) => p.spans.map((s) => s.to)),
  ];
  const top0 = Math.floor(Math.min(6 * 60, ...starts) / 60) * 60;
  const end = Math.ceil(Math.max(DAY_END, ...ends) / 60) * 60;
  const hours = Array.from({ length: (end - top0) / 60 + 1 }, (_, i) => top0 + i * 60);
  const height = ((end - top0) / 60) * HOUR + MIN_H;
  const y = (m: number) => ((m - top0) / 60) * HOUR;
  const win = windowOf(nowMin);
  const grid = { gridTemplateColumns: `60px ${COL} repeat(${cols.length}, ${COL})` };
  const boardMinWidth = 60 + (cols.length + 1) * COL_MIN;

  // Horizontal scroll affordance: track overflow for ‹ › arrows and allow click-drag panning with a mouse.
  const scrollerRef = useRef<HTMLDivElement>(null);
  const dragRef = useRef<{ x: number; left: number; active: boolean } | null>(null);
  const [scrollX, setScrollX] = useState({ left: false, right: false });
  const [dragging, setDragging] = useState(false);

  const syncScrollX = useCallback(() => {
    const el = scrollerRef.current;
    if (!el) return;
    const left = el.scrollLeft > 4;
    const right = el.scrollLeft + el.clientWidth < el.scrollWidth - 4;
    setScrollX((prev) => (prev.left === left && prev.right === right ? prev : { left, right }));
  }, []);

  useEffect(() => {
    syncScrollX();
    const el = scrollerRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(syncScrollX);
    ro.observe(el);
    return () => ro.disconnect();
  }, [syncScrollX, cols.length]);

  const scrollByCols = (dir: -1 | 1) => {
    scrollerRef.current?.scrollBy({ left: dir * COL_MIN * 2, behavior: 'smooth' });
  };

  const onMouseDown = (e: React.MouseEvent<HTMLDivElement>) => {
    if (e.button !== 0) return;
    const el = scrollerRef.current;
    if (!el || el.scrollWidth <= el.clientWidth + 4) return;
    if ((e.target as HTMLElement | null)?.closest(INTERACTIVE_SEL)) return;
    dragRef.current = { x: e.clientX, left: el.scrollLeft, active: false };
    const onMove = (ev: MouseEvent) => {
      const state = dragRef.current;
      if (!state || !scrollerRef.current) return;
      const dx = ev.clientX - state.x;
      if (!state.active && Math.abs(dx) > 4) {
        state.active = true;
        setDragging(true);
      }
      if (state.active) {
        ev.preventDefault();
        scrollerRef.current.scrollLeft = state.left - dx;
      }
    };
    const onUp = () => {
      dragRef.current = null;
      setDragging(false);
      window.removeEventListener('mousemove', onMove);
      window.removeEventListener('mouseup', onUp);
    };
    window.addEventListener('mousemove', onMove);
    window.addEventListener('mouseup', onUp);
  };

  const canScrollX = scrollX.left || scrollX.right;

  const openBlocks = flow(
    open.map((i) => {
      const from = minutesOf(i.time);
      const look = typeLook(catalog, i.taskType);
      const Icon = TYPE_ICON[i.taskType] ?? TYPE_ICON.other;
      return {
        key: keyOf(i),
        from,
        to: from + i.durationMinutes,
        node: (h: number) => (
          <div
            style={{
              height: h,
              background: `color-mix(in srgb, ${look.color} 9%, var(--color-surface))`,
              boxShadow: `0 0 0 1px color-mix(in srgb, ${look.color} 28%, transparent)`,
            }}
            className="flex flex-col justify-between gap-1 overflow-hidden rounded-[10px] px-2.5 py-2"
          >
            <span className="flex min-w-0 items-center gap-1.5">
              <Icon className="h-4 w-4 shrink-0" style={{ color: look.color }} aria-hidden />
              <strong className="truncate text-[13.5px] text-ink">{i.title}</strong>
            </span>
            <span className="flex items-center justify-between gap-2">
              <span className="truncate text-[12px] text-ink-muted tabular-nums">
                {clock(from)}–{clock(from + i.durationMinutes)} · {i.lotName}
              </span>
              {owner && (
                <PersonPicker
                  people={people}
                  suggestedId={i.suggestedMembershipId}
                  from={from}
                  to={from + i.durationMinutes}
                  nowMin={nowMin}
                  primary={false}
                  busy={pending.has(keyOf(i))}
                  label={t`Giao ${{ title: i.title }} lúc ${{ startTime: clock(from) }}`}
                  compact
                  onPick={(m) => onAssign(i, m)}
                />
              )}
            </span>
            {errors[keyOf(i)] && (
              <span className="truncate text-[11.5px] font-semibold text-[#d70015] dark:text-[#ff6961]">
                {errors[keyOf(i)]}
              </span>
            )}
          </div>
        ),
      };
    }),
    top0,
  );

  return (
    <div className="relative flex min-h-0 flex-1 flex-col overflow-hidden rounded-b-2xl">
      {scrollX.left && (
        <button
          type="button"
          aria-label={t`Trước`}
          onClick={() => scrollByCols(-1)}
          className="absolute left-[68px] top-4 z-30 flex h-8 w-8 cursor-pointer items-center justify-center rounded-full border border-line bg-surface/95 text-ink shadow-md backdrop-blur-sm transition-colors hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus"
        >
          <ChevronLeft className="h-4 w-4" aria-hidden />
        </button>
      )}
      {scrollX.right && (
        <button
          type="button"
          aria-label={t`Sau`}
          onClick={() => scrollByCols(1)}
          className="absolute right-3 top-4 z-30 flex h-8 w-8 cursor-pointer items-center justify-center rounded-full border border-line bg-surface/95 text-ink shadow-md backdrop-blur-sm transition-colors hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus"
        >
          <ChevronRight className="h-4 w-4" aria-hidden />
        </button>
      )}
      <div
        ref={scrollerRef}
        onScroll={syncScrollX}
        onMouseDown={onMouseDown}
        className={`min-h-0 flex-1 overflow-auto ${
          canScrollX ? (dragging ? 'cursor-grabbing select-none' : 'cursor-grab') : ''
        }`}
      >
        <div style={{ width: '100%', minWidth: boardMinWidth }}>
          {/* Column heads stay on top while the day scrolls; time gutter stays pinned on the left. */}
          <div className="sticky top-0 z-20 grid border-b border-line bg-surface" style={grid}>
            <span
              className={`sticky left-0 z-30 bg-surface ${
                scrollX.left ? 'shadow-[inset_-1px_0_0_var(--color-line)]' : ''
              }`}
            />
            <div className="flex flex-col gap-1.5 border-l border-line bg-[color-mix(in_srgb,#ff9500_6%,var(--color-surface))] px-3 py-2.5">
              <span className="flex items-center gap-2.5">
                <span className="inline-flex h-9 w-9 items-center justify-center rounded-full bg-surface-sunken text-ink-muted">
                  <Users className="h-[18px] w-[18px]" aria-hidden />
                </span>
                <span className="flex min-w-0 flex-col">
                  <strong className="text-[15px] text-ink">
                    <Trans>Chưa có người</Trans>
                  </strong>
                  <span
                    className={`text-[12.5px] ${open.length ? 'font-semibold text-[#c93400] dark:text-[#ffb340]' : 'text-ink-muted'}`}
                  >
                    {open.length ? t`${{ openCount: open.length }} việc cần người` : t`Đã giao hết`}
                  </span>
                </span>
              </span>
              <span className="block h-1 rounded-full bg-surface-sunken" />
            </div>
            {cols.map((p) => {
              const status = statusOf(p, nowMin, phases);
              const held = p.spans.reduce((n, s) => n + (s.to - s.from), 0);
              const done = p.spans
                .filter((s) => s.task.status === 'COMPLETED')
                .reduce((n, s) => n + (s.to - s.from), 0);
              return (
                <div key={p.id} className="flex flex-col gap-1.5 border-l border-line px-3 py-2.5">
                  <span className="flex items-center gap-2.5">
                    <PersonMark person={p} size={36} busy={status.busy} />
                    <span className="flex min-w-0 flex-1 flex-col">
                      <strong className="truncate text-[15px] text-ink">{p.short}</strong>
                      <span
                        className={`truncate text-[12.5px] ${status.busy ? 'font-semibold text-brand-ink' : status.waiting ? 'font-semibold text-[#b45309] dark:text-[#fbbf24]' : 'text-ink-muted'}`}
                      >
                        {status.text}
                      </span>
                    </span>
                    <strong
                      className="shrink-0 text-[14px] text-ink-muted tabular-nums"
                      title={t`Giờ đã nhận trong ngày`}
                    >
                      {gio(held)}
                    </strong>
                  </span>
                  <span className="block h-1 overflow-hidden rounded-full bg-surface-sunken">
                    <span
                      className="block h-full rounded-full bg-brand"
                      style={{ width: `${held ? (done / held) * 100 : 0}%` }}
                    />
                  </span>
                </div>
              );
            })}
          </div>

          <div className="relative grid" style={{ ...grid, height }}>
            {/* Hour labels stay pinned on the left when scrolling horizontally across columns. */}
            <div
              className={`sticky left-0 z-10 bg-surface ${
                scrollX.left ? 'shadow-[inset_-1px_0_0_var(--color-line)]' : ''
              }`}
            >
              {hours.map((h) => (
                <span
                  key={h}
                  className="absolute right-2 -translate-y-1/2 text-[12px] font-semibold text-ink-muted tabular-nums"
                  style={{ top: y(h) + 8 }}
                >
                  {clock(h)}
                </span>
              ))}
              {nowMin != null && nowMin >= top0 && nowMin <= end && (
                <span
                  className="pointer-events-none absolute left-1 z-20 -translate-y-1/2 rounded-full bg-[#d70015] px-1.5 text-[11px] font-bold leading-5 text-white tabular-nums"
                  style={{ top: y(nowMin) + 8 }}
                >
                  {clock(nowMin)}
                </span>
              )}
            </div>
            {[null, ...cols].map((p) => (
              <div
                key={p?.id ?? 'open'}
                className={`relative border-l border-line ${p ? '' : 'bg-[color-mix(in_srgb,#ff9500_4%,var(--color-surface))]'}`}
                style={{
                  backgroundImage: `repeating-linear-gradient(to bottom, var(--color-line) 0 1px, transparent 1px ${HOUR}px)`,
                  backgroundPositionY: 8,
                }}
              >
                {!p &&
                  openBlocks.map((b) => (
                    <div
                      key={b.key}
                      className="absolute inset-x-1.5 z-[1]"
                      style={{ top: b.top + 8 }}
                    >
                      {b.node(b.h)}
                    </div>
                  ))}
                {p && (
                  <PersonColumn
                    person={p}
                    top0={top0}
                    nowMin={nowMin}
                    free={win}
                    owner={owner}
                    colorOf={colorOf}
                    reviews={reviews}
                    onGive={onGive}
                  />
                )}
              </div>
            ))}
            {nowMin != null && nowMin >= top0 && nowMin <= end && (
              <div
                className="pointer-events-none absolute inset-x-0 z-[5]"
                style={{ top: y(nowMin) + 8 }}
              >
                <span className="absolute left-[60px] right-0 h-0.5 -translate-y-1/2 bg-[#d70015]" />
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
};

/** One person's day: tasks in place, and free time from now as dashed blocks to hand out. */
const PersonColumn: React.FC<{
  person: Person;
  top0: number;
  nowMin: number | null;
  free: { from: number; to: number };
  owner: boolean;
  colorOf: (t: WorkTask) => string;
  reviews: Map<string, 'SUBMITTED' | 'RETURNED'>;
  onGive: (workerId: string, start: number) => void;
}> = ({ person, top0, nowMin, free, owner, colorOf, reviews, onGive }) => {
  // Free stretches of at least 30 minutes inside the rest of the working day.
  const gaps: { from: number; to: number }[] = [];
  let at = free.from;
  for (const s of person.spans) {
    if (s.to <= at) continue;
    if (s.from - at >= 30) gaps.push({ from: at, to: Math.min(s.from, free.to) });
    at = Math.max(at, s.to);
  }
  if (free.to - at >= 30) gaps.push({ from: at, to: free.to });
  const y = (m: number) => ((m - top0) / 60) * HOUR;

  const tasks = flow(
    person.spans.map((s) => ({
      key: s.task.id,
      from: s.from,
      to: s.to,
      node: (h: number) => (
        <TaskBlock
          task={s.task}
          from={s.from}
          to={s.to}
          h={h}
          nowMin={nowMin}
          color={colorOf(s.task)}
          review={reviews.get(s.task.id)}
        />
      ),
    })),
    top0,
  );

  return (
    <>
      {gaps.map((g) => (
        <div
          key={g.from}
          className="absolute inset-x-1.5 flex items-start justify-between gap-2 rounded-[10px] border-[1.5px] border-dashed border-[color-mix(in_srgb,var(--color-brand)_45%,transparent)] bg-[color-mix(in_srgb,var(--color-brand)_4%,transparent)] px-2.5 py-1.5"
          style={(() => {
            // Below any task block reaching past the gap's start (blocks keep a minimum height).
            const above = tasks
              .filter((t) => t.from < g.from)
              .reduce((n, t) => Math.max(n, t.top + t.h + 8), 0);
            const top = Math.max(y(g.from) + 10, above + 4);
            return { top, height: Math.max(y(g.to) + 4 - top, 30) };
          })()}
        >
          <span className="text-[13px] font-semibold text-brand-ink tabular-nums">
            <Trans>Trống</Trans> {gio(g.to - g.from)}
          </span>
          {owner && (
            <button
              type="button"
              onClick={() => onGive(person.id, g.from)}
              className="inline-flex shrink-0 cursor-pointer items-center gap-1 border-0 bg-transparent p-0 text-[13px] font-bold text-brand-ink hover:underline"
            >
              <Plus className="h-3.5 w-3.5" strokeWidth={2.6} aria-hidden />

              <Trans>Giao việc</Trans>
            </button>
          )}
        </div>
      ))}
      {tasks.map((b) => (
        <div key={b.key} className="absolute inset-x-1.5 z-[1]" style={{ top: b.top + 8 }}>
          {b.node(b.h)}
        </div>
      ))}
    </>
  );
};

/** A task in a person's column: its type colour, name, time and state. */
const TaskBlock: React.FC<{
  task: WorkTask;
  from: number;
  to: number;
  h: number;
  nowMin: number | null;
  color: string;
  review?: 'SUBMITTED' | 'RETURNED';
}> = ({ task, from, to, h, nowMin, color, review }) => {
  const { t } = useLingui();
  const done = task.status === 'COMPLETED';
  const waiting = review === 'SUBMITTED';
  const doing = task.status === 'IN_PROGRESS' && !review;
  const late = !done && !waiting && nowMin != null && to < nowMin;
  const due = task.dueAt ? minuteOf(task.dueAt) : null;
  return (
    <div
      style={{
        height: h,
        background: `color-mix(in srgb, ${color} ${done ? 5 : 10}%, var(--color-surface))`,
        boxShadow: `0 0 0 1px color-mix(in srgb, ${color} ${done ? 16 : 30}%, transparent)`,
      }}
      className={`relative flex flex-col justify-between overflow-hidden rounded-[10px] px-2.5 py-2 ${done ? 'opacity-70' : ''}`}
      title={`${task.title ?? ''} · ${clock(from)}–${clock(to)}${due != null ? t` · hạn ${{ deadline: clock(due) }}` : ''}`}
    >
      <span className="flex min-w-0 items-center gap-1.5">
        <span
          aria-hidden
          className="h-2.5 w-2.5 shrink-0 rounded-[3px]"
          style={{ background: color }}
        />
        <strong className={`truncate text-[13.5px] ${done ? 'text-ink-muted' : 'text-ink'}`}>
          {task.title ?? t`Việc`}
        </strong>
      </span>
      <span className="flex items-center justify-between gap-2 text-[12px] tabular-nums">
        <span className="text-ink-muted">
          {clock(from)}–{clock(to)}
        </span>
        {done ? (
          <span className="inline-flex items-center gap-0.5 font-bold text-brand-ink">
            <Check className="h-3.5 w-3.5" strokeWidth={2.6} aria-hidden />
            Xong
          </span>
        ) : waiting ? (
          <span className="font-bold text-[#6d28d9] dark:text-[#c4b5fd]">
            <Trans>Chờ duyệt</Trans>
          </span>
        ) : review === 'RETURNED' ? (
          <span className="font-bold text-[#c2410c] dark:text-[#fdba74]">
            <Trans>Làm lại</Trans>
          </span>
        ) : doing ? (
          <span className="font-bold text-[#0369a1] dark:text-[#7dd3fc]">
            <Trans>Đang làm</Trans> {task.progressPercent}%
          </span>
        ) : late ? (
          <span className="font-bold text-[#d70015] dark:text-[#ff6961]">
            <Trans>Trễ</Trans>
          </span>
        ) : null}
      </span>
      {doing && (
        <span className="absolute inset-x-0 bottom-0 h-1 bg-[color-mix(in_srgb,var(--color-brand)_15%,transparent)]">
          <span className="block h-full bg-brand" style={{ width: `${task.progressPercent}%` }} />
        </span>
      )}
    </div>
  );
};
