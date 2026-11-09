import { t } from '@lingui/core/macro';
import React from 'react';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import type { PaymentStatus } from '@/api/admin/stats';

const STATUS: Record<PaymentStatus, { label: string; tone: BadgeTone }> = {
  APPLIED: {
    get label() {
      return t`Đã kích hoạt`;
    },
    tone: 'success',
  },
  PENDING: {
    get label() {
      return t`Chờ thanh toán`;
    },
    tone: 'warning',
  },
  RECONCILIATION_REQUIRED: {
    get label() {
      return t`Cần đối soát`;
    },
    tone: 'danger',
  },
};

export const PaymentStatusBadge: React.FC<{ status: PaymentStatus }> = ({ status }) => (
  <Badge tone={STATUS[status].tone} dot>
    {STATUS[status].label}
  </Badge>
);
