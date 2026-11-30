import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import { updatePlanPrice, type AdminPlan } from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { TextField } from '@/components/ui/TextField';
import { closeDialog } from '@/components/ui/dialogActions';
import { formatNumber, formatVnd } from '@/utils/format';
import { digits, perText } from '../planModel';

// Updates the catalog VND price directly on a paid plan. Paid terms, pending orders and upgrade proration keep their
// own immutable snapshots; future purchases and renewals pick up the new price immediately.

export const RepricePlanDialog: React.FC<{
  plan: AdminPlan;
  onClose: () => void;
  onRepriced: () => void;
}> = ({ plan, onClose, onRepriced }) => {
  const { t } = useLingui();
  const p = plan.plan;
  const [price, setPrice] = useState(p.price > 0 ? String(p.price) : '');
  const parsed = Number(price);
  const valid = price !== '' && Number.isInteger(parsed) && parsed >= 1 && parsed !== p.price;

  const reprice = useMutation({
    mutationFn: () => updatePlanPrice(p.id, plan.version, parsed),
    onSuccess: onRepriced,
  });

  const error = reprice.error
    ? reprice.error instanceof ApiError && reprice.error.status === 409
      ? t`Gói vừa đổi ở nơi khác. Đóng lại rồi thử lần nữa.`
      : reprice.error.message
    : undefined;

  const planName = p.name;
  const currentLine = `${formatVnd(p.price)} ${perText(p.billingPeriodMonths)}`;

  return (
    <Dialog
      title={t`Đổi giá · ${planName}`}
      size="sm"
      as="form"
      onSubmit={(e) => {
        e.preventDefault();
        if (valid && !reprice.isPending) reprice.mutate();
      }}
      onClose={onClose}
      footer={
        <>
          {error && (
            <p role="alert" className="m-0 min-w-0 flex-1 text-[13px] font-semibold text-danger">
              {error}
            </p>
          )}
          <span className="flex-1" />
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            {t`Huỷ`}
          </Button>
          <Button
            type="submit"
            variant="brand"
            size="compact"
            disabled={!valid || reprice.isPending}
          >
            {reprice.isPending ? t`Đang lưu…` : t`Lưu giá mới`}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        <div className="flex items-center justify-between gap-3 rounded-xl bg-surface-sunken px-3.5 py-2.5 text-[13.5px] ring-1 ring-inset ring-line dark:bg-white/8 dark:ring-white/12">
          <span className="text-ink-muted">{t`Giá hiện tại`}</span>
          <b className="tabular-nums text-ink">{currentLine}</b>
        </div>

        <TextField
          id="plan-reprice"
          label={t`Giá mới`}
          inputMode="numeric"
          autoFocus
          value={price ? formatNumber(Number(price)) : ''}
          placeholder="0"
          onChange={(e) => setPrice(digits(e.target.value))}
          trailing={<span className="text-sm opacity-70">₫</span>}
          className="[&_input]:h-11 [&_input]:px-3.5 [&_input]:tabular-nums"
        />

        <ul className="m-0 flex flex-col gap-1.5 pl-4 text-[12.5px] leading-5 text-ink-muted">
          <li>{t`Trại đang trong kỳ đã trả và đơn đang chờ giữ nguyên giá cũ.`}</li>
          <li>{t`Lượt mua mới và kỳ gia hạn tiếp theo áp dụng giá mới ngay sau khi lưu.`}</li>
        </ul>
      </div>
    </Dialog>
  );
};
