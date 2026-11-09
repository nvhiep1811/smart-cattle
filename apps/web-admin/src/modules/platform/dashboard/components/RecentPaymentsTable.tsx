import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { PaymentStatusBadge } from '@/components/domain/PaymentStatusBadge';
import { Card } from '@/components/ui/Card';
import { QueryState } from '@/components/ui/QueryState';
import { SampleDataBadge } from '@/components/ui/SampleDataBadge';
import { useRecentPayments } from '@/hooks/queries/admin/useDashboard';
import { formatDateTime, formatVnd } from '@/utils/format';

const TH =
  'text-left px-4 py-2.5 text-[11px] leading-4 font-bold tracking-[0.05em] uppercase text-ink-muted';

export const RecentPaymentsTable: React.FC = () => {
  const { t } = useLingui();
  const { data, isLoading, error, refetch, isSample } = useRecentPayments();
  return (
    <Card
      title={t`Thanh toán gần đây`}
      description={t`Đơn gói dịch vụ qua PayOS, mới nhất trước`}
      actions={isSample ? <SampleDataBadge /> : undefined}
    >
      <QueryState
        isLoading={isLoading}
        error={error}
        onRetry={() => refetch()}
        isEmpty={data?.length === 0}
        empty={{
          title: t`Chưa có giao dịch nào`,
          description: t`Giao dịch xuất hiện khi chủ trại mua hoặc gia hạn gói dịch vụ.`,
        }}
      >
        <div className="border border-line rounded-2xl overflow-x-auto">
          <table className="w-full border-collapse min-w-[720px]">
            <thead className="bg-surface-sunken">
              <tr>
                <th scope="col" className={TH}>
                  <Trans>Mã đơn</Trans>
                </th>
                <th scope="col" className={TH}>
                  <Trans>Trang trại</Trans>
                </th>
                <th scope="col" className={TH}>
                  <Trans>Gói</Trans>
                </th>
                <th scope="col" className={`${TH} text-right`}>
                  <Trans>Số tiền</Trans>
                </th>
                <th scope="col" className={TH}>
                  <Trans>Trạng thái</Trans>
                </th>
                <th scope="col" className={TH}>
                  <Trans>Thời gian</Trans>
                </th>
              </tr>
            </thead>
            <tbody>
              {data?.map((p) => (
                <tr key={p.orderCode} className="border-t border-line">
                  <td className="px-4 py-3 font-mono text-xs text-ink-muted">#{p.orderCode}</td>
                  <td className="px-4 py-3 text-sm font-semibold text-ink">{p.farmName}</td>
                  <td className="px-4 py-3 text-xs text-ink-muted">{p.planName}</td>
                  <td className="px-4 py-3 text-sm font-bold text-ink text-right tabular-nums whitespace-nowrap">
                    {formatVnd(p.amount)}
                  </td>
                  <td className="px-4 py-3">
                    <PaymentStatusBadge status={p.status} />
                  </td>
                  <td className="px-4 py-3 text-xs text-ink-muted whitespace-nowrap">
                    {formatDateTime(p.createdAt)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </QueryState>
    </Card>
  );
};
