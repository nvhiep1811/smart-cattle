import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Check, ChevronRight, ChevronUp, Pencil, Plus, X } from 'lucide-react';
import {
  brandHeaderClass,
  glassIconButtonClass,
  menuItemClass,
  menuPanelClass,
} from '@/components/ui/classes';
import { ActionIcon, IosSection } from '@/components/ui/IosPanel';
import { useDetailsDismiss } from '@/components/ui/useDetailsDismiss';
import {
  KIND,
  hhmm,
  milestonesOn,
  phaseOf,
  routineOn,
  type Draft,
  type DraftTask,
} from '../careCalendar';

/**
 * The green head band of the right panel, as on the cow panel: a big tile (the day, or how many days are picked),
 * a title and a line under it, and a close button on the right.
 */
export const CarePanelHeader: React.FC<{
  tile: React.ReactNode;
  title: string;
  sub: string;
  onClose?: () => void;
  closeLabel?: string;
  /** Extra controls on the right, e.g. a filter. */
  actions?: React.ReactNode;
  /** Controls between the title and the actions; they take the free width. */
  children?: React.ReactNode;
}> = ({ tile, title, sub, onClose, closeLabel: closeText, actions, children }) => {
  const { t } = useLingui();
  const closeLabel = closeText ?? t`Đóng`;
  return (
    <header
      className={`flex min-h-20 shrink-0 items-center gap-3 py-3 pl-[18px] pr-4 ${brandHeaderClass}`}
    >
      <span className="flex h-[46px] min-w-[46px] shrink-0 items-center justify-center rounded-[13px] bg-white/18 px-1.5 text-[19px] font-extrabold tabular-nums">
        {tile}
      </span>
      <span className={`flex min-w-0 flex-col gap-0.5 ${children ? 'shrink-0' : 'flex-1'}`}>
        <strong className="truncate text-xl font-extrabold leading-6">{title}</strong>
        <span className="truncate text-[13px] text-white/80">{sub}</span>
      </span>
      {children && <span className="flex min-w-0 flex-1 items-center gap-3 pl-3">{children}</span>}
      {actions && <span className="flex shrink-0 items-center gap-2">{actions}</span>}
      {onClose && (
        <button
          type="button"
          onClick={onClose}
          aria-label={closeLabel}
          title={closeLabel}
          className={glassIconButtonClass}
        >
          <X className="h-[18px] w-[18px]" aria-hidden />
        </button>
      )}
    </header>
  );
};

const TaskRow: React.FC<{
  task: DraftTask;
  showRange: boolean;
  onOpen?: () => void;
  onRemove?: () => void;
}> = ({ task, showRange, onOpen, onRemove }) => {
  const { t } = useLingui();
  return (
    <div className="flex min-h-[54px] items-center gap-3 px-4 py-2">
      <span
        aria-hidden
        className="h-[22px] w-[22px] shrink-0 rounded-full border-2"
        style={{ borderColor: KIND[task.kind].color }}
      />
      <button
        type="button"
        onClick={onOpen}
        disabled={!onOpen}
        className="flex min-w-0 flex-1 cursor-pointer flex-col border-0 bg-transparent p-0 text-left disabled:cursor-default"
      >
        <span className="truncate text-[15px] text-ink">{task.title}</span>
        <span className="truncate text-[12.5px] text-ink-muted tabular-nums">
          {hhmm(task.time)} · {task.durationMinutes} <Trans>phút</Trans>
          {task.quantity != null &&
            ` · ${task.quantity.toLocaleString('vi-VN')} ${task.unit ?? ''}`}
          {showRange && t` · ngày ${{ fromDay: task.fromDay }}–${{ toDay: task.toDay }}`}
        </span>
      </button>
      {onRemove ? (
        <button
          type="button"
          onClick={onRemove}
          aria-label={t`Bỏ ${{ taskTitle: task.title }}`}
          className="inline-flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-full border-0 bg-surface-sunken text-ink-muted hover:text-[#d70015]"
        >
          <X className="h-3.5 w-3.5" aria-hidden />
        </button>
      ) : (
        onOpen && <ChevronRight className="h-4 w-4 shrink-0 text-ink-placeholder" aria-hidden />
      )}
    </div>
  );
};

const Empty: React.FC<{ children: React.ReactNode }> = ({ children }) => (
  <p className="m-0 px-4 py-3.5 text-[14px] text-ink-placeholder">{children}</p>
);

