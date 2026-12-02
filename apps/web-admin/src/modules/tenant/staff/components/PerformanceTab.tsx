import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import {
  ChevronLeft,
  ChevronRight,
  ClipboardCheck,
  Clock,
  SearchCheck,
  ShieldAlert,
  ShieldX,
  Sparkles,
  Ticket,
  TimerOff,
  Undo2,
} from 'lucide-react';
import type { PointLine } from '@/api/tenant/taskAcceptance';
import { useWorkerPointsMonths } from '@/hooks/queries/tenant/useTaskReviews';
import { card } from './StaffBits';

/** yyyy-MM of the month `back` months before `from`. */
const monthOf = (from: string, back: number) => {
  const [y, m] = from.split('-').map(Number);
  const d = new Date(y, m - 1 - back, 1);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
};

const thisMonth = () => {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
};

const signed = (n: number) => (n > 0 ? `+${n}` : String(n));

/** How each kind of ticket looks: its icon, and what it was for in a few words. */
const useKinds = () => {
  const { t } = useLingui();
  return {
    READINGS_OK: { icon: ClipboardCheck, label: t`Đo thông số đúng` },
    URGENT_CONFIRMED: { icon: ShieldAlert, label: t`Báo khẩn đúng` },
    RECHECK_CONFIRMED: { icon: SearchCheck, label: t`Kiểm tra lại xác nhận` },
    HELD_WRONG: { icon: ShieldX, label: t`Không gửi sai` },
    HELD_REVERSED: { icon: Undo2, label: t`Hoàn điểm` },
    LATE_URGENT: { icon: Clock, label: t`Trễ việc khẩn` },
    LATE_NORMAL: { icon: Clock, label: t`Trễ việc` },
    LATE_EXCUSED: { icon: TimerOff, label: t`Miễn tính trễ` },
    OTHER_WORK_OK: { icon: Sparkles, label: t`Việc khác được duyệt` },
  } as Record<string, { icon: React.ElementType; label: string }>;
};

/**
 * Hiệu suất (design: khẩn cấp và điểm nhân viên, sổ điểm): a worker's tickets, month by month. The month's total and
 * its plus and minus tickets, six months of totals to compare, then every ticket of the month as a card in the order
 * it was earned: what for, on which work and cow, when.
 */
