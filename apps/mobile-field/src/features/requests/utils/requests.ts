// Field requests as the worker words them; checkRequest mirrors FieldRequestService.validate so the form says what is
// missing before the server refuses it.

import type { FieldRequest, NewFieldRequest, RequestStatus } from '../../../api/requests.api';

export function checkRequest(
  r: Partial<NewFieldRequest> & { type: NewFieldRequest['type'] },
): string | null {
  if (!r.reason || r.reason.trim() === '') return 'Ghi lý do';
  if (r.type === 'SUPPLY') {
    if (!r.supplyName?.trim()) return 'Ghi tên vật tư';
    if (!r.supplyQuantity || r.supplyQuantity <= 0) return 'Ghi số lượng';
    if (!r.supplyUnit?.trim()) return 'Ghi đơn vị';
    return null;
  }
  if (!r.cattleIds?.length) return 'Chọn bò';
  if (!r.toBarnId) return 'Chọn chuồng đến';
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