const footButton =
  'flex h-11 w-full cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 bg-brand px-4 text-[15px] font-bold text-on-brand hover:bg-brand-hover focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus';

/**
 * One picked day, built like the cow panel: green head band, then iOS grouped sections (milestones, daily
 * routine), and the day's actions in a green button pinned at the foot that opens upwards. A row opens its task;
 * "Sửa" shows each task's days and lets one go, and the foot button then ends it.
 */
export const CareDayPanel: React.FC<{
  draft: Draft;
  day: number;
  editable: boolean;
  repeating: boolean;
  onToggleRepeating: () => void;
  onAdd: () => void;
  onEdit: (task: DraftTask) => void;
  onRemove: (task: DraftTask) => void;
  /** On a lot: the day's date ("T5, 30/10"), in place of its week. */
  dateLabel?: string;
}> = ({
  draft,
  day,
  editable,
  repeating,
  onToggleRepeating,
  onAdd,
  onEdit,
  onRemove,
  dateLabel,
}) => {
  const { t } = useLingui();
  const { ref: menuRef, close: closeMenu, onToggle: toggleMenu } = useDetailsDismiss();
  const marks = milestonesOn(draft.tasks, day);
  const routine = routineOn(draft.tasks, day);
  const phase = phaseOf(draft.phases, day);
  const row = (t: DraftTask) => (
    <TaskRow
      key={t.key}
      task={t}
      showRange={repeating}
      onOpen={editable ? () => onEdit(t) : undefined}
      onRemove={editable && repeating ? () => onRemove(t) : undefined}
    />
  );
  const week = Math.ceil(day / 7);
  return (
    <>
      <CarePanelHeader
        tile={day}
        title={t`Ngày ${day}`}
        sub={`${dateLabel ?? t`Tuần ${week}`} · ${phase?.name ?? t`chưa có giai đoạn`}`}
      />
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 pb-5 pt-4">
        <IosSection title={t`Mốc trong ngày`}>
          {marks.length ? (
            marks.map(row)
          ) : (
            <Empty>
              <Trans>Không có mốc nào trong ngày này.</Trans>
            </Empty>
          )}
        </IosSection>
        <IosSection
          title={t`Việc hằng ngày`}
          aside={<span className="tabular-nums">{routine.length}</span>}
        >
          {routine.length ? (
            routine.map(row)
          ) : (
            <Empty>
              <Trans>Chưa có việc lặp nào cho ngày này.</Trans>
            </Empty>
          )}
        </IosSection>
      </div>
      {editable && (
        <footer className="shrink-0 border-t border-line px-4 py-3">
          {repeating ? (
            <button type="button" aria-pressed onClick={onToggleRepeating} className={footButton}>
              <Check className="h-4 w-4" aria-hidden />
              <Trans>Xong</Trans>
            </button>
          ) : (
            <details ref={menuRef} onToggle={toggleMenu} className="relative">
              <summary className={`${footButton} list-none [&::-webkit-details-marker]:hidden`}>
                <Trans>Thao tác</Trans>
                <ChevronUp className="h-4 w-4" aria-hidden />
              </summary>
              <div
                role="menu"
                aria-label={t`Thao tác`}
                className={`${menuPanelClass.replace('top-[calc(100%+6px)]', 'bottom-[calc(100%+8px)]')} left-0 right-0`}
              >
                <button
                  type="button"
                  role="menuitem"
                  onClick={() => {
                    closeMenu();
                    onAdd();
                  }}
                  className={`${menuItemClass} h-11 bg-transparent text-ink`}
                >
                  <ActionIcon color="var(--color-brand)">
                    <Plus className="h-4 w-4" strokeWidth={2.4} />
                  </ActionIcon>
                  <Trans>Thêm việc cho ngày này</Trans>
                </button>
                <button
                  type="button"
                  role="menuitem"
                  onClick={() => {
                    closeMenu();
                    onToggleRepeating();
                  }}
                  className={`${menuItemClass} h-11 bg-transparent text-ink`}
                >
                  <ActionIcon color="#0284c7">
                    <Pencil className="h-4 w-4" />
                  </ActionIcon>
                  <Trans>Sửa</Trans>
                </button>
              </div>
            </details>
          )}
        </footer>
      )}
    </>
  );
};
