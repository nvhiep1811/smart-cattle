import React from 'react';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import type { PaymentStatus } from '@/api/admin/stats';

const STATUS: Record<PaymentStatus, { label: string; tone: BadgeTone }> = {
  APPLIED: { label: 'Đã kích hoạt', tone: 'success' },
  PENDING: { label: 'Chờ thanh toán', tone: 'warning' },
  RECONCILIATION_REQUIRED: { label: 'Cần đối soát', tone: 'danger' },
};

export const PaymentStatusBadge: React.FC<{ status: PaymentStatus }> = ({ status }) => (
  <Badge tone={STATUS[status].tone} dot>
    {STATUS[status].label}
  </Badge>
);
