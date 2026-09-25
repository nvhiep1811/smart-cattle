import type { components } from '@/api/generated/platform-admin';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-platform-admin-v1.yaml. Platform metadata only, no tenant data.
export type PlatformFarm = components['schemas']['PlatformFarm'];
export type PlatformFarmStatus = PlatformFarm['status'];

export const getFarm = (id: string) => apiRequest<PlatformFarm>(`/admin/farms/${id}`);
