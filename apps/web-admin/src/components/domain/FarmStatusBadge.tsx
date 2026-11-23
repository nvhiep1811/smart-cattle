import { t } from '@lingui/core/macro';
import React from 'react';
import type { PlatformFarmStatus } from '@/api/admin/farms';
import { Badge, type BadgeTone } from '@/components/ui/Badge';

const STATUS: Record<PlatformFarmStatus, { label: string; tone: BadgeTone }> = {
  ACTIVE: {
    get label() {
      return t`Đang hoạt động`;
    },
    tone: 'success',
  },
  SUSPENDED: {
    get label() {
      return t`Tạm khóa`;
    },
    tone: 'warning',
  },
  CLOSED: {
    get label() {
      return t`Đã đóng`;
    },
    tone: 'neutral',
  },
};

export const FarmStatusBadge: React.FC<{ status: PlatformFarmStatus }> = ({ status }) => (
  <Badge tone={STATUS[status].tone} dot>
    {STATUS[status].label}
  </Badge>
);
