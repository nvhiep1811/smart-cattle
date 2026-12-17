import { msg } from '@lingui/core/macro';
import { i18n } from '@lingui/core';
import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Check, ChevronsUpDown, Inbox, Plus, Search, TriangleAlert } from 'lucide-react';
import type { WorkTask } from '@/api/tenant/workTasks';
import { glassIconButtonClass, glassSheetClass } from '@/components/ui/classes';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import type { Person } from '../dayModel';
import { PersonMark } from './TeamFreePanel';

const summaryReset = 'list-none [&::-webkit-details-marker]:hidden';
const sheetAt =
  'absolute top-[calc(100%+10px)] z-50 flex flex-col transition-[opacity,translate,scale] duration-200 ease-out starting:-translate-y-1.5 starting:scale-[.98] starting:opacity-0';

export interface LotTab {
  id: string;
  name: string;
  code: string;
  tone: string;
  handed: number;
  total: number;
  /** Drawn in the tile instead of the code (the treated cows' tab). */
  icon?: React.ReactNode;
  /** A lot's day of its plan on the date in view (1 on its start date), of its length. */
  day?: number;
  lengthDays?: number;
}

/**
 * The lot being handed out, on the green band (design TasksPlan): its colour tile, name, how many of its tasks have
 * a person and a thin progress line; it drops a frosted list of every lot of the day with the same, searchable once
 * there are many.
 */
export const LotSwitcher: React.FC<{
  lots: LotTab[];
  current: LotTab;
  onPick: (id: string) => void;
}> = ({ lots, current, onPick }) => {
  const { t } = useLingui();
  const { ref, open, close, onToggle } = useDetailsDismiss();
  const [query, setQuery] = useState('');
  const needle = query.trim().toLocaleLowerCase('vi');
  const shown = lots.filter((l) => !needle || l.name.toLocaleLowerCase('vi').includes(needle));
  const dayOf = (l: LotTab) => {
    const day = l.day;
    const len = l.lengthDays;
    return t`Ngày ${day}/${len}`;
  };
  return (
    <details ref={ref} onToggle={onToggle} className="relative mr-auto min-w-0">
      <summary
        aria-label={t`Chọn nhóm việc: ${{ currentName: current.name }}`}
        className={`${summaryReset} flex h-11 max-w-[340px] min-w-0 cursor-pointer items-center gap-2.5 rounded-[12px] bg-white/14 pl-1.5 pr-2.5 ring-1 ring-inset ring-white/20 hover:bg-white/20`}
      >
        <span
          aria-hidden
          className="inline-flex h-8 min-w-8 shrink-0 items-center justify-center rounded-[9px] px-1 text-[11px] font-extrabold text-white shadow-[0_0_0_1.5px_rgba(255,255,255,.35)]"
          style={{ background: current.tone }}
        >
          {current.icon ?? current.code}
        </span>
        <strong className="min-w-0 truncate text-[15px] font-bold">{current.name}</strong>
        {current.day != null && (
          <span className="shrink-0 text-[14px] font-semibold text-white/85 tabular-nums">
            {dayOf(current)}
          </span>
        )}
        <ChevronsUpDown className="h-4 w-4 shrink-0 text-white/80" aria-hidden />
      </summary>
      {open && (
        <div
          role="listbox"
          aria-label={t`Chọn lô`}
          className={`${glassSheetClass} ${sheetAt} left-0 w-[min(320px,calc(100vw-48px))] p-1.5`}
        >
          {lots.length > 5 && (
            <label className="mx-1.5 mb-1 mt-1 flex h-9 items-center gap-2 rounded-[10px] bg-surface-sunken px-3 dark:bg-white/10">
              <Search className="h-4 w-4 shrink-0" aria-hidden />
              <input
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder={t`Tìm lô trong ${{ lotCount: lots.length }} lô`}
                aria-label={t`Tìm lô`}
                className="min-w-0 flex-1 border-0 bg-transparent text-[13.5px] outline-none placeholder:text-ink-placeholder dark:placeholder:text-white/55"
              />
            </label>
          )}
          {shown.map((l) => (
            <button
              key={l.id}
              type="button"
              role="option"
              aria-selected={l.id === current.id}
              onClick={() => {
                onPick(l.id);
                close();
              }}
              className="flex min-h-10 w-full cursor-pointer items-center gap-2.5 rounded-[10px] border-0 bg-transparent px-2.5 py-1 text-left hover:bg-surface-sunken dark:hover:bg-white/12"
            >
              <span
                aria-hidden
                className="inline-flex h-7 min-w-7 items-center justify-center rounded-lg px-1 text-[10.5px] font-extrabold text-white"
                style={{ background: l.tone }}
              >
                {l.icon ?? l.code}
              </span>
              <span className="flex min-w-0 flex-1 flex-col gap-1">
                <span className="flex min-w-0 items-baseline gap-1.5">
                  <span className="truncate text-[14px] font-semibold">{l.name}</span>
                  {l.day != null && (
                    <span className="shrink-0 text-[12px] text-ink-muted tabular-nums dark:text-white/75">
                      {dayOf(l)}
                    </span>
                  )}
                </span>
                <span className="block h-[3px] overflow-hidden rounded-full bg-line dark:bg-white/20">
                  <span
                    className="block h-full rounded-full bg-brand dark:bg-white/85"
                    style={{ width: `${(l.handed / Math.max(1, l.total)) * 100}%` }}
                  />
                </span>
              </span>
              <span className="shrink-0 text-[13px] font-bold tabular-nums">
                {l.handed}/{l.total}
              </span>
              <span className="w-4 shrink-0">
                {l.id === current.id && <Check className="h-4 w-4" aria-hidden />}
              </span>
            </button>
          ))}
          {shown.length === 0 && (
            <span className="px-3 py-2 text-[13px] text-ink-muted">
              <Trans>Không có lô nào khớp.</Trans>
            </span>
          )}
        </div>
      )}
    </details>
  );
};

