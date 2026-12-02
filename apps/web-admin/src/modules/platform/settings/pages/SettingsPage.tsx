import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { EmptyState } from '@/components/ui/EmptyState';
import { PageHeader } from '@/components/ui/PageHeader';
import { panelClass } from '@/components/ui/classes';
import { PlatformCanvas } from '@/layouts/platform/PlatformCanvas';

// Placeholder until this tab is built from the console design
// (https://claude.ai/artifact/B7xvqgUidP2a3RNhjZHMXW).
export const SettingsPage: React.FC = () => {
  const { t } = useLingui();
  return (
    <PlatformCanvas label={t`Cài đặt`}>
      <div className={`${panelClass} flex min-h-0 flex-1 flex-col overflow-y-auto bg-surface p-6`}>
        <PageHeader
          title={t`Cài đặt`}
          description={t`Gói dịch vụ, nhật ký nền tảng và tài khoản quản trị.`}
        />
        <div className="flex flex-1 items-center justify-center py-10">
          <EmptyState
            title={t`Màn hình đang được xây dựng`}
            description={t`Giao diện sẽ được hoàn thiện theo bản thiết kế đã duyệt.`}
          />
        </div>
      </div>
    </PlatformCanvas>
  );
};

export default SettingsPage;
