import type { components } from '@/api/generated/operations';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-operations-v1.json (GET /work-tasks; the server pages oldest first).
export type WorkTask = components['schemas']['WorkTask'];

/** Local business date-time without offset, as the API expects ("2026-10-04T00:00:00"). */
const localStartOfDay = (daysAgo: number) => {
  const d = new Date();
  d.setDate(d.getDate() - daysAgo);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T00:00:00`;
};

/** Work assigned to one worker and scheduled in the last `days` days or later, newest first. */
export const listAssignedTasks = async (farmId: string, membershipId: string, days = 14) => {
  const page = await apiRequest<PageResponse<WorkTask>>('/work-tasks', {
    farmId,
    // The server caps a page at 50 rows; more is refused with 400.
    query: { assignedMembershipId: membershipId, from: localStartOfDay(days), page: 0, size: 50 },
  });
  return [...page.items].sort((a, b) => b.scheduledAt.localeCompare(a.scheduledAt));
};

export type NewWorkTask = components['schemas']['WorkTaskCreateRequest'];

/** Owner only. A one-off task for one worker; busyUntil reserves the worker's time. */
export const createWorkTask = (farmId: string, body: NewWorkTask, idempotencyKey: string) =>
  apiRequest<WorkTask>('/work-tasks', { method: 'POST', farmId, body, idempotencyKey });

export type WorkTaskPatch = components['schemas']['WorkTaskPatchRequest'];

/** Owner only: give the work to someone else or move it (its time is reserved again); answers a "Không làm được". */
export const patchWorkTask = (
  farmId: string,
  id: string,
  body: WorkTaskPatch,
  idempotencyKey: string,
) => apiRequest<WorkTask>(`/work-tasks/${id}`, { method: 'PATCH', farmId, body, idempotencyKey });

/** Owner only: call the work off; a lot's or a case's task goes back to "Chưa giao". */
export const cancelWorkTask = (
  farmId: string,
  id: string,
  body: { expectedVersion: number; reason: string },
  idempotencyKey: string,
) =>
  apiRequest<WorkTask>(`/work-tasks/${id}/cancel`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** Work of the last `days` days before `date` still not done nor called off ("Việc tồn"), oldest first. */
export const listCarryOver = async (farmId: string, date: string, days = 7) => {
  const from = new Date(Date.parse(`${date}T00:00:00Z`) - days * 86_400_000)
    .toISOString()
    .slice(0, 10);
  const lists = await Promise.all(
    (['PLANNED', 'IN_PROGRESS'] as const).map(async (status) => {
      const all: WorkTask[] = [];
      for (let page = 0; page < 10; page++) {
        const res = await apiRequest<PageResponse<WorkTask>>('/work-tasks', {
          farmId,
          query: { status, from: `${from}T00:00:00`, to: `${date}T00:00:00`, page, size: 50 },
        });
        all.push(...res.items);
        if (res.items.length < 50) break;
      }
      return all;
    }),
  );
  return lists.flat().sort((a, b) => a.scheduledAt.localeCompare(b.scheduledAt));
};
