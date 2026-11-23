import { t } from '@lingui/core/macro';
import type React from 'react';
import { ArrowRightLeft, PackagePlus, ShieldAlert } from 'lucide-react';
import type { FieldRequest } from '@/api/tenant/fieldRequests';

// How a field request reads on the owner's board: its tinted icon, its one-line title and where it stands.

export const TYPE_LOOK: Record<FieldRequest['type'], { icon: React.ElementType; color: string }> = {
  CATTLE_MOVE: { icon: ArrowRightLeft, color: '#0369a1' },
  ISOLATION: { icon: ShieldAlert, color: '#dc2626' },
  SUPPLY: { icon: PackagePlus, color: '#a16207' },
};

/** "Chuyển SC-01, SC-02 sang Chuồng B", "Cách ly SC-03", "Xin 10 bao Cám". */
export const requestTitle = (r: FieldRequest) => {
  const codes = r.cattle.map((c) => c.code).join(', ');
  const barn = r.toBarnName ?? '';
  const qty = r.supplyQuantity ?? '';
  const unit = r.supplyUnit ?? '';
  const item = r.supplyName ?? '';
  return r.type === 'SUPPLY'
    ? t`Xin ${qty} ${unit} ${item}`
    : r.type === 'ISOLATION'
      ? t`Cách ly ${codes}`
      : t`Chuyển ${codes} sang ${barn}`;
};

export const statusText = (r: FieldRequest) =>
  ({
    PENDING: r.alreadyMovedAt ? t`Đã chuyển, chờ xác nhận` : t`Chờ bạn quyết`,
    ASSIGNED: t`Đã giao việc`,
    COMPLETED: r.decision === 'ORDER' ? t`Đã đặt mua` : t`Đã chuyển`,
    REJECTED: t`Đã từ chối`,
    CANCELLED: t`Nhân viên đã huỷ`,
  })[r.status];
