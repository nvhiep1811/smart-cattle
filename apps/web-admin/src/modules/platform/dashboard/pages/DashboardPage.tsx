import React, { useMemo, useState } from 'react';
import { Download } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { PageContainer } from '@/components/ui/PageContainer';
import { PageHeader } from '@/components/ui/PageHeader';
import { QueryState } from '@/components/ui/QueryState';
import { SampleDataBadge } from '@/components/ui/SampleDataBadge';
import { features } from '@/config/features';
import { useRevenueStats } from '@/hooks/queries/admin/useDashboard';
import { KpiCards } from '../components/KpiCards';
import { RecentPaymentsTable } from '../components/RecentPaymentsTable';
import { RegionSection } from '../components/RegionSection';
import { RevenueByMonthCard } from '../components/RevenueByMonthCard';
import { RevenueByPlanCard } from '../components/RevenueByPlanCard';
import { PERIODS, periodRange, type PeriodKey } from '../period';
import { Select } from '@/components/ui/Select';

// Design: "Dashboard tổng · Có dữ liệu" — https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW
export const DashboardPage: React.FC = () => {
  const [period, setPeriod] = useState<PeriodKey>('last6Months');
  const { from, to } = useMemo(() => periodRange(period), [period]);
  const revenue = useRevenueStats(from, to);

  return (
    <PageContainer>
      <PageHeader
        title="Dashboard doanh thu"
        description="Doanh thu từ gói dịch vụ đã thanh toán qua PayOS"
        actions={
          <>
            <label htmlFor="dashboard-period" className="text-xs leading-4 font-bold text-ink">
              Kỳ
            </label>
            <Select
              id="dashboard-period"
              size="sm"
              align="end"
              value={period}
              onChange={(val) => setPeriod(val as PeriodKey)}
              options={PERIODS.map((p) => ({ value: p.key, label: p.label }))}
            />
            <Button
              variant="secondary"
              size="sm"
              icon={<Download className="w-3.5 h-3.5" />}
              disabled={!features.adminRevenueStats}
              title={
                features.adminRevenueStats ? undefined : 'Chờ backend có API thống kê doanh thu'
              }
            >
              Xuất báo cáo
            </Button>
          </>
        }
      />

      {revenue.isSample && (
        <p className="m-0 -mb-2 flex flex-wrap items-center gap-2 text-xs leading-4 text-ink-muted">
          <SampleDataBadge />
          Số liệu doanh thu đang là dữ liệu minh họa, chờ backend có API thống kê.
        </p>
      )}

      <QueryState
        isLoading={revenue.isLoading}
        error={revenue.error}
        onRetry={() => revenue.refetch()}
      >
        {revenue.data && <KpiCards stats={revenue.data} />}
      </QueryState>

      <RegionSection from={from} to={to} />

      {revenue.data && (
        <div className="grid gap-4 grid-cols-1 xl:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
          <RevenueByMonthCard stats={revenue.data} isSample={revenue.isSample} />
          <RevenueByPlanCard stats={revenue.data} isSample={revenue.isSample} />
        </div>
      )}

      <RecentPaymentsTable />
    </PageContainer>
  );
};

export default DashboardPage;
