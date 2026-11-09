import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import type { RevenueStats } from '@/api/admin/stats';
import { Card } from '@/components/ui/Card';
import { SampleDataBadge } from '@/components/ui/SampleDataBadge';
import { formatPercent, formatVnd } from '@/utils/format';

export const RevenueByPlanCard: React.FC<{ stats: RevenueStats; isSample: boolean }> = ({
  stats,
  isSample,
}) => {
  const { t } = useLingui();
  const total = stats.byPlan.reduce((sum, p) => sum + p.amount, 0) || 1;
  const plans = [...stats.byPlan].sort((a, b) => b.amount - a.amount);
  return (
    <Card
      title={t`Doanh thu theo gói`}
      description={t`Tỷ trọng trong kỳ đang xem`}
      actions={isSample ? <SampleDataBadge /> : undefined}
    >
      <ul className="m-0 p-0 list-none flex flex-col gap-4">
        {plans.map((p) => {
          const share = p.amount / total;
          return (
            <li key={p.planCode} className="flex flex-col gap-1.5">
              <div className="flex justify-between gap-3">
                <span className="text-sm leading-5 font-semibold text-ink">{p.planName}</span>
                <span className="text-sm leading-5 font-bold text-ink tabular-nums whitespace-nowrap">
                  {formatVnd(p.amount)}
                </span>
              </div>
              <div className="h-2 rounded-full bg-surface-sunken overflow-hidden">
                <div
                  className="h-full rounded-full bg-brand"
                  style={{ width: `${share * 100}%` }}
                />
              </div>
              <span className="text-xs leading-4 text-ink-muted">
                {formatPercent(share, 0)} <Trans>doanh thu kỳ này</Trans>
              </span>
            </li>
          );
        })}
      </ul>
    </Card>
  );
};
