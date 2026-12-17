import { useLingui, Trans } from '@lingui/react/macro';
import React, { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Sparkles } from 'lucide-react';
import { glassSheetClass } from '@/components/ui/classes';
import { clashOf, clock, freeOf, windowOf, type Person } from '../dayModel';
import { duration } from '../taskLabels';
import { PersonMark } from './TeamFreePanel';

/**
 * "Giao" on a plan row (design TasksPlan): one button, filled for the next task to hand out, opening a frosted list of
 * the team: the suggested person first, each with the time they still have free, and a clash marked when they are
 * already busy at that task's time. The list floats over the whole page (portalled to the body, kept on screen) and
 * closes on a press outside, Escape or a scroll.
 */
export const PersonPicker: React.FC<{
  people: Person[];
  suggestedId: string | null | undefined;
  from: number;
  to: number;
  nowMin: number | null;
  primary: boolean;
  busy: boolean;
  label: string;
  /** A smaller button, for a task block on the people board. */
  compact?: boolean;
  /** The button's word ("Giao lại" when the work goes to someone else). */
  cta?: string;
  /** Left out of the list (the person who has the work now). */
  exclude?: string | null;
  /** Opens the list at once (picked from a ⋯ menu); onDismiss when it closes without a pick. */
  autoOpen?: boolean;
  onDismiss?: () => void;
  onPick: (membershipId: string) => void;
}> = ({
  people,
  suggestedId,
  from,
  to,
  nowMin,
  primary,
  busy,
  label,
  compact,
  cta = 'Giao',
  exclude,
  autoOpen,
  onDismiss,
  onPick,
}) => {
  const { t } = useLingui();
  const button = useRef<HTMLButtonElement>(null);
  const sheet = useRef<HTMLDivElement>(null);
  const [at, setAt] = useState<React.CSSProperties | null>(null);

  useEffect(() => {
    if (!at) return;
    const close = (e: Event) => {
      if (
        e instanceof KeyboardEvent ? e.key !== 'Escape' : sheet.current?.contains(e.target as Node)
      )
        return;
      if (e.type === 'pointerdown' && button.current?.contains(e.target as Node)) return;
      setAt(null);
      onDismiss?.();
    };
    document.addEventListener('pointerdown', close);
    document.addEventListener('keydown', close);
    window.addEventListener('scroll', close, true);
    return () => {
      document.removeEventListener('pointerdown', close);
      document.removeEventListener('keydown', close);
      window.removeEventListener('scroll', close, true);
    };
  }, [at, onDismiss]);

  const open = () => {
    if (at) return setAt(null);
    // Under the button (or above it near the bottom), right edges lined up, always fully on screen.
    const r = button.current!.getBoundingClientRect();
    const room = { below: window.innerHeight - r.bottom - 16, above: r.top - 16 };
    const below = room.below >= 340 || room.below >= room.above;
    setAt({
      // Inside the main area, never over the side menu.
      left: Math.min(
        Math.max(
          (document.querySelector('main')?.getBoundingClientRect().left ?? 0) + 8,
          r.right - 300,
        ),
        window.innerWidth - 308,
      ),
      maxHeight: Math.max(200, below ? room.below : room.above),
      ...(below ? { top: r.bottom + 8 } : { bottom: window.innerHeight - r.top + 8 }),
    });
  };

  const opened = useRef(false);
  useEffect(() => {
    if (!autoOpen || opened.current) return;
    opened.current = true;
    open();
  });

  const win = windowOf(nowMin);
  const team = people.filter((p) => p.id !== exclude);
  const suggested = team.find((p) => p.id === suggestedId);
  const order = suggested ? [suggested, ...team.filter((p) => p !== suggested)] : team;

  return (
    <>
      <button
        ref={button}
        type="button"
        aria-haspopup="listbox"
        aria-expanded={!!at}
        aria-label={label}
        disabled={busy}
        onClick={open}
        className={`inline-flex shrink-0 cursor-pointer items-center justify-center border-0 font-bold disabled:cursor-wait disabled:opacity-60 ${compact ? 'h-7 min-w-[60px] rounded-lg px-3 text-[12.5px]' : 'h-9 min-w-[88px] rounded-[10px] px-4 text-[14px]'} ${
          primary
            ? 'bg-brand text-on-brand hover:bg-brand-hover'
            : 'bg-transparent text-brand-ink shadow-[inset_0_0_0_1.5px_color-mix(in_srgb,var(--color-brand)_55%,transparent)] hover:bg-[color-mix(in_srgb,var(--color-brand)_8%,var(--color-surface))]'
        }`}
      >
        {busy ? t`Đang giao…` : cta}
      </button>
      {at &&
        createPortal(
          <div
            ref={sheet}
            role="listbox"
            aria-label={t`Chọn người làm`}
            style={{ position: 'fixed', ...at }}
            className={`${glassSheetClass} z-[80] flex w-[300px] flex-col overflow-y-auto p-1.5 transition-[opacity,translate] duration-150 ease-out starting:-translate-y-1 starting:opacity-0`}
          >
            <span className="px-3 pb-1 pt-1.5 text-[12px] font-semibold text-ink-muted">
              Giao cho · {clock(from)}–{clock(to)}
            </span>
            {order.length === 0 && (
              <span className="px-3 py-2 text-[13px] text-ink-muted">
                <Trans>Chưa có nhân viên nào.</Trans>
              </span>
            )}
            {order.map((p) => {
              const clash = clashOf(p, from, to);
              return (
                <button
                  key={p.id}
                  type="button"
                  role="option"
                  aria-selected={false}
                  onClick={() => {
                    setAt(null);
                    onPick(p.id);
                  }}
                  className="flex min-h-[48px] w-full cursor-pointer items-center gap-3 rounded-[10px] border-0 bg-transparent px-3 py-1.5 text-left hover:bg-surface-sunken dark:hover:bg-white/12"
                >
                  <PersonMark person={p} size={30} />
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="truncate text-[14px] font-semibold">{p.name}</span>
                    <span className="truncate text-[12px] text-ink-muted">
                      {clash
                        ? t`Trùng giờ: ${{ conflictTitle: clash.task.title ?? t`việc khác` }} ${{ conflictStart: clock(clash.from) }}`
                        : p === suggested
                          ? t`Gợi ý · người phụ trách chuồng`
                          : p.tasks.length
                            ? t`${{ taskCount: p.tasks.length }} việc trong ngày`
                            : t`Chưa có việc`}
                    </span>
                  </span>
                  {p === suggested && !clash && (
                    <Sparkles className="h-4 w-4 shrink-0" aria-hidden />
                  )}
                  {win.from < win.to && (
                    <span className="shrink-0 text-[13px] font-semibold text-ink-muted tabular-nums">
                      {t`Rảnh ${{ freeTime: duration(freeOf(p, win)) }}`}
                    </span>
                  )}
                </button>
              );
            })}
          </div>,
          // Above every block and column of the page, not inside the task block it opened from.
          document.body,
        )}
    </>
  );
};
