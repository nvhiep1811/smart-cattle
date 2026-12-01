import type { components as Reports } from '@/api/generated/farm-reports';
import type { components as Growth } from '@/api/generated/growth-report';
import { apiRequest, type PageResponse } from '@/api/http';

// Contracts: openapi-farm-reports-v1.yaml (GET /production-batches/{id}/fattening, /feed-logs, /weigh-rounds),
// openapi-growth-report-v1.yaml (GET /reports/growth), openapi-fcr-v1.json (POST …/feed-completeness-confirmations).
export interface OpenFeedTask {
  workTaskId: string;
  scheduledAt: string;
  assigneeName: string | null;
  state: 'SUBMITTED' | 'RETURNED' | 'MISSING_LOG' | 'LATE' | 'OPEN' | string;
}

type BaseFatteningSummary = Reports['schemas']['FatteningSummary'];
export type FatteningSummary = Omit<BaseFatteningSummary, 'fcrBasis'> & {
  fcrBasis: BaseFatteningSummary['fcrBasis'] & {
    openFeedTasks?: OpenFeedTask[];
  };
};
export type FcrReason = FatteningSummary['fcr']['reasons'][number] | 'FEED_TASKS_OPEN';
export type FcrClose = Reports['schemas']['FcrClose'];
export type FcrLateChange = Reports['schemas']['FcrLateChange'];
export type LotFeedPunctuality = Reports['schemas']['LotFeedPunctuality'];
export type Measurement = Growth['schemas']['Measurement'];

export type FeedMeal = 'MORNING' | 'AFTERNOON' | 'OTHER';
export type FeedLogSource = 'TASK' | 'MANUAL';

export interface LotFeedLogItem {
  id: string;
  fedAt: string;
  scheduledAt: string | null;
  meal: FeedMeal;
  feedTypeId: string;
  feedTypeName: string;
  quantity: number;
  unit: string;
  quantityKg: number | null;
  unitPrice: number | null;
  costAmount: number | null;
  workTaskId: string | null;
  fedByName: string | null;
  approvedByName: string | null;
  autoApproved: boolean;
  trough: 'EMPTY' | 'LEFT' | null;
  photoCount: number;
  source: FeedLogSource;
  status: 'ACTIVE' | 'VOIDED' | string;
  voidReason: string | null;
  predecessorId: string | null;
  replacementReason: string | null;
  inFcrWindow: boolean;
  /** The meal it was for (plan item slot on its day, else the task start); task logs only. */
  mealAt: string | null;
  /** Minutes fed after (+) or before (−) mealAt. */
  lateMinutes: number | null;
  /** When the server received the hand-in (later than fedAt when the phone had no signal). */
  receivedAt: string | null;
}

export interface FeedTypeTotal {
  feedTypeId: string;
  feedTypeName: string;
  unit: string;
  logCount: number;
  totalQuantity: number;
  totalQuantityKg: number | null;
  totalCost: number;
  medianUnitPrice: number | null;
}

export interface LotFeedLogsResponse {
  batchId: string;
  from: string;
  to: string;
  fcrFrom: string;
  fcrTo: string;
  punctuality: LotFeedPunctuality;
  items: LotFeedLogItem[];
  totals: FeedTypeTotal[];
}

export interface WeighRound {
  date: string;
  weighedCount: number;
  presentCount: number;
  intakeDay: boolean;
}

/** A lot's feed, gain and FCR over [from, to) (dates, local midnight; to must not be after today). */
export const getFattening = (farmId: string, batchId: string, from: string, to: string) =>
  apiRequest<FatteningSummary>(`/production-batches/${batchId}/fattening`, {
    farmId,
    query: { from: `${from}T00:00:00`, to: `${to}T00:00:00` },
  });

/**
 * A lot's active feed logs from the FCR period's start until now (newest first), each flagged with whether the FCR
 * period [from, to) (dates) counts it — later feedings come back as not yet counted.
 */
export const getLotFeedLogs = (farmId: string, batchId: string, from: string, to: string) =>
  apiRequest<LotFeedLogsResponse>(`/production-batches/${batchId}/feed-logs`, {
    farmId,
    query: { from: `${from}T00:00:00`, fcrFrom: `${from}T00:00:00`, fcrTo: `${to}T00:00:00` },
  });

/** Days on which >= 80% of the lot's present animals were weighed (newest first, intake day included). */
export const getLotWeighRounds = (farmId: string, batchId: string) =>
  apiRequest<WeighRound[]>(`/production-batches/${batchId}/weigh-rounds`, { farmId });

/** Every weigh-in of the farm in [from, to) (dates), oldest first, each with its ADG against the previous one. */
export const listGrowth = async (farmId: string, from: string, to: string) => {
  const items: Measurement[] = [];
  for (let page = 0; page < 40; page++) {
    const res = await apiRequest<{ measurements: PageResponse<Measurement> }>('/reports/growth', {
      farmId,
      query: { from, to, page, size: 50 },
    });
    items.push(...res.measurements.items);
    if (page + 1 >= res.measurements.page.totalPages) break;
  }
  return items;
};

/** Owner closes the lot's FCR period [from, to) (dates): its numbers are kept; again, it supersedes the close. */
export const closeFcrPeriod = (
  farmId: string,
  batchId: string,
  from: string,
  to: string,
  idempotencyKey: string,
) =>
  apiRequest<FcrClose>(`/production-batches/${batchId}/fcr-closes`, {
    method: 'POST',
    farmId,
    body: { from: `${from}T00:00:00`, to: `${to}T00:00:00` },
    idempotencyKey,
  });

/** Owner states that every feeding of the lot in [from, to) is recorded; FCR may then be computed. */
export const confirmFeed = (
  farmId: string,
  batchId: string,
  from: string,
  to: string,
  idempotencyKey: string,
) =>
  apiRequest<unknown>(`/production-batches/${batchId}/feed-completeness-confirmations`, {
    method: 'POST',
    farmId,
    body: { from: `${from}T00:00:00`, to: `${to}T00:00:00`, confirmed: true },
    idempotencyKey,
  });
