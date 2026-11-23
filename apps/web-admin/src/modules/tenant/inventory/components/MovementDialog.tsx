import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import type { StockItem } from '@/api/tenant/inventory';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { FieldLabel, Textarea } from '@/components/ui/Input';
import { Select } from '@/components/ui/Select';
import { TextField } from '@/components/ui/TextField';
import { Checkbox } from '@/components/ui/Checkbox';
import { useSetPrice } from '@/hooks/queries/tenant/useFeedTypes';
import { useBookMovement } from '@/hooks/queries/tenant/useInventory';
import { Segmented } from '@/modules/tenant/barns/components/Segmented';
import { qty } from '../inventoryLabels';

type Mode = 'in' | 'out';
type OutKind = 'ISSUE' | 'LOSS';

const pad = (n: number) => String(n).padStart(2, '0');
/** Now as a local "YYYY-MM-DDTHH:mm" for datetime-local inputs. */
const localNow = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

const errorText = (error: unknown) => {
  if (!(error instanceof ApiError)) return t`Không ghi được. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return t`Chỉ chủ trại được ghi sổ kho.`;
  if (error.status === 404) return t`Mặt hàng không còn trong trại.`;
  if (error.status === 400) return t`Kiểm tra lại số lượng và thời điểm (không ở tương lai).`;
  return t`Không ghi được. Thử lại sau.`;
};

/**
 * Books one movement: a receipt ("Nhập kho", with its unit price) or an issue / loss ("Ghi xuất, hao hụt").
 * The quantity is in the item's own unit. A receipt at a new price can also become the price feedings and treatments
 * are costed at from now on (the item's reference price); records already made keep theirs.
 */
export const MovementDialog: React.FC<{
  mode: Mode;
  items: StockItem[];
  /** Pre-selected item and quantity, e.g. from a buying suggestion. */
  itemId?: string;
  quantity?: number;
  onClose: () => void;
}> = ({ mode, items, itemId: initialItem, quantity: initialQty, onClose }) => {
  const { t } = useLingui();
  const book = useBookMovement();
  const setPrice = useSetPrice();
  const [reprice, setReprice] = useState(true);
  // Booked but the price not yet changed: a retry only sets the price, never books twice.
  const [booked, setBooked] = useState(false);
  const [itemId, setItemId] = useState(initialItem ?? items[0]?.itemId ?? '');
  const [kind, setKind] = useState<OutKind>('ISSUE');
  const [amount, setAmount] = useState(initialQty != null ? String(initialQty) : '');
  const [price, setPriceText] = useState('');
  const [at, setAt] = useState(localNow);
  const [note, setNote] = useState('');

  const item = items.find((i) => i.itemId === itemId);
  const number = (v: string) => Number(v.replace(',', '.'));
  const canSave =
    !!item && number(amount) > 0 && at !== '' && !book.isPending && !setPrice.isPending;
  const newPrice =
    mode === 'in' && item && price !== '' && number(price) !== item.referencePrice
      ? number(price)
      : null;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSave || !item) return;
    try {
      if (!booked) {
        await book.mutateAsync({
          kind: item.kind,
          itemId: item.itemId,
          movement: mode === 'in' ? 'RECEIPT' : kind,
          quantity: number(amount),
          ...(mode === 'in' && price !== '' ? { unitPrice: number(price) } : {}),
          occurredAt: `${at}:00`,
          ...(note.trim() ? { note: note.trim() } : {}),
        });
        setBooked(true);
      }
      if (newPrice != null && reprice) {
        await setPrice.mutateAsync({ kind: item.kind, id: item.itemId, price: newPrice });
      }
      onClose();
    } catch {
      // Shown in the footer from book.error.
    }
  };

  return (
    <Dialog
      title={mode === 'in' ? t`Nhập kho` : t`Ghi xuất, hao hụt`}
      description={
        item
          ? item.onHand != null
            ? t`Tồn hiện tại: ${qty(item.onHand)} ${item.unit}`
            : t`Tồn hiện tại: chưa có số tồn`
          : undefined
      }
      onClose={onClose}
      width="520px"
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          {book.error != null && !booked && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {errorText(book.error)}
            </p>
          )}
          {setPrice.error != null && booked && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {t`Đã nhập kho, nhưng chưa đổi được giá tính chi phí. Bấm lại để thử.`}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!canSave}>
            {book.isPending || setPrice.isPending
              ? t`Đang ghi…`
              : booked
                ? t`Đổi giá`
                : mode === 'in'
                  ? t`Nhập kho`
                  : t`Ghi sổ`}
          </Button>
        </div>
      }
    >
      <div className="grid gap-4 sm:grid-cols-2">
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel htmlFor="mv-item" className="text-xs">
            <Trans>Mặt hàng</Trans>
          </FieldLabel>
          <Select
            id="mv-item"
            value={itemId}
            onChange={setItemId}
            options={items.map((i) => ({
              value: i.itemId,
              label: i.name,
              description: i.kind === 'FEED' ? t`Thức ăn` : t`Thuốc, vắc-xin`,
            }))}
          />
        </div>
        {mode === 'out' && (
          <div className="flex flex-col gap-1.5 sm:col-span-2">
            <FieldLabel as="span" className="text-xs">
              <Trans>Loại</Trans>
            </FieldLabel>
            <Segmented
              name="mv-kind"
              value={kind}
              onChange={setKind}
              options={[
                { key: 'ISSUE', label: t`Xuất dùng` },
                { key: 'LOSS', label: t`Hao hụt` },
              ]}
            />
          </div>
        )}
        <TextField
          id="mv-qty"
          label={t`Số lượng${item ? ` (${item.unit})` : ''}`}
          required
          inputMode="decimal"
          value={amount}
          onChange={(e) => setAmount(e.target.value.replace(/[^0-9.,]/g, ''))}
          placeholder="0"
        />
        {mode === 'in' ? (
          <TextField
            id="mv-price"
            label={t`Đơn giá (đ${item ? `/${item.unit}` : ''})`}
            inputMode="numeric"
            value={price}
            onChange={(e) => setPriceText(e.target.value.replace(/[^0-9]/g, ''))}
            placeholder={item ? String(item.referencePrice) : ''}
          />
        ) : (
          <span className="hidden sm:block" />
        )}
        {newPrice != null && item && (
          <Checkbox
            className="sm:col-span-2"
            checked={reprice}
            onChange={(e) => setReprice(e.target.checked)}
            label={t`Tính chi phí từ nay theo giá này (đang tính ${(item.referencePrice ?? 0).toLocaleString('vi-VN')} đ/${item.unit})`}
          />
        )}
        <TextField
          id="mv-at"
          label={t`Thời điểm`}
          required
          type="datetime-local"
          max={localNow()}
          value={at}
          onChange={(e) => setAt(e.target.value)}
          className="sm:col-span-2"
        />
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel htmlFor="mv-note" className="text-xs">
            <Trans>Ghi chú</Trans>
          </FieldLabel>
          <Textarea
            id="mv-note"
            rows={2}
            maxLength={1000}
            value={note}
            onChange={(e) => setNote(e.target.value)}
            placeholder={mode === 'in' ? t`Nhà cung cấp, số phiếu…` : t`Lý do: chuột cắn, ẩm mốc…`}
          />
        </div>
      </div>
    </Dialog>
  );
};
