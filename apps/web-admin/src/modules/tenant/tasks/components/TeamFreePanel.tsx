import type { PhaseItem } from '@smartcattle/task-core';
import { useLingui, Trans } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { ArrowDownUp, Plus } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { WorkTask } from '@/api/tenant/workTasks';
import { brandHeaderClass, glassIconButtonClass, panelClass } from '@/components/ui/classes';
import { initials } from '@/modules/tenant/staff/staffLabels';
import {
  DAY_END,
  DAY_START,
  clock,
  freeOf,
  hm,
  linePct,
  statusOf,
  windowOf,
  type Person,
} from '../dayModel';

const TICKS = [6, 12, 18].map((h) => h * 60);

/** A person's round mark in their own tone, with a dot while they are on a task. */
export const PersonMark: React.FC<{ person: Person; size?: number; busy?: boolean }> = ({
  person,
  size = 28,
  busy,
}) => (
  <span className="relative inline-flex shrink-0">
    <span
      aria-hidden
      style={{
        width: size,
        height: size,
        color: person.tone,
        background: `color-mix(in srgb, ${person.tone} 14%, var(--color-surface))`,
        fontSize: size > 30 ? 12 : 10.5,
      }}
      className="inline-flex items-center justify-center rounded-full font-extrabold"
    >
      {initials(person.name)}
    </span>
    {busy && (
      <span className="absolute -bottom-0.5 -right-0.5 h-3 w-3 rounded-full bg-brand shadow-[0_0_0_2px_var(--color-surface)]" />
    )}
  </span>
);

/**
 * "Đội còn trống" (design TasksPlan): how much of the working day is still free, team-wide on the green head and per
 * person, what each is on now or until when they are free, their day as a line (past hatched, now marked), and "+"
 * to give someone a task of their own.
 */
