import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { CalendarClock, Ellipsis, TimerOff, Trash2, UserRoundCog } from 'lucide-react';
import { Link } from 'react-router-dom';
import { ApiError } from '@/api/http';
import type { LateExcuse } from '@/api/tenant/taskAcceptance';
import type { WorkTask } from '@/api/tenant/workTasks';
import { ActionMenu } from '@/components/ui/ActionMenu';
import { ClockInput } from '@/modules/tenant/lots/components/PlanTaskSheet';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { IosSection } from '@/components/ui/IosPanel';
import { Select } from '@/components/ui/Select';
import { useWorkTaskActions } from '@/hooks/queries/tenant/useTaskPlan';
import { useExcuseLate } from '@/hooks/queries/tenant/useTaskReviews';
import type { Person } from '../dayModel';
import { PersonPicker } from './PersonPicker';
import { useDialogDraft } from '@/hooks/useDialogDraft';

const fieldClass =
  'h-10 min-w-0 rounded-[10px] border-0 bg-surface-sunken px-3 text-[15px] text-ink outline-none placeholder:text-ink-placeholder focus-visible:outline-2 focus-visible:outline-focus';

const pad = (n: number) => String(n).padStart(2, '0');
/** Minutes of the day of a local "yyyy-mm-ddThh:mm…" stamp. */
const minuteOf = (at: string) => Number(at.slice(11, 13)) * 60 + Number(at.slice(14, 16));
/** "2026-11-06T07:30:00" + 45 minutes, in local time without offset. */
const plus = (at: string, minutes: number) => {
  const d = new Date(`${at.slice(0, 16)}:00Z`);
  d.setUTCMinutes(d.getUTCMinutes() + minutes);
  return d.toISOString().slice(0, 19);
};
/** How long the work takes: its reserved window, else its due time, else half an hour. */
const lengthOf = (t: WorkTask) => {
  const from = t.plannedStartsAt ?? t.scheduledAt;
  const to = t.plannedEndsAt ?? t.dueAt;
  if (!to) return 30;
  return Math.max(
    5,
    Math.round((Date.parse(`${to.slice(0, 19)}Z`) - Date.parse(`${from.slice(0, 19)}Z`)) / 60_000),
  );
};

/** What went wrong, for the row. */
const actionFail = (e: unknown) => {
  const code = e instanceof ApiError ? e.code : '';
  if (code === 'WORK_TASK_TIME_CONFLICT')
    return t`Người này đã có việc trùng giờ. Chọn người hoặc giờ khác.`;
  if (code === 'PLAN_TASK_DAY_FIXED')
    return t`Việc theo lịch lô chỉ đổi giờ trong ngày. Muốn làm ngày khác, sửa trong lịch lô.`;
  if (code === 'WORK_TASK_TIME_UNVERIFIED')
    return t`Lịch của người này chưa rõ giờ. Chọn người khác.`;
  if (e instanceof ApiError && e.status === 409)
    return e.serverMessage.includes('reviewed')
      ? t`Việc đã nộp: duyệt hoặc trả lại trong Duyệt kết quả trước.`
      : t`Việc vừa thay đổi. Đã tải lại, thử lại.`;
  return t`Chưa lưu được. Thử lại.`;
};

const TRIGGER = 'inline-flex h-9 w-9 items-center justify-center rounded-full text-ink-muted';

/**
 * The ⋯ of work with nothing left to change (handed in, or done): it stays in its place so the rows keep one line,
 * and opens the work in Duyệt kết quả when it has been handed in; otherwise it is there but not pressable.
 */
