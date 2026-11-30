import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { CalendarX2 } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { WorkTask } from '@/api/tenant/workTasks';
import type { TaskCatalog } from '@/api/tenant/taskAcceptance';
import { PERSON_COL, RIGHT_COLS, STATUS_COL, type Person } from '../dayModel';
import { TYPE_ICON, typeLook } from '../taskLabels';
import { BlockedLine } from './CarryRow';
import { PersonMark } from './TeamFreePanel';

/**
 * Work of the lot not from its plan (a sale's Cân & giao bò, a one-off task, a worker's own readings), placed at its
 * time among the plan's: its type's tile with a small off-plan mark, who has it and where it stands.
 */
export const OffPlanRow: React.FC<{
  task: WorkTask;
  taskType: string | null;
  catalog: TaskCatalog | undefined;
  person: Person | undefined;
  review: 'SUBMITTED' | 'RETURNED' | undefined;
  blocked: { reason: string; note?: string | null } | null;
  error: string | undefined;
  actions: React.ReactNode;
}> = ({ task, taskType, catalog, person, review, blocked, error, actions }) => {
  const { t } = useLingui();
  const at = (task.plannedStartsAt ?? task.scheduledAt).slice(11, 16);
  const look = typeLook(catalog, taskType ?? 'other');
  const Icon = TYPE_ICON[taskType ?? 'other'] ?? TYPE_ICON.other;
  const typeName = look.name;
  const state =
    task.status === 'COMPLETED'
      ? { label: t`Xong`, tone: 'text-brand-ink' }
      : review === 'SUBMITTED'
        ? { label: t`Chờ duyệt`, tone: 'text-[#6d28d9] dark:text-[#c4b5fd]' }
        : review === 'RETURNED'
          ? { label: t`Làm lại`, tone: 'text-[#c2410c] dark:text-[#fdba74]' }
          : task.status === 'IN_PROGRESS'
            ? { label: t`Đang làm`, tone: 'text-[#0369a1] dark:text-[#7dd3fc]' }
            : { label: t`Chưa làm`, tone: 'text-ink-muted' };
  return (
    <div className="flex min-h-[66px] items-center gap-4 px-5 py-2.5">
      <span className="w-14 shrink-0 text-[16px] font-semibold text-ink tabular-nums">{at}</span>
      <span
        title={t`Ngoài lịch lô · ${typeName}`}
        className="relative inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px]"
        style={{
          backgroundColor: `color-mix(in srgb, ${look.color} 14%, transparent)`,
          color: look.color,
        }}
      >
        <Icon className="h-[18px] w-[18px]" aria-hidden />
        <span className="absolute -right-1 -bottom-1 inline-flex h-4 w-4 items-center justify-center rounded-full bg-surface text-ink-muted shadow-[0_0_0_1px_var(--color-line)]">
          <CalendarX2 className="h-2.5 w-2.5" aria-hidden />
        </span>
      </span>
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className="truncate text-[15.5px] font-semibold text-ink">
          {task.title ?? look.name}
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
          {person && (
            <>
              <PersonMark person={person} />
              <span className="truncate">{person.short}</span>
            </>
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
        {actions ?? <span className="w-9" aria-hidden />}
      </span>
    </div>
  );
};
