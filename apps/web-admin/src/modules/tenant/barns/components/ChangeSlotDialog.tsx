import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import type { BarnSlots, SlotCattle } from '@/api/tenant/barns';
import { useChangeSlot } from '@/hooks/queries/tenant/useBarns';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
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
  const change = useChangeSlot();
  const [slot, setSlot] = useState<number | null>(null);

  const occupied = barn.cattle
    .filter((c) => c.id !== cow.id && c.slotNo != null)
    .map((c) => c.slotNo as number);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (slot == null) return;
    try {
      await change.mutateAsync({ cattleId: cow.id, slotNo: slot });
      onClose();
    } catch {
      // Shown in the footer from change.error.
    }
  };

  return (
    <Dialog
      title={`Đổi ô cho bò ${cow.code}`}
      description={
        <>
          {barn.name}
          {cow.slotNo != null && ` · đang ở ô ${cow.slotNo}`}
        </>
      }
      onClose={onClose}
      size="md"
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <>
          {change.error != null && (
            <p role="alert" className="m-0 text-xs font-semibold text-danger">
              {errorText(change.error)}
            </p>
          )}
          <div className="ml-auto flex items-center gap-2">
            <Button variant="secondary" size="compact" onClick={closeDialog}>
              Huỷ
            </Button>
            <Button
              type="submit"
              variant="brand"
              size="compact"
              disabled={slot == null || change.isPending}
            >
              {change.isPending
                ? 'Đang đổi…'
                : slot != null
                  ? `Chuyển sang ô ${slot}`
                  : 'Chọn ô trống'}
            </Button>
          </div>
        </>
      }
    >
      <SlotPicker
        label={`Ô trong ${barn.name}`}
        rowCount={barn.layout.rowCount ?? 1}
        slotsPerRow={barn.layout.slotsPerRow ?? barn.capacity}
        occupied={occupied}
        current={cow.slotNo}
        value={slot}
        onChange={setSlot}
      />
    </Dialog>
  );
};
