import React from 'react';
import type { RevenueStats } from '@/api/admin/stats';
import { BarChart } from '@/components/charts/BarChart';
import { Card } from '@/components/ui/Card';
import { SampleDataBadge } from '@/components/ui/SampleDataBadge';
import { millions, shortMonth } from '../period';

export const RevenueByMonthCard: React.FC<{ stats: RevenueStats; isSample: boolean }> = ({
  stats,
  isSample,
}) => (
  <Card
    title="Doanh thu theo tháng"
    description="Tổng tiền đã thanh toán, đơn vị triệu đồng"
    actions={isSample ? <SampleDataBadge /> : undefined}
  >
    <BarChart
      data={stats.byMonth.map((m) => ({ label: shortMonth(m.month), value: m.amount }))}
      formatValue={(v) => millions(v)}
      ariaLabel={`Doanh thu theo tháng: ${stats.byMonth
        .map((m) => `${shortMonth(m.month)} ${millions(m.amount)} triệu`)
        .join(', ')}`}
    />
  </Card>
);