const STATUS: Record<string, string> = {
  get PLANNED() {
    return t`Đã giao`;
  },
  get IN_PROGRESS() {
    return t`Đang làm`;
  },
  COMPLETED: 'Xong',
};

/**
 * "Việc khác hôm nay" (design TasksPlan): the day's work that is not from a lot's plan, as an inbox on the band
 * with its count; it drops a frosted list of those tasks (time, who, state) and "Thêm việc khác".
 */
export const OtherWorkInbox: React.FC<{
  tasks: WorkTask[];
  people: Person[];
  owner: boolean;
  /** Tasks whose assignee said they cannot be done (answered in "Cần xử lý"). */
  blocked?: ReadonlySet<string>;
  onAdd: () => void;
}> = ({ tasks, people, owner, blocked, onAdd }) => {
  const { t } = useLingui();
  const { ref, open, close, onToggle } = useDetailsDismiss();
  const label = t`Việc khác hôm nay: ${{ taskCount: tasks.length }}`;
  return (
    <details ref={ref} onToggle={onToggle} className="relative">
      <summary
        aria-label={label}
        title={t`Việc khác hôm nay`}
        className={`${summaryReset} ${glassIconButtonClass} relative h-11! w-11!`}
      >
        <Inbox className="h-[19px] w-[19px]" aria-hidden />
        {/* Only work of no lot is here (the rest is in its lot's day); none, no count. */}
        {tasks.length > 0 && (
          <span className="absolute -right-1 -top-1 inline-flex h-[18px] min-w-[18px] items-center justify-center rounded-full bg-white px-1 text-[11px] font-extrabold text-brand-ink tabular-nums">
            {tasks.length}
          </span>
        )}
      </summary>
      {open && (
        <div
          role="dialog"
          aria-label={label}
          className={`${glassSheetClass} ${sheetAt} right-0 w-[min(420px,calc(100vw-48px))]`}
        >
          <header className="flex items-center gap-2 px-4 pb-2 pt-3.5 text-[14.5px] font-bold">
            <Inbox className="h-[18px] w-[18px] shrink-0" aria-hidden />
            {tasks.length
              ? t`Việc khác hôm nay · ${{ taskCount: tasks.length }}`
              : t`Chưa có việc khác hôm nay`}
          </header>
          {tasks.length > 0 && (
            <ul className="m-0 flex max-h-[320px] list-none flex-col overflow-y-auto p-0">
              {tasks.map((t) => {
                const who = people.find((p) => p.id === t.assignedMembershipId);
                return (
                  <li
                    key={t.id}
                    className="flex items-center gap-3 border-t border-black/[.08] px-4 py-2.5 dark:border-white/[.08]"
                  >
                    <span className="w-11 shrink-0 text-[14px] font-semibold tabular-nums">
                      {(t.plannedStartsAt ?? t.scheduledAt).slice(11, 16)}
                    </span>
                    <span className="flex min-w-0 flex-1 flex-col">
                      <span className="truncate text-[14px] font-semibold">
                        {t.title ?? i18n._(msg`Việc`)}
                      </span>
                      <span className="flex min-w-0 items-center gap-1 truncate text-[12px] text-ink-muted">
                        {blocked?.has(t.id) && (
                          <TriangleAlert className="h-3 w-3 shrink-0" aria-hidden />
                        )}
                        {who ? who.name : i18n._(msg`Chưa rõ người`)} ·{' '}
                        {blocked?.has(t.id)
                          ? i18n._(msg`Báo kẹt, xem Cần xử lý`)
                          : (STATUS[t.status] ?? t.status)}
                      </span>
                    </span>
                    {who && <PersonMark person={who} />}
                  </li>
                );
              })}
            </ul>
          )}
          {owner && (
            <div className="border-t border-black/[.08] p-3 dark:border-white/[.08]">
              <button
                type="button"
                onClick={() => {
                  close();
                  onAdd();
                }}
                className="inline-flex h-10 w-full cursor-pointer items-center justify-center gap-1.5 rounded-[10px] border-0 bg-brand text-[14px] font-bold text-on-brand hover:bg-brand-hover"
              >
                <Plus className="h-4 w-4" strokeWidth={2.4} aria-hidden />

                <Trans>Thêm việc khác</Trans>
              </button>
            </div>
          )}
        </div>
      )}
    </details>
  );
};