export const ReviewJump: React.FC<{
  task: Pick<WorkTask, 'id' | 'title'>;
  /** The work's review: SUBMITTED waits in Duyệt kết quả, ACCEPTED is in its Đã duyệt tab. */
  state?: string | null;
}> = ({ task, state }) => {
  const { t } = useLingui();
  const to =
    state === 'SUBMITTED'
      ? `/app/approvals?id=${task.id}`
      : state === 'ACCEPTED'
        ? `/app/approvals?tab=accepted&id=${task.id}`
        : null;
  if (!to)
    return (
      <span aria-hidden className={`${TRIGGER} opacity-35`}>
        <Ellipsis className="h-[18px] w-[18px]" strokeWidth={2.2} />
      </span>
    );
  const name = task.title ?? t`việc`;
  const label = t`Mở trong Duyệt kết quả: ${name}`;
  return (
    <Link
      to={to}
      aria-label={label}
      title={label}
      className={`${TRIGGER} cursor-pointer no-underline hover:bg-surface-sunken hover:text-ink`}
    >
      <Ellipsis className="h-[18px] w-[18px]" strokeWidth={2.2} aria-hidden />
    </Link>
  );
};

/**
 * ⋯ on handed-out work the owner answers (a "Không làm được", work left from a day before, a change of plan): give
 * it to someone else from the same team list as Giao, move its time, or call it off with why. Late work can be
 * excused with why (mưa bão, bò đẻ…): it costs the worker no points. Work handed in waits for its review instead
 * (Duyệt kết quả): its ⋯ is ReviewJump instead.
 */
export const WorkActions: React.FC<{
  task: WorkTask;
  people: Person[];
  nowMin: number | null;
  /** The task comes from a lot's plan or a case: calling it off gives the item back to "Chưa giao". */
  fromPlan: boolean;
  /**
   * The plan day it was for has passed ("01/11"): a missed feeding or dose is not made up on another day (the plan
   * has that day's own), so it is only given up, with why.
   */
  missedOn?: string | null;
  /** Past its time and not excused yet: "Miễn tính trễ" is offered. */
  late?: boolean;
  onBusy: (busy: boolean) => void;
  onError: (message: string) => void;
}> = ({ task, people, nowMin, fromPlan, missedOn, late, onBusy, onError }) => {
  const { t } = useLingui();
  const { change, cancel } = useWorkTaskActions();
  const excuse = useExcuseLate();
  const [mode, setMode] = useState<'pick' | 'move' | 'cancel' | 'excuse' | null>(null);
  const excuseItem = {
    key: 'excuse',
    label: t`Miễn tính trễ`,
    icon: TimerOff,
    onSelect: () => setMode('excuse'),
  };
  const from = minuteOf(task.plannedStartsAt ?? task.scheduledAt);
  const length = lengthOf(task);

  const run = async (go: () => Promise<unknown>) => {
    onBusy(true);
    onError('');
    try {
      await go();
      setMode(null);
    } catch (e) {
      onError(actionFail(e));
    } finally {
      onBusy(false);
    }
  };

  return (
    <>
      {mode === 'pick' && (
        <PersonPicker
          people={people}
          suggestedId={null}
          exclude={task.assignedMembershipId}
          from={from}
          to={from + length}
          nowMin={nowMin}
          primary
          busy={change.isPending}
          cta={t`Giao lại`}
          label={t`Giao ${{ taskTitle: task.title ?? t`việc` }} cho người khác`}
          autoOpen
          onDismiss={() => setMode(null)}
          onPick={(membershipId) =>
            void run(() =>
              change.mutateAsync({
                id: task.id,
                body: { expectedVersion: task.version, assignedMembershipId: membershipId },
              }),
            )
          }
        />
      )}
      <ActionMenu
        label={t`Thao tác: ${{ taskTitle: task.title ?? t`việc` }}`}
        triggerClassName="inline-flex h-9 w-9 cursor-pointer items-center justify-center rounded-full text-ink-muted hover:bg-surface-sunken hover:text-ink"
        items={
          missedOn
            ? [
                ...(late ? [excuseItem] : []),
                {
                  key: 'cancel',
                  label: t`Bỏ, đã lỡ`,
                  icon: Trash2,
                  destructive: true,
                  onSelect: () => setMode('cancel'),
                },
              ]
            : [
                {
                  key: 'pick',
                  label: t`Giao người khác`,
                  icon: UserRoundCog,
                  onSelect: () => setMode('pick'),
                },
                {
                  key: 'move',
                  label: t`Dời giờ`,
                  icon: CalendarClock,
                  onSelect: () => setMode('move'),
                },
                ...(late ? [excuseItem] : []),
                {
                  key: 'cancel',
                  label: fromPlan ? t`Huỷ, trả về chưa giao` : t`Huỷ việc`,
                  icon: Trash2,
                  destructive: true,
                  onSelect: () => setMode('cancel'),
                },
              ]
        }
      />
      {mode === 'move' && (
        <MoveDialog
          task={task}
          length={length}
          fromPlan={fromPlan}
          busy={change.isPending}
          onClose={() => setMode(null)}
          onSave={(at) =>
            void run(() =>
              change.mutateAsync({
                id: task.id,
                body: {
                  expectedVersion: task.version,
                  scheduledAt: at,
                  dueAt: plus(at, length),
                  busyUntil: plus(at, length),
                },
              }),
            )
          }
        />
      )}
      {mode === 'excuse' && (
        <ExcuseDialog
          task={task}
          busy={excuse.isPending}
          onClose={() => setMode(null)}
          onSave={(reason, note) =>
            void run(() => excuse.mutateAsync({ taskId: task.id, body: { reason, note } }))
          }
        />
      )}
      {mode === 'cancel' && (
        <CancelDialog
          task={task}
          fromPlan={fromPlan}
          missedOn={missedOn}
          busy={cancel.isPending}
          onClose={() => setMode(null)}
          onSave={(reason) =>
            void run(() => cancel.mutateAsync({ id: task.id, version: task.version, reason }))
          }
        />
      )}
    </>
  );
};

