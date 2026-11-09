import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import type { NewWorkTask } from '@/api/tenant/workTasks';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { FieldLabel, Textarea } from '@/components/ui/Input';
import { Select } from '@/components/ui/Select';
import { TextField } from '@/components/ui/TextField';
import { useCreateWorkTask } from '@/hooks/queries/tenant/useBarns';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { Segmented } from './Segmented';

interface AssignTaskDialogProps {
  /** About one animal (from a barn): its code and barn fill the title and note. */
  cowCode?: string;
  barnName?: string;
  /** Who it is for and which day, when opened from a person or a day. */
  workerId?: string;
  date?: string;
  onClose: () => void;
  /** Told once the task is created. */
  onDone?: () => void;
}

const pad = (n: number) => String(n).padStart(2, '0');
const dateOf = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const timeOf = (d: Date) => `${pad(d.getHours())}:${pad(d.getMinutes())}`;

/** The next half hour from now, so a new task never starts in the past. */
const nextSlot = () => {
  const d = new Date();
  d.setMinutes(d.getMinutes() < 30 ? 30 : 60, 0, 0);
  return d;
};

const DURATIONS = [
  {
    key: '30',
    get label() {
      return t`30 phút`;
    },
  },
  {
    key: '60',
    get label() {
      return t`1 giờ`;
    },
  },
  {
    key: '90',
    get label() {
      return t`1,5 giờ`;
    },
  },
  {
    key: '120',
    get label() {
      return t`2 giờ`;
    },
  },
] as const;

const PRIORITIES: { key: NewWorkTask['priority']; label: string }[] = [
  {
    key: 'LOW',
    get label() {
      return t`Thấp`;
    },
  },
  {
    key: 'NORMAL',
    get label() {
      return t`Thường`;
    },
  },
  { key: 'HIGH', label: 'Cao' },
  {
    key: 'URGENT',
    get label() {
      return t`Khẩn`;
    },
  },
];

const errorText = (error: unknown) => {
  if (!(error instanceof ApiError)) return t`Không giao được. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return t`Chỉ chủ trại được giao việc.`;
  if (error.status === 409)
    return t`Người này đã có việc trùng giờ. Chọn giờ khác hoặc người khác.`;
  if (error.status === 400)
    return t`Kiểm tra lại giờ: việc không quá 24 giờ và không bắt đầu trong quá khứ.`;
  return t`Không giao được. Thử lại sau.`;
};

/**
 * A one-off task for one worker: about one animal (its code and barn go in the note the field app reads), or any
 * other work of the day ("Giao việc mới", "Thêm việc khác", a person's "+").
 */
export const AssignTaskDialog: React.FC<AssignTaskDialogProps> = ({
  cowCode,
  barnName,
  workerId: forWorker,
  date: forDate,
  onClose,
  onDone,
}) => {
  const { t } = useLingui();
  const create = useCreateWorkTask();
  const workers = useWorkers();
  const start = nextSlot();
  const [title, setTitle] = useState(cowCode ? t`Kiểm tra bò ${cowCode}` : '');
  const [workerId, setWorkerId] = useState(forWorker ?? '');
  // A later day starts at 07:00; today (or no day) at the next half hour.
  const later = !!forDate && forDate > dateOf(start);
  const [date, setDate] = useState(forDate && later ? forDate : dateOf(start));
  const [time, setTime] = useState(later ? '07:00' : timeOf(start));
  const [duration, setDuration] = useState<(typeof DURATIONS)[number]['key']>('60');
  const [priority, setPriority] = useState<NewWorkTask['priority']>('NORMAL');
  const [note, setNote] = useState(cowCode ? t`Bò ${cowCode} · ${barnName ?? ''}` : '');

  const active = (workers.data?.items ?? []).filter((w) => w.state === 'ACTIVE');
  const canSave =
    title.trim() !== '' && workerId !== '' && date !== '' && time !== '' && !create.isPending;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSave) return;
    const begin = new Date(`${date}T${time}:00`);
    const end = new Date(begin.getTime() + Number(duration) * 60_000);
    const local = (d: Date) => `${dateOf(d)}T${timeOf(d)}:00`;
    try {
      await create.mutateAsync({
        title: title.trim(),
        description: note.trim() || null,
        scheduledAt: local(begin),
        busyUntil: local(end),
        dueAt: local(end),
        priority,
        assignedMembershipId: workerId,
      });
      onDone?.();
      (e.target as HTMLElement).closest('dialog')?.close();
    } catch {
      // Shown in the footer from create.error.
    }
  };

  return (
    <Dialog
      title={
        cowCode ? (
          <>
            <Trans>Giao việc cho bò</Trans> {cowCode}
          </>
        ) : (
          t`Giao việc mới`
        )
      }
      description={barnName}
      onClose={onClose}
      width="560px"
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          {create.error != null && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {errorText(create.error)}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!canSave}>
            {create.isPending ? t`Đang giao…` : t`Giao việc`}
          </Button>
        </div>
      }
    >
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField
          id="task-title"
          label={t`Việc cần làm`}
          required
          maxLength={200}
          value={title}
          onChange={(e) => setTitle(e.target.value)}
          className="sm:col-span-2"
        />
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel htmlFor="task-worker" className="text-xs">
            <Trans>Người làm</Trans>
          </FieldLabel>
          <Select
            id="task-worker"
            value={workerId}
            onChange={setWorkerId}
            placeholder={workers.isLoading ? t`Đang tải nhân viên…` : t`Chọn nhân viên`}
            options={active.map((w) => ({
              value: w.id,
              label: w.farmDisplayName || w.displayName || w.username,
              description: w.employeeCode ?? undefined,
            }))}
          />
          {!workers.isLoading && active.length === 0 && (
            <span className="text-xs text-ink-muted">
              <Trans>Trại chưa có nhân viên đang làm.</Trans>
            </span>
          )}
        </div>
        <TextField
          id="task-date"
          label={t`Ngày`}
          required
          type="date"
          min={dateOf(new Date())}
          value={date}
          onChange={(e) => setDate(e.target.value)}
        />
        <TextField
          id="task-time"
          label={t`Bắt đầu`}
          required
          type="time"
          value={time}
          onChange={(e) => setTime(e.target.value)}
        />
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel as="span" className="text-xs">
            <Trans>Thời lượng</Trans>
          </FieldLabel>
          <Segmented
            name="task-duration"
            value={duration}
            onChange={setDuration}
            options={DURATIONS}
          />
        </div>
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel as="span" className="text-xs">
            <Trans>Ưu tiên</Trans>
          </FieldLabel>
          <Segmented
            name="task-priority"
            value={priority}
            onChange={setPriority}
            options={PRIORITIES}
          />
        </div>
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel htmlFor="task-note" className="text-xs">
            <Trans>Ghi chú</Trans>
          </FieldLabel>
          <Textarea
            id="task-note"
            rows={2}
            maxLength={2000}
            value={note}
            onChange={(e) => setNote(e.target.value)}
          />
        </div>
      </div>
    </Dialog>
  );
};
