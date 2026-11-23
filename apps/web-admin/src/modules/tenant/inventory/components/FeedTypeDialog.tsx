import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import type { StockItem } from '@/api/tenant/inventory';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { TextField } from '@/components/ui/TextField';
import { useSaveFeedType } from '@/hooks/queries/tenant/useFeedTypes';

const errorText = (error: unknown) => {
  if (!(error instanceof ApiError)) return t`Không lưu được. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return t`Chỉ chủ trại được sửa danh mục thức ăn.`;
  if (error.status === 409) return t`Thức ăn đã được ghi cho ăn nên không đổi được đơn vị.`;
  if (error.status === 400) return t`Kiểm tra lại các ô còn thiếu.`;
  return t`Không lưu được. Thử lại sau.`;
};

const digits = (v: string) => v.replace(/[^0-9]/g, '');
const decimal = (v: string) => v.replace(/[^0-9.,]/g, '');
const number = (v: string) => Number(v.replace(',', '.'));

/**
 * Thêm / sửa một loại thức ăn: its unit (bao, kg…), how many kg one unit holds (so feed and FCR read in kg) and the
 * price of one unit. A feeding copies that price when it is recorded, so the lot's feed cost is the bags fed × the
 * bag price of that day. Mounted only while open, keyed by the feed.
 */
export const FeedTypeDialog: React.FC<{ item?: StockItem; onClose: () => void }> = ({
  item,
  onClose,
}) => {
  const { t } = useLingui();
  const save = useSaveFeedType();
  const [name, setName] = useState(item?.name ?? '');
  const [unit, setUnit] = useState(item?.unit ?? 'bao');
  const [kg, setKg] = useState(item?.kgPerUnit != null ? String(item.kgPerUnit) : '');
  const [price, setPrice] = useState(
    item?.referencePrice != null ? String(item.referencePrice) : '',
  );

  const isKg = unit.trim().toLowerCase() === 'kg';
  const kgPerUnit = isKg ? 1 : kg.trim() === '' ? null : number(kg);
  const filled =
    name.trim() !== '' &&
    unit.trim() !== '' &&
    price !== '' &&
    (kgPerUnit == null || kgPerUnit > 0);
  const canSave = filled && !save.isPending;
  const perKg = kgPerUnit && price !== '' ? Number(price) / kgPerUnit : null;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSave) return;
    try {
      if (item) {
        // Only what changed: a feed already fed cannot change its unit, and sending it unchanged is refused too.
        const patch = {
          ...(name.trim() !== item.name ? { name: name.trim() } : {}),
          ...(unit.trim() !== item.unit
            ? { unit: unit.trim(), kgPerUnit, referencePrice: Number(price) }
            : {}),
          ...(unit.trim() === item.unit && kgPerUnit !== (item.kgPerUnit ?? null)
            ? { kgPerUnit }
            : {}),
          ...(Number(price) !== item.referencePrice ? { referencePrice: Number(price) } : {}),
        };
        if (Object.keys(patch).length > 0) await save.mutateAsync({ id: item.itemId, patch });
      } else {
        await save.mutateAsync({
          create: {
            name: name.trim(),
            unit: unit.trim(),
            kgPerUnit,
            referencePrice: Number(price),
            status: 'ACTIVE',
          },
        });
      }
      onClose();
    } catch {
      // Shown in the footer from save.error.
    }
  };

  return (
    <Dialog
      title={item ? t`Sửa thức ăn` : t`Thêm thức ăn`}
      onClose={onClose}
      width="520px"
      as="form"
      onSubmit={(e) => void submit(e)}
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          {save.error != null && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {errorText(save.error)}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!canSave}>
            {save.isPending ? t`Đang lưu…` : item ? t`Lưu` : t`Thêm thức ăn`}
          </Button>
        </div>
      }
    >
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField
          id="feed-name"
          label={t`Tên`}
          required
          maxLength={150}
          value={name}
          onChange={(e) => setName(e.target.value)}
          placeholder={t`Cám hỗn hợp tăng trọng`}
          className="sm:col-span-2"
        />
        <TextField
          id="feed-unit"
          label={t`Đơn vị`}
          required
          maxLength={40}
          value={unit}
          onChange={(e) => setUnit(e.target.value)}
          placeholder="bao"
        />
        <TextField
          id="feed-kg"
          label={t`Nặng 1 ${unit.trim() || t`đơn vị`}`}
          inputMode="decimal"
          disabled={isKg}
          value={isKg ? '1' : kg}
          onChange={(e) => setKg(decimal(e.target.value))}
          placeholder="25"
          trailing={<span className="text-[13px]">kg</span>}
        />
        <TextField
          id="feed-price"
          label={t`Giá 1 ${unit.trim() || t`đơn vị`}`}
          required
          inputMode="numeric"
          value={price}
          onChange={(e) => setPrice(digits(e.target.value))}
          placeholder="312500"
          trailing={
            <span className="text-[13px]">
              <Trans>đ</Trans>
            </span>
          }
          className="sm:col-span-2"
        />
        {perKg != null && !isKg && (
          <p className="m-0 text-[13px] text-ink-muted tabular-nums sm:col-span-2">
            {t`≈ ${Math.round(perKg).toLocaleString('vi-VN')} đ/kg`}
          </p>
        )}
      </div>
    </Dialog>
  );
};
