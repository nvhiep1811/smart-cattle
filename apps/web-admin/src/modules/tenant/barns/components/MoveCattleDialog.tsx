import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { History, Layers } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { BarnSummary, SlotCattle } from '@/api/tenant/barns';
import { useAssignMove, useBarnHerd, useMoveCattle } from '@/hooks/queries/tenant/useBarns';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { Select } from '@/components/ui/Select';
import { Segmented } from './Segmented';
import { purposeLabel } from '../barnLabels';
import { SlotPicker } from './SlotPicker';
import { moveFrom, moveTitle } from '@/modules/tenant/tasks/taskLabels';
import { lotBarnIds } from '@/api/tenant/herd';
import { useDialogDraft } from '@/hooks/useDialogDraft';

interface MoveCattleDialogProps {
  cow: SlotCattle;
  from: BarnSummary;
  barns: BarnSummary[];
  /** Preselected target, e.g. the isolation barn. */
  initialTargetId?: string;
  onClose: () => void;
}

const pad = (n: number) => String(n).padStart(2, '0');

/** Now as a datetime-local value, to the minute. */
const localNow = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

const errorText = (error: unknown) => {
  if (!(error instanceof ApiError)) return t`Không chuyển được. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return t`Chỉ chủ trại được chuyển bò.`;
  if (error.code === 'BARN_HELD_BY_OTHER_LOT')
    return t`Chuồng đến đang có lô khác. Chọn chuồng của lô này hoặc chuồng trống.`;
  if (error.status === 409)
    return t`Chuồng đích vừa đầy hoặc ô vừa có bò khác. Chọn lại rồi thử lần nữa.`;
  if (error.status === 400)
    return t`Thời điểm phải sau lần nhập trại hoặc lần chuyển gần nhất, không ở tương lai; ô phải nằm trong chuồng.`;
  return t`Không chuyển được. Thử lại sau.`;
};

/** The next half hour from now, as a datetime-local value: a handed-out move never starts in the past. */
const nextSlot = () => {
  const d = new Date();
  d.setMinutes(d.getMinutes() < 30 ? 30 : 60, 0, 0);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

type Mode = 'assign' | 'record';

/**
 * Moves one animal to another barn, two ways: the owner hands the move to a worker (the cow moves when the owner
 * accepts the handed-in work, at the time it was handed in; a refusal leaves it where it was), or records a move the
 * owner already made, with the time and a required reason.
 */
export const MoveCattleDialog: React.FC<MoveCattleDialogProps> = ({
  cow,
  from,
  barns,
  initialTargetId,
  onClose,
}) => {
  const { t } = useLingui();
  const move = useMoveCattle();
  const assign = useAssignMove();
  const workers = useWorkers();
  const herd = useBarnHerd();
  const draft = useDialogDraft(`move-cattle:${cow.id}`);
  const [mode, setMode] = draft.useField<Mode>('mode', 'assign');
  const [workerId, setWorkerId] = draft.useField('workerId', '');
  const [startAt, setStartAt] = draft.useField('startAt', nextSlot);
  const active = (workers.data?.items ?? []).filter((w) => w.state === 'ACTIVE');
  const [targetId, setTargetId] = draft.useField<string | null>(
    'targetId',
    initialTargetId ?? null,
  );
  const [movedAt, setMovedAt] = draft.useField('movedAt', localNow);
  const [pickSlot, setPickSlot] = useState(false);
  const [slot, setSlot] = useState<number | null>(null);
  const [reason, setReason] = draft.useField('reason', '');

  const target = barns.find((b) => b.id === targetId) ?? null;
  // A barn holds one lot: the target barn's lot takes the animal; isolation keeps it in its own lot.
  const lots = herd.data?.lots ?? [];
  const lotIn = (barnId: string) =>
    lots.find((l) => l.status === 'ACTIVE' && lotBarnIds(l).includes(barnId));
  const currentId = herd.data?.cattle.find((c) => c.id === cow.id)?.productionBatchId ?? null;
  const current = lots.find((l) => l.id === currentId);
  const isolation = (b: BarnSummary) => b.layout.purpose === 'ISOLATION';
  // 1 chuồng = 1 lô (#22): the cow keeps its lot. It may go to a barn of that lot or an empty barn no lot holds and no
  // intake waits on (the barn then joins the lot); isolation keeps it in its lot. Another lot's barn is refused (409).
  const heldElsewhere = (b: BarnSummary) =>
    !isolation(b) && (b.lotId != null ? b.lotId !== currentId : b.occupancy > 0 || b.intakePending);
  const lotLine = !target
    ? null
    : isolation(target)
      ? current && t`Vẫn thuộc ${{ currentName: current.name }} trong lúc cách ly`
      : target.lotId == null && current
        ? t`${{ currentName: current.name }} thêm chuồng này`
        : null;
  const slotted = target != null && target.layout.layoutType !== 'GROUP';
  const canSave =
    mode === 'assign'
      ? target != null && workerId !== '' && startAt !== '' && !assign.isPending
      : target != null &&
        reason.trim() !== '' &&
        movedAt !== '' &&
        (!pickSlot || !slotted || slot != null) &&
        !move.isPending;
  const failed = mode === 'assign' ? assign.error : move.error;
  const busy = mode === 'assign' ? assign.isPending : move.isPending;

  const choose = (id: string) => {
    setTargetId(id);
    setSlot(null);
  };

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSave || !target) return;
    if (mode === 'assign') {
      const end = new Date(new Date(`${startAt}:00`).getTime() + 30 * 60_000);
      const until = `${end.getFullYear()}-${pad(end.getMonth() + 1)}-${pad(end.getDate())}T${pad(end.getHours())}:${pad(end.getMinutes())}:00`;
      try {
        await assign.mutateAsync({
          cattleId: cow.id,
          toBarnId: target.id,
          task: {
            title: moveTitle([cow.code], target.name),
            description: moveFrom([from.name], reason),
            scheduledAt: `${startAt}:00`,
            busyUntil: until,
            dueAt: until,
            priority: 'NORMAL',
            assignedMembershipId: workerId,
          },
        });
        draft.clear();
        onClose();
      } catch {
        // Shown in the footer.
      }
      return;
    }
    try {
      await move.mutateAsync({
        cattleId: cow.id,
        body: {
          toBarnId: target.id,
          movedAt: `${movedAt}:00`,
          reason: reason.trim(),
          ...(slotted && pickSlot && slot != null ? { slotNo: slot } : {}),
        },
      });
      draft.clear();
      onClose();
    } catch {
      // Shown in the footer from move.error.
    }
  };

  return (
    <Dialog
      title={
        <>
          <Trans>Chuyển bò</Trans> {cow.code} <Trans>sang chuồng khác</Trans>
        </>
      }
      description={
        <>
          <Trans>Đang ở</Trans> {from.name}
          {cow.slotNo != null && t` · ô ${{ slot: cow.slotNo }}`}
        </>
      }
      onClose={onClose}
      width="640px"
      height="min(720px, calc(100dvh - 32px))"
      as="form"
      onSubmit={(e) => void submit(e)}
      bodyFlush
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          {failed != null && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {errorText(failed)}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!canSave}>
            {busy
              ? mode === 'assign'
                ? t`Đang giao…`
                : t`Đang chuyển…`
              : !target
                ? t`Chọn chuồng đích`
                : mode === 'assign'
                  ? t`Giao chuyển sang ${{ targetName: target.name }}`
                  : t`Ghi đã chuyển sang ${{ targetName: target.name }}`}
          </Button>
        </div>
      }
    >
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-6 py-5">
        <Segmented
          name="move-mode"
          value={mode}
          onChange={setMode}
          options={[
            { key: 'assign', label: t`Giao nhân viên chuyển` },
            { key: 'record', label: t`Tôi đã chuyển, ghi lại` },
          ]}
        />
        <fieldset className="m-0 flex min-w-0 flex-col gap-2 border-0 p-0">
          <legend className="mb-2 p-0 text-xs font-bold leading-4">
            <Trans>Chuồng đích</Trans>
          </legend>
          <div className="grid grid-cols-2 gap-2">
            {barns.map((b) => {
              const here = b.id === from.id;
              const full = b.occupancy >= b.capacity;
              const inactive = b.status !== 'ACTIVE';
              const other = !here && heldElsewhere(b);
              const blocked = here || full || inactive || other;
              const on = b.id === targetId;
              const note = here
                ? t`Đang ở chuồng này`
                : inactive
                  ? t`Ngừng dùng`
                  : other
                    ? b.lotId == null && b.occupancy === 0
                      ? t`Chờ nhập bò`
                      : t`Lô khác`
                    : full
                      ? t`Đã đầy`
                      : null;
              return (
                <label
                  key={b.id}
                  className={`flex min-w-0 flex-col gap-0.5 rounded-xl border px-3.5 py-2.5 has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-focus ${
                    on
                      ? 'border-brand bg-[color-mix(in_srgb,var(--color-brand)_10%,var(--color-surface))] shadow-[0_0_0_1px_var(--color-brand)]'
                      : blocked
                        ? 'cursor-not-allowed border-line bg-surface-sunken opacity-60'
                        : 'cursor-pointer border-line hover:border-line-strong'
                  }`}
                >
                  <input
                    type="radio"
                    name="target-barn"
                    value={b.id}
                    checked={on}
                    disabled={blocked}
                    onChange={() => choose(b.id)}
                    className="sr-only"
                  />
                  <span className="truncate text-[13px] font-extrabold leading-[18px]">
                    {b.name}
                  </span>
                  <span className="flex items-center justify-between gap-2 text-xs leading-4 text-ink-muted">
                    <span className="truncate">
                      {note ??
                        (isolation(b) ? null : lotIn(b.id)?.name) ??
                        purposeLabel(b.layout.purpose) ??
                        t`Chưa đặt mục đích`}
                    </span>
                    <span className="shrink-0 font-bold tabular-nums">
                      {b.occupancy}/{b.capacity} {t`con`}
                    </span>
                  </span>
                </label>
              );
            })}
          </div>
          {lotLine && (
            <p className="m-0 flex items-center gap-1.5 text-xs font-semibold text-ink-muted">
              <Layers className="h-3.5 w-3.5" aria-hidden />
              {lotLine}
            </p>
          )}
        </fieldset>

        {mode === 'assign' && (
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="flex min-w-0 flex-col gap-1.5">
              <label htmlFor="move-worker" className="text-xs font-bold leading-4">
                <Trans>Người chuyển</Trans>
              </label>
              <Select
                id="move-worker"
                value={workerId}
                onChange={setWorkerId}
                placeholder={workers.isLoading ? t`Đang tải nhân viên…` : t`Chọn nhân viên`}
                options={active.map((w) => ({
                  value: w.id,
                  label: w.farmDisplayName || w.displayName || w.username,
                  description: w.employeeCode ?? undefined,
                }))}
              />
            </div>
            <div className="flex min-w-0 flex-col gap-1.5">
              <label htmlFor="move-start" className="text-xs font-bold leading-4">
                <Trans>Bắt đầu</Trans>
              </label>
              <input
                id="move-start"
                type="datetime-local"
                required
                min={localNow()}
                value={startAt}
                onChange={(e) => setStartAt(e.target.value)}
                className="h-10 rounded-[10px] border border-line-strong bg-surface px-3 text-sm font-semibold text-ink focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25"
              />
            </div>
          </div>
        )}

        {mode === 'record' && (
          <div className="flex flex-col gap-1.5">
            <label htmlFor="moved-at" className="text-xs font-bold leading-4">
              <Trans>Thời điểm chuyển</Trans>
            </label>
            <input
              id="moved-at"
              type="datetime-local"
              required
              max={localNow()}
              value={movedAt}
              onChange={(e) => setMovedAt(e.target.value)}
              className="h-[38px] w-60 rounded-[10px] border border-line-strong bg-surface px-3 text-sm font-semibold text-ink focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25"
            />
          </div>
        )}

        {mode === 'record' && slotted && target && (
          <fieldset className="m-0 flex min-w-0 flex-col gap-2 border-0 p-0">
            <legend className="mb-2 p-0 text-xs font-bold leading-4">
              <Trans>Ô trong chuồng mới</Trans>
            </legend>
            <div className="grid w-60 grid-cols-2 gap-1 rounded-xl bg-surface-sunken p-1">
              {[
                { key: false, label: t`Tự xếp` },
                { key: true, label: t`Chọn ô` },
              ].map((o) => (
                <label
                  key={o.label}
                  className={`flex h-8 cursor-pointer items-center justify-center rounded-[9px] text-[13px] has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-focus ${
                    pickSlot === o.key
                      ? 'bg-surface font-extrabold text-ink shadow-[0_1px_2px_rgba(0,0,0,0.12),0_0_0_1px_var(--color-line)]'
                      : 'font-semibold text-ink-muted hover:text-ink'
                  }`}
                >
                  <input
                    type="radio"
                    name="slot-mode"
                    checked={pickSlot === o.key}
                    onChange={() => setPickSlot(o.key)}
                    className="sr-only"
                  />
                  {o.label}
                </label>
              ))}
            </div>
            {pickSlot ? (
              <div className="max-h-48 overflow-y-auto rounded-xl border border-line p-3">
                <SlotPicker
                  label={t`Ô trong ${{ targetName: target.name }}`}
                  rowCount={target.layout.rowCount ?? 1}
                  slotsPerRow={target.layout.slotsPerRow ?? target.capacity}
                  occupied={target.occupiedSlots}
                  value={slot}
                  onChange={setSlot}
                />
              </div>
            ) : (
              <p className="m-0 text-xs leading-4 text-ink-muted">
                <Trans>Bò vào ô trống có số nhỏ nhất.</Trans>
              </p>
            )}
          </fieldset>
        )}

        <div className="flex flex-col gap-1.5">
          <label htmlFor="move-reason" className="text-xs font-bold leading-4">
            {mode === 'record' ? (
              <Trans>
                Lý do <span className="text-danger">*</span>
              </Trans>
            ) : (
              <Trans>Ghi chú cho người chuyển</Trans>
            )}
          </label>
          <textarea
            id="move-reason"
            required={mode === 'record'}
            maxLength={1000}
            rows={3}
            value={reason}
            onChange={(e) => setReason(e.target.value)}
            placeholder={t`Nhập ghi chú`}
            className="resize-none rounded-[10px] border border-line-strong bg-surface px-3 py-2 text-sm text-ink placeholder:text-ink-placeholder focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25"
          />
        </div>

        <p className="m-0 flex items-start gap-2 text-xs leading-4 text-ink-muted">
          <History className="mt-px h-3.5 w-3.5 shrink-0" aria-hidden />

          {mode === 'assign' ? (
            <Trans>
              Nhân viên chuyển xong và gửi lại, bò sang chuồng mới khi bạn duyệt. Không duyệt thì bò
              ở lại chuồng cũ.
            </Trans>
          ) : (
            <Trans>
              Lịch sử của con bò lưu chuồng cũ, chuồng mới, thời điểm và lý do. Mỗi lần chỉ chuyển
              được một con.
            </Trans>
          )}
        </p>
      </div>
    </Dialog>
  );
};
