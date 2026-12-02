import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { FieldLabel, Textarea } from '@/components/ui/Input';
import { TextField } from '@/components/ui/TextField';
import {
  repriceErrorText,
  useRepriceForm,
  type RepriceForm,
  type RepriceTarget,
} from './repriceForm';

/** The reprice fields: the feed, the range, the new price per unit and the reason. */
export const RepriceFields: React.FC<{ form: RepriceForm; idPrefix: string }> = ({
  form,
  idPrefix,
}) => {
  const { t } = useLingui();
  const unit = form.target.unit;
  return (
    <div className="grid gap-4 sm:grid-cols-2">
      <div className="rounded-xl border border-line bg-surface-sunken/60 px-3.5 py-2.5 sm:col-span-2">
        <p className="m-0 text-[14px] font-semibold text-ink">{form.target.feedTypeName}</p>
        <p className="m-0 mt-0.5 text-[12px] text-ink-muted">
          <Trans>
            Bản ghi sai giá được thay bằng bản ghi mới, tồn kho giữ nguyên. Giá trong Kho cũng đổi
            theo, để các lần cho ăn sau ghi đúng giá.
          </Trans>
        </p>
      </div>

      <TextField
        id={`${idPrefix}-from`}
        label={t`Từ ngày`}
        type="date"
        required
        value={form.fromDay}
        onChange={(e) => form.setFromDay(e.target.value)}
      />
      <TextField
        id={`${idPrefix}-to`}
        label={t`Đến trước ngày`}
        type="date"
        required
        value={form.toDay}
        onChange={(e) => form.setToDay(e.target.value)}
      />

      <TextField
        id={`${idPrefix}-price`}
        label={t`Đơn giá mới (đ/${unit})`}
        required
        inputMode="numeric"
        value={form.unitPrice}
        onChange={(e) => form.setUnitPrice(e.target.value.replace(/[^0-9]/g, ''))}
        placeholder={t`Nhập giá`}
        className="sm:col-span-2"
      />

      <div className="flex flex-col gap-1.5 sm:col-span-2">
        <FieldLabel htmlFor={`${idPrefix}-reason`} className="text-xs">
          <Trans>Lý do điều chỉnh (ít nhất 5 ký tự)</Trans>
        </FieldLabel>
        <Textarea
          id={`${idPrefix}-reason`}
          rows={2}
          required
          minLength={5}
          maxLength={1000}
          value={form.reason}
          onChange={(e) => form.setReason(e.target.value)}
          placeholder={t`Nhập lý do`}
        />
      </div>
    </div>
  );
};

/** The reprice form in its own dialog — for the FCR panel's "Sửa giá", where no other dialog is open. */
export const RepriceFeedLogsDialog: React.FC<{
  target: RepriceTarget;
  onClose: () => void;
}> = ({ target, onClose }) => {
  const { t } = useLingui();
  const form = useRepriceForm(target, onClose);

  return (
    <Dialog
      title={t`Sửa giá bản ghi cho ăn`}
      onClose={onClose}
      width="520px"
      height="min(540px, calc(100dvh - 32px))"
      as="form"
      onSubmit={(e) => void form.submit(e)}
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          {form.error != null && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {repriceErrorText(form.error)}
            </p>
          )}
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          <Button type="submit" variant="brand" size="compact" disabled={!form.canSave}>
            {form.pending ? t`Đang cập nhật…` : t`Lưu giá mới`}
          </Button>
        </div>
      }
    >
      <RepriceFields form={form} idPrefix="rp" />
    </Dialog>
  );
};
