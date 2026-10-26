import React from 'react';
import { EmptyState } from '@/components/ui/EmptyState';
import { PageContainer } from '@/components/ui/PageContainer';
import { PageHeader } from '@/components/ui/PageHeader';

// Placeholder until this tab is built from the console design
// (https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW).
export const SettingsPage: React.FC = () => (
  <PageContainer>
    <PageHeader
      title="Cài đặt"
      description="Gói dịch vụ, nhật ký nền tảng và tài khoản quản trị."
    />
    <EmptyState
      title="Màn hình đang được xây dựng"
      description="Giao diện sẽ được hoàn thiện theo bản thiết kế đã duyệt."
    />
  </PageContainer>
);

export default SettingsPage;
