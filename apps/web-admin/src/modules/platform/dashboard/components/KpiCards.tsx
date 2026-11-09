import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { AlertTriangle, BarChart3, Building2, Layers } from 'lucide-react';
import type { RevenueStats } from '@/api/admin/stats';
import { formatPercent, formatVnd } from '@/utils/format';
import { shortMonth } from '../period';

type Tone = 'brand' | 'neutral' | 'warning';
const ICON_TONE: Record<Tone, string> = {
  brand: 'bg-brand-soft text-brand-ink',
  neutral: 'bg-surface-sunken text-ink-muted',
  warning: 'bg-warning/10 text-warning',
};

const Kpi: React.FC<{
  label: string;
  value: string;
  note: React.ReactNode;
  icon: React.ReactNode;
  tone: Tone;
}> = ({ label, value, note, icon, tone }) => (
  <article className="flex flex-col gap-3 p-5 min-w-0 bg-surface border border-line rounded-3xl">
    <div className="flex items-center justify-between gap-2">
      <span className="text-xs leading-4 font-semibold text-ink-muted">{label}</span>
      <span className={`flex p-1.5 rounded-lg ${ICON_TONE[tone]}`} aria-hidden="true">
        {icon}
      </span>
    </div>
    <span className="font-display text-[28px] leading-[34px] font-bold tracking-[-0.028em] text-ink tabular-nums whitespace-nowrap">
      {value}
    </span>
    <span className="text-xs leading-4 font-medium text-ink-muted">{note}</span>
  </article>
);

export const KpiCards: React.FC<{ stats: RevenueStats }> = ({ stats }) => {
  const { t } = useLingui();
  const prev = stats.previousMonth.amount;
  const change = prev > 0 ? (stats.currentMonth.amount - prev) / prev : null;
  const changeText =
    change == null ? (
      t`Chưa có tháng trước để so sánh`
    ) : (
      <strong className={change >= 0 ? 'text-success' : 'text-danger'}>
        {change >= 0 ? '+' : ''}
        {formatPercent(change)} <Trans>so với</Trans> {shortMonth(stats.previousMonth.month)}
      </strong>
    );
  const icon = 'w-4 h-4';

  return (
    <div className="grid gap-4 grid-cols-1 sm:grid-cols-2 xl:grid-cols-4">
      <Kpi
        label={t`Doanh thu tháng ${Number(stats.currentMonth.month.slice(5, 7))}`}
        value={formatVnd(stats.currentMonth.amount)}
        note={changeText}
        icon={<BarChart3 className={icon} />}
        tone="brand"
      />
      <Kpi
        label={t`Doanh thu định kỳ (MRR)`}
        value={formatVnd(stats.mrr)}
        note={t`Từ ${stats.activeSubscriptions} gói đang hiệu lực`}
        icon={<Layers className={icon} />}
        tone="neutral"
      />
      <Kpi
        label={t`Trang trại trả phí`}
        value={String(stats.payingFarms)}
        note={t`Trên tổng ${stats.totalFarms} trang trại`}
        icon={<Building2 className={icon} />}
        tone="neutral"
      />
      <Kpi
        label={t`Cần đối soát`}
        value={String(stats.pendingReconciliation)}
        note={
          stats.pendingReconciliation > 0 ? (
            <strong className="text-warning">
              <Trans>Đơn đã tạo link nhưng chưa xác nhận</Trans>
            </strong>
          ) : (
            t`Không có đơn chờ xử lý`
          )
        }
        icon={<AlertTriangle className={icon} />}
        tone="warning"
      />
    </div>
  );
};