export const PerformanceTab: React.FC<{ membershipId: string }> = ({ membershipId }) => {
  const { t } = useLingui();
  const kinds = useKinds();
  const now = thisMonth();
  const [month, setMonth] = useState(now);
  const six = Array.from({ length: 6 }, (_, i) => monthOf(month, 5 - i));
  const books = useWorkerPointsMonths(six);
  const of = (i: number) => books[i]?.data?.find((m) => m.membershipId === membershipId);
  const mine = of(5);
  const lines = mine?.lines ?? [];
  const plus = lines.filter((l) => l.points > 0);
  const minus = lines.filter((l) => l.points < 0);
  const totals = six.map((_, i) => of(i)?.total ?? 0);
  const peak = Math.max(1, ...totals.map(Math.abs));
  const [year, no] = month.split('-');
  const monthNo = Number(no);
  const loading = books[5]?.isLoading;

  // Tickets by day, newest first.
  const days = lines.reduce<{ day: string; lines: PointLine[] }[]>((out, l) => {
    const last = out[out.length - 1];
    if (last?.day === l.day) last.lines.push(l);
    else out.push({ day: l.day, lines: [l] });
    return out;
  }, []);

  const stepper =
    'inline-flex h-9 w-9 cursor-pointer items-center justify-center rounded-full text-ink-muted hover:bg-surface-sunken hover:text-ink disabled:cursor-default disabled:opacity-35 focus-visible:outline-2 focus-visible:outline-focus';
  return (
    <div className="flex flex-col gap-4">
      <section className={`${card} flex flex-col gap-5 p-5`} aria-label={t`Điểm tháng ${monthNo}`}>
        <div className="flex items-center gap-2">
          <button
            type="button"
            aria-label={t`Tháng trước`}
            onClick={() => setMonth(monthOf(month, 1))}
            className={stepper}
          >
            <ChevronLeft className="h-5 w-5" aria-hidden />
          </button>
          <h2 className="m-0 min-w-[150px] text-center text-lg font-semibold text-ink">
            {t`Tháng ${monthNo}/${year}`}
          </h2>
          <button
            type="button"
            aria-label={t`Tháng sau`}
            disabled={month >= now}
            onClick={() => setMonth(monthOf(month, -1))}
            className={stepper}
          >
            <ChevronRight className="h-5 w-5" aria-hidden />
          </button>
          <span className="flex-1" />
          {/* Six months of totals: a bar up for a plus month, down for a minus one, this month darkest. */}
          <div className="hidden items-end gap-2 sm:flex" aria-label={t`Sáu tháng gần đây`}>
            {six.map((m, i) => {
              const v = totals[i];
              const h = Math.max(3, Math.round((Math.abs(v) / peak) * 30));
              const mNo = Number(m.slice(5));
              return (
                <span
                  key={m}
                  title={`${t`Tháng ${mNo}`}: ${signed(v)}`}
                  className="flex flex-col items-center gap-1"
                >
                  <span className="flex h-[30px] items-end">
                    <span
                      className={`w-4 rounded-[3px] ${v < 0 ? 'bg-danger' : 'bg-[#00875a]'} ${i === 5 ? '' : 'opacity-35'}`}
                      style={{ height: h }}
                    />
                  </span>
                  <span className="text-[11px] text-ink-muted tabular-nums">{mNo}</span>
                </span>
              );
            })}
          </div>
        </div>

        <div className="grid grid-cols-3 gap-3">
          {[
            {
              label: t`Tổng điểm`,
              value: mine ? signed(mine.total) : '0',
              tone: (mine?.total ?? 0) < 0 ? 'text-danger' : 'text-ink',
            },
            { label: t`Ticket cộng`, value: String(plus.length), tone: 'text-[#00875a]' },
            {
              label: t`Ticket trừ`,
              value: String(minus.length),
              tone: minus.length ? 'text-danger' : 'text-ink',
            },
          ].map((k) => (
            <div
              key={k.label}
              className="flex flex-col gap-1 rounded-xl bg-surface-sunken px-4 py-3"
            >
              <span className={`text-[28px] font-bold leading-8 tabular-nums ${k.tone}`}>
                {k.value}
              </span>
              <span className="text-[13px] text-ink-muted">{k.label}</span>
            </div>
          ))}
        </div>
      </section>

      <section className={`${card} flex flex-col gap-4 p-5`} aria-label={t`Kho ticket`}>
        <div className="flex items-center gap-2.5">
          <Ticket className="h-[18px] w-[18px] text-ink-muted" aria-hidden />
          <h2 className="m-0 flex-1 text-base font-semibold text-ink">{t`Kho ticket`}</h2>
          <span className="text-[13px] text-ink-muted tabular-nums">{lines.length}</span>
        </div>
        {loading ? (
          <span className="text-sm text-ink-muted">{t`Đang tải…`}</span>
        ) : lines.length === 0 ? (
          <span className="text-sm text-ink-muted">{t`Tháng này chưa có ticket nào`}</span>
        ) : (
          days.map(({ day, lines: list }) => (
            <div key={day} className="flex flex-col gap-2">
              <span className="text-[13px] font-semibold text-ink-muted tabular-nums">
                {day.slice(8, 10)}/{day.slice(5, 7)}
              </span>
              <div className="grid grid-cols-[repeat(auto-fill,minmax(280px,1fr))] gap-3">
                {list.map((l) => {
                  const kind = kinds[l.kind] ?? { icon: Ticket, label: l.kind };
                  const KindIcon = kind.icon;
                  const good = l.points > 0;
                  const at = new Date(l.at).toLocaleTimeString('vi-VN', {
                    hour: '2-digit',
                    minute: '2-digit',
                  });
                  return (
                    <article
                      key={l.id}
                      className="flex overflow-hidden rounded-xl border border-line bg-surface"
                      aria-label={`${kind.label}, ${signed(l.points)}`}
                    >
                      {/* The stub: the points, in the colour of what they were for. */}
                      <span
                        className={`flex w-[72px] shrink-0 flex-col items-center justify-center gap-1 border-r border-dashed border-line ${good ? 'bg-[color-mix(in_srgb,#00875a_9%,var(--color-surface))] text-[#00875a]' : 'bg-[color-mix(in_srgb,var(--color-danger)_8%,var(--color-surface))] text-danger'}`}
                      >
                        <span className="text-[22px] font-bold leading-6 tabular-nums">
                          {signed(l.points)}
                        </span>
                        <KindIcon className="h-4 w-4" aria-hidden />
                      </span>
                      <span className="flex min-w-0 flex-1 flex-col gap-0.5 px-3.5 py-3">
                        <span className="truncate text-[15px] font-semibold text-ink">
                          {kind.label}
                        </span>
                        <span className="truncate text-[13px] text-ink-muted">
                          {l.cattleCode && !l.taskTitle.includes(l.cattleCode)
                            ? `${l.taskTitle} · ${l.cattleCode}`
                            : l.taskTitle}
                        </span>
                        <span className="truncate text-xs text-ink-placeholder">
                          {l.reason && l.reason !== kind.label ? `${at} · ${l.reason}` : at}
                        </span>
                      </span>
                    </article>
                  );
                })}
              </div>
            </div>
          ))
        )}
      </section>
    </div>
  );
};