const MoveDialog: React.FC<{
  task: WorkTask;
  length: number;
  /** Work of a plan keeps its day: only its time within the day moves. */
  fromPlan: boolean;
  busy: boolean;
  onClose: () => void;
  onSave: (at: string) => void;
}> = ({ task, length, fromPlan, busy, onClose, onSave }) => {
  const { t } = useLingui();
  const draft = useDialogDraft(`task-move:${task.id}`);
  const now = new Date();
  const today = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
  const start = task.plannedStartsAt ?? task.scheduledAt;
  // Work left from a day before moves to today by default; work of a plan keeps its own day.
  const [date, setDate] = draft.useField(
    'date',
    fromPlan || start.slice(0, 10) >= today ? start.slice(0, 10) : today,
  );
  // A time already past today becomes the next quarter hour.
  const [time, setTime] = draft.useField('time', () => {
    const was = start.slice(11, 16);
    if (date !== today) return was;
    const soon = Math.ceil((now.getHours() * 60 + now.getMinutes() + 1) / 15) * 15;
    const next = `${pad(Math.floor(soon / 60) % 24)}:${pad(soon % 60)}`;
    return was > next ? was : next;
  });
  return (
    <Dialog
      title={t`Dời giờ`}
      description={task.title ?? t`Công việc`}
      onClose={onClose}
      size="sm"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        draft.clear();
        onSave(`${date}T${time}:00`);
      }}
      bodyClassName="flex flex-col gap-5 bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]"
      footer={
        <div className="flex w-full items-center justify-end gap-3">
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={busy || !date || !time}>
            <Trans>Dời</Trans>
          </Button>
        </div>
      }
    >
      <IosSection title={`${task.title ?? t`Việc`} · ${t`${length} phút`}`}>
        <div className="flex items-center justify-between gap-3 px-4 py-3">
          <span className="text-[15px] font-semibold text-ink">
            <Trans>Ngày</Trans>
          </span>
          {fromPlan ? (
            <span className="text-[15px] font-semibold text-ink tabular-nums">
              {`${date.slice(8, 10)}/${date.slice(5, 7)}`}
            </span>
          ) : (
            <input
              type="date"
              value={date}
              min={today}
              required
              onChange={(e) => setDate(e.target.value)}
              aria-label={t`Ngày làm`}
              className={fieldClass}
            />
          )}
        </div>
        <div className="flex items-center justify-between gap-3 px-4 py-3">
          <span className="text-[15px] font-semibold text-ink">
            <Trans>Giờ bắt đầu</Trans>
          </span>
          <ClockInput value={time} label={t`Giờ bắt đầu`} onChange={(next) => setTime(next)} />
        </div>
      </IosSection>
    </Dialog>
  );
};

