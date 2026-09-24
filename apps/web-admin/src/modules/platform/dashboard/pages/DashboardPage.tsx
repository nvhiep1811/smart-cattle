import React from 'react';
import { EmptyState } from '@/components/ui/EmptyState';
import { PageContainer } from '@/components/ui/PageContainer';
import { PageHeader } from '@/components/ui/PageHeader';

// Placeholder until this tab is built from the console design
// (https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW).
export const DashboardPage: React.FC = () => (
  <PageContainer>
    <PageHeader
      title="Dashboard"
      description="Doanh thu, khách hàng theo khu vực và thanh toán gần đây."
    />
    <EmptyState
      title="Màn hình đang được xây dựng"
      description="Giao diện sẽ được hoàn thiện theo bản thiết kế đã duyệt."
    />
  </PageContainer>
);

export default DashboardPage;
