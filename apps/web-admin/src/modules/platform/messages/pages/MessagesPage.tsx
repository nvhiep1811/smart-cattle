import React from 'react';
import { EmptyState } from '@/components/ui/EmptyState';
import { PageContainer } from '@/components/ui/PageContainer';
import { PageHeader } from '@/components/ui/PageHeader';

// Placeholder until this tab is built from the console design
// (https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW).
export const MessagesPage: React.FC = () => (
  <PageContainer>
    <PageHeader
      title="Tin nhắn"
      description="Góp ý, khiếu nại và câu hỏi từ chủ trại, nhân viên."
    />
    <EmptyState
      title="Màn hình đang được xây dựng"
      description="Giao diện sẽ được hoàn thiện theo bản thiết kế đã duyệt."
    />
  </PageContainer>
);

export default MessagesPage;
