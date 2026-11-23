import type { components } from '@/api/generated/platform-admin';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-platform-admin-v1.yaml (SUPER_ADMIN only). Live platform figures: counts, applied
// subscription money by month, farms by plan, order backlog, and farms/revenue by region. Money is integer VND.
// (GET /admin/payments lists orders too; no screen uses it yet.)
export type PlatformOverview = components['schemas']['PlatformOverview'];
export type RegionItem = components['schemas']['RegionalStatsItem'];
export type RegionScope = 'world' | 'vn';

/** [from, to) as ISO dates on the Vietnam calendar. */
export const getOverview = (from: string, to: string) =>
  apiRequest<PlatformOverview>('/admin/stats/overview', { query: { from, to } });

/** [from, to) as ISO dates; sent to the API as Vietnam-midnight instants. */
export const getRegions = (scope: RegionScope, from: string, to: string) =>
  apiRequest<{ from: string; to: string; items: RegionItem[] }>('/admin/stats/regions', {
    query: {
      scope,
      from: new Date(`${from}T00:00:00+07:00`).toISOString(),
      to: new Date(`${to}T00:00:00+07:00`).toISOString(),
    },
  });