const CancelDialog: React.FC<{
  task: WorkTask;
  fromPlan: boolean;
  missedOn?: string | null;
  busy: boolean;
  onClose: () => void;
  onSave: (reason: string) => void;
}> = ({ task, fromPlan, missedOn, busy, onClose, onSave }) => {
  const { t } = useLingui();
  const draft = useDialogDraft(`task-cancel:${task.id}`);
  const [reason, setReason] = draft.useField('reason', missedOn ? t`Lỡ ngày ${missedOn}` : '');
  return (
    <Dialog
      title={missedOn ? t`Bỏ việc đã lỡ` : fromPlan ? t`Huỷ, trả về chưa giao` : t`Huỷ việc`}
      description={task.title ?? t`Công việc`}
      onClose={onClose}
      size="sm"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        draft.clear();
        onSave(reason.trim());
      }}
      bodyClassName="flex flex-col gap-5 bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]"
      footer={
        <div className="flex w-full items-center justify-end gap-3">
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Giữ lại</Trans>
          </Button>
          <Button type="submit" variant="danger" size="compact" disabled={busy || !reason.trim()}>
            {missedOn ? t`Bỏ` : t`Huỷ việc`}
          </Button>
        </div>
      }
    >
      <IosSection title={t`Lý do`}>
        <div className="px-4 py-3">
          <textarea
            value={reason}
            maxLength={500}
            rows={3}
            required
            placeholder={t`Nhập lý do`}
            onChange={(e) => setReason(e.target.value)}
            aria-label={t`Lý do huỷ`}
            className={`${fieldClass} h-auto w-full resize-none py-2.5 leading-snug`}
          />
        </div>
      </IosSection>
    </Dialog>
  );
};

const ExcuseDialog: React.FC<{
  task: WorkTask;
  busy: boolean;
  onClose: () => void;
  onSave: (reason: LateExcuse, note: string | null) => void;
}> = ({ task, busy, onClose, onSave }) => {
  const { t } = useLingui();
  const draft = useDialogDraft(`task-excuse:${task.id}`);
  const [reason, setReason] = draft.useField<LateExcuse>('reason', 'WEATHER');
  const [note, setNote] = draft.useField('note', '');
  const written = note.trim();
  return (
    <Dialog
      title={t`Miễn tính trễ`}
      description={task.title ?? t`Công việc`}
      onClose={onClose}
      size="sm"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        draft.clear();
        onSave(reason, written || null);
      }}
      bodyClassName="flex flex-col gap-5 bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]"
      footer={
        <div className="flex w-full items-center justify-end gap-3">
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button
            type="submit"
            variant="brand"
            size="compact"
            disabled={busy || (reason === 'OTHER' && !written)}
          >
            <Trans>Miễn tính</Trans>
          </Button>
        </div>
      }
    >
      <IosSection title={t`Lý do`}>
        <div className="flex flex-col gap-3 px-4 py-3">
          <Select<LateExcuse>
            value={reason}
            onChange={setReason}
            className="h-10 w-full"
            options={[
              { value: 'WEATHER', label: t`Mưa bão` },
              { value: 'CALVING', label: t`Bò đẻ` },
              { value: 'EMERGENCY', label: t`Cấp cứu` },
              { value: 'EARLIER_WORK', label: t`Việc trước kéo dài` },
              { value: 'OTHER', label: t`Lý do khác` },
            ]}
          />
          <textarea
            value={note}
            maxLength={300}
            rows={2}
            required={reason === 'OTHER'}
            placeholder={reason === 'OTHER' ? t`Nhập lý do` : t`Nhập ghi chú`}
            onChange={(e) => setNote(e.target.value)}
            aria-label={t`Ghi chú miễn tính trễ`}
            className={`${fieldClass} h-auto w-full resize-none py-2.5 leading-snug`}
          />
        </div>
      </IosSection>
    </Dialog>
  );
};
