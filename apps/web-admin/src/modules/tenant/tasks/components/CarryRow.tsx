import { t } from '@lingui/core/macro';
import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Link } from 'react-router-dom';
import { TriangleAlert } from 'lucide-react';
import type { WorkTask } from '@/api/tenant/workTasks';
import { PERSON_COL, RIGHT_COLS, STATUS_COL, type Person } from '../dayModel';
import { BLOCKED_LABEL } from '../taskLabels';
import { PersonMark } from './TeamFreePanel';

const weekday = (day: number) => [t`CN`, t`T2`, t`T3`, t`T4`, t`T5`, t`T6`, t`T7`][day];

/** "Kẹt: thiếu vật tư · hết gioăng" under a task the assignee said they cannot do. */
export const BlockedLine: React.FC<{ reason: string; note?: string | null }> = ({
  reason,
  note,
}) => (
  <span className="flex min-w-0 items-center gap-1.5 text-[12.5px] font-semibold text-[#c2410c] dark:text-[#fdba74]">
    <TriangleAlert className="h-3.5 w-3.5 shrink-0" aria-hidden />
    <span className="truncate">
      <Trans>Báo kẹt:</Trans> {BLOCKED_LABEL[reason] ?? reason}
      {note ? ` · ${note}` : ''}
    </span>
  </span>
);

/**
 * One task that needs the owner (Cần xử lý): left from a day before, or reported as not doable: its day and time, who has it and where it stands, a "Không làm được"
 * report if any, then the owner's ⋯ (give to someone else, move to today, call off) or, when handed in, its review.
 */
export const CarryRow: React.FC<{
  task: WorkTask;
  person: Person | undefined;
  review: 'SUBMITTED' | 'RETURNED' | undefined;
  blocked: { reason: string; note?: string | null } | null;
  error: string | undefined;
  actions: React.ReactNode;
}> = ({ task, person, review, blocked, error, actions }) => {
  const { t } = useLingui();
  const at = task.plannedStartsAt ?? task.scheduledAt;
  const d = new Date(`${at.slice(0, 10)}T00:00:00`);
  const now = new Date();
  const isToday =
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate();
  const state =
    review === 'SUBMITTED'
      ? { label: t`Chờ duyệt`, tone: 'text-[#6d28d9] dark:text-[#c4b5fd]' }
      : review === 'RETURNED'
        ? { label: t`Làm lại`, tone: 'text-[#c2410c] dark:text-[#fdba74]' }
        : task.status === 'IN_PROGRESS'
          ? { label: t`Đang làm dở`, tone: 'text-[#0369a1] dark:text-[#7dd3fc]' }
          : { label: t`Chưa làm`, tone: 'text-[#d70015] dark:text-[#ff6961]' };
  return (
    <div className="flex min-h-[66px] items-center gap-4 px-5 py-2.5">
      <span className="flex w-14 shrink-0 flex-col text-ink tabular-nums">
        <span className="text-[12px] font-semibold text-ink-muted">
          {isToday ? t`Hôm nay` : `${weekday(d.getDay())} ${at.slice(8, 10)}/${at.slice(5, 7)}`}
        </span>
        <span className="text-[16px] font-semibold">{at.slice(11, 16)}</span>
      </span>
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className="truncate text-[15.5px] font-semibold text-ink">
          {task.title ?? t`Công việc`}
        </span>
        {blocked ? (
          <BlockedLine reason={blocked.reason} note={blocked.note} />
        ) : (
          task.description && (
            <span className="truncate text-[12.5px] text-ink-muted">{task.description}</span>
          )
        )}
        {error && (
          <span className="text-[12.5px] font-semibold text-[#d70015] dark:text-[#ff6961]">
            {error}
          </span>
        )}
      </span>
      <span className={RIGHT_COLS}>
        <span className={`${PERSON_COL} text-[14px] font-semibold text-ink`}>
          {person ? (
            <>
              <PersonMark person={person} />
              <span className="truncate">{person.short}</span>
            </>
          ) : (
            <span className="truncate text-ink-muted">
              <Trans>Người đã nghỉ</Trans>
            </span>
          )}
        </span>
        {review === 'SUBMITTED' ? (
          <Link
            to={`/app/approvals?id=${task.id}`}
            className={`${STATUS_COL} text-[13.5px] font-bold no-underline hover:underline ${state.tone}`}
          >
            {state.label}
          </Link>
        ) : (
          <span className={`${STATUS_COL} text-[13.5px] font-bold ${state.tone}`}>
            {state.label}
          </span>
        )}
        {review !== 'SUBMITTED' ? actions : <span className="w-9" aria-hidden />}
      </span>
    </div>
  );
};
