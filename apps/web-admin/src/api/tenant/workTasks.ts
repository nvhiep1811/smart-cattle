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
    query: { assignedMembershipId: membershipId, from: localStartOfDay(days), page: 0, size: 100 },
  });
  return [...page.items].sort((a, b) => b.scheduledAt.localeCompare(a.scheduledAt));
};
