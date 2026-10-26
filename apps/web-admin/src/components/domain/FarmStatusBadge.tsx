import React from 'react';
import type { PlatformFarmStatus } from '@/api/admin/farms';
import { Badge, type BadgeTone } from '@/components/ui/Badge';

const STATUS: Record<PlatformFarmStatus, { label: string; tone: BadgeTone }> = {
  ACTIVE: { label: 'Đang hoạt động', tone: 'success' },
  SUSPENDED: { label: 'Tạm khóa', tone: 'warning' },
  CLOSED: { label: 'Đã đóng', tone: 'neutral' },
};

export const FarmStatusBadge: React.FC<{ status: PlatformFarmStatus }> = ({ status }) => (
  <Badge tone={STATUS[status].tone} dot>
    {STATUS[status].label}
  </Badge>
);
