import { fieldDecimal } from '../../../i18n/fieldNumber.ts';
import { i18n, translate } from '@smartcattle/i18n';
// Field requests as the worker words them; checkRequest mirrors FieldRequestService.validate so the form says what is
// missing before the server refuses it.

import type {
  FieldRequest,
  NewFieldRequest,
  RequestStatus,
  RequestType,
  Urgency,
} from '../../../api/requests.api';
import type { SupplyMeasure } from '../../../lib/supplyMeasure';

export function initialRequestForm(type: RequestType, name?: string, measure?: SupplyMeasure) {
  return {
    toBarnId: null as string | null,
    moved: false,
    urgency: (type === 'ISOLATION' ? 'HIGH' : 'NORMAL') as Urgency,
    reason: '',
    supplyName: name ?? '',
    quantity: measure?.quantity ?? '',
    unit: measure?.unit ?? (name ? '' : undefined),
  };
}

type RequestForm = ReturnType<typeof initialRequestForm>;

/** Only the untouched default follows the locale. Never translate user or handoff data. */
export function requestUnit(unit: string | undefined, locale: string) {
  return unit ?? (locale === 'en' ? 'bag' : 'bao');
}

export function requestFormReducer(
  state: RequestForm,
  change: Partial<RequestForm> | { reset: RequestForm },
) {
  return 'reset' in change ? change.reset : { ...state, ...change };
}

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
    const quantity = fieldDecimal(r.supplyQuantity ?? '');
    return (
      i18n.locale === 'en'
        ? `Request ${quantity} ${r.supplyUnit ?? ''} ${r.supplyName ?? ''}`
        : `Xin ${quantity} ${r.supplyUnit ?? ''} ${r.supplyName ?? ''}`
    )
      .replace(/\s+/g, ' ')
      .trim();
  }
  const who =
    r.cattle.length === 1
      ? r.cattle[0].code
      : i18n.locale === 'en'
        ? `${r.cattle.length} head`
        : `${r.cattle.length} con`;
  return r.type === 'ISOLATION'
    ? (i18n.locale === 'en'
        ? `Isolate ${who} in ${r.toBarnName ?? ''}`
        : `Cách ly ${who} sang ${r.toBarnName ?? ''}`
      ).trim()
    : (i18n.locale === 'en'
        ? `Move ${who} to ${r.toBarnName ?? ''}`
        : `Chuyển ${who} sang ${r.toBarnName ?? ''}`
      ).trim();
}

export type StatusTone = 'wait' | 'brand' | 'danger' | 'muted';

const LOOK: Record<RequestStatus, { label: string; tone: StatusTone }> = {
  PENDING: {
    get label() {
      return translate(/*i18n*/ { id: 'field.requests.waiting', message: 'Chờ chủ trại' });
    },
    tone: 'wait',
  },
  ASSIGNED: {
    get label() {
      return translate(
        /*i18n*/ { id: 'field.requests.assigned', message: 'Đã duyệt, có việc giao' },
      );
    },
    tone: 'brand',
  },
  COMPLETED: {
    get label() {
      return translate(/*i18n*/ { id: 'field.requests.done', message: 'Xong' });
    },
    tone: 'brand',
  },
  REJECTED: {
    get label() {
      return translate(/*i18n*/ { id: 'field.requests.rejected', message: 'Bị từ chối' });
    },
    tone: 'danger',
  },
  CANCELLED: {
    get label() {
      return translate(/*i18n*/ { id: 'field.requests.cancelled', message: 'Đã huỷ' });
    },
    tone: 'muted',
  },
};

export const statusLook = (s: RequestStatus) => LOOK[s];

// Rebuild only app-generated supply labels. A reason typed by a worker is never translated.
export function queuedRequestLabel(body: unknown, fallback: string) {
  const request = body as Partial<NewFieldRequest> | null;
  if (request?.type !== 'SUPPLY' || !request.supplyName) return fallback;
  return requestTitle({
    type: 'SUPPLY',
    cattle: [],
    toBarnName: null,
    supplyQuantity: request.supplyQuantity ?? null,
    supplyName: request.supplyName,
    supplyUnit: request.supplyUnit ?? null,
  });
}
