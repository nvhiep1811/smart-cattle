import { useLingui, Trans } from '@lingui/react/macro';
import React, { useState } from 'react';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { Button } from '@/components/ui/Button';
import { Select } from '@/components/ui/Select';
import { FieldLabel, Input } from '@/components/ui/Input';
import { Calendar, Check, LogOut, ShieldCheck, Smartphone, Users, Warehouse } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { LeaveReason, Worker } from '@/api/tenant/workers';
import { useOffboardWorker, useWorkerSummary, useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { LEAVE_META, LEAVE_ORDER, barnMark, nameOf, todayIso } from '../staffLabels';
import { Avatar, EmploymentText } from './StaffBits';
import { useDialogDraft } from '@/hooks/useDialogDraft';

/** Records that a worker left: reason, date, who takes over their open tasks; history is kept. */
export const OffboardDialog: React.FC<{
  worker: Worker;
  onClose: () => void;
  onDone?: () => void;
}> = ({ worker, onClose, onDone }) => {
  const { t } = useLingui();
  const draft = useDialogDraft(`offboard:${worker.id}`);
  const offboard = useOffboardWorker();
  const summary = useWorkerSummary(worker.id);
  const workers = useWorkers();
  const [reason, setReason] = draft.useField<LeaveReason>(
    'reason',
    worker.employmentType === 'SEASONAL' ? 'SEASON_ENDED' : 'RESIGNED',
  );
  const [leftOn, setLeftOn] = draft.useField(
    'leftOn',
    worker.endDate && worker.endDate >= todayIso() ? worker.endDate : todayIso(),
  );
  const [note, setNote] = draft.useField('note', '');
  const colleagues = (workers.data?.items ?? []).filter(
    (w) => w.id !== worker.id && w.state === 'ACTIVE',
  );
  const [handover, setHandover] = draft.useField<string>('handover', '');
  const open = summary.data?.openStandaloneTasks ?? 0;
  const [error, setError] = useState<string | null>(null);

  const submit = async (e: React.MouseEvent<HTMLButtonElement>) => {
    const dialog = e.currentTarget.closest('dialog');
    setError(null);
    try {
      await offboard.mutateAsync({
        id: worker.id,
        body: {
          leftOn,
          reason,
          note: note.trim() || undefined,
          handoverMembershipId: handover || undefined,
          expectedVersion: worker.version,
        },
      });
      dialog?.close();
      draft.clear();
      onDone?.();
    } catch (err) {
      setError(
        err instanceof ApiError && err.status === 409
          ? t`Thông tin nhân viên vừa thay đổi. Đóng lại rồi thử lại.`
          : t`Không lưu được. Thử lại sau.`,
      );
    }
  };

  const effects = [
    { icon: Smartphone, text: t`Đăng xuất điện thoại` },
    {
      icon: Warehouse,
      text:
        worker.barns.length > 0
          ? t`Rời ${{ barns: worker.barns.map((b) => t`Chuồng ${{ barnMark: barnMark(b.name) }}`).join(', ') }}`
          : t`Không còn chuồng phụ trách`,
    },
    { icon: Users, text: t`Trả 1 chỗ trong gói` },
    { icon: ShieldCheck, text: t`Giữ mọi bản ghi đã làm` },
  ];

  return (
    <Dialog
      title={t`Cho nghỉ việc`}
      onClose={onClose}
      width="680px"
      footer={
        <>
          {error && (
            <p role="alert" className="m-0 text-sm font-semibold text-danger">
              {error}
            </p>
          )}
          <span className="flex-1" />
          <Button type="button" onClick={closeDialog} variant="secondary" size="compact">
            <Trans>Huỷ</Trans>
          </Button>
          <Button
            type="button"
            disabled={offboard.isPending || !leftOn}
            onClick={(e) => void submit(e)}
            variant="danger"
            size="compact"
          >
            <LogOut className="h-[18px] w-[18px]" aria-hidden />

            <Trans>Cho nghỉ việc</Trans>
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-5">
        <div className="flex items-center gap-3.5 rounded-2xl bg-surface-sunken p-4">
          <Avatar name={nameOf(worker)} size={52} />
          <span className="flex min-w-0 flex-col gap-1.5">
            <span className="truncate text-lg font-bold text-ink">{nameOf(worker)}</span>
            <span className="w-fit rounded-lg bg-surface px-2.5 py-1">
              <EmploymentText type={worker.employmentType} />
            </span>
          </span>
        </div>

        <div className="flex flex-col gap-2">
          <FieldLabel as="span" id="leave-reason">
            <Trans>Lý do</Trans>
          </FieldLabel>
          <div
            role="radiogroup"
            aria-labelledby="leave-reason"
            className="grid grid-cols-2 gap-2 sm:grid-cols-4"
          >
            {LEAVE_ORDER.map((key) => {
              const meta = LEAVE_META[key];
              const Icon = meta.icon;
              const on = reason === key;
              return (
                <button
                  key={key}
                  type="button"
                  role="radio"
                  aria-checked={on}
                  onClick={() => setReason(key)}
                  className={`relative flex h-[84px] cursor-pointer flex-col items-center justify-center gap-2 rounded-2xl border text-[13px] font-bold text-ink transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                    on
                      ? 'border-2 border-brand bg-[color-mix(in_srgb,var(--color-brand)_6%,var(--color-surface))]'
                      : 'border-line-strong bg-surface hover:bg-surface-sunken'
                  }`}
                >
                  <span className="flex h-9 w-9 items-center justify-center rounded-[10px] bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] text-brand-ink">
                    <Icon className="h-[18px] w-[18px]" aria-hidden />
                  </span>
                  {meta.label}
                  {on && (
                    <span className="absolute right-2 top-2 flex h-5 w-5 items-center justify-center rounded-full bg-brand text-on-brand">
                      <Check className="h-3.5 w-3.5" aria-hidden />
                    </span>
                  )}
                </button>
              );
            })}
          </div>
          {reason === 'OTHER' && (
            <Input
              aria-label={t`Ghi chú lý do`}
              value={note}
              maxLength={500}
              onChange={(e) => setNote(e.target.value)}
              placeholder={t`Nhập lý do`}
            />
          )}
        </div>

        <div className="grid gap-4 sm:grid-cols-[minmax(0,220px)_minmax(0,1fr)]">
          <label className="flex flex-col gap-2">
            <FieldLabel as="span">
              <Trans>
                Ngày nghỉ<span className="text-danger"> *</span>
              </Trans>
            </FieldLabel>
            <span className="relative block">
              <Calendar
                className="pointer-events-none absolute left-3.5 top-1/2 h-[18px] w-[18px] -translate-y-1/2 text-ink-muted"
                aria-hidden
              />
              <Input
                type="date"
                value={leftOn}
                onChange={(e) => setLeftOn(e.target.value)}
                className="pl-11"
              />
            </span>
          </label>
          <label className="flex flex-col gap-2">
            <FieldLabel as="span">
              {open > 0 ? t`Giao ${open} việc còn lại cho` : t`Giao việc còn lại cho`}
            </FieldLabel>
            <Select
              value={handover}
              onChange={setHandover}
              disabled={open === 0}
              className="h-11 w-full"
              options={[
                { value: '', label: open === 0 ? t`Không còn việc dở` : t`Chưa giao` },
                ...colleagues.map((c) => ({
                  value: c.id,
                  label: nameOf(c),
                  description:
                    c.barns.length > 0
                      ? t`Chuồng ${{ barns: c.barns.map((b) => barnMark(b.name)).join(', ') }}`
                      : undefined,
                })),
              ]}
            />
          </label>
        </div>

        <div className="flex flex-col gap-2">
          <FieldLabel as="span">
            <Trans>Sau khi xác nhận</Trans>
          </FieldLabel>
          <ul className="m-0 grid list-none gap-2 p-0 sm:grid-cols-2">
            {effects.map((fx) => {
              const Icon = fx.icon;
              return (
                <li
                  key={fx.text}
                  className="flex h-12 items-center gap-3 rounded-xl bg-surface-sunken px-4 text-sm font-semibold text-ink"
                >
                  <Icon className="h-[18px] w-[18px] shrink-0 text-ink-muted" aria-hidden />
                  <span className="truncate">{fx.text}</span>
                </li>
              );
            })}
          </ul>
        </div>
      </div>
    </Dialog>
  );
};
