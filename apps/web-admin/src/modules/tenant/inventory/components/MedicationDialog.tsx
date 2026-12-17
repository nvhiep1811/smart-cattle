import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import type { Medication } from '@/api/tenant/medications';
import { Button } from '@/components/ui/Button';
import { Checkbox } from '@/components/ui/Checkbox';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { FieldLabel, Textarea } from '@/components/ui/Input';
import { TextField } from '@/components/ui/TextField';
import { useSaveMedication } from '@/hooks/queries/tenant/useMedications';
import { useDialogDraft } from '@/hooks/useDialogDraft';

const errorText = (error: unknown) => {
  if (!(error instanceof ApiError)) return t`Không lưu được. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return t`Chỉ chủ trại được sửa danh mục thuốc.`;
  if (error.code === 'PRICE_JUMP_UNCONFIRMED')
    return t`Giá mới lệch hơn 3 lần so với giá đang lưu. Tải lại rồi xác nhận nếu đúng.`;
  if (error.status === 409) return t`Thuốc đã có trong sổ kho nên không đổi được đơn vị.`;
  if (error.status === 400) return t`Kiểm tra lại các ô còn thiếu.`;
  return t`Không lưu được. Thử lại sau.`;
};

/**
 * Thêm / sửa một thuốc, vắc-xin trong danh mục. Its withdrawal days (thời gian phân rã thuốc) are what a sale checks:
 * a cow given it cannot be sold until that many days after the dose. Mounted only while open (the Dialog opens on
 * mount), keyed by the drug so adding and editing never share state.
 */
export const MedicationDialog: React.FC<{ medication?: Medication; onClose: () => void }> = ({
  medication,
  onClose,
}) => {
  const { t } = useLingui();
  const draft = useDialogDraft(`medication:${medication?.id ?? 'new'}`);
  const save = useSaveMedication();
  const [name, setName] = draft.useField('name', medication?.name ?? '');
  const [form, setForm] = draft.useField('form', medication?.dosageForm ?? '');
  const [unit, setUnit] = draft.useField('unit', medication?.unit ?? '');
  const [days, setDays] = draft.useField(
    'days',
    medication != null ? String(medication.withdrawalPeriodDays) : '',
  );
  const [price, setPrice] = draft.useField(
    'price',
    medication != null ? String(medication.referencePrice) : '',
  );
  const [use, setUse] = draft.useField('use', medication?.basicInstructions ?? '');
  const [confirmJump, setConfirmJump] = useState(false);

  // Same unit, price moved more than 3× either way: most likely a typo, so the owner confirms it (server: PATCH guard).
  const oldPrice = medication?.referencePrice ?? 0;
  const typedPrice = price !== '' ? Number(price) : null;
  const isPriceJump =
    medication != null &&
    unit.trim() === medication.unit &&
    oldPrice > 0 &&
    typedPrice != null &&
    (typedPrice > oldPrice * 3 || typedPrice * 3 < oldPrice);
  const oldPriceText = oldPrice.toLocaleString('vi-VN');
  const filled =
    [name, form, unit, days, price, use].every((v) => v.trim() !== '') &&
    (!isPriceJump || confirmJump);
  const canSave = filled && !save.isPending;

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canSave) return;
    try {
      await save.mutateAsync({
        id: medication?.id,
        body: {
          name: name.trim(),
          dosageForm: form.trim(),
          unit: unit.trim(),
          basicInstructions: use.trim(),
          withdrawalPeriodDays: Number(days),
          referencePrice: Number(price),
          status: 'ACTIVE',
          ...(isPriceJump && confirmJump ? { confirmPriceJump: true } : {}),
        },
      });
      draft.clear();
      onClose();
    } catch {
      // Shown in the footer from save.error.
    }
  };

  return (
    <Dialog
      title={medication ? t`Sửa thuốc` : t`Thêm thuốc, vắc-xin`}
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
            {save.isPending ? t`Đang lưu…` : medication ? t`Lưu` : t`Thêm thuốc`}
          </Button>
        </div>
      }
    >
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField
          id="med-name"
          label={t`Tên`}
          required
          maxLength={150}
          value={name}
          onChange={(e) => setName(e.target.value)}
          placeholder={t`Nhập tên thuốc`}
          className="sm:col-span-2"
        />
        <TextField
          id="med-form"
          label={t`Dạng`}
          required
          maxLength={100}
          value={form}
          onChange={(e) => setForm(e.target.value)}
          placeholder={t`Nhập dạng thuốc`}
        />
        <TextField
          id="med-unit"
          label={t`Đơn vị`}
          required
          maxLength={40}
          value={unit}
          onChange={(e) => setUnit(e.target.value)}
          placeholder={t`Nhập đơn vị`}
        />
        <TextField
          id="med-withdrawal"
          label={t`Phân rã thuốc`}
          required
          inputMode="numeric"
          value={days}
          onChange={(e) => setDays(e.target.value.replace(/[^0-9]/g, ''))}
          placeholder="0"
          trailing={
            <span className="text-[13px]">
              <Trans>ngày</Trans>
            </span>
          }
        />
        <TextField
          id="med-price"
          label={t`Giá tham khảo`}
          required
          inputMode="numeric"
          value={price}
          onChange={(e) => setPrice(e.target.value.replace(/[^0-9]/g, ''))}
          placeholder="0"
          trailing={
            <span className="text-[13px]">
              <Trans>đ</Trans>
            </span>
          }
        />
        <div className="flex flex-col gap-1.5 sm:col-span-2">
          <FieldLabel htmlFor="med-use" className="text-xs">
            <Trans>Cách dùng</Trans>
          </FieldLabel>
          <Textarea
            id="med-use"
            rows={2}
            required
            maxLength={2000}
            value={use}
            onChange={(e) => setUse(e.target.value)}
            placeholder={t`Nhập cách dùng`}
          />
        </div>
        {isPriceJump && (
          <div className="rounded-xl border border-warning/40 bg-warning/10 p-3 sm:col-span-2">
            <Checkbox
              checked={confirmJump}
              onChange={(e) => setConfirmJump(e.target.checked)}
              label={t`Giá mới chênh quá 3× so với giá cũ (${oldPriceText} đ). Xác nhận đúng giá này.`}
            />
          </div>
        )}
      </div>
    </Dialog>
  );
};
