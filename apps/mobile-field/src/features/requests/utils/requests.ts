// Field requests as the worker words them; checkRequest mirrors FieldRequestService.validate so the form says what is
// missing before the server refuses it.

import type { FieldRequest, NewFieldRequest, RequestStatus } from '../../../api/requests.api';

interface TargetBarn {
  id: string;
  occupancy: number;
  layout?: { purpose?: string | null } | null;
  lotId?: string | null;
  intakePending?: boolean;
}

/**
 * Where a worker may ask to move a cow (1 chuồng = 1 lô, #22): a barn of the lot the cow's barn holds, or an empty barn
 * no lot holds and no intake waits for. Never the isolation barn (isolating is its own request). Before the server
 * sends lotId every ordinary barn is offered, as before; the server decides either way.
 */
export function moveTargets<B extends TargetBarn>(barns: B[], fromBarnId?: string): B[] {
  const ordinary = barns.filter((b) => b.id !== fromBarnId && b.layout?.purpose !== 'ISOLATION');
  if (!barns.some((b) => b.lotId !== undefined)) return ordinary;
  const lot = barns.find((b) => b.id === fromBarnId)?.lotId ?? null;
  return ordinary.filter((b) =>
    b.lotId ? b.lotId === lot : b.occupancy === 0 && !b.intakePending,
  );
}

export function checkRequest(
  r: Partial<NewFieldRequest> & { type: NewFieldRequest['type'] },
  locale = 'vi',
): string | null {
  if (!r.reason || r.reason.trim() === '') return locale === 'en' ? 'Enter a reason' : 'Ghi lý do';
  if (r.type === 'SUPPLY') {
    if (!r.supplyName?.trim()) return locale === 'en' ? 'Enter the item name' : 'Ghi tên vật tư';
    if (!r.supplyQuantity || r.supplyQuantity <= 0)
      return locale === 'en' ? 'Enter a quantity' : 'Ghi số lượng';
    if (!r.supplyUnit?.trim()) return locale === 'en' ? 'Enter a unit' : 'Ghi đơn vị';
    return null;
  }
  if (!r.cattleIds?.length) return locale === 'en' ? 'Choose an animal' : 'Chọn bò';
  if (!r.toBarnId) return locale === 'en' ? 'Choose a destination barn' : 'Chọn chuồng đến';
  return null;
}

type Titled = Pick<
  FieldRequest,
  'type' | 'cattle' | 'toBarnName' | 'supplyName' | 'supplyQuantity' | 'supplyUnit'
>;

export function requestTitle(r: Titled): string {
  if (r.type === 'SUPPLY') {
    const quantity = String(r.supplyQuantity ?? '').replace('.', ',');
    return `Xin ${quantity} ${r.supplyUnit ?? ''} ${r.supplyName ?? ''}`
      .replace(/\s+/g, ' ')
      .trim();
  }
  const who = r.cattle.length === 1 ? r.cattle[0].code : `${r.cattle.length} con`;
  return r.type === 'ISOLATION'
    ? `Cách ly ${who} sang ${r.toBarnName ?? ''}`.trim()
    : `Chuyển ${who} sang ${r.toBarnName ?? ''}`.trim();
}

export type StatusTone = 'wait' | 'brand' | 'danger' | 'muted';

const LOOK: Record<RequestStatus, { label: string; tone: StatusTone }> = {
  PENDING: { label: 'Chờ chủ trại', tone: 'wait' },
  ASSIGNED: { label: 'Đã duyệt, có việc giao', tone: 'brand' },
  COMPLETED: { label: 'Xong', tone: 'brand' },
  REJECTED: { label: 'Bị từ chối', tone: 'danger' },
  CANCELLED: { label: 'Đã huỷ', tone: 'muted' },
};

export const statusLook = (s: RequestStatus) => LOOK[s];
