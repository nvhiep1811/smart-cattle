import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { EmptyState } from '@/components/ui/EmptyState';
import { PageContainer } from '@/components/ui/PageContainer';
import { PageHeader } from '@/components/ui/PageHeader';

// Placeholder until this tab is built from the console design
// (https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW).
export const SettingsPage: React.FC = () => {
  const { t } = useLingui();
  return (
    <PageContainer>
      <PageHeader
        title={t`Cài đặt`}
        description={t`Gói dịch vụ, nhật ký nền tảng và tài khoản quản trị.`}
      />
      <EmptyState
        title={t`Màn hình đang được xây dựng`}
        description={t`Giao diện sẽ được hoàn thiện theo bản thiết kế đã duyệt.`}
      />
    </PageContainer>
  );
};

export default SettingsPage;
