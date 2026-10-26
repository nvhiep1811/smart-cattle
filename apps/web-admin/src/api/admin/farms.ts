import type { components } from '@/api/generated/platform-admin';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-platform-admin-v1.yaml. Platform metadata only, no tenant data.
export type PlatformFarm = components['schemas']['PlatformFarm'];
export type PlatformFarmStatus = PlatformFarm['status'];

export const listFarms = (params: { query?: string; page?: number; size?: number } = {}) =>
  apiRequest<PageResponse<PlatformFarm>>('/admin/farms', {
    query: { query: params.query, page: params.page ?? 0, size: params.size ?? 50 },
  });

export const getFarm = (id: string) => apiRequest<PlatformFarm>(`/admin/farms/${id}`);
