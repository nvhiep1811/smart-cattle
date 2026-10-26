import React, { useState } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { History } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { BarnSummary, SlotCattle } from '@/api/tenant/barns';
import { useMoveCattle } from '@/hooks/queries/tenant/useBarns';
import { purposeLabel } from '../barnLabels';
import { SlotPicker } from './SlotPicker';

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
  if (!(error instanceof ApiError)) return 'Không chuyển được. Kiểm tra kết nối rồi thử lại.';
  if (error.status === 403) return 'Chỉ chủ trại được chuyển bò.';
  if (error.status === 409)
    return 'Chuồng đích vừa đầy hoặc ô vừa có bò khác. Chọn lại rồi thử lần nữa.';
  if (error.status === 400)
    return 'Thời điểm phải sau lần nhập trại hoặc lần chuyển gần nhất, không ở tương lai; ô phải nằm trong chuồng.';
  return 'Không chuyển được. Thử lại sau.';
};

/** Moves one animal to another barn, with the time, an optional slot and a required reason. */
export const MoveCattleDialog: React.FC<MoveCattleDialogProps> = ({
  cow,
  from,
  barns,
  initialTargetId,
  onClose,
}) => {
  const move = useMoveCattle();
  const [targetId, setTargetId] = useState<string | null>(initialTargetId ?? null);
  const [movedAt, setMovedAt] = useState(localNow);
  const [pickSlot, setPickSlot] = useState(false);
  const [slot, setSlot] = useState<number | null>(null);
  const [reason, setReason] = useState('');

  const target = barns.find((b) => b.id === targetId) ?? null;
  const slotted = target != null && target.layout.layoutType !== 'GROUP';
  const canSave =
    target != null &&
    reason.trim() !== '' &&
    movedAt !== '' &&
    (!pickSlot || !slotted || slot != null) &&
    !move.isPending;

  const choose = (id: string) => {
    setTargetId(id);
    setSlot(null);
  };

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSave || !target) return;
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
      onClose();
    } catch {
      // Shown in the footer from move.error.
    }
  };

  return (
    <Dialog
      title={<>Chuyển bò {cow.code} sang chuồng khác</>}
      description={
        <>
          Đang ở {from.name}
          {cow.slotNo != null && ` · ô ${cow.slotNo}`}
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
          {move.error != null && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {errorText(move.error)}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            Huỷ
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!canSave}>
            {move.isPending
              ? 'Đang chuyển…'
              : target
                ? `Chuyển sang ${target.name}`
                : 'Chọn chuồng đích'}
          </Button>
        </div>
      }
    >
      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-6 py-5">
        <fieldset className="m-0 flex min-w-0 flex-col gap-2 border-0 p-0">
          <legend className="mb-2 p-0 text-xs font-bold leading-4">Chuồng đích</legend>
          <div className="grid grid-cols-2 gap-2">
            {barns.map((b) => {
              const here = b.id === from.id;
              const full = b.occupancy >= b.capacity;
              const inactive = b.status !== 'ACTIVE';
              const blocked = here || full || inactive;
              const on = b.id === targetId;
              const note = here
                ? 'Đang ở chuồng này'
                : inactive
                  ? 'Ngừng dùng'
                  : full
                    ? 'Đã đầy'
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
                      {note ?? purposeLabel(b.layout.purpose) ?? 'Chưa đặt mục đích'}
                    </span>
                    <span className="shrink-0 font-bold tabular-nums">
                      {b.occupancy}/{b.capacity} con
                    </span>
                  </span>
                </label>
              );
            })}
          </div>
        </fieldset>

        <div className="flex flex-col gap-1.5">
          <label htmlFor="moved-at" className="text-xs font-bold leading-4">
            Thời điểm chuyển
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

        {slotted && target && (
          <fieldset className="m-0 flex min-w-0 flex-col gap-2 border-0 p-0">
            <legend className="mb-2 p-0 text-xs font-bold leading-4">Ô trong chuồng mới</legend>
            <div className="grid w-60 grid-cols-2 gap-1 rounded-xl bg-surface-sunken p-1">
              {[
                { key: false, label: 'Tự xếp' },
                { key: true, label: 'Chọn ô' },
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
                  label={`Ô trong ${target.name}`}
                  rowCount={target.layout.rowCount ?? 1}
                  slotsPerRow={target.layout.slotsPerRow ?? target.capacity}
                  occupied={target.occupiedSlots}
                  value={slot}
                  onChange={setSlot}
                />
              </div>
            ) : (
              <p className="m-0 text-xs leading-4 text-ink-muted">Bò vào ô trống có số nhỏ nhất.</p>
            )}
          </fieldset>
        )}

        <div className="flex flex-col gap-1.5">
          <label htmlFor="move-reason" className="text-xs font-bold leading-4">
            Lý do <span className="text-danger">*</span>
          </label>
          <textarea
            id="move-reason"
            required
            maxLength={1000}
            rows={3}
            value={reason}
            onChange={(e) => setReason(e.target.value)}
            placeholder="Ví dụ: Sốt cao, cách ly chờ thú y khám."
            className="resize-none rounded-[10px] border border-line-strong bg-surface px-3 py-2 text-sm text-ink placeholder:text-ink-placeholder focus:border-focus focus:outline-none focus:ring-2 focus:ring-focus/25"
          />
        </div>

        <p className="m-0 flex items-start gap-2 text-xs leading-4 text-ink-muted">
          <History className="mt-px h-3.5 w-3.5 shrink-0" aria-hidden />
          Lịch sử của con bò lưu chuồng cũ, chuồng mới, thời điểm và lý do. Mỗi lần chỉ chuyển được
          một con.
        </p>
      </div>
    </Dialog>
  );
};
