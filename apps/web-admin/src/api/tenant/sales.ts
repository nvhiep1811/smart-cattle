import type { components as Plans } from '@/api/generated/sale-plans';
import type { components as Tasks } from '@/api/generated/task-acceptance';
import { apiRequest, type PageResponse } from '@/api/http';
import type { Readings } from '@/api/tenant/taskAcceptance';

// Contracts: docs/api/openapi-sale-plans-v1.yaml, openapi-sale-transactions-v1.yaml, openapi-task-acceptance-v1.yaml.
// Phiếu xuất bán: a lot's cows sold to a buyer; its Cân & giao bò done cow by cow, then the delivery confirmed.
export type SalePlanHeader = Plans['schemas']['Header'];
export type SalePlanItem = Plans['schemas']['Item'];
export type WeighTask = Plans['schemas']['WeighTask'];
export type TaskTarget = Tasks['schemas']['Target'];
/** One cow of a ticket's Cân & giao bò: what became of it, its full readings and its tạm tính. */
export type DeliveryCow = Omit<Plans['schemas']['DeliveryCow'], 'readings'> & {
  readings: Readings | null;
};
/** A ticket's delivery as it stands (Duyệt kết quả › giao bò, Lô nuôi › Xuất bán). */
export type Delivery = Omit<Plans['schemas']['Delivery'], 'cows'> & { cows: DeliveryCow[] };

export interface SalePlan extends SalePlanHeader {
  items: SalePlanItem[];
}

export const listSalePlans = (farmId: string) =>
  apiRequest<PageResponse<SalePlanHeader>>('/sale-plans', { farmId, query: { page: 0, size: 50 } });

export const getSalePlan = (farmId: string, id: string) =>
  apiRequest<SalePlan>(`/sale-plans/${id}`, { farmId });

export const createSalePlan = (
  farmId: string,
  body: {
    name: string;
    expectedSaleDate: string;
    note?: string | null;
    /** The deal: who buys, the price agreed a kg (a cow without its own takes it) and when the buyer comes. */
    buyer?: string | null;
    pricePerKg?: number | null;
    pickupAt?: string | null;
    items: {
      cattleId: string;
      expectedWeightKg?: number | null;
      expectedPricePerKg?: number | null;
      preparationStatus: 'PLANNED';
    }[];
  },
  idempotencyKey: string,
) => apiRequest<SalePlan>('/sale-plans', { method: 'POST', farmId, body, idempotencyKey });

export const giveWeighTask = (
  farmId: string,
  planId: string,
  /** Without a person, the lot's keeper that day; without a time, the ticket's pickup time. */
  body: { membershipId?: string | null; at?: string | null },
  idempotencyKey: string,
) =>
  apiRequest<WeighTask>(`/sale-plans/${planId}/weigh-task`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** The ticket's Cân & giao bò as it stands: each cow with its full readings and tạm tính (owner). */
export const getDelivery = (farmId: string, planId: string) =>
  apiRequest<Delivery>(`/sale-plans/${planId}/delivery`, { farmId });

/** The delivery a run belongs to, found by the run's task (Duyệt kết quả). */
export const getDeliveryOfTask = (farmId: string, taskId: string) =>
  apiRequest<Delivery>('/sale-plans/delivery', { farmId, query: { workTaskId: taskId } });

/** Xác nhận đã giao: the readings into the record, then the cows on the truck sold, each at the time it boarded. */
export const deliver = (
  farmId: string,
  planId: string,
  body: { expectedVersion: number; keepRest?: boolean; note?: string | null },
  idempotencyKey: string,
) =>
  apiRequest<Delivery>(`/sale-plans/${planId}/deliveries`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** A lot's cows that may go on a ticket, each with its clearance at the buyer's time (a withdrawal still running). */
export type SaleCandidate = Plans['schemas']['Candidate'];
export const listSaleCandidates = (farmId: string, lotId: string, at: string) =>
  apiRequest<SaleCandidate[]>('/sale-plans/candidates', {
    farmId,
    query: { productionBatchId: lotId, at },
  });

/** A cow's last full check in its record (accepted readings, else its intake): nhiệt, cân, tình trạng, quét da. */
export type LastCheck = Tasks['schemas']['LastCheck'];
export const getLastCheck = async (farmId: string, cattleId: string) =>
  (await apiRequest<LastCheck | null>(`/cattle/${cattleId}/last-check`, { farmId })) ?? null;

/** Dời giờ / đổi khách / giá: the ticket's header; its Cân & giao bò not started moves with the new pickup time. */
export const updateSalePlan = (
  farmId: string,
  planId: string,
  body: {
    expectedVersion: number;
    name: string;
    expectedSaleDate: string;
    note?: string | null;
    buyer?: string | null;
    pricePerKg?: number | null;
    pickupAt?: string | null;
  },
  idempotencyKey: string,
) => apiRequest<SalePlan>(`/sale-plans/${planId}`, { method: 'PUT', farmId, body, idempotencyKey });

/** Huỷ phiếu (nothing delivered yet) or Đóng phiếu (partly delivered); its open weighing goes with it. */
export const endSalePlan = (
  farmId: string,
  planId: string,
  how: 'cancel' | 'close',
  body: { expectedVersion: number; reason: string },
  idempotencyKey: string,
) =>
  apiRequest<SalePlan>(`/sale-plans/${planId}/${how}`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });
