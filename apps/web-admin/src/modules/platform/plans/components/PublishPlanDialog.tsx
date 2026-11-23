import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { Eye, Lock, Rocket } from 'lucide-react';
import type { AdminPlan } from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { formatVnd } from '@/utils/format';
import { itemOf, perText, previewAction, type Limits } from '../planModel';
import { PriceCard } from '@/components/domain/PriceCard';

// Design: "SmartCattle Super Admin" · A3 Phát hành — the card as farm owners will see it, what it costs, which
// revision of limits it starts with and where it lands on the price list.

const row = 'flex min-h-[50px] items-center justify-between gap-4 px-4 text-[14.5px]';

export const PublishPlanDialog: React.FC<{
  plan: AdminPlan;
  name: string;
  price: number;
  months: number;
  limits: Limits;
  /** The limits revision the plan goes on sale with. */
  revision: number;
  onSale: AdminPlan[];
  pending: boolean;
  error?: string;
  onClose: () => void;
  onPublish: () => void;
}> = ({
  plan,
  name,
  price,
  months,
  limits,
  revision,
  onSale,
  pending,
  error,
  onClose,
  onPublish,
}) => {
  const { t } = useLingui();
  const preview = { ...itemOf(plan, name, price, months), chip: undefined, muted: false };
  const perMonth = price / months;
  const before = [...onSale]
    .filter((p) => p.plan.price / (p.plan.billingPeriodMonths || 1) <= perMonth)
    .pop();
  const beforeName = before?.plan.name ?? '';
  const beforePrice = before ? formatVnd(before.plan.price) : '';
  const priceLine = `${formatVnd(price)} ${perText(months)}`;

  return (
    <Dialog
      title={t`Phát hành ${name}`}
      width="800px"
      onClose={onClose}
      footer={
        <>
          {error && (
            <p role="alert" className="m-0 min-w-0 flex-1 text-[13px] font-semibold">
              {error}
            </p>
          )}
          <span className="flex-1" />
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            {t`Để sau`}
          </Button>
          <Button
            variant="brand"
            size="compact"
            disabled={pending}
            icon={<Rocket className="h-4 w-4" aria-hidden />}
            onClick={onPublish}
          >
            {t`Phát hành`}
          </Button>
        </>
      }
    >
      <div className="grid items-center gap-6 sm:grid-cols-[320px_minmax(0,1fr)]">
        <div className="mx-auto h-[476px] w-80">
          <PriceCard item={preview} hot limits={limits} action={previewAction(preview)} onGlass />
        </div>
        <div className="flex flex-col gap-4">
          <div className="overflow-hidden rounded-xl bg-surface-sunken dark:bg-white/10 [&>*+*]:border-t [&>*+*]:border-line dark:[&>*+*]:border-white/12">
            <div className={row}>
              <span className="opacity-75">{t`Giá`}</span>
              <b>{priceLine}</b>
            </div>
            <div className={row}>
              <span className="opacity-75">{t`Hạn mức`}</span>
              <b>{t`Bản ${revision}`}</b>
            </div>
            <div className={row}>
              <span className="opacity-75">{t`Đứng sau`}</span>
              <b className="truncate">
                {before ? `${beforeName} · ${beforePrice}` : t`Đầu bảng giá`}
              </b>
            </div>
          </div>
          <div className="flex flex-wrap gap-2">
            <span className="inline-flex h-8 items-center gap-1.5 rounded-full bg-surface-sunken dark:bg-white/12 px-3 text-[13px] font-semibold">
              <Eye className="h-4 w-4" aria-hidden />
              {t`Chủ trại thấy ngay`}
            </span>
            <span className="inline-flex h-8 items-center gap-1.5 rounded-full bg-surface-sunken dark:bg-white/12 px-3 text-[13px] font-semibold">
              <Lock className="h-4 w-4" aria-hidden />
              {t`Khoá giá khi có trại mua`}
            </span>
          </div>
        </div>
      </div>
    </Dialog>
  );
};
