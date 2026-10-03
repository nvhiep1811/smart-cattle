import React, { useEffect, useRef, useState } from 'react';
import { X } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { BarnSlots, SlotCattle } from '@/api/tenant/barns';
import { useChangeSlot } from '@/hooks/queries/tenant/useBarns';
import { SlotPicker } from './SlotPicker';

interface ChangeSlotDialogProps {
  cow: SlotCattle;
  barn: BarnSlots;
  onClose: () => void;
}

const errorText = (error: unknown) =>
  error instanceof ApiError && error.status === 409
    ? 'Ô này vừa có bò khác. Chọn ô khác.'
    : error instanceof ApiError && error.status === 403
      ? 'Chỉ chủ trại được đổi ô.'
      : 'Không đổi được ô. Thử lại sau.';

/** Moves an animal to another free slot of its own barn. */
export const ChangeSlotDialog: React.FC<ChangeSlotDialogProps> = ({ cow, barn, onClose }) => {
  const dialog = useRef<HTMLDialogElement>(null);
  const change = useChangeSlot();
  const [slot, setSlot] = useState<number | null>(null);

  useEffect(() => {
    dialog.current?.showModal();
  }, []);

  const occupied = barn.cattle
    .filter((c) => c.id !== cow.id && c.slotNo != null)
    .map((c) => c.slotNo as number);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (slot == null) return;
    try {
      await change.mutateAsync({ cattleId: cow.id, slotNo: slot });
      dialog.current?.close();
    } catch {
      // Shown in the footer from change.error.
    }
  };

  return (
    <dialog
      ref={dialog}
      onClose={onClose}
      aria-labelledby="change-slot-h"
      className="m-auto max-h-[calc(100dvh-32px)] w-[min(560px,calc(100vw-32px))] overflow-hidden rounded-[20px] border border-line bg-surface p-0 text-ink shadow-[0_32px_64px_-24px_rgba(0,0,0,0.45)] backdrop:bg-black/40"
    >
      <form onSubmit={(e) => void submit(e)} className="flex max-h-[calc(100dvh-32px)] flex-col">
        <header className="flex shrink-0 items-start justify-between gap-4 border-b border-line px-6 pb-4 pt-5">
          <div className="flex min-w-0 flex-col gap-0.5">
            <h2
              id="change-slot-h"
              className="m-0 text-xl font-black leading-[26px] tracking-[-0.02em]"
            >
              Đổi ô cho bò {cow.code}
            </h2>
            <span className="truncate text-[13px] leading-[18px] text-ink-muted">
              {barn.name}
              {cow.slotNo != null && ` · đang ở ô ${cow.slotNo}`}
            </span>
          </div>
          <button
            type="button"
            aria-label="Đóng"
            onClick={() => dialog.current?.close()}
            className="flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-[10px] text-ink-muted hover:bg-surface-sunken hover:text-ink"
          >
            <X className="h-[18px] w-[18px]" aria-hidden />
          </button>
        </header>
        <div className="min-h-0 flex-1 overflow-y-auto px-6 py-5">
          <SlotPicker
            label={`Ô trong ${barn.name}`}
            rowCount={barn.layout.rowCount ?? 1}
            slotsPerRow={barn.layout.slotsPerRow ?? barn.capacity}
            occupied={occupied}
            current={cow.slotNo}
            value={slot}
            onChange={setSlot}
          />
        </div>
        <footer className="flex shrink-0 items-center justify-end gap-2 border-t border-line px-6 py-3.5">
          {change.error != null && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {errorText(change.error)}
            </p>
          )}
          <button
            type="button"
            onClick={() => dialog.current?.close()}
            className="h-9 cursor-pointer rounded-[10px] border border-line-strong px-3.5 text-[13px] font-bold text-ink hover:bg-surface-sunken"
          >
            Huỷ
          </button>
          <button
            type="submit"
            disabled={slot == null || change.isPending}
            className="h-9 cursor-pointer rounded-[10px] bg-brand px-4 text-[13px] font-bold text-on-brand hover:enabled:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-50"
          >
            {change.isPending
              ? 'Đang đổi…'
              : slot != null
                ? `Chuyển sang ô ${slot}`
                : 'Chọn ô trống'}
          </button>
        </footer>
      </form>
    </dialog>
  );
};
