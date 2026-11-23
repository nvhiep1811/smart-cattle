import type { components } from '@/api/generated/platform-admin';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-platform-admin-v1.yaml. Platform metadata only, no tenant data.
export type PlatformFarm = components['schemas']['PlatformFarm'];
export type PlatformFarmStatus = PlatformFarm['status'];
export type FarmStatusChange = components['schemas']['ChangeFarmStatusRequest'];
export type FarmStatusEvent = components['schemas']['PlatformFarmAudit'];

export const listFarms = (
  params: { query?: string; status?: PlatformFarmStatus; page?: number; size?: number } = {},
) =>
  apiRequest<PageResponse<PlatformFarm>>('/admin/farms', {
    query: {
      query: params.query,
      status: params.status,
      page: params.page ?? 0,
      size: params.size ?? 50,
    },
  });

/** Suspend or reactivate a farm, with the reason kept in its history. Needs the version last read. */
export const changeFarmStatus = (id: string, body: FarmStatusChange) =>
  apiRequest<PlatformFarm>(`/admin/farms/${id}/status`, { method: 'PATCH', body });

export const listFarmStatusHistory = (id: string) =>
  apiRequest<PageResponse<FarmStatusEvent>>(`/admin/farms/${id}/status-history`, {
    query: { page: 0, size: 20 },
  });

export const getFarm = (id: string) => apiRequest<PlatformFarm>(`/admin/farms/${id}`);