export const TeamFreePanel: React.FC<{
  people: Person[];
  nowMin: number | null;
  colorOf: (t: WorkTask) => string;
  owner: boolean;
  onAdd: (person: Person) => void;
  /** The server's phases by task id (who is really working, what is due). */
  phases?: ReadonlyMap<string, PhaseItem>;
}> = ({ people, nowMin, colorOf, owner, onAdd, phases }) => {
  const { t } = useLingui();
  const [byFree, setByFree] = useState(true);
  const win = windowOf(nowMin);
  const rows = useMemo(() => {
    const list = people.map((p) => ({
      p,
      free: freeOf(p, win),
      status: statusOf(p, nowMin, phases),
    }));
    return byFree
      ? list.sort((a, b) => b.free - a.free || a.p.name.localeCompare(b.p.name, 'vi'))
      : list.sort((a, b) => a.p.name.localeCompare(b.p.name, 'vi'));
  }, [people, win, nowMin, byFree, phases]);
  const total = rows.reduce((n, r) => n + r.free, 0);

  return (
    <aside
      aria-label={t`Đội còn trống`}
      className={`${panelClass} flex min-h-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]`}
    >
      <header
        className={`flex min-h-20 shrink-0 items-center gap-3 py-3 pl-5 pr-4 ${brandHeaderClass}`}
      >
        <span className="flex min-w-0 flex-1 flex-col gap-0.5">
          <strong className="text-[17px] font-extrabold leading-6">
            <Trans>Đội còn trống</Trans>
          </strong>
          <span className="truncate text-[13px] text-white/80 tabular-nums">
            {win.from >= win.to
              ? t`Hết giờ làm hôm nay · ${{ peopleCount: people.length }} người`
              : t`${{ windowStart: clock(win.from) }}–${{ dayEnd: clock(DAY_END) }} · ${{ peopleCount: people.length }} người`}
          </span>
        </span>
        <strong className="text-[26px] font-bold leading-8 tracking-[-0.02em] tabular-nums">
          {hm(total)}
        </strong>
        <button
          type="button"
          onClick={() => setByFree((v) => !v)}
          aria-label={byFree ? t`Sắp xếp: rảnh nhiều trước` : t`Sắp xếp: theo tên`}
          title={byFree ? t`Đang xếp: rảnh nhiều trước` : t`Đang xếp: theo tên`}
          className={glassIconButtonClass}
        >
          <ArrowDownUp className="h-4 w-4" aria-hidden />
        </button>
      </header>

      <div className="min-h-0 flex-1 overflow-y-auto">
        {people.length === 0 && (
          <p className="m-0 p-5 text-sm text-ink-muted">
            <Trans>
              Chưa có nhân viên.{' '}
              <Link to="/app/staff" className="font-bold text-brand-ink">
                Thêm nhân viên
              </Link>
            </Trans>
          </p>
        )}
        <ul className="m-0 list-none p-0">
          {rows.map(({ p, free, status }) => (
            <li key={p.id} className="flex flex-col gap-2.5 border-b border-line px-5 py-3.5">
              <span className="flex items-center gap-3">
                <PersonMark person={p} size={38} busy={status.busy} />
                <span className="flex min-w-0 flex-1 flex-col">
                  <strong className="truncate text-[15px] text-ink">{p.short}</strong>
                  <span
                    className={`truncate text-[12.5px] ${status.busy ? 'font-semibold text-brand-ink' : status.waiting ? 'font-semibold text-[#b45309] dark:text-[#fbbf24]' : 'text-ink-muted'}`}
                  >
                    {status.text}
                  </span>
                </span>
                <strong
                  className={`text-[19px] font-bold tabular-nums ${free === 0 ? 'text-ink-muted' : 'text-ink'}`}
                  title={t`Thời gian còn trống trong ngày làm việc`}
                >
                  {hm(free)}
                </strong>
                {owner && (
                  <button
                    type="button"
                    onClick={() => onAdd(p)}
                    aria-label={t`Giao việc cho ${{ name: p.name }}`}
                    title={t`Giao việc cho ${{ person: p.short }}`}
                    className="inline-flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-[9px] border-0 bg-[color-mix(in_srgb,var(--color-brand)_10%,var(--color-surface))] text-brand-ink hover:bg-[color-mix(in_srgb,var(--color-brand)_18%,var(--color-surface))]"
                  >
                    <Plus className="h-4 w-4" strokeWidth={2.4} aria-hidden />
                  </button>
                )}
              </span>
              {/* The day 05:00–19:00: work as coloured blocks, the past hatched, now as a red mark. */}
              <span
                aria-hidden
                className="relative block h-2 rounded-full bg-[color-mix(in_srgb,var(--color-brand)_8%,var(--color-surface-sunken))]"
              >
                {nowMin != null && (
                  <span
                    className="absolute inset-y-0 left-0 rounded-l-full bg-[repeating-linear-gradient(135deg,color-mix(in_srgb,var(--color-ink)_14%,transparent)_0_2px,transparent_2px_5px)]"
                    style={{ width: linePct(Math.max(DAY_START - 60, nowMin)) }}
                  />
                )}
                {TICKS.map((m) => (
                  <span
                    key={m}
                    className="absolute -inset-y-0.5 w-px bg-line-strong"
                    style={{ left: linePct(m) }}
                  />
                ))}
                {p.spans.map((s) => (
                  <span
                    key={s.task.id}
                    title={`${clock(s.from)}–${clock(s.to)} · ${s.task.title ?? ''}`}
                    className={`absolute inset-y-0 rounded-full ${s.task.status === 'COMPLETED' ? 'opacity-45' : ''}`}
                    style={{
                      left: linePct(s.from),
                      width: `max(5px, calc(${linePct(s.to)} - ${linePct(s.from)}))`,
                      background: colorOf(s.task),
                    }}
                  />
                ))}
                {nowMin != null && (
                  <span
                    className="absolute -inset-y-1 w-0.5 rounded bg-[#d70015]"
                    style={{ left: linePct(nowMin) }}
                  />
                )}
              </span>
            </li>
          ))}
        </ul>
      </div>
    </aside>
  );
};
