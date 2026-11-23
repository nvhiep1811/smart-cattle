import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';

/**
 * A status change that must say why (lock or unlock an account, suspend or reopen a farm): one line of consequence,
 * a required reason kept in the audit history, and the server's refusal shown in place.
 */
export const ReasonDialog: React.FC<{
  title: string;
  consequence: string;
  confirmLabel: string;
  danger?: boolean;
  pending: boolean;
  error: unknown;
  onConfirm: (reason: string) => void;
  onClose: () => void;
}> = ({ title, consequence, confirmLabel, danger, pending, error, onConfirm, onClose }) => {
  const { t } = useLingui();
  const [reason, setReason] = useState('');
  const trimmed = reason.trim();
  const message = !error
    ? undefined
    : error instanceof ApiError && error.status === 409
      ? error.code === 'SUBSCRIPTION_LIMIT_EXCEEDED'
        ? t`Trại của người này đã hết chỗ nhân viên theo gói. Nâng gói hoặc bớt nhân viên trước.`
        : t`Thông tin vừa đổi ở nơi khác. Đóng lại rồi thử lần nữa.`
      : error instanceof Error
        ? error.message
        : t`Chưa lưu được. Thử lại.`;

  return (
    <Dialog
      title={title}
      size="sm"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        if (trimmed && !pending) onConfirm(trimmed);
      }}
      onClose={onClose}
      footer={
        <>
          {message && (
            <p role="alert" className="m-0 min-w-0 flex-1 text-[13px] font-semibold text-danger">
              {message}
            </p>
          )}
          <span className="flex-1" />
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            {t`Huỷ`}
          </Button>
          <Button
            type="submit"
            variant={danger ? 'danger' : 'brand'}
            size="compact"
            disabled={!trimmed || pending}
          >
            {confirmLabel}
          </Button>
        </>
      }
    >
      <p className="m-0 mb-4 text-[14px] leading-[21px] text-ink">{consequence}</p>
      <label htmlFor="status-reason" className="mb-1.5 block text-xs font-bold text-ink">
        {t`Lý do`}
      </label>
      <textarea
        id="status-reason"
        required
        rows={3}
        maxLength={500}
        value={reason}
        autoFocus
        onChange={(e) => setReason(e.target.value)}
        placeholder={t`Ghi lý do, lưu vào lịch sử thao tác`}
        className="w-full resize-none rounded-[10px] border border-line bg-field px-3 py-2.5 text-[14px] text-ink outline-none placeholder:text-ink-placeholder focus:border-brand focus:ring-2 focus:ring-brand/20"
      />
    </Dialog>
  );
};
